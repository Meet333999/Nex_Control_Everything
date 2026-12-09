using NexusRemote.Core;
using NexusRemote.MediaStreaming;
using NexusRemote.RemoteInput;

namespace NexusRemote.TVMode;

public sealed class TvModeCoordinator
{
    private readonly IInputInjector _input;
    private readonly VideoPlayerController _videoPlayer;
    private readonly SafeLinkService _linkService;

    public event Action<string>? TvStatusMessage;

    public TvModeCoordinator(IInputInjector input, VideoPlayerController videoPlayer, SafeLinkService linkService)
    {
        _input = input;
        _videoPlayer = videoPlayer;
        _linkService = linkService;
    }

    public void HandleTvRemoteKey(string key)
    {
        switch (key.ToLowerInvariant())
        {
            case "up": _input.KeyEvent(0x26, 0, 3, null); break;       // VK_UP
            case "down": _input.KeyEvent(0x28, 0, 3, null); break;     // VK_DOWN
            case "left": _input.KeyEvent(0x25, 0, 3, null); break;     // VK_LEFT
            case "right": _input.KeyEvent(0x27, 0, 3, null); break;    // VK_RIGHT
            case "ok": _input.KeyEvent(0x0D, 0, 3, null); break;       // VK_RETURN
            case "back": _input.KeyEvent(0x1B, 0, 3, null); break;     // VK_ESCAPE
            case "home": _input.KeyEvent(0x5B, 0, 3, null); break;     // VK_LWIN
            case "menu": _input.KeyEvent(0x5D, 0, 3, null); break;     // VK_APPS
        }
    }

    public void HandleVideoControl(TvVideoControlPayload cmd)
    {
        _videoPlayer.HandleControl(cmd);
    }

    public LinkReceiveResult HandleIncomingLink(TvLinkSendPayload payload, string senderDeviceName, bool autoOpen = false)
    {
        var result = _linkService.HandleIncomingLink(payload.Url, payload.Title, senderDeviceName, autoOpen);
        TvStatusMessage?.Invoke(result.Accepted
            ? $"Link received from {senderDeviceName}: {payload.Url}"
            : $"Blocked unsafe link from {senderDeviceName}: {result.Message}");
        return result;
    }

    public void OnFileReceived(FileNotifyPayload notify)
    {
        if (notify.QueueMedia && VideoPlayerController.IsSupportedVideoExtension(notify.Path))
        {
            _videoPlayer.EnqueueAndPlay(notify.Path);
            TvStatusMessage?.Invoke($"Queued video from phone: {notify.FileName}");
        }
        else
        {
            TvStatusMessage?.Invoke($"Received file: {notify.FileName}");
        }
    }
}
