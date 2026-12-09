using System.Buffers.Binary;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using NexusRemote.Core;
using NexusRemote.FileTransfer;
using NexusRemote.MediaStreaming;
using NexusRemote.Networking;
using NexusRemote.RemoteInput;
using NexusRemote.Security;
using NexusRemote.Settings;
using NexusRemote.TVMode;
using Xunit;

namespace NexusRemote.Tests;

internal sealed class FakeInputInjector : IInputInjector
{
    public int LastMouseDx { get; private set; }
    public int LastMouseDy { get; private set; }
    public ushort LastVk { get; private set; }
    public TaskCompletionSource<bool> MouseMovedTcs { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);

    public void MoveMouseRelative(int dx, int dy)
    {
        LastMouseDx = dx;
        LastMouseDy = dy;
        MouseMovedTcs.TrySetResult(true);
    }
    public void MoveMouseAbsolute(ushort normX, ushort normY, byte action) { }
    public void MouseButton(byte button, byte action) { }
    public void MouseScroll(int deltaX, int deltaY) { }
    public void KeyEvent(ushort vkCode, ushort modifiers, byte action, string? textRune) { LastVk = vkCode; }
    public void SendMediaVirtualKey(ushort vkCode) { LastVk = vkCode; }
}

public class NetworkingIntegrationTests : IAsyncLifetime
{
    private readonly string _tempDir;
    private readonly NexusDatabase _db;
    private readonly HostIdentityService _identity;
    private readonly PairingManager _pairing;
    private readonly SessionTokenManager _tokens;
    private readonly FileTransferService _files;
    private readonly FakeInputInjector _input;
    private readonly VirtualGamepadService _gamepad;
    private readonly WindowsMediaController _media;
    private readonly TvModeCoordinator _tv;
    private readonly NexusServerHost _host;
    private const int TestPort = 48888;

    public NetworkingIntegrationTests()
    {
        _tempDir = Path.Combine(Path.GetTempPath(), "nexus_int_" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(_tempDir);
        var share = Path.Combine(_tempDir, "Share");
        Directory.CreateDirectory(share);

        _db = new NexusDatabase(Path.Combine(_tempDir, "nexus.db"));
        _db.UpsertAllowedFolder(new AllowedFolderRecord("share", "Share", share, false));

        _identity = new HostIdentityService(_tempDir, new DpapiSecretProtector());
        _pairing = new PairingManager
        {
            ApprovalPromptHandler = _ => Task.FromResult(new PairingDecision(true, DevicePermissions.AllEnabled))
        };
        _tokens = new SessionTokenManager();
        _files = new FileTransferService(_db);
        _input = new FakeInputInjector();
        _gamepad = new VirtualGamepadService();
        _media = new WindowsMediaController();
        _tv = new TvModeCoordinator(_input, new VideoPlayerController(), new SafeLinkService(_db));
        _host = new NexusServerHost(_identity, _pairing, _tokens, _db, _files, _input, _gamepad, _media, _tv, TestPort);
    }

    public async Task InitializeAsync() => await _host.StartAsync();

    public async Task DisposeAsync()
    {
        await _host.DisposeAsync();
        _gamepad.Dispose();
        _db.Dispose();
        try { Directory.Delete(_tempDir, recursive: true); } catch { }
    }

    [Fact]
    public async Task EndToEnd_QrPairing_ChallengeAuth_Input_Link_And_FileUpload()
    {
        using var deviceKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var spkiB64 = Convert.ToBase64String(deviceKey.ExportSubjectPublicKeyInfo());
        var qr = _pairing.CreateQrPayload(_identity, TestPort);

        // 1. Connect over WSS with pinned TLS cert fingerprint
        using var ws = new ClientWebSocket();
        ws.Options.RemoteCertificateValidationCallback = (_, cert, _, _) =>
        {
            var x509 = cert as System.Security.Cryptography.X509Certificates.X509Certificate2
                ?? new System.Security.Cryptography.X509Certificates.X509Certificate2(cert!);
            return HostIdentityService.ComputeFingerprint(x509) == qr.CertFingerprint;
        };

        await ws.ConnectAsync(new Uri($"wss://127.0.0.1:{TestPort}/ws"), CancellationToken.None);

        // Read challenge
        var challengeEnv = await ReceiveJsonAsync(ws);
        Assert.Equal("auth.challenge", challengeEnv.Type);

        // Send pair_request
        var pairReq = ControlEnvelope.Create("auth.pair_request", new PairRequestPayload("android-1", "TestPhone", spkiB64, qr.PairingToken));
        await SendJsonAsync(ws, pairReq);

        var pairResEnv = await ReceiveJsonAsync(ws);
        Assert.Equal("auth.pair_result", pairResEnv.Type);
        var pairRes = pairResEnv.Payload.Deserialize<PairResultPayload>(NexusJson.Options)!;
        Assert.True(pairRes.Approved);
        Assert.False(string.IsNullOrEmpty(pairRes.SessionToken));
        Assert.NotNull(pairRes.UdpPort);
        Assert.NotNull(pairRes.UdpSessionId);
        Assert.False(string.IsNullOrEmpty(pairRes.UdpKeyB64));

        // Send AES-GCM encrypted MouseDelta over UDP Fast-Path
        using (var udp = new UdpClient())
        {
            var udpKey = Convert.FromBase64String(pairRes.UdpKeyB64!);
            var plain = BinaryFrameCodec.EncodeMouseDelta(33, -17);
            var pkt = new byte[8 + 12 + 16 + plain.Length];
            BinaryPrimitives.WriteUInt32LittleEndian(pkt.AsSpan(0, 4), pairRes.UdpSessionId!.Value);
            BinaryPrimitives.WriteUInt32LittleEndian(pkt.AsSpan(4, 4), 1u);
            RandomNumberGenerator.Fill(pkt.AsSpan(8, 12));
            using (var aes = new AesGcm(udpKey, 16))
            {
                aes.Encrypt(pkt.AsSpan(8, 12), plain, pkt.AsSpan(36, plain.Length), pkt.AsSpan(20, 16), pkt.AsSpan(0, 8));
            }
            await udp.SendAsync(pkt, new IPEndPoint(IPAddress.Loopback, pairRes.UdpPort!.Value));
            await _input.MouseMovedTcs.Task.WaitAsync(TimeSpan.FromSeconds(5));
            Assert.Equal(33, _input.LastMouseDx);
            Assert.Equal(-17, _input.LastMouseDy);
        }

        // Send binary MouseDelta frame over WSS fallback as well
        await ws.SendAsync(BinaryFrameCodec.EncodeMouseDelta(15, -25), WebSocketMessageType.Binary, true, CancellationToken.None);
        for (int i = 0; i < 50 && _input.LastMouseDx != 15; i++) await Task.Delay(20);
        Assert.Equal(15, _input.LastMouseDx);
        Assert.Equal(-25, _input.LastMouseDy);

        // Send safe & unsafe links
        await SendJsonAsync(ws, ControlEnvelope.Create("tv.link_send", new TvLinkSendPayload("javascript:alert(1)")));
        var badLinkAck = (await ReceiveJsonAsync(ws)).Payload.Deserialize<LinkReceiveResult>(NexusJson.Options)!;
        Assert.False(badLinkAck.Accepted);

        await SendJsonAsync(ws, ControlEnvelope.Create("tv.link_send", new TvLinkSendPayload("https://example.org")));
        var goodLinkAck = (await ReceiveJsonAsync(ws)).Payload.Deserialize<LinkReceiveResult>(NexusJson.Options)!;
        Assert.True(goodLinkAck.Accepted);

        // HTTPS file upload using session token
        using var handler = new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, cert, _, _) =>
                HostIdentityService.ComputeFingerprint(cert!) == qr.CertFingerprint
        };
        using var http = new HttpClient(handler) { BaseAddress = new Uri($"https://127.0.0.1:{TestPort}") };
        http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", pairRes.SessionToken);
        http.DefaultRequestHeaders.Add("X-Nexus-Device", "android-1");

