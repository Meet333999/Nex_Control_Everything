using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;
using NexusRemote.Networking;

namespace NexusRemote.DesktopApp.Views;

/// <summary>
/// Full-screen cursor-capture overlay that forwards all PC mouse/touchpad deltas, clicks,
/// scroll wheel events, and typing directly to the connected Android TV until ESC is pressed.
/// </summary>
public partial class TvMouseCaptureWindow : Window
{
    private readonly AndroidTvClientService _tvClient;
    private readonly double _sensitivity;
    private readonly Action _onReleased;

    private readonly DispatcherTimer _flushTimer;
    private double _accX;
    private double _accY;
    private POINT _savedCursorPos;
    private POINT _centerScreenPos;
    private bool _isCapturing;
    private bool _exited;
    private IntPtr _kbHook = IntPtr.Zero;
    private LowLevelKeyboardProc? _kbProc;

    public TvMouseCaptureWindow(
        AndroidTvClientService tvClient,
        string tvName,
        double sensitivity,
        Action onReleased)
    {
        InitializeComponent();
        _tvClient = tvClient;
        _sensitivity = Math.Clamp(sensitivity, 0.3, 4.0);
        _onReleased = onReleased;
        TxtTitle.Text = $"PC Mouse Captured → Controlling {tvName}";

        _flushTimer = new DispatcherTimer(DispatcherPriority.Send)
        {
            Interval = TimeSpan.FromMilliseconds(8) // ~125 Hz delta coalescing
        };
        _flushTimer.Tick += OnFlushTick;

        Loaded += OnWindowLoaded;
        Deactivated += (_, _) => ExitCapture();
        Closing += (_, _) => CleanupCapture();
        PreviewKeyDown += OnPreviewKeyDown;
        TextInput += OnTextInput;
        PreviewMouseMove += OnPreviewMouseMove;
        PreviewMouseLeftButtonDown += (_, e) =>
        {
            e.Handled = true;
            _ = _tvClient.SendMouseButtonAsync(1, 1);
        };
        PreviewMouseLeftButtonUp += (_, e) =>
        {
            e.Handled = true;
            _ = _tvClient.SendMouseButtonAsync(1, 2);
        };
        PreviewMouseRightButtonDown += (_, e) => e.Handled = true;
        PreviewMouseRightButtonUp += (_, e) =>
        {
            e.Handled = true;
            _ = _tvClient.SendMouseButtonAsync(2, 3); // Right click = TV Back
        };
        PreviewMouseUp += (_, e) =>
        {
            if (e.ChangedButton == MouseButton.Middle)
            {
                e.Handled = true;
                _ = _tvClient.SendMouseButtonAsync(3, 3); // Middle click = Play/Pause
            }
        };
        PreviewMouseWheel += (_, e) =>
        {
            e.Handled = true;
            var clamped = (short)Math.Clamp(e.Delta, -1200, 1200);
            _ = _tvClient.SendMouseScrollAsync(0, clamped);
        };
    }

    private void OnWindowLoaded(object sender, RoutedEventArgs e)
    {
        GetCursorPos(out _savedCursorPos);
        Cursor = System.Windows.Input.Cursors.None;

        var topLeft = PointToScreen(new System.Windows.Point(0, 0));
        var bottomRight = PointToScreen(new System.Windows.Point(ActualWidth, ActualHeight));
        _centerScreenPos = new POINT
        {
            X = (int)((topLeft.X + bottomRight.X) / 2.0),
            Y = (int)((topLeft.Y + bottomRight.Y) / 2.0)
        };

        var clipRect = new RECT
        {
            Left = (int)topLeft.X + 4,
            Top = (int)topLeft.Y + 4,
            Right = Math.Max((int)topLeft.X + 10, (int)bottomRight.X - 4),
            Bottom = Math.Max((int)topLeft.Y + 10, (int)bottomRight.Y - 4)
        };
        ClipCursor(ref clipRect);
        SetCursorPos(_centerScreenPos.X, _centerScreenPos.Y);

        InstallEscapeHook();
        _isCapturing = true;
        _flushTimer.Start();
        Activate();
        Focus();
    }

    private void OnPreviewMouseMove(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (!_isCapturing || _exited) return;
        if (!GetCursorPos(out var cur)) return;

        var dx = cur.X - _centerScreenPos.X;
        var dy = cur.Y - _centerScreenPos.Y;
        if (dx == 0 && dy == 0) return;

        _accX += dx * _sensitivity;
        _accY += dy * _sensitivity;
        SetCursorPos(_centerScreenPos.X, _centerScreenPos.Y);
    }

