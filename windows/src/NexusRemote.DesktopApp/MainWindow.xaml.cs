using System.ComponentModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using NexusRemote.DesktopApp.ViewModels;

namespace NexusRemote.DesktopApp;

public partial class MainWindow : Window
{
    private readonly MainViewModel _vm;
    private System.Windows.Point? _lastPadPoint;
    private bool _padLeftPressed;
    private double _padMoveAccum;

    public bool AllowRealClose { get; set; }

    public MainWindow(MainViewModel vm)
    {
        InitializeComponent();
        _vm = vm;
        DataContext = vm;
        vm.PropertyChanged += OnViewModelPropertyChanged;
        UpdateVisiblePanel(vm.SelectedNav);
        UpdateResponsiveColumns(ActualWidth > 0 ? ActualWidth : Width);
    }

    private void OnViewModelPropertyChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(MainViewModel.SelectedNav))
        {
            UpdateVisiblePanel(_vm.SelectedNav);
        }
    }

    private void Window_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        UpdateResponsiveColumns(e.NewSize.Width);
    }

    private void UpdateResponsiveColumns(double windowWidth)
    {
        DashboardStatsGrid.Columns = windowWidth >= 1040 ? 3 : 1;
        TvActivityGrid.Columns = windowWidth >= 980 ? 2 : 1;
    }

    private void UpdateVisiblePanel(string nav)
    {
        PanelDashboard.Visibility = nav == "Dashboard" ? Visibility.Visible : Visibility.Collapsed;
        PanelDevices.Visibility = nav == "Devices" ? Visibility.Visible : Visibility.Collapsed;
        PanelSessions.Visibility = nav == "Remote Sessions" ? Visibility.Visible : Visibility.Collapsed;
        PanelFiles.Visibility = nav == "File Transfer" ? Visibility.Visible : Visibility.Collapsed;
        PanelMedia.Visibility = nav == "Media" ? Visibility.Visible : Visibility.Collapsed;
        PanelTvMode.Visibility = nav == "TV Mode" ? Visibility.Visible : Visibility.Collapsed;
        PanelSettings.Visibility = nav == "Settings" ? Visibility.Visible : Visibility.Collapsed;

        SetActiveNavButton(NavDashboard, nav == "Dashboard");
        SetActiveNavButton(NavDevices, nav == "Devices");
        SetActiveNavButton(NavSessions, nav == "Remote Sessions");
        SetActiveNavButton(NavFiles, nav == "File Transfer");
        SetActiveNavButton(NavMedia, nav == "Media");
        SetActiveNavButton(NavTvMode, nav == "TV Mode");
        SetActiveNavButton(NavSettings, nav == "Settings");
    }

    private static void SetActiveNavButton(System.Windows.Controls.Button button, bool isActive)
    {
        button.Tag = isActive ? "Active" : null;
    }

    private void TvTouchpad_MouseDown(object sender, MouseButtonEventArgs e)
    {
        TvTouchpadSurface.CaptureMouse();
        _lastPadPoint = e.GetPosition(TvTouchpadSurface);
        _padMoveAccum = 0;
        _padLeftPressed = e.ChangedButton == MouseButton.Left;
    }

    private void TvTouchpad_MouseMove(object sender, System.Windows.Input.MouseEventArgs e)
    {
        var cur = e.GetPosition(TvTouchpadSurface);
        if (_lastPadPoint is { } prev)
        {
            var rawDx = cur.X - prev.X;
            var rawDy = cur.Y - prev.Y;
            _padMoveAccum += Math.Abs(rawDx) + Math.Abs(rawDy);

            if (e.LeftButton == MouseButtonState.Pressed || _vm.IsTvMouseTakeoverActive)
            {
                var dx = (short)Math.Clamp((int)Math.Round(rawDx * _vm.TvMouseSensitivity), short.MinValue, short.MaxValue);
                var dy = (short)Math.Clamp((int)Math.Round(rawDy * _vm.TvMouseSensitivity), short.MinValue, short.MaxValue);
                if (dx != 0 || dy != 0)
                {
                    _vm.SendTvTouchpadDelta(dx, dy);
                }
            }
        }
        _lastPadPoint = cur;
    }

    private void TvTouchpad_MouseUp(object sender, MouseButtonEventArgs e)
    {
        if (TvTouchpadSurface.IsMouseCaptured)
            TvTouchpadSurface.ReleaseMouseCapture();

        if (e.ChangedButton == MouseButton.Left && _padLeftPressed && _padMoveAccum < 8.0)
        {
            _vm.SendTvTouchpadButton(1, 3); // Single click tap
        }
        else if (e.ChangedButton == MouseButton.Right)
        {
            _vm.SendTvTouchpadButton(2, 3); // Right click = TV Back
        }
        else if (e.ChangedButton == MouseButton.Middle)
        {
            _vm.SendTvTouchpadButton(3, 3); // Middle click = Play/Pause
        }

        _padLeftPressed = false;
        _lastPadPoint = null;
    }

    private void TvTouchpad_MouseWheel(object sender, MouseWheelEventArgs e)
    {
        _vm.SendTvTouchpadScroll((short)Math.Clamp(e.Delta, -1200, 1200));
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        if (!AllowRealClose && _vm.MinimizeToTrayOnClose)
        {
            e.Cancel = true;
            Hide();
            return;
        }
        base.OnClosing(e);
    }
}
