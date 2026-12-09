using System.Collections.Concurrent;
using System.Net;
using System.Net.WebSockets;
using System.Security.Authentication;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Server.Kestrel.Https;
using Microsoft.Extensions.Logging;
using NexusRemote.Core;
using NexusRemote.FileTransfer;
using NexusRemote.MediaStreaming;
using NexusRemote.RemoteInput;
using NexusRemote.ScreenCapture;
using NexusRemote.Security;
using NexusRemote.Settings;
using NexusRemote.TVMode;

namespace NexusRemote.Networking;

public sealed record ActiveClientSession(
    string SessionId,
    string DeviceId,
    string DeviceName,
    string RemoteIp,
    DateTimeOffset ConnectedAtUtc,
    long DbSessionRowId
);

internal sealed class ConnectedPeerContext : IAsyncDisposable
{
    public required string SessionId { get; init; }
    public required string DeviceId { get; init; }
    public required string DeviceName { get; init; }
    public required string RemoteIp { get; init; }
    public required long DbRowId { get; init; }
    public required DateTimeOffset ConnectedAtUtc { get; init; }
    public required WebSocket Socket { get; init; }
    public required SemaphoreSlim SendGate { get; init; }
    public required DesktopCaptureStreamer ScreenStreamer { get; init; }
    public required WebRtcSignalingSession WebRtcSession { get; init; }
    public uint UdpSessionId { get; set; }
    public DevicePermissions Permissions { get; set; } = DevicePermissions.AllEnabled;

    public async Task SendJsonAsync<T>(string type, T payload, CancellationToken ct = default)
    {
        if (Socket.State != WebSocketState.Open) return;
        var envelope = ControlEnvelope.Create(type, payload);
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(envelope, NexusJson.Options));
        await SendGate.WaitAsync(ct);
        try
        {
            if (Socket.State == WebSocketState.Open)
                await Socket.SendAsync(bytes, WebSocketMessageType.Text, true, ct);
        }
        finally
        {
            SendGate.Release();
        }
    }

    public async Task SendBinaryAsync(byte[] frame, CancellationToken ct = default)
    {
        if (Socket.State != WebSocketState.Open) return;
        await SendGate.WaitAsync(ct);
        try
        {
            if (Socket.State == WebSocketState.Open)
                await Socket.SendAsync(frame, WebSocketMessageType.Binary, true, ct);
        }
        finally
        {
            SendGate.Release();
        }
    }

    public async ValueTask DisposeAsync()
    {
        await ScreenStreamer.DisposeAsync();
        WebRtcSession.Dispose();
        SendGate.Dispose();
    }
}

public sealed class NexusServerHost : IAsyncDisposable
{
    private readonly HostIdentityService _identity;
    private readonly PairingManager _pairing;
    private readonly SessionTokenManager _tokens;
    private readonly NexusDatabase _db;
    private readonly FileTransferService _files;
    private readonly IInputInjector _input;
    private readonly VirtualGamepadService _gamepad;
    private readonly WindowsMediaController _media;
    private readonly TvModeCoordinator _tvMode;
    private readonly int _port;

    private readonly ConcurrentDictionary<string, ConnectedPeerContext> _sessions = new();
    private readonly UdpFastPathServer _udpFastPath;
    private WebApplication? _app;

    public event Action? SessionsChanged;
    public event Action<string, int, int, byte[]>? PhoneFrameReceived;
    public event Action<string, string>? ClipboardTextReceived;
    public event Action<string>? SecurityAlert;

    public int Port => _port;
    public bool IsRunning => _app is not null;

    public NexusServerHost(
        HostIdentityService identity,
        PairingManager pairing,
        SessionTokenManager tokens,
        NexusDatabase db,
        FileTransferService files,
        IInputInjector input,
        VirtualGamepadService gamepad,
        WindowsMediaController media,
        TvModeCoordinator tvMode,
        int port = ProtocolConstants.ControlAndFilePort)
    {
        _identity = identity;
        _pairing = pairing;
        _tokens = tokens;
        _db = db;
        _files = files;
        _input = input;
        _gamepad = gamepad;
        _media = media;
        _tvMode = tvMode;
        _port = port;
        _udpFastPath = new UdpFastPathServer(port + 1);
    }

