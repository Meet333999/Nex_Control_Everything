using System.Buffers.Binary;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using NexusRemote.Core;
using NexusRemote.Security;

namespace NexusRemote.Networking;

public sealed record DiscoveredTvHost(
    string HostId,
    string HostName,
    string Ip,
    int Port,
    string CertFingerprint,
    string OsVersion
)
{
    public string DisplayLabel => $"{HostName} ({Ip})";
}

internal sealed record TvHealthDto(
    [property: JsonPropertyName("status")] string? Status,
    [property: JsonPropertyName("role")] string? Role,
    [property: JsonPropertyName("hostId")] string? HostId,
    [property: JsonPropertyName("hostName")] string? HostName,
    [property: JsonPropertyName("osVersion")] string? OsVersion,
    [property: JsonPropertyName("wsPort")] int WsPort,
    [property: JsonPropertyName("certFingerprint")] string? CertFingerprint
);

internal sealed record TvLinkAckDto(
    [property: JsonPropertyName("accepted")] bool Accepted,
    [property: JsonPropertyName("opened")] bool Opened,
    [property: JsonPropertyName("message")] string Message
);

/// <summary>
/// Connects Windows Desktop to an Android TV running Nexus Remote TV over TLS WebSocket + HTTPS:
/// discovers TVs on Wi-Fi via UDP 48777 + /24 subnet HTTPS /health sweep (defeating router multicast filters),
/// pairs using the TV's 6-digit code, and sends remote keys, text, URLs, files, and live desktop screen frames.
/// </summary>
public sealed class AndroidTvClientService : IAsyncDisposable
{
    private readonly string _clientId;
    private readonly X509Certificate2 _clientIdentityCert;
    private readonly string _publicKeySpkiB64;
    private readonly SemaphoreSlim _sendGate = new(1, 1);
    private readonly JsonSerializerOptions _jsonOpts = new(JsonSerializerDefaults.Web) { PropertyNameCaseInsensitive = true };

    private ClientWebSocket? _ws;
    private HttpClient? _pinnedHttp;
    private CancellationTokenSource? _rxCts;
    private Task? _rxTask;

    private UdpClient? _udpClient;
    private IPEndPoint? _udpEndpoint;
    private uint _udpSessionId;
    private byte[]? _udpKey;
    private int _udpSeq;

    public bool IsConnected => _ws?.State == WebSocketState.Open && !string.IsNullOrEmpty(SessionToken);
    public DiscoveredTvHost? ConnectedTv { get; private set; }
    public string? SessionToken { get; private set; }

    public event Action<string>? StatusChanged;
    public event Action<string>? Notification;

    public AndroidTvClientService(string baseDataDir, ISecretProtector protector)
    {
        var secretsDir = Path.Combine(baseDataDir, "secrets");
        Directory.CreateDirectory(secretsDir);

        var idPath = Path.Combine(secretsDir, "tv_client_id.dat");
        if (File.Exists(idPath))
        {
            _clientId = Encoding.UTF8.GetString(protector.Unprotect(File.ReadAllBytes(idPath)));
        }
        else
        {
            _clientId = Guid.NewGuid().ToString("N");
            File.WriteAllBytes(idPath, protector.Protect(Encoding.UTF8.GetBytes(_clientId)));
        }

        var certPath = Path.Combine(secretsDir, "tv_client_ec.pfx.dpapi");
        X509Certificate2? loaded = null;
        if (File.Exists(certPath))
        {
            try
            {
                var pfx = protector.Unprotect(File.ReadAllBytes(certPath));
                loaded = X509CertificateLoader.LoadPkcs12(pfx, password: null, X509KeyStorageFlags.Exportable | X509KeyStorageFlags.UserKeySet);
                if (loaded.NotAfter <= DateTimeOffset.UtcNow.AddDays(30))
                {
                    loaded.Dispose();
                    loaded = null;
                }
            }
            catch
            {
                loaded = null;
            }
        }

        if (loaded is null)
        {
            using var ecdsa = ECDsa.Create(ECCurve.NamedCurves.nistP256);
            var req = new CertificateRequest($"CN=NexusDesktop-{_clientId}", ecdsa, HashAlgorithmName.SHA256);
            loaded = req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(10));
            File.WriteAllBytes(certPath, protector.Protect(loaded.Export(X509ContentType.Pfx)));
        }