    private void OnFlushTick(object? sender, EventArgs e)
    {
        if (!_isCapturing || _exited) return;

        // Also sample physical cursor delta in case pointer moved faster than WPF dispatch
        if (GetCursorPos(out var cur))
        {
            var dx = cur.X - _centerScreenPos.X;
            var dy = cur.Y - _centerScreenPos.Y;
            if (dx != 0 || dy != 0)
            {
                _accX += dx * _sensitivity;
                _accY += dy * _sensitivity;
                SetCursorPos(_centerScreenPos.X, _centerScreenPos.Y);
            }
        }

        var sendDx = (int)Math.Truncate(_accX);
        var sendDy = (int)Math.Truncate(_accY);
        if (sendDx == 0 && sendDy == 0) return;

        _accX -= sendDx;
        _accY -= sendDy;
        _ = _tvClient.SendMouseDeltaAsync(
            (short)Math.Clamp(sendDx, short.MinValue, short.MaxValue),
            (short)Math.Clamp(sendDy, short.MinValue, short.MaxValue));
    }

    private void OnPreviewKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == Key.Escape || (e.Key == Key.System && e.SystemKey == Key.Escape))
        {
            e.Handled = true;
            ExitCapture();
            return;
        }

        ushort vk = e.Key switch
        {
            Key.Back => 0x08,
            Key.Tab => 0x09,
            Key.Enter => 0x0D,
            Key.Left => 0x25,
            Key.Up => 0x26,
            Key.Right => 0x27,
            Key.Down => 0x28,
            _ => 0
        };
        if (vk != 0)
        {
            e.Handled = true;
            _ = _tvClient.SendKeyAsync(vk);
        }
        else if (e.Key == Key.VolumeUp)
        {
            e.Handled = true;
            _ = _tvClient.SendMediaCommandAsync("vol_up");
        }
        else if (e.Key == Key.VolumeDown)
        {
            e.Handled = true;
            _ = _tvClient.SendMediaCommandAsync("vol_down");
        }
        else if (e.Key == Key.VolumeMute)
        {
            e.Handled = true;
            _ = _tvClient.SendMediaCommandAsync("mute");
        }
        else if (e.Key == Key.MediaPlayPause)
        {
            e.Handled = true;
            _ = _tvClient.SendMediaCommandAsync("play_pause");
        }
    }

    private void OnTextInput(object sender, TextCompositionEventArgs e)
    {
        if (string.IsNullOrEmpty(e.Text)) return;
        // Filter control chars (ESC = 0x1B, Enter = \r/\n handled by PreviewKeyDown)
        if (e.Text.Length == 1 && char.IsControl(e.Text[0])) return;
        e.Handled = true;
        _ = _tvClient.SendTextAsync(e.Text);
    }

    public void ExitCapture()
    {
        if (_exited) return;
        Dispatcher.BeginInvoke(() =>
        {
            if (_exited) return;
            CleanupCapture();
            Close();
        });
    }

    private void CleanupCapture()
    {
        if (_exited) return;
        _exited = true;
        _isCapturing = false;
        _flushTimer.Stop();

        UninstallEscapeHook();
        ClipCursor(IntPtr.Zero);
        if (_savedCursorPos.X != 0 || _savedCursorPos.Y != 0)
        {
            SetCursorPos(_savedCursorPos.X, _savedCursorPos.Y);
        }
        Cursor = System.Windows.Input.Cursors.Arrow;
        _onReleased();
    }

    private void InstallEscapeHook()
    {
        _kbProc = (nCode, wParam, lParam) =>
        {
            if (nCode >= 0 && (wParam == (IntPtr)0x0100 || wParam == (IntPtr)0x0104))
            {
                var vkCode = Marshal.ReadInt32(lParam);
                if (vkCode == 0x1B) // VK_ESCAPE
                {
                    ExitCapture();
                    return (IntPtr)1;
                }
            }
            return CallNextHookEx(_kbHook, nCode, wParam, lParam);
        };
        _kbHook = SetWindowsHookEx(13 /* WH_KEYBOARD_LL */, _kbProc, IntPtr.Zero, 0);
    }

    private void UninstallEscapeHook()
    {
        if (_kbHook != IntPtr.Zero)
        {
            UnhookWindowsHookEx(_kbHook);
            _kbHook = IntPtr.Zero;
        }
        _kbProc = null;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X; public int Y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT { public int Left, Top, Right, Bottom; }

    private delegate IntPtr LowLevelKeyboardProc(int nCode, IntPtr wParam, IntPtr lParam);

    [DllImport("user32.dll")]
    private static extern bool GetCursorPos(out POINT lpPoint);

    [DllImport("user32.dll")]
    private static extern bool SetCursorPos(int x, int y);

    [DllImport("user32.dll")]
    private static extern bool ClipCursor(ref RECT lpRect);

    [DllImport("user32.dll")]
    private static extern bool ClipCursor(IntPtr rectNull);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern IntPtr SetWindowsHookEx(int idHook, LowLevelKeyboardProc lpfn, IntPtr hMod, uint dwThreadId);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool UnhookWindowsHookEx(IntPtr hhk);

    [DllImport("user32.dll")]
    private static extern IntPtr CallNextHookEx(IntPtr hhk, int nCode, IntPtr wParam, IntPtr lParam);
}