        var rootsResp = await http.GetAsync("/api/v1/files/roots");
        rootsResp.EnsureSuccessStatusCode();

        var data = "Hello Nexus Remote!"u8.ToArray();
        var sha = Convert.ToHexString(SHA256.HashData(data)).ToLowerInvariant();
        var initHttp = await http.PostAsync("/api/v1/files/upload/init",
            new StringContent(JsonSerializer.Serialize(new UploadInitRequest("hello.txt", data.Length, sha, "share", "", ConflictPolicy.Replace, false, false), NexusJson.Options), Encoding.UTF8, "application/json"));
        initHttp.EnsureSuccessStatusCode();
        var initBody = JsonSerializer.Deserialize<UploadInitResponse>(await initHttp.Content.ReadAsStringAsync(), NexusJson.Options)!;

        var chunkHttp = await http.PutAsync($"/api/v1/files/upload/chunk?transferId={initBody.TransferId}&offset=0", new ByteArrayContent(data));
        chunkHttp.EnsureSuccessStatusCode();

        var doneHttp = await http.PostAsync($"/api/v1/files/upload/complete?transferId={initBody.TransferId}", null);
        doneHttp.EnsureSuccessStatusCode();
        var doneBody = JsonSerializer.Deserialize<UploadCompleteResponse>(await doneHttp.Content.ReadAsStringAsync(), NexusJson.Options)!;
        Assert.True(doneBody.Verified);

        await ws.CloseAsync(WebSocketCloseStatus.NormalClosure, "Done", CancellationToken.None);
    }

    private static async Task SendJsonAsync(ClientWebSocket ws, ControlEnvelope env)
    {
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(env, NexusJson.Options));
        await ws.SendAsync(bytes, WebSocketMessageType.Text, true, CancellationToken.None);
    }

    private static async Task<ControlEnvelope> ReceiveJsonAsync(ClientWebSocket ws)
    {
        var buf = new byte[16 * 1024];
        var res = await ws.ReceiveAsync(buf, CancellationToken.None);
        return JsonSerializer.Deserialize<ControlEnvelope>(buf.AsSpan(0, res.Count), NexusJson.Options)!;
    }
}