        _clientIdentityCert = loaded;
        using var pub = _clientIdentityCert.GetECDsaPublicKey()!;
        _publicKeySpkiB64 = Convert.ToBase64String(pub.ExportSubjectPublicKeyInfo());
    }

    public async Task<IReadOnlyList<DiscoveredTvHost>> DiscoverTvsAsync(CancellationToken ct = default)
    {
        var found = new System.Collections.Concurrent.ConcurrentDictionary<string, DiscoveredTvHost>();
        using var handler = new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, _, _, _) => true
        };
        using var probeHttp = new HttpClient(handler) { Timeout = TimeSpan.FromMilliseconds(550) };

        var prefixes = GetLocalSubnetPrefixes();
        var sem = new SemaphoreSlim(32);

        // Unicast UDP 48777 probe listener + /24 HTTPS /health sweep
        var udpListenerTask = Task.Run(async () =>
        {
            try
            {
                using var udp = new UdpClient(0);
                udp.EnableBroadcast = true;
                var probePayload = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(
                    new DiscoveryProbe(ProtocolConstants.ProtocolVersion, "NEXUS_PROBE", _clientId, Environment.MachineName),
                    NexusJson.Options));

                await udp.SendAsync(probePayload, new IPEndPoint(IPAddress.Parse(ProtocolConstants.DiscoveryMulticastAddress), ProtocolConstants.DiscoveryPort), ct);
                await udp.SendAsync(probePayload, new IPEndPoint(IPAddress.Broadcast, ProtocolConstants.DiscoveryPort), ct);

                foreach (var (prefix, selfOctet) in prefixes)
                {
                    for (int i = 1; i <= 254; i++)
                    {
                        if (i == selfOctet) continue;
                        if (ct.IsCancellationRequested) break;
                        _ = udp.SendAsync(probePayload, new IPEndPoint(IPAddress.Parse($"{prefix}.{i}"), ProtocolConstants.DiscoveryPort), ct);
                    }
                }

                var deadline = DateTimeOffset.UtcNow.AddMilliseconds(1400);
                while (DateTimeOffset.UtcNow < deadline && !ct.IsCancellationRequested)
                {
                    using var recvCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    recvCts.CancelAfter(250);
                    try
                    {
                        var res = await udp.ReceiveAsync(recvCts.Token);
                        var beacon = JsonSerializer.Deserialize<DiscoveryBeacon>(Encoding.UTF8.GetString(res.Buffer), NexusJson.Options);
                        if (beacon?.Type == "NEXUS_BEACON" &&
                            !string.IsNullOrWhiteSpace(beacon.HostId) &&
                            beacon.OsVersion.Contains("TV", StringComparison.OrdinalIgnoreCase))
                        {
                            found[beacon.HostId] = new DiscoveredTvHost(
                                beacon.HostId,
                                beacon.HostName,
                                res.RemoteEndPoint.Address.ToString(),
                                beacon.WsPort > 0 ? beacon.WsPort : ProtocolConstants.ControlAndFilePort,
                                beacon.CertFingerprint,
                                beacon.OsVersion);
                        }
                    }
                    catch
                    {
                        // continue until deadline
                    }
                }
            }
            catch
            {
                // Best effort UDP sweep
            }
        }, ct);

        var httpTasks = new List<Task>();
        foreach (var (prefix, selfOctet) in prefixes)
        {
            for (int host = 1; host <= 254; host++)
            {
                if (host == selfOctet) continue;
                var candidateIp = $"{prefix}.{host}";
                httpTasks.Add(Task.Run(async () =>
                {
                    await sem.WaitAsync(ct);
                    try
                    {
                        var tv = await ProbeHealthInternalAsync(probeHttp, candidateIp, ProtocolConstants.ControlAndFilePort, ct);
                        if (tv is not null && (tv.OsVersion.Contains("TV", StringComparison.OrdinalIgnoreCase) ||
                                               tv.HostName.Contains("TV", StringComparison.OrdinalIgnoreCase)))
                        {
                            found[tv.HostId] = tv;
                        }
                    }
                    catch
                    {
                        // Timeout/refused expected on non-TV IPs
                    }
                    finally
                    {
                        sem.Release();
                    }
                }, ct));
            }
        }

        await Task.WhenAll(httpTasks.Append(udpListenerTask));
        return found.Values.OrderBy(t => t.HostName).ToList();
    }

    public async Task<DiscoveredTvHost?> ProbeSingleIpAsync(string ip, int port = ProtocolConstants.ControlAndFilePort, CancellationToken ct = default)
    {
        using var handler = new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, _, _, _) => true
        };
        using var probeHttp = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(2) };
        return await ProbeHealthInternalAsync(probeHttp, ip.Trim(), port, ct);
    }

    private async Task<DiscoveredTvHost?> ProbeHealthInternalAsync(HttpClient http, string ip, int port, CancellationToken ct)
    {
        using var resp = await http.GetAsync($"https://{ip}:{port}/health", ct);
        if (!resp.IsSuccessStatusCode) return null;
        var json = await resp.Content.ReadAsStringAsync(ct);
        var dto = JsonSerializer.Deserialize<TvHealthDto>(json, _jsonOpts);
        if (dto is null || string.IsNullOrWhiteSpace(dto.HostId)) return null;
        return new DiscoveredTvHost(
            dto.HostId,
            string.IsNullOrWhiteSpace(dto.HostName) ? ip : dto.HostName,
            ip,
            dto.WsPort > 0 ? dto.WsPort : port,
            dto.CertFingerprint ?? "",
            string.IsNullOrWhiteSpace(dto.OsVersion)
                ? (string.Equals(dto.Role, "android-tv", StringComparison.OrdinalIgnoreCase) ? "Android TV" : "Host")
                : dto.OsVersion);
    }

    public async Task ConnectAsync(DiscoveredTvHost tv, string? pairingPin = null, CancellationToken ct = default)
    {
        await DisconnectAsync();

        var expectedFp = tv.CertFingerprint.Trim();
        var ws = new ClientWebSocket();
        ws.Options.RemoteCertificateValidationCallback = (_, cert, _, _) =>
        {
            if (cert is null) return false;
            if (string.IsNullOrWhiteSpace(expectedFp)) return true;
            using var x2 = new X509Certificate2(cert);
            return string.Equals(HostIdentityService.ComputeFingerprint(x2), expectedFp, StringComparison.OrdinalIgnoreCase);
        };

        var httpHandler = new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, cert, _, _) =>
            {
                if (cert is null) return false;
                if (string.IsNullOrWhiteSpace(expectedFp)) return true;
                return string.Equals(HostIdentityService.ComputeFingerprint(cert), expectedFp, StringComparison.OrdinalIgnoreCase);
            }
        };
        _pinnedHttp = new HttpClient(httpHandler) { Timeout = TimeSpan.FromMinutes(10) };

        StatusChanged?.Invoke($"Connecting to {tv.HostName} ({tv.Ip})...");
        await ws.ConnectAsync(new Uri($"wss://{tv.Ip}:{tv.Port}/ws"), ct);
        _ws = ws;
        ConnectedTv = tv;

        var challengeText = await ReceiveTextMessageAsync(ws, ct);
        if (challengeText is null) throw new IOException("No auth.challenge received from TV");
        var chEnv = JsonSerializer.Deserialize<ControlEnvelope>(challengeText, NexusJson.Options);
        var chPayload = chEnv?.Payload.Deserialize<AuthChallengePayload>(NexusJson.Options)
            ?? throw new IOException("Invalid auth.challenge payload");

        if (!string.IsNullOrWhiteSpace(pairingPin))
        {
            var req = ControlEnvelope.Create("auth.pair_request", new PairRequestPayload(
                _clientId,
                Environment.MachineName,
                _publicKeySpkiB64,
                pairingPin.Trim()));
            await SendTextAsync(ws, JsonSerializer.Serialize(req, NexusJson.Options), ct);
            StatusChanged?.Invoke("Waiting for 'Allow' confirmation on TV screen...");
        }
        else
        {
            var nonceBytes = Convert.FromBase64String(chPayload.NonceB64);
            using var ecdsa = _clientIdentityCert.GetECDsaPrivateKey()!;
            var sig = ecdsa.SignData(nonceBytes, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
            var hello = ControlEnvelope.Create("auth.hello", new AuthHelloPayload(
                _clientId,
                Environment.MachineName,
                Convert.ToBase64String(sig),
                "1.0.0"));
            await SendTextAsync(ws, JsonSerializer.Serialize(hello, NexusJson.Options), ct);
        }

        var authReplyText = await ReceiveTextMessageAsync(ws, ct)
            ?? throw new IOException("TV closed connection during authentication");
        var replyEnv = JsonSerializer.Deserialize<ControlEnvelope>(authReplyText, NexusJson.Options);
        if (replyEnv?.Type == "auth.pair_result")
        {
            var res = replyEnv.Payload.Deserialize<PairResultPayload>(NexusJson.Options);
            if (res is null || !res.Approved || string.IsNullOrWhiteSpace(res.SessionToken))
            {
                var msg = res?.Reason ?? "Enter the 6-digit PIN shown on TV and pair first.";
                await DisconnectAsync();
                StatusChanged?.Invoke(msg);
                Notification?.Invoke(msg);
                return;
            }
            SessionToken = res.SessionToken;
            ConfigureUdpFastPath(tv.Ip, res.UdpPort, res.UdpSessionId, res.UdpKeyB64);
        }
        else if (replyEnv?.Type == "auth.welcome")
        {
            var welcome = replyEnv.Payload.Deserialize<AuthWelcomePayload>(NexusJson.Options);
            if (welcome is null || string.IsNullOrWhiteSpace(welcome.SessionToken))
            {
                await DisconnectAsync();
                return;
            }
            SessionToken = welcome.SessionToken;
            ConfigureUdpFastPath(tv.Ip, welcome.UdpPort, welcome.UdpSessionId, welcome.UdpKeyB64);
        }

        StatusChanged?.Invoke($"Connected to TV: {tv.HostName} ({tv.Ip})");
        _rxCts = new CancellationTokenSource();
        _rxTask = Task.Run(() => ReceiveLoopAsync(ws, _rxCts.Token));
    }

    public Task SendRemoteKeyAsync(string key) =>
        SendJsonEnvelopeAsync("tv.remote", new TvRemotePayload(key));

    public Task SendMediaCommandAsync(string action, double? value = null) =>
        SendJsonEnvelopeAsync("media.command", new MediaCommandPayload(action, value));

    public Task SendLinkAsync(string url, string? title = null) =>
        SendJsonEnvelopeAsync("tv.link_send", new TvLinkSendPayload(url, title));

    public Task SendStopStreamAsync() =>
        SendJsonEnvelopeAsync("stream.control", new StreamControlPayload("pc_to_phone", "stop"));

    public Task SendTextAsync(string text) =>
        SendInputBinaryAsync(BinaryFrameCodec.EncodeKeyEvent(0, 0, 3, text));

    public Task SendKeyAsync(ushort vkCode) =>
        SendInputBinaryAsync(BinaryFrameCodec.EncodeKeyEvent(vkCode, 0, 1, null));

    public Task SendMouseDeltaAsync(short dx, short dy) =>
        SendInputBinaryAsync(BinaryFrameCodec.EncodeMouseDelta(dx, dy));

    public Task SendMouseButtonAsync(byte button, byte action) =>
        SendInputBinaryAsync(BinaryFrameCodec.EncodeMouseButton(button, action));

    public Task SendMouseScrollAsync(short dx, short dy) =>
        SendInputBinaryAsync(BinaryFrameCodec.EncodeMouseScroll(dx, dy));

    private Task SendInputBinaryAsync(byte[] bytes)
    {
        if (TrySendUdpFastPath(bytes))
            return Task.CompletedTask;
        return SendBinaryFrameAsync(bytes);
    }

    private void ConfigureUdpFastPath(string hostIp, int? udpPort, uint? sessionId, string? keyB64)
    {
        StopUdpFastPath();
        if (udpPort is null or <= 0 || sessionId is null or 0 || string.IsNullOrWhiteSpace(keyB64)) return;
        try
        {
            var key = Convert.FromBase64String(keyB64);
            if (key.Length != 32) return;
            _udpEndpoint = new IPEndPoint(IPAddress.Parse(hostIp), udpPort.Value);
            _udpSessionId = sessionId.Value;
            _udpKey = key;
            _udpSeq = 0;
            _udpClient = new UdpClient();
        }
        catch
        {
            StopUdpFastPath();
        }
    }

    private bool TrySendUdpFastPath(byte[] plainPayload)
    {
        var client = _udpClient;
        var ep = _udpEndpoint;
        var key = _udpKey;
        if (client is null || ep is null || key is null || string.IsNullOrEmpty(SessionToken))
            return false;

        try
        {
            var seq = Interlocked.Increment(ref _udpSeq);
            var outPacket = new byte[8 + 12 + 16 + plainPayload.Length];
            BinaryPrimitives.WriteUInt32LittleEndian(outPacket.AsSpan(0, 4), _udpSessionId);
            BinaryPrimitives.WriteInt32LittleEndian(outPacket.AsSpan(4, 4), seq);
            var nonce = outPacket.AsSpan(8, 12);
            RandomNumberGenerator.Fill(nonce);
            var tag = outPacket.AsSpan(20, 16);
            var cipher = outPacket.AsSpan(36, plainPayload.Length);
            using var aes = new AesGcm(key, 16);
            aes.Encrypt(nonce, plainPayload, cipher, tag, outPacket.AsSpan(0, 8));
            client.Send(outPacket, outPacket.Length, ep);
            return true;
        }
        catch
        {
            return false;
        }
    }

    private void StopUdpFastPath()
    {
        _udpClient?.Dispose();
        _udpClient = null;
        _udpEndpoint = null;
        _udpKey = null;
        _udpSessionId = 0;
    }

    public async Task SendBinaryFrameAsync(byte[] bytes)
    {
        var ws = _ws;
        if (ws is null || ws.State != WebSocketState.Open || string.IsNullOrEmpty(SessionToken)) return;
        await _sendGate.WaitAsync();
        try
        {
            if (ws.State == WebSocketState.Open)
                await ws.SendAsync(bytes, WebSocketMessageType.Binary, true, CancellationToken.None);
        }
        finally
        {
            _sendGate.Release();
        }
    }

    public async Task<bool> UploadFileToTvAsync(string filePath, CancellationToken ct = default)
    {
        var tv = ConnectedTv;
        var http = _pinnedHttp;
        var token = SessionToken;
        if (tv is null || http is null || string.IsNullOrEmpty(token))
        {
            Notification?.Invoke("Connect to an Android TV first before sending files.");
            return false;
        }

        var fi = new FileInfo(filePath);
        if (!fi.Exists) return false;

        string sha256;
        await using (var fs = fi.OpenRead())
        {
            var hash = await SHA256.HashDataAsync(fs, ct);
            sha256 = Convert.ToHexStringLower(hash);
        }

        var baseUrl = $"https://{tv.Ip}:{tv.Port}/api/v1/files";
        var initBody = JsonSerializer.Serialize(new
        {
            fileName = fi.Name,
            totalSize = fi.Length,
            expectedSha256 = sha256,
            targetRootId = "tv_downloads",
            relativeDir = "",
            conflictPolicy = "rename",
            openAfter = false,
            queueMedia = false
        });

        using var initReq = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl}/upload/init")
        {
            Content = new StringContent(initBody, Encoding.UTF8, "application/json")
        };
        initReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);

        using var initResp = await http.SendAsync(initReq, ct);
        if (!initResp.IsSuccessStatusCode)
        {
            Notification?.Invoke($"TV file upload rejected (HTTP {(int)initResp.StatusCode})");
            return false;
        }

        using var initDoc = JsonDocument.Parse(await initResp.Content.ReadAsStringAsync(ct));
        var transferId = initDoc.RootElement.GetProperty("transferId").GetString() ?? "";
        var resumeOffset = initDoc.RootElement.TryGetProperty("resumeOffset", out var ro) ? ro.GetInt64() : 0L;

        var buf = new byte[ProtocolConstants.DefaultChunkSizeBytes];
        await using (var fs = fi.OpenRead())
        {
            fs.Seek(resumeOffset, SeekOrigin.Begin);
            long offset = resumeOffset;
            while (offset < fi.Length)
            {
                int read = await fs.ReadAsync(buf, ct);
                if (read <= 0) break;

                using var chunkReq = new HttpRequestMessage(HttpMethod.Put, $"{baseUrl}/upload/chunk?transferId={transferId}&offset={offset}")
                {
                    Content = new ByteArrayContent(buf, 0, read)
                };
                chunkReq.Content.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
                chunkReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);

                using var chunkResp = await http.SendAsync(chunkReq, ct);
                chunkResp.EnsureSuccessStatusCode();
                offset += read;
            }
        }

        using var doneReq = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl}/upload/complete?transferId={transferId}");
        doneReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        using var doneResp = await http.SendAsync(doneReq, ct);
        doneResp.EnsureSuccessStatusCode();

        Notification?.Invoke($"Sent '{fi.Name}' to TV Inbox ({tv.HostName})!");
        return true;
    }

    private async Task SendJsonEnvelopeAsync<T>(string type, T payload)
    {
        var ws = _ws;
        if (ws is null || ws.State != WebSocketState.Open || string.IsNullOrEmpty(SessionToken))
        {
            Notification?.Invoke("Not connected to TV.");
            return;
        }
        var env = ControlEnvelope.Create(type, payload);
        var json = JsonSerializer.Serialize(env, NexusJson.Options);
        await SendTextAsync(ws, json, CancellationToken.None);
    }

    private async Task SendTextAsync(ClientWebSocket ws, string text, CancellationToken ct)
    {
        var bytes = Encoding.UTF8.GetBytes(text);
        await _sendGate.WaitAsync(ct);
        try
        {
            if (ws.State == WebSocketState.Open)
                await ws.SendAsync(bytes, WebSocketMessageType.Text, true, ct);
        }
        finally
        {
            _sendGate.Release();
        }
    }

    private async Task ReceiveLoopAsync(ClientWebSocket ws, CancellationToken ct)
    {
        var buf = new byte[16 * 1024];
        try
        {
            while (!ct.IsCancellationRequested && ws.State == WebSocketState.Open)
            {
                var text = await ReceiveTextMessageAsync(ws, ct);
                if (text is null) break;
                var env = JsonSerializer.Deserialize<ControlEnvelope>(text, NexusJson.Options);
                if (env?.Type == "tv.link_ack")
                {
                    var ack = env.Payload.Deserialize<TvLinkAckDto>(NexusJson.Options);
                    if (ack is not null) Notification?.Invoke(ack.Message);
                }
            }
        }
        catch
        {
            // Disconnected
        }
        finally
        {
            if (_ws == ws)
            {
                SessionToken = null;
                StatusChanged?.Invoke("Disconnected from TV");
            }
        }
    }

    private static async Task<string?> ReceiveTextMessageAsync(ClientWebSocket ws, CancellationToken ct)
    {
        var buf = new byte[16 * 1024];
        using var ms = new MemoryStream();
        while (true)
        {
            var res = await ws.ReceiveAsync(buf, ct);
            if (res.MessageType == WebSocketMessageType.Close) return null;
            ms.Write(buf, 0, res.Count);
            if (res.EndOfMessage)
            {
                return res.MessageType == WebSocketMessageType.Text
                    ? Encoding.UTF8.GetString(ms.ToArray())
                    : string.Empty;
            }
        }
    }

    private static List<(string Prefix, int SelfOctet)> GetLocalSubnetPrefixes()
    {
        var result = new Dictionary<string, int>();
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up) continue;
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            var desc = $"{nic.Name} {nic.Description}";
            if (desc.Contains("vEthernet", StringComparison.OrdinalIgnoreCase) ||
                desc.Contains("Hyper-V", StringComparison.OrdinalIgnoreCase) ||
                desc.Contains("WSL", StringComparison.OrdinalIgnoreCase)) continue;

            foreach (var ua in nic.GetIPProperties().UnicastAddresses)
            {
                if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                var parts = ua.Address.ToString().Split('.');
                if (parts.Length == 4 && int.TryParse(parts[3], out var last))
                {
                    result.TryAdd($"{parts[0]}.{parts[1]}.{parts[2]}", last);
                }
            }
        }
        return result.Select(kv => (kv.Key, kv.Value)).ToList();
    }

    public async Task DisconnectAsync()
    {
        StopUdpFastPath();
        SessionToken = null;
        ConnectedTv = null;
        if (_rxCts is not null)
        {
            _rxCts.Cancel();
            _rxCts.Dispose();
            _rxCts = null;
        }
        if (_ws is not null)
        {
            var old = _ws;
            _ws = null;
            try
            {
                if (old.State == WebSocketState.Open)
                    await old.CloseAsync(WebSocketCloseStatus.NormalClosure, "Client disconnect", CancellationToken.None);
            }
            catch { }
            old.Dispose();
        }
        _pinnedHttp?.Dispose();
        _pinnedHttp = null;
    }

    public async ValueTask DisposeAsync()
    {
        await DisconnectAsync();
        _clientIdentityCert.Dispose();
        _sendGate.Dispose();
    }
}
