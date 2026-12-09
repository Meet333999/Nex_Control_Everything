using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using NexusRemote.Core;

namespace NexusRemote.Networking;

/// <summary>
/// Optional WebSocket client for connecting the Windows host to the Node.js remote signaling server
/// when off-LAN remote internet access is enabled in Settings.
/// </summary>
public sealed class RemoteSignalingClient : IAsyncDisposable
{
    private ClientWebSocket? _ws;
    private CancellationTokenSource? _cts;
    private Task? _loopTask;

    public bool IsConnected => _ws?.State == WebSocketState.Open;
    public event Action<string>? StatusChanged;
    public event Action<string, JsonElement>? SignalingMessageReceived;

    public void Start(string signalingUrl, string hostId, string hostName)
    {
        Stop();
        if (string.IsNullOrWhiteSpace(signalingUrl)) return;
        if (!Uri.TryCreate(signalingUrl, UriKind.Absolute, out var uri) ||
            (uri.Scheme != "wss" && uri.Scheme != "ws"))
        {
            StatusChanged?.Invoke("Invalid signaling URL");
            return;
        }

        _cts = new CancellationTokenSource();
        var token = _cts.Token;
        _loopTask = Task.Run(() => RunLoopAsync(uri, hostId, hostName, token), token);
    }

    private async Task RunLoopAsync(Uri uri, string hostId, string hostName, CancellationToken ct)
    {
        int backoffMs = 1000;
        while (!ct.IsCancellationRequested)
        {
            try
            {
                _ws?.Dispose();
                _ws = new ClientWebSocket();
                StatusChanged?.Invoke("Connecting to signaling server...");
                await _ws.ConnectAsync(uri, ct);
                backoffMs = 1000;
                StatusChanged?.Invoke("Online (Remote Signaling)");

                await SendAsync(new
                {
                    type = "host.register",
                    hostId,
                    hostName
                }, ct);

                var buf = new byte[64 * 1024];
                while (_ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
                {
                    var res = await _ws.ReceiveAsync(buf, ct);
                    if (res.MessageType == WebSocketMessageType.Close) break;

                    var json = Encoding.UTF8.GetString(buf, 0, res.Count);
                    using var doc = JsonDocument.Parse(json);
                    if (doc.RootElement.TryGetProperty("type", out var tProp))
                    {
                        SignalingMessageReceived?.Invoke(tProp.GetString() ?? "", doc.RootElement.Clone());
                    }
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                StatusChanged?.Invoke($"Signaling offline: {ex.Message}");
            }

            try
            {
                await Task.Delay(backoffMs, ct);
                backoffMs = Math.Min(backoffMs * 2, 30000);
            }
            catch (OperationCanceledException)
            {
                break;
            }
        }
        StatusChanged?.Invoke("Remote Signaling Disabled");
    }

    public async Task SendAsync(object message, CancellationToken ct = default)
    {
        if (_ws?.State != WebSocketState.Open) return;
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(message, NexusJson.Options));
        await _ws.SendAsync(bytes, WebSocketMessageType.Text, true, ct);
    }

    public void Stop()
    {
        _cts?.Cancel();
        _cts?.Dispose();
        _cts = null;
        _ws?.Dispose();
        _ws = null;
    }

    public async ValueTask DisposeAsync()
    {
        Stop();
        if (_loopTask is not null)
        {
            try { await _loopTask; } catch { }
        }
    }
}
