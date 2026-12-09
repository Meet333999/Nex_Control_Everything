using System.Collections.ObjectModel;
using System.IO;
using NexusRemote.Core;

namespace NexusRemote.MediaStreaming;

public sealed record VideoQueueItem(
    string Id,
    string FilePath,
    string FileName,
    DateTimeOffset AddedAtUtc
);

public sealed class VideoPlayerController
{
    private static readonly HashSet<string> SupportedExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".mp4", ".m4v", ".mov", ".wmv", ".avi", ".mkv", ".webm", ".mpg", ".mpeg"
    };

    private int _currentIndex = -1;

    public ObservableCollection<VideoQueueItem> Queue { get; } = [];
    public VideoQueueItem? CurrentItem => (_currentIndex >= 0 && _currentIndex < Queue.Count) ? Queue[_currentIndex] : null;

    public event Action<VideoQueueItem>? LoadAndPlayRequested;
    public event Action<string, double?>? PlaybackCommandRequested;
    public event Action<string>? PlaybackError;

    public static bool IsSupportedVideoExtension(string filePath) =>
        SupportedExtensions.Contains(Path.GetExtension(filePath));

    public void EnqueueAndPlay(string filePath)
    {
        if (!File.Exists(filePath))
        {
            PlaybackError?.Invoke($"Video file not found: {Path.GetFileName(filePath)}");
            return;
        }
        if (!IsSupportedVideoExtension(filePath))
        {
            PlaybackError?.Invoke($"Unsupported video container '{Path.GetExtension(filePath)}'. Supported formats: MP4, MKV, MOV, WMV, AVI, WebM.");
            return;
        }

        var item = new VideoQueueItem(Guid.NewGuid().ToString("N"), filePath, Path.GetFileName(filePath), DateTimeOffset.UtcNow);
        Queue.Add(item);
        _currentIndex = Queue.Count - 1;
        LoadAndPlayRequested?.Invoke(item);
    }

    public void PlayIndex(int index)
    {
        if (index < 0 || index >= Queue.Count) return;
        _currentIndex = index;
        LoadAndPlayRequested?.Invoke(Queue[index]);
    }

    public void HandleControl(TvVideoControlPayload cmd)
    {
        switch (cmd.Action.ToLowerInvariant())
        {
            case "next":
                if (Queue.Count == 0) return;
                _currentIndex = (_currentIndex + 1) % Queue.Count;
                LoadAndPlayRequested?.Invoke(Queue[_currentIndex]);
                break;
            case "prev":
                if (Queue.Count == 0) return;
                _currentIndex = (_currentIndex - 1 + Queue.Count) % Queue.Count;
                LoadAndPlayRequested?.Invoke(Queue[_currentIndex]);
                break;
            default:
                PlaybackCommandRequested?.Invoke(cmd.Action, cmd.Value);
                break;
        }
    }
}
