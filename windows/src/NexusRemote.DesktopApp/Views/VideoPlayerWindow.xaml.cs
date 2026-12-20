using System.Windows;
using NexusRemote.Core;
using NexusRemote.MediaStreaming;

namespace NexusRemote.DesktopApp.Views;

public partial class VideoPlayerWindow : Window
{
    private readonly VideoPlayerController _controller;
    private bool _isFullscreen;

    public VideoPlayerWindow(VideoPlayerController controller)
    {
        InitializeComponent();
        _controller = controller;
        _controller.PlaybackCommandRequested += OnRemotePlaybackCommand;
    }

    public void LoadAndPlay(VideoQueueItem item)
    {
        try
        {
            Player.Stop();
            Player.Source = new Uri(item.FilePath);
            Player.Play();
            NowPlayingLabel.Text = item.FileName;
        }
        catch (Exception ex)
        {
            System.Windows.MessageBox.Show($"Unable to play video '{item.FileName}': {ex.Message}", "NEXUS TV Player", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void OnRemotePlaybackCommand(string action, double? value)
    {
        Dispatcher.Invoke(() =>
        {
            switch (action.ToLowerInvariant())
            {
                case "play": Player.Play(); break;
                case "pause": Player.Pause(); break;
                case "stop": Player.Stop(); break;
                case "seek" when value.HasValue:
                    Player.Position = TimeSpan.FromSeconds(Math.Max(0, value.Value));
                    break;
                case "seek_delta" when value.HasValue:
                    {
                        var target = Player.Position + TimeSpan.FromSeconds(value.Value);
                        if (target < TimeSpan.Zero) target = TimeSpan.Zero;
                        if (Player.NaturalDuration.HasTimeSpan && target > Player.NaturalDuration.TimeSpan)
                            target = Player.NaturalDuration.TimeSpan;
                        Player.Position = target;
                    }
                    break;
                case "volume" when value.HasValue:
                    Player.Volume = Math.Clamp(value.Value / 100.0, 0.0, 1.0);
                    break;
                case "fullscreen":
                    ToggleFullscreen();
                    break;
            }
        });
    }

    private void ToggleFullscreen()
    {
        _isFullscreen = !_isFullscreen;
        if (_isFullscreen)
        {
            WindowStyle = WindowStyle.None;
            WindowState = WindowState.Maximized;
        }
        else
        {
            WindowStyle = WindowStyle.SingleBorderWindow;
            WindowState = WindowState.Normal;
        }
    }

    private void OnPlayClick(object sender, RoutedEventArgs e) => Player.Play();
    private void OnPauseClick(object sender, RoutedEventArgs e) => Player.Pause();
    private void OnStopClick(object sender, RoutedEventArgs e) => Player.Stop();
    private void OnPrevClick(object sender, RoutedEventArgs e) => _controller.HandleControl(new TvVideoControlPayload("prev"));
    private void OnNextClick(object sender, RoutedEventArgs e) => _controller.HandleControl(new TvVideoControlPayload("next"));
    private void OnFullscreenClick(object sender, RoutedEventArgs e) => ToggleFullscreen();

    private void OnMediaEnded(object sender, RoutedEventArgs e) =>
        _controller.HandleControl(new TvVideoControlPayload("next"));

    private void OnMediaFailed(object? sender, ExceptionRoutedEventArgs e)
    {
        NowPlayingLabel.Text = $"Codec/playback error: {e.ErrorException.Message}";
        System.Windows.MessageBox.Show(
            $"Windows Media Foundation could not decode this video format.\n\nDetails: {e.ErrorException.Message}\n\nTry MP4 (H.264/AAC) or install the Windows HEVC/AV1 codec extension.",
            "Unsupported Video Codec",
            MessageBoxButton.OK,
            MessageBoxImage.Warning);
    }

    protected override void OnClosed(EventArgs e)
    {
        _controller.PlaybackCommandRequested -= OnRemotePlaybackCommand;
        Player.Stop();
        base.OnClosed(e);
    }
}
