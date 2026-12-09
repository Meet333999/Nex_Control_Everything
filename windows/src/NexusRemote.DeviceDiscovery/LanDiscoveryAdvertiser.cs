using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using NexusRemote.Core;

namespace NexusRemote.DeviceDiscovery;

public sealed class LanDiscoveryAdvertiser : IAsyncDisposable
{
    private readonly Func<DiscoveryBeacon> _beaconFactory;
    private readonly Func<bool> _isEnabled;
    private CancellationTokenSource? _cts;
    private Task? _loopTask;

    public LanDiscoveryAdvertiser(Func<DiscoveryBeacon> beaconFactory, Func<bool> isEnabled)
    {
        _beaconFactory = beaconFactory;
        _isEnabled = isEnabled;
    }

    public void Start()
    {
        if (_cts is not null) return;
        _cts = new CancellationTokenSource();
        _loopTask = Task.Run(() => RunAsync(_cts.Token));
    }

    private async Task RunAsync(CancellationToken ct)
    {
        using var udp = new UdpClient();
        udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        udp.Client.Bind(new IPEndPoint(IPAddress.Any, ProtocolConstants.DiscoveryPort));
        udp.EnableBroadcast = true;

        var multicastIp = IPAddress.Parse(ProtocolConstants.DiscoveryMulticastAddress);
        try
        {
            udp.JoinMulticastGroup(multicastIp);
        }
        catch
        {
            // Multicast join may fail if no active NIC is up yet; subnet broadcast remains active.
        }

        var multicastEndpoint = new IPEndPoint(multicastIp, ProtocolConstants.DiscoveryPort);
        var broadcastEndpoint = new IPEndPoint(IPAddress.Broadcast, ProtocolConstants.DiscoveryPort);

        var listenTask = Task.Run(async () =>
        {
            while (!ct.IsCancellationRequested)
            {
                try
                {
                    var result = await udp.ReceiveAsync(ct);
                    if (!_isEnabled()) continue;
                    var text = Encoding.UTF8.GetString(result.Buffer);
                    var probe = JsonSerializer.Deserialize<DiscoveryProbe>(text, NexusJson.Options);
                    if (probe?.Type == "NEXUS_PROBE")
                    {
                        var beaconBytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(_beaconFactory(), NexusJson.Options));
                        await udp.SendAsync(beaconBytes, result.RemoteEndPoint, ct);
                    }
                }
                catch (OperationCanceledException)
                {
                    break;
                }
                catch
                {
                    await Task.Delay(250, ct).ConfigureAwait(false);
                }
            }
        }, ct);

        try
        {
            while (!ct.IsCancellationRequested)
            {
                if (_isEnabled())
                {
                    var beaconBytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(_beaconFactory(), NexusJson.Options));
                    try { await udp.SendAsync(beaconBytes, multicastEndpoint, ct); } catch { }
                    try { await udp.SendAsync(beaconBytes, broadcastEndpoint, ct); } catch { }
                }
                await Task.Delay(TimeSpan.FromMilliseconds(2500), ct);
            }
        }
        catch (OperationCanceledException)
        {
            // Expected on shutdown
        }

        await listenTask.ConfigureAwait(false);
    }

    public async ValueTask DisposeAsync()
    {
        if (_cts is null) return;
        _cts.Cancel();
        if (_loopTask is not null)
        {
            try { await _loopTask; } catch { }
        }
        _cts.Dispose();
        _cts = null;
    }
}
