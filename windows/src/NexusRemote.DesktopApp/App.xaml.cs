using System.Drawing;
using System.Windows;
using NexusRemote.Core;
using NexusRemote.DesktopApp.ViewModels;
using NexusRemote.DesktopApp.Views;
using NexusRemote.Security;

namespace NexusRemote.DesktopApp;

public partial class App : System.Windows.Application
{
    private MainViewModel? _vm;
    private MainWindow? _mainWindow;
    private PhoneMirrorWindow? _phoneMirrorWindow;
    private VideoPlayerWindow? _videoPlayerWindow;
    private System.Windows.Forms.NotifyIcon? _trayIcon;
    private System.Windows.Forms.ToolStripMenuItem? _trayStatusItem;

    protected override async void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);

        _vm = new MainViewModel(Dispatcher);
        _vm.SetPairingPromptHandler(PromptPairingOnUiAsync);

        _vm.PhoneMirrorFrameReady += (deviceName, w, h, bytes) =>
        {
            Dispatcher.Invoke(() =>
            {
                if (_phoneMirrorWindow is null || !_phoneMirrorWindow.IsLoaded)
                {
                    _phoneMirrorWindow = new PhoneMirrorWindow();
                    _phoneMirrorWindow.Show();
                }
                _phoneMirrorWindow.UpdateFrame(deviceName, w, h, bytes);
            });
        };

        _vm.ClipboardPushNotification += (deviceName, text) =>
        {
            var res = System.Windows.MessageBox.Show(
                $"'{deviceName}' sent text to your clipboard:\n\n{(text.Length > 240 ? text[..240] + "..." : text)}\n\nCopy to Windows clipboard?",
                "NEXUS REMOTE — Clipboard Sync",
                MessageBoxButton.YesNo,
                MessageBoxImage.Information);
            if (res == MessageBoxResult.Yes)
            {
                System.Windows.Clipboard.SetText(text);
            }
        };

        _vm.OpenVideoPlayerRequested += item =>
        {
            if (_videoPlayerWindow is null || !_videoPlayerWindow.IsLoaded)
            {
                _videoPlayerWindow = new VideoPlayerWindow(_vm.VideoController);
                _videoPlayerWindow.Show();
            }
            _videoPlayerWindow.Activate();
            _videoPlayerWindow.LoadAndPlay(item);
        };

        _vm.ToastNotification += msg =>
        {
            _trayIcon?.ShowBalloonTip(3000, "NEXUS REMOTE", msg, System.Windows.Forms.ToolTipIcon.Info);
        };

        _mainWindow = new MainWindow(_vm);
        SetupTrayIcon();
        _mainWindow.Show();

        await _vm.InitializeAsync();
        UpdateTrayStatus();
        _vm.ActiveSessions.CollectionChanged += (_, _) => UpdateTrayStatus();
    }

    private Task<PairingDecision> PromptPairingOnUiAsync(PairingApprovalRequest req)
    {
        var tcs = new TaskCompletionSource<PairingDecision>();
        Dispatcher.Invoke(() =>
        {
            var dlg = new PairingApprovalWindow(req);
            var approved = dlg.ShowDialog() == true;
            tcs.TrySetResult(new PairingDecision(
                approved,
                dlg.GrantedPermissions,
                approved ? null : "Declined by Windows user."));
        });
        return tcs.Task;
    }

    private void SetupTrayIcon()
    {
        var menu = new System.Windows.Forms.ContextMenuStrip();
        _trayStatusItem = new System.Windows.Forms.ToolStripMenuItem("Status: Starting...") { Enabled = false };
        var openItem = new System.Windows.Forms.ToolStripMenuItem("Open NEXUS REMOTE", null, (_, _) => ShowMainWindow());
        var disconnectItem = new System.Windows.Forms.ToolStripMenuItem("Disconnect All Devices", null, async (_, _) =>
        {
            if (_vm is not null) await _vm.DisconnectAllAsync();
        });
        var exitItem = new System.Windows.Forms.ToolStripMenuItem("Exit", null, async (_, _) => await ExitApplicationAsync());

        menu.Items.Add(_trayStatusItem);
        menu.Items.Add(new System.Windows.Forms.ToolStripSeparator());
        menu.Items.Add(openItem);
        menu.Items.Add(disconnectItem);
        menu.Items.Add(new System.Windows.Forms.ToolStripSeparator());
        menu.Items.Add(exitItem);

        _trayIcon = new System.Windows.Forms.NotifyIcon
        {
            Text = "NEXUS REMOTE",
            Icon = SystemIcons.Application,
            Visible = true,
            ContextMenuStrip = menu
        };
        _trayIcon.DoubleClick += (_, _) => ShowMainWindow();
    }

    private void UpdateTrayStatus()
    {
        if (_trayStatusItem is null || _vm is null) return;
        int count = _vm.ActiveSessions.Count;
        _trayStatusItem.Text = count == 0
            ? "Status: Online (0 devices connected)"
            : $"Status: Connected ({count} active session{(count > 1 ? "s" : "")})";
    }

    private void ShowMainWindow()
    {
        if (_mainWindow is null) return;
        _mainWindow.Show();
        _mainWindow.WindowState = WindowState.Normal;
        _mainWindow.Activate();
    }

    private async Task ExitApplicationAsync()
    {
        if (_mainWindow is not null) _mainWindow.AllowRealClose = true;
        if (_trayIcon is not null)
        {
            _trayIcon.Visible = false;
            _trayIcon.Dispose();
        }
        if (_vm is not null) await _vm.DisposeAsync();
        Shutdown();
    }
}