    public IReadOnlyList<ActiveClientSession> GetActiveSessions() =>
        _sessions.Values.Select(s => new ActiveClientSession(
            s.SessionId, s.DeviceId, s.DeviceName, s.RemoteIp, s.ConnectedAtUtc, s.DbRowId)).ToList();

    public async Task StartAsync(CancellationToken ct = default)
    {
        if (_app is not null) return;

        var builder = WebApplication.CreateSlimBuilder();
        builder.Logging.ClearProviders();
        builder.WebHost.ConfigureKestrel(options =>
        {
            options.Limits.MaxRequestBodySize = 100L * 1024 * 1024; // Per chunk limit (100 MB)
            options.ListenAnyIP(_port, listenOpts =>
            {
                listenOpts.UseHttps(new HttpsConnectionAdapterOptions
                {
                    ServerCertificate = _identity.TlsCertificate,
                    SslProtocols = SslProtocols.Tls13 | SslProtocols.Tls12
                });
            });
        });

        var app = builder.Build();
        app.UseWebSockets(new WebSocketOptions
        {
            KeepAliveInterval = TimeSpan.FromSeconds(15)
        });

        MapEndpoints(app);
        _udpFastPath.Start();
        await app.StartAsync(ct);
        _app = app;
    }

    private void MapEndpoints(WebApplication app)
    {
        app.MapGet("/health", () => Results.Ok(new
        {
            status = "ok",
            role = "windows-pc",
            proto = ProtocolConstants.ProtocolVersion,
            hostId = _identity.HostId,
            hostName = Environment.MachineName,
            osVersion = Environment.OSVersion.VersionString,
            wsPort = _port,
            certFingerprint = _identity.CertFingerprint
        }));

        app.Map("/ws", async context =>
        {
            if (!context.WebSockets.IsWebSocketRequest)
            {
                context.Response.StatusCode = StatusCodes.Status400BadRequest;
                return;
            }

            using var ws = await context.WebSockets.AcceptWebSocketAsync();
            var remoteIp = context.Connection.RemoteIpAddress?.ToString() ?? "unknown";
            await HandleWebSocketConnectionAsync(ws, remoteIp, context.RequestAborted);
        });

        var filesGroup = app.MapGroup("/api/v1/files");

        filesGroup.MapGet("/roots", (HttpContext ctx) =>
        {
            if (!AuthorizeFileRequest(ctx, PermissionCategory.FileBrowse, out var errResult))
                return errResult!;
            return Results.Ok(_files.ListRoots());
        });

        filesGroup.MapGet("/list", (HttpContext ctx, string rootId, string? path, string? q) =>
        {
            if (!AuthorizeFileRequest(ctx, PermissionCategory.FileBrowse, out var errResult))
                return errResult!;
            try
            {
                return Results.Ok(_files.ListDirectory(rootId, path, q));
            }
            catch (UnauthorizedAccessException ex)
            {
                return Results.Json(new { error = ex.Message }, statusCode: StatusCodes.Status403Forbidden);
            }
            catch (DirectoryNotFoundException ex)
            {
                return Results.NotFound(new { error = ex.Message });
            }
        });

        filesGroup.MapGet("/download", async (HttpContext ctx, string rootId, string path, CancellationToken ct) =>
        {
            if (!AuthorizeFileRequest(ctx, PermissionCategory.FileTransfer, out var errResult))
                return errResult!;
            try
            {
                var fullPath = _files.ResolvePathSafe(rootId, path, out _);
                if (!File.Exists(fullPath))
                    return Results.NotFound(new { error = "File not found." });

                var sha = await FileTransferService.ComputeFileSha256Async(fullPath, ct);
                ctx.Response.Headers["X-Content-Sha256"] = sha;
                var info = new FileInfo(fullPath);
                _db.AddFileTransferHistory(info.Name, "PC -> Phone", info.Length, "Downloading", sha, ctx.Request.Headers["X-Nexus-Device"].ToString());
                return Results.File(fullPath, "application/octet-stream", info.Name, enableRangeProcessing: true);
            }
            catch (UnauthorizedAccessException ex)
            {
                return Results.Json(new { error = ex.Message }, statusCode: StatusCodes.Status403Forbidden);
            }
        });

        filesGroup.MapPost("/upload/init", async (HttpContext ctx, CancellationToken ct) =>
        {
            if (!AuthorizeFileRequest(ctx, PermissionCategory.FileTransfer, out var errResult, out var entry))
                return errResult!;
            var req = await ctx.Request.ReadFromJsonAsync<UploadInitRequest>(NexusJson.Options, ct);
            if (req is null) return Results.BadRequest(new { error = "Invalid JSON." });

            try
            {
                var resp = _files.InitUpload(req, entry!.DeviceName);
                return Results.Ok(resp);
            }
            catch (UnauthorizedAccessException ex)
            {
                return Results.Json(new { error = ex.Message }, statusCode: StatusCodes.Status403Forbidden);
            }
        });

        filesGroup.MapPut("/upload/chunk", async (HttpContext ctx, string transferId, long offset, CancellationToken ct) =>
        {
            if (!AuthorizeFileRequest(ctx, PermissionCategory.FileTransfer, out var errResult))
                return errResult!;
            try
            {
                var writtenLength = await _files.WriteChunkAsync(transferId, offset, ctx.Request.Body, ct);
                return Results.Ok(new { transferId, currentLength = writtenLength });
            }
            catch (KeyNotFoundException)
            {
                return Results.NotFound(new { error = "Upload session not found." });
            }
            catch (InvalidOperationException ex)
            {
                return Results.BadRequest(new { error = ex.Message });
            }
        });

        filesGroup.MapPost("/upload/complete", async (HttpContext ctx, string transferId, CancellationToken ct) =>
        {
            if (!AuthorizeFileRequest(ctx, PermissionCategory.FileTransfer, out var errResult))
                return errResult!;
            try
            {
                var res = await _files.CompleteUploadAsync(transferId, ct);
                return Results.Ok(res);
            }
            catch (KeyNotFoundException)
            {
                return Results.NotFound(new { error = "Upload session not found." });
            }
            catch (InvalidDataException ex)
            {
                return Results.UnprocessableEntity(new { error = ex.Message });
            }
        });

        filesGroup.MapDelete("/upload", (HttpContext ctx, string transferId) =>
        {
            if (!AuthorizeFileRequest(ctx, PermissionCategory.FileTransfer, out var errResult))
                return errResult!;
            var cancelled = _files.CancelUpload(transferId);
            return Results.Ok(new { cancelled });
        });
    }

