using System.Runtime.InteropServices;
using NexusRemote.Core;
using Windows.Media.Control;

namespace NexusRemote.MediaStreaming;

public sealed class WindowsMediaController
{
    private const ushort VkVolumeMute = 0xAD;
    private const ushort VkVolumeDown = 0xAE;
    private const ushort VkVolumeUp = 0xAF;
    private const ushort VkMediaNextTrack = 0xB0;
    private const ushort VkMediaPrevTrack = 0xB1;
    private const ushort VkMediaStop = 0xB2;
    private const ushort VkMediaPlayPause = 0xB3;

    public async Task<MediaStatePayload> GetCurrentStateAsync()
    {
        try
        {
            var manager = await GlobalSystemMediaTransportControlsSessionManager.RequestAsync();
            var session = manager.GetCurrentSession();
            if (session is null)
                return new MediaStatePayload("No active media", "Windows", false, 100, false, 0, 0);

            var props = await session.TryGetMediaPropertiesAsync();
            var playback = session.GetPlaybackInfo();
            var timeline = session.GetTimelineProperties();

            return new MediaStatePayload(
                props?.Title ?? "Unknown Title",
                props?.Artist ?? string.Empty,
                playback?.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing,
                100,
                false,
                timeline?.Position.TotalSeconds ?? 0,
                timeline?.EndTime.TotalSeconds ?? 0);
        }
        catch
        {
            return new MediaStatePayload("System Media", "Windows", false, 100, false, 0, 0);
        }
    }

    public async Task ExecuteCommandAsync(MediaCommandPayload cmd, Action<ushort> sendMediaVk)
    {
        var action = cmd.Action.ToLowerInvariant();
        switch (action)
        {
            case "vol_up":
                sendMediaVk(VkVolumeUp);
                return;
            case "vol_down":
                sendMediaVk(VkVolumeDown);
                return;
            case "mute":
                sendMediaVk(VkVolumeMute);
                return;
        }

        try
        {
            var manager = await GlobalSystemMediaTransportControlsSessionManager.RequestAsync();
            var session = manager.GetCurrentSession();
            if (session is not null)
            {
                switch (action)
                {
                    case "play":
                        if (await session.TryPlayAsync()) return;
                        break;
                    case "pause":
                        if (await session.TryPauseAsync()) return;
                        break;
                    case "play_pause":
                        if (await session.TryTogglePlayPauseAsync()) return;
                        break;
                    case "stop":
                        if (await session.TryStopAsync()) return;
                        break;
                    case "next":
                        if (await session.TrySkipNextAsync()) return;
                        break;
                    case "prev":
                        if (await session.TrySkipPreviousAsync()) return;
                        break;
                    case "seek" when cmd.Value.HasValue:
                        await session.TryChangePlaybackPositionAsync(TimeSpan.FromSeconds(cmd.Value.Value).Ticks);
                        return;
                }
            }
        }
        catch
        {
            // Fallback to Win32 virtual media keys below
        }

        switch (action)
        {
            case "play":
            case "pause":
            case "play_pause":
                sendMediaVk(VkMediaPlayPause);
                break;
            case "stop":
                sendMediaVk(VkMediaStop);
                break;
            case "next":
                sendMediaVk(VkMediaNextTrack);
                break;
            case "prev":
                sendMediaVk(VkMediaPrevTrack);
                break;
            case "fullscreen":
                // Standard 'F' key or F11 is handled by player-specific shortcuts; TV player handles fullscreen directly.
                break;
        }
    }
}
