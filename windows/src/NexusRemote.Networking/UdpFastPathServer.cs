using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using NexusRemote.Core;

namespace NexusRemote.Networking;

internal sealed class UdpPeerRegistration
{
    public required uint UdpSessionId { get; init; }
    public required byte[] Key32 { get; init; }
    public required Func<DevicePermissions> GetPermissions { get; init; }
    public required Action<ReadOnlySpan<byte>, DevicePermissions> HandleBinaryInput { get; init; }
    public uint HighestSeq { get; set; }
    public ulong ReplayMask { get; set; }
}

/// <summary>
/// AES-256-GCM authenticated UDP fast-path for sub-millisecond mouse, keyboard, and gamepad input
/// without TCP head-of-line blocking.
/// Packet layout: [4B sessionId LE][4B seq LE][12B nonce][16B GCM tag][ciphertext]
/// </summary>
public sealed class UdpFastPathServer : IAsyncDisposable
{
    private readonly ConcurrentDictionary<uint, UdpPeerRegistration> _peers = new();
    private readonly int _port;
    private UdpClient? _udp;
    private CancellationTokenSource? _cts;
    private Task? _loopTask;

    public int Port => _port;

    public UdpFastPathServer(int port = ProtocolConstants.UdpFastPathPort)
    {
        _port = port;
    }

    public void Start()
    {
        if (_cts is not null) return;
        _udp = new UdpClient();
        _udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        _udp.Client.ReceiveBufferSize = 512 * 1024;
        _udp.Client.Bind(new IPEndPoint(IPAddress.Any, _port));
        _cts = new CancellationTokenSource();
        var token = _cts.Token;
        _loopTask = Task.Run(() => ReceiveLoopAsync(token), token);
    }

    public (uint SessionId, byte[] Key32) RegisterPeer(
        Func<DevicePermissions> getPermissions,
        Action<ReadOnlySpan<byte>, DevicePermissions> handleBinaryInput)
    {
        uint sessionId;
        do
        {
            sessionId = BinaryPrimitives.ReadUInt32LittleEndian(RandomNumberGenerator.GetBytes(4));
        } while (sessionId == 0 || _peers.ContainsKey(sessionId));

        var key = RandomNumberGenerator.GetBytes(32);
        _peers[sessionId] = new UdpPeerRegistration
        {
            UdpSessionId = sessionId,
            Key32 = key,
            GetPermissions = getPermissions,
            HandleBinaryInput = handleBinaryInput
        };
        return (sessionId, key);
    }

    public void UnregisterPeer(uint sessionId)
    {
        _peers.TryRemove(sessionId, out _);
    }

    private async Task ReceiveLoopAsync(CancellationToken ct)
    {
        if (_udp is null) return;
        var plainScratch = new byte[2048];

        while (!ct.IsCancellationRequested)
        {
            try
            {
                var res = await _udp.ReceiveAsync(ct);
                if (TryProcessPacket(res.Buffer, plainScratch, out var probePeer, out var probeSeq) && probePeer is not null)
                {
                    await SendProbeAckAsync(probePeer, res.RemoteEndPoint, probeSeq, ct);
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                // Drop invalid/tampered datagrams silently
            }
        }
    }

    private bool TryProcessPacket(byte[] buf, byte[] plainScratch, out UdpPeerRegistration? probePeer, out uint probeSeq)
    {
        probePeer = null;
        probeSeq = 0;

        // Minimum: 4 (id) + 4 (seq) + 12 (nonce) + 16 (tag) + 2 (payload)
        if (buf.Length < 38 || buf.Length > 2048) return false;

        uint sessionId = BinaryPrimitives.ReadUInt32LittleEndian(buf.AsSpan(0, 4));
        if (!_peers.TryGetValue(sessionId, out var peer)) return false;

        uint seq = BinaryPrimitives.ReadUInt32LittleEndian(buf.AsSpan(4, 4));
        if (!AcceptSequence(peer, seq)) return false;

        var nonce = buf.AsSpan(8, 12);
        var tag = buf.AsSpan(20, 16);
        var cipher = buf.AsSpan(36);
        var plain = plainScratch.AsSpan(0, cipher.Length);

        using var aes = new AesGcm(peer.Key32, 16);
        aes.Decrypt(nonce, cipher, tag, plain, buf.AsSpan(0, 8));

        // Check for UDP probe packet: [0x01, 0xFE]
        if (plain.Length >= 2 && plain[0] == ProtocolConstants.ProtocolVersion && plain[1] == 0xFE)
        {
            probePeer = peer;
            probeSeq = seq;
            return true;
        }

        peer.HandleBinaryInput(plain, peer.GetPermissions());
        return false;
    }

    private async Task SendProbeAckAsync(UdpPeerRegistration peer, IPEndPoint remoteEp, uint seq, CancellationToken ct)
    {
        if (_udp is null) return;
        var outBuf = new byte[38];
        BinaryPrimitives.WriteUInt32LittleEndian(outBuf.AsSpan(0, 4), peer.UdpSessionId);
        BinaryPrimitives.WriteUInt32LittleEndian(outBuf.AsSpan(4, 4), seq);
        RandomNumberGenerator.Fill(outBuf.AsSpan(8, 12));
        ReadOnlySpan<byte> ackPlain = [ProtocolConstants.ProtocolVersion, 0xFF];
        using var aes = new AesGcm(peer.Key32, 16);
        aes.Encrypt(outBuf.AsSpan(8, 12), ackPlain, outBuf.AsSpan(36, 2), outBuf.AsSpan(20, 16), outBuf.AsSpan(0, 8));
        await _udp.SendAsync(outBuf, remoteEp, ct);
    }

    private static bool AcceptSequence(UdpPeerRegistration peer, uint seq)
    {
        if (seq == 0) return false;
        lock (peer)
        {
            if (seq > peer.HighestSeq)
            {
                uint diff = seq - peer.HighestSeq;
                peer.ReplayMask = diff >= 64 ? 1UL : (peer.ReplayMask << (int)diff) | 1UL;
                peer.HighestSeq = seq;
                return true;
            }

            uint offset = peer.HighestSeq - seq;
            if (offset >= 64) return false;
            ulong bit = 1UL << (int)offset;
            if ((peer.ReplayMask & bit) != 0) return false;
            peer.ReplayMask |= bit;
            return true;
        }
    }

    public async ValueTask DisposeAsync()
    {
        _cts?.Cancel();
        _udp?.Dispose();
        if (_loopTask is not null)
        {
            try { await _loopTask; } catch { }
        }
        _cts?.Dispose();
    }
}