    private bool AuthorizeFileRequest(HttpContext ctx, PermissionCategory category, out IResult? errorResult) =>
        AuthorizeFileRequest(ctx, category, out errorResult, out _);

    private bool AuthorizeFileRequest(HttpContext ctx, PermissionCategory category, out IResult? errorResult, out SessionTokenEntry? entry)
    {
        errorResult = null;
        entry = null;

        var authHeader = ctx.Request.Headers.Authorization.ToString();
        if (!authHeader.StartsWith("Bearer ", StringComparison.OrdinalIgnoreCase))
        {
            errorResult = Results.Unauthorized();
            return false;
        }

        var token = authHeader["Bearer ".Length..].Trim();
        var deviceId = ctx.Request.Headers["X-Nexus-Device"].ToString();
        if (!_tokens.ValidateToken(token, deviceId, out entry) || entry is null)
        {
            errorResult = Results.Unauthorized();
            return false;
        }

        var trusted = _db.GetTrustedDevice(entry.DeviceId);
        if (trusted is null || trusted.IsRevoked)
        {
            errorResult = Results.Json(new { error = "Device is revoked or untrusted." }, statusCode: StatusCodes.Status403Forbidden);
            return false;
        }

        if (!HasPermission(trusted.Permissions, category))
        {
            errorResult = Results.Json(new { error = $"Permission '{category}' disabled by host." }, statusCode: StatusCodes.Status403Forbidden);
            return false;
        }

        return true;
    }

    private async Task HandleWebSocketConnectionAsync(WebSocket ws, string remoteIp, CancellationToken ct)
    {
        var nonce = SignatureVerifier.GenerateNonce();
        var challenge = ControlEnvelope.Create("auth.challenge", new AuthChallengePayload(Convert.ToBase64String(nonce)));
        var challengeBytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(challenge, NexusJson.Options));
        await ws.SendAsync(challengeBytes, WebSocketMessageType.Text, true, ct);

        ConnectedPeerContext? peer = null;
        var receiveBuffer = new byte[512 * 1024];

        try
        {
            while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
            {
                WebSocketReceiveResult result = await ws.ReceiveAsync(receiveBuffer, ct);
                if (result.MessageType == WebSocketMessageType.Close)
                {
                    await ws.CloseAsync(WebSocketCloseStatus.NormalClosure, "Closed", CancellationToken.None);
                    return;
                }

                if (result.EndOfMessage && result.MessageType == WebSocketMessageType.Binary)
                {
                    if (peer is null)
                    {
                        await ws.CloseAsync(WebSocketCloseStatus.PolicyViolation, "Unauthenticated binary frame", CancellationToken.None);
                        return;
                    }
                    HandleBinaryFrame(peer, receiveBuffer.AsSpan(0, result.Count), receiveBuffer.AsMemory(0, result.Count));
                    continue;
                }

                byte[] msgBytes;
                if (result.EndOfMessage)
                {
                    msgBytes = receiveBuffer.AsSpan(0, result.Count).ToArray();
                }
                else
                {
                    using var ms = new MemoryStream(result.Count * 2);
                    ms.Write(receiveBuffer, 0, result.Count);
                    do
                    {
                        result = await ws.ReceiveAsync(receiveBuffer, ct);
                        if (result.MessageType == WebSocketMessageType.Close)
                        {
                            await ws.CloseAsync(WebSocketCloseStatus.NormalClosure, "Closed", CancellationToken.None);
                            return;
                        }
                        ms.Write(receiveBuffer, 0, result.Count);
                    } while (!result.EndOfMessage);
                    msgBytes = ms.ToArray();
                }

                if (result.MessageType == WebSocketMessageType.Binary)
                {
                    if (peer is null)
                    {
                        await ws.CloseAsync(WebSocketCloseStatus.PolicyViolation, "Unauthenticated binary frame", CancellationToken.None);
                        return;
                    }
                    HandleBinaryFrame(peer, msgBytes, msgBytes);
                    continue;
                }

                var envelope = JsonSerializer.Deserialize<ControlEnvelope>(msgBytes, NexusJson.Options);
                if (envelope is null) continue;

                if (peer is null)
                {
                    peer = await HandlePreAuthMessageAsync(ws, remoteIp, nonce, envelope, ct);
                    if (peer is not null)
                    {
                        _sessions[peer.SessionId] = peer;
                        SessionsChanged?.Invoke();
                    }
                }
                else
                {
                    await HandleAuthenticatedMessageAsync(peer, envelope, ct);
                }
            }
        }
        catch (OperationCanceledException)
        {
            // Normal shutdown
        }
        catch (WebSocketException)
        {
            // Client dropped
        }
        finally
        {
            if (peer is not null)
            {
                _sessions.TryRemove(peer.SessionId, out _);
                if (peer.UdpSessionId != 0) _udpFastPath.UnregisterPeer(peer.UdpSessionId);
                _db.EndSession(peer.DbRowId, "Disconnected");
                _gamepad.ResetNeutral();
                await peer.DisposeAsync();
                SessionsChanged?.Invoke();
            }
        }
    }

    private async Task<ConnectedPeerContext?> HandlePreAuthMessageAsync(
        WebSocket ws,
        string remoteIp,
        byte[] serverNonce,
        ControlEnvelope envelope,
        CancellationToken ct)
    {
        if (envelope.Type == "auth.pair_request")
        {
            var req = envelope.Payload.Deserialize<PairRequestPayload>(NexusJson.Options);
            if (req is null || !_pairing.TryConsumeToken(req.PairingToken))
            {
                await SendUnauthenticatedAsync(ws, "auth.pair_result", new PairResultPayload(false, null, null, null, "Invalid or expired QR pairing code."), ct);
                SecurityAlert?.Invoke($"Rejected expired/invalid QR pairing attempt from {remoteIp}.");
                return null;
            }

            var decision = await _pairing.RequestUserApprovalAsync(
                new PairingApprovalRequest(req.DeviceId, req.DeviceName, req.PublicKeySpkiB64), ct);

            if (!decision.Approved)
            {
                await SendUnauthenticatedAsync(ws, "auth.pair_result", new PairResultPayload(false, null, null, null, decision.Reason ?? "Pairing declined on host."), ct);
                return null;
            }

            var now = DateTimeOffset.UtcNow;
            var trusted = new TrustedDeviceRecord(
                req.DeviceId,
                req.DeviceName,
                req.PublicKeySpkiB64,
                decision.GrantedPermissions,
                now,
                now,
                IsRevoked: false);
            _db.UpsertTrustedDevice(trusted);

            var token = _tokens.IssueToken(req.DeviceId, req.DeviceName);
            var peer = CreatePeerContext(ws, remoteIp, trusted, token.Token, out var udpKey);
            await SendUnauthenticatedAsync(ws, "auth.pair_result", new PairResultPayload(
                true,
                token.Token,
                token.ExpiresAtUtc.ToUnixTimeSeconds(),
                decision.GrantedPermissions,
                null,
                _udpFastPath.Port,
                peer.UdpSessionId,
                Convert.ToBase64String(udpKey)), ct);

            return peer;
        }

        if (envelope.Type == "auth.hello")
        {
            var hello = envelope.Payload.Deserialize<AuthHelloPayload>(NexusJson.Options);
            if (hello is null) return null;

            var trusted = _db.GetTrustedDevice(hello.DeviceId);
            if (trusted is null || trusted.IsRevoked)
            {
                await SendUnauthenticatedAsync(ws, "sys.disconnect", new { reason = "Device is not paired or has been revoked." }, ct);
                await ws.CloseAsync(WebSocketCloseStatus.PolicyViolation, "Not paired", CancellationToken.None);
                return null;
            }

            if (!SignatureVerifier.VerifyDeviceNonceSignature(trusted.PublicKeySpkiB64, serverNonce, hello.NonceSignatureB64))
            {
                SecurityAlert?.Invoke($"Signature verification failed for device '{trusted.DeviceName}' ({remoteIp}).");
                await ws.CloseAsync(WebSocketCloseStatus.PolicyViolation, "Invalid signature", CancellationToken.None);
                return null;
            }

            _db.UpsertTrustedDevice(trusted with { DeviceName = hello.DeviceName, LastSeenUtc = DateTimeOffset.UtcNow });
            var token = _tokens.IssueToken(trusted.DeviceId, hello.DeviceName);
            var peer = CreatePeerContext(ws, remoteIp, trusted with { DeviceName = hello.DeviceName }, token.Token, out var udpKey);

            await peer.SendJsonAsync("auth.welcome", new AuthWelcomePayload(
                peer.SessionId,
                token.Token,
                Environment.MachineName,
                trusted.Permissions,
                ["input", "screen", "files", "tv", "gamepad", "udp_fastpath"],
                _udpFastPath.Port,
                peer.UdpSessionId,
                Convert.ToBase64String(udpKey)), ct);

            return peer;
        }

        return null;
    }

    private ConnectedPeerContext CreatePeerContext(
        WebSocket ws,
        string remoteIp,
        TrustedDeviceRecord trusted,
        string sessionToken,
        out byte[] udpKey)
    {
        var sessionId = Guid.NewGuid().ToString("N");
        var dbRowId = _db.AddSessionStart(trusted.DeviceId, trusted.DeviceName, remoteIp);
        var streamer = new DesktopCaptureStreamer();
        var rtc = new WebRtcSignalingSession();
        var peer = new ConnectedPeerContext
        {
            SessionId = sessionId,
            DeviceId = trusted.DeviceId,
            DeviceName = trusted.DeviceName,
            RemoteIp = remoteIp,
            DbRowId = dbRowId,
            ConnectedAtUtc = DateTimeOffset.UtcNow,
            Socket = ws,
            SendGate = new SemaphoreSlim(1, 1),
            ScreenStreamer = streamer,
            WebRtcSession = rtc,
            Permissions = trusted.Permissions
        };

        var (udpSessionId, keyBytes) = _udpFastPath.RegisterPeer(
            () => peer.Permissions,
            (span, perms) => HandleInputSpan(span, perms));
        peer.UdpSessionId = udpSessionId;
        udpKey = keyBytes;

        rtc.LocalSignalGenerated += signal => _ = peer.SendJsonAsync("rtc.ice", signal);
        return peer;
    }

    private async Task HandleAuthenticatedMessageAsync(ConnectedPeerContext peer, ControlEnvelope env, CancellationToken ct)
    {
        switch (env.Type)
        {
            case "sys.ping":
                var ping = env.Payload.Deserialize<PingPongPayload>(NexusJson.Options);
                await peer.SendJsonAsync("sys.pong", new PingPongPayload(ping?.ClientTs ?? 0, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()), ct);
                break;

            case "sys.disconnect":
                await peer.Socket.CloseAsync(WebSocketCloseStatus.NormalClosure, "Client requested disconnect", CancellationToken.None);
                break;

            case "media.command":
                if (!peer.Permissions.AllowMediaControl) return;
                var mediaCmd = env.Payload.Deserialize<MediaCommandPayload>(NexusJson.Options);
                if (mediaCmd is not null)
                {
                    _ = Task.Run(async () =>
                    {
                        await _media.ExecuteCommandAsync(mediaCmd, _input.SendMediaVirtualKey);
                        var state = await _media.GetCurrentStateAsync();
                        await peer.SendJsonAsync("media.state", state, ct);
                    }, ct);
                }
                break;

            case "media.get_state":
                if (!peer.Permissions.AllowMediaControl) return;
                _ = Task.Run(async () =>
                {
                    var cur = await _media.GetCurrentStateAsync();
                    await peer.SendJsonAsync("media.state", cur, ct);
                }, ct);
                break;

            case "tv.remote":
                if (!peer.Permissions.AllowMediaControl) return;
                var tvKey = env.Payload.Deserialize<TvRemotePayload>(NexusJson.Options);
                if (tvKey is not null) _tvMode.HandleTvRemoteKey(tvKey.Key);
                break;

            case "tv.video_control":
                if (!peer.Permissions.AllowMediaControl) return;
                var vidCmd = env.Payload.Deserialize<TvVideoControlPayload>(NexusJson.Options);
                if (vidCmd is not null) _tvMode.HandleVideoControl(vidCmd);
                break;

            case "tv.link_send":
                if (!peer.Permissions.AllowMediaControl) return;
                var linkCmd = env.Payload.Deserialize<TvLinkSendPayload>(NexusJson.Options);
                if (linkCmd is not null)
                {
                    var res = _tvMode.HandleIncomingLink(linkCmd, peer.DeviceName, autoOpen: false);
                    await peer.SendJsonAsync("tv.link_ack", res, ct);
                }
                break;

            case "clipboard.push":
                if (!peer.Permissions.AllowKeyboard) return;
                var clip = env.Payload.Deserialize<ClipboardPushPayload>(NexusJson.Options);
                if (clip is not null && !string.IsNullOrEmpty(clip.Text))
                {
                    ClipboardTextReceived?.Invoke(peer.DeviceName, clip.Text);
                }
                break;

            case "stream.control":
                var sc = env.Payload.Deserialize<StreamControlPayload>(NexusJson.Options);
                if (sc is null) return;
                if (sc.Direction == "pc_to_phone")
                {
                    if (!peer.Permissions.AllowScreenView) return;
                    var preset = Enum.TryParse<StreamQualityPreset>(sc.Preset, true, out var parsed)
                        ? parsed
                        : StreamQualityPreset.Balanced;

                    switch (sc.Action.ToLowerInvariant())
                    {
                        case "start":
                            peer.ScreenStreamer.SetPreset(preset, sc.Width, sc.Height, sc.Fps);
                            peer.ScreenStreamer.Start(frame => peer.SendBinaryAsync(frame));
                            break;
                        case "quality":
                            peer.ScreenStreamer.SetPreset(preset, sc.Width, sc.Height, sc.Fps);
                            break;
                        case "pause":
                            peer.ScreenStreamer.Pause();
                            break;
                        case "resume":
                            peer.ScreenStreamer.Resume();
                            break;
                        case "stop":
                            peer.ScreenStreamer.Stop();
                            break;
                    }
                }
                break;

            case "rtc.offer":
                var offer = env.Payload.Deserialize<RtcSignalPayload>(NexusJson.Options);
                if (offer is not null)
                {
                    if (offer.Direction == "pc_to_phone" && !peer.Permissions.AllowScreenView) return;
                    if (offer.Direction == "phone_to_pc" && !peer.Permissions.AllowPhoneMirror) return;
                    _ = Task.Run(async () =>
                    {
                        var answer = await peer.WebRtcSession.HandleOfferAsync(offer, offer.StreamId, offer.Direction);
                        await peer.SendJsonAsync("rtc.answer", answer, ct);
                    }, ct);
                }
                break;

            case "rtc.ice":
                var ice = env.Payload.Deserialize<RtcSignalPayload>(NexusJson.Options);
                if (ice is not null) peer.WebRtcSession.AddIceCandidate(ice);
                break;
        }
    }

    private void HandleBinaryFrame(ConnectedPeerContext peer, ReadOnlySpan<byte> span, ReadOnlyMemory<byte> memory)
    {
        if (!BinaryFrameCodec.TryReadHeader(span, out var type, out var flags))
            return;

        if (type == BinaryFrameType.VideoFramePhoneToPc)
        {
            if (peer.Permissions.AllowPhoneMirror &&
                BinaryFrameCodec.TryDecodeVideoFrame(memory, BinaryFrameType.VideoFramePhoneToPc, flags, out var vf))
            {
                PhoneFrameReceived?.Invoke(peer.DeviceName, vf.Width, vf.Height, vf.Payload.ToArray());
            }
            return;
        }

        HandleInputSpan(span, peer.Permissions);
    }

    private void HandleInputSpan(ReadOnlySpan<byte> bytes, DevicePermissions perms)
    {
        if (!BinaryFrameCodec.TryReadHeader(bytes, out var type, out var flags))
            return;

        switch (type)
        {
            case BinaryFrameType.MouseDelta:
                if (perms.AllowMouse && BinaryFrameCodec.TryDecodeMouseDelta(bytes, out var md))
                    _input.MoveMouseRelative(md.Dx, md.Dy);
                break;
            case BinaryFrameType.MouseButton:
                if (perms.AllowMouse && BinaryFrameCodec.TryDecodeMouseButton(bytes, out var mb))
                    _input.MouseButton(mb.Button, mb.Action);
                break;
            case BinaryFrameType.MouseScroll:
                if (perms.AllowMouse && BinaryFrameCodec.TryDecodeMouseScroll(bytes, out var ms))
                    _input.MouseScroll(ms.DeltaX, ms.DeltaY);
                break;
            case BinaryFrameType.MouseAbsTouch:
                if (perms.AllowMouse && BinaryFrameCodec.TryDecodeMouseAbsTouch(bytes, out var ma))
                    _input.MoveMouseAbsolute(ma.NormX, ma.NormY, ma.Action);
                break;
            case BinaryFrameType.KeyEvent:
                if (perms.AllowKeyboard && BinaryFrameCodec.TryDecodeKeyEvent(bytes, flags, out var ke))
                    _input.KeyEvent(ke.VkCode, ke.Modifiers, ke.Action, ke.TextRune);
                break;
            case BinaryFrameType.GamepadState:
                if (perms.AllowGamepad && BinaryFrameCodec.TryDecodeGamepadState(bytes, out var gs))
                {
                    if (!_gamepad.IsDriverAvailable) _gamepad.TryInitialize();
                    _gamepad.ApplyState(gs);
                }
                break;
        }
    }

    public async Task UpdateDevicePermissionsAsync(string deviceId, DevicePermissions updated)
    {
        _db.UpdateDevicePermissions(deviceId, updated);
        foreach (var peer in _sessions.Values.Where(p => p.DeviceId == deviceId))
        {
            peer.Permissions = updated;
            if (!updated.AllowScreenView) peer.ScreenStreamer.Stop();
            await peer.SendJsonAsync("sys.permissions_updated", new { permissions = updated });
        }
    }

    public async Task DisconnectDeviceAsync(string deviceId, string reason = "Disconnected by host")
    {
        _tokens.RevokeDeviceTokens(deviceId);
        foreach (var peer in _sessions.Values.Where(p => p.DeviceId == deviceId))
        {
            try
            {
                await peer.SendJsonAsync("sys.disconnect", new { reason });
                await peer.Socket.CloseAsync(WebSocketCloseStatus.NormalClosure, reason, CancellationToken.None);
            }
            catch { }
        }
    }

    public async Task DisconnectAllAsync()
    {
        foreach (var peer in _sessions.Values)
        {
            await DisconnectDeviceAsync(peer.DeviceId, "All sessions disconnected by host");
        }
    }

    public async Task RevokeDeviceAsync(string deviceId)
    {
        _db.RevokeTrustedDevice(deviceId);
        await DisconnectDeviceAsync(deviceId, "Device revoked by host");
    }

    private static bool HasPermission(DevicePermissions perms, PermissionCategory cat) => cat switch
    {
        PermissionCategory.Mouse => perms.AllowMouse,
        PermissionCategory.Keyboard => perms.AllowKeyboard,
        PermissionCategory.ScreenView => perms.AllowScreenView,
        PermissionCategory.PhoneMirror => perms.AllowPhoneMirror,
        PermissionCategory.FileBrowse => perms.AllowFileBrowse,
        PermissionCategory.FileTransfer => perms.AllowFileTransfer,
        PermissionCategory.MediaControl => perms.AllowMediaControl,
        PermissionCategory.Gamepad => perms.AllowGamepad,
        _ => false
    };

    private static async Task SendUnauthenticatedAsync<T>(WebSocket ws, string type, T payload, CancellationToken ct)
    {
        if (ws.State != WebSocketState.Open) return;
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(ControlEnvelope.Create(type, payload), NexusJson.Options));
        await ws.SendAsync(bytes, WebSocketMessageType.Text, true, ct);
    }

    public async ValueTask DisposeAsync()
    {
        await DisconnectAllAsync();
        await _udpFastPath.DisposeAsync();
        if (_app is not null)
        {
            await _app.StopAsync();
            await _app.DisposeAsync();
            _app = null;
        }
    }
}
