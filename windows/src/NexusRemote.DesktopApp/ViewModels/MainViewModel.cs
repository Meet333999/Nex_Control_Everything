using System.Collections.ObjectModel;
using System.IO;
using System.Text.Json;
using System.Windows.Media.Imaging;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using NexusRemote.Core;
using NexusRemote.DeviceDiscovery;
using NexusRemote.FileTransfer;
using NexusRemote.MediaStreaming;
using NexusRemote.Networking;
using NexusRemote.RemoteInput;
using NexusRemote.ScreenCapture;
using NexusRemote.Security;
using NexusRemote.Settings;
using NexusRemote.TVMode;
using QRCoder;

namespace NexusRemote.DesktopApp.ViewModels;

public sealed partial class TrustedDeviceItemViewModel : ObservableObject
{
    public string DeviceId { get; }
    public string DeviceName { get; }
    public string PairedAtDisplay { get; }

    [ObservableProperty] private bool _allowMouse;
    [ObservableProperty] private bool _allowKeyboard;
    [ObservableProperty] private bool _allowScreenView;
    [ObservableProperty] private bool _allowPhoneMirror;
    [ObservableProperty] private bool _allowFileBrowse;
    [ObservableProperty] private bool _allowFileTransfer;
    [ObservableProperty] private bool _allowMediaControl;
    [ObservableProperty] private bool _allowGamepad;

    private readonly Func<string, DevicePermissions, Task> _onPermissionsChanged;

    public TrustedDeviceItemViewModel(TrustedDeviceRecord record, Func<string, DevicePermissions, Task> onPermissionsChanged)
    {
        DeviceId = record.DeviceId;
        DeviceName = record.DeviceName;
        PairedAtDisplay = record.PairedAtUtc.ToLocalTime().ToString("g");
        _onPermissionsChanged = onPermissionsChanged;

        _allowMouse = record.Permissions.AllowMouse;
        _allowKeyboard = record.Permissions.AllowKeyboard;
        _allowScreenView = record.Permissions.AllowScreenView;
        _allowPhoneMirror = record.Permissions.AllowPhoneMirror;
        _allowFileBrowse = record.Permissions.AllowFileBrowse;
        _allowFileTransfer = record.Permissions.AllowFileTransfer;
        _allowMediaControl = record.Permissions.AllowMediaControl;
        _allowGamepad = record.Permissions.AllowGamepad;
    }

    public DevicePermissions ToPermissions() => new()
    {
        AllowMouse = AllowMouse,
        AllowKeyboard = AllowKeyboard,
        AllowScreenView = AllowScreenView,
        AllowPhoneMirror = AllowPhoneMirror,
        AllowFileBrowse = AllowFileBrowse,
        AllowFileTransfer = AllowFileTransfer,
        AllowMediaControl = AllowMediaControl,
        AllowGamepad = AllowGamepad
    };

    [RelayCommand]
    private async Task ApplyPermissionsAsync() => await _onPermissionsChanged(DeviceId, ToPermissions());
}

public partial class MainViewModel : ObservableObject, IAsyncDisposable
{
    private readonly NexusDatabase _db;
    private readonly HostIdentityService _identity;
    private readonly PairingManager _pairing;
    private readonly SessionTokenManager _tokens;
    private readonly LanDiscoveryAdvertiser _discovery;
    private readonly FileTransferService _files;
    private readonly Win32InputInjector _input;
    private readonly VirtualGamepadService _gamepad;
    private readonly WindowsMediaController _media;
    private readonly SafeLinkService _linkService;
    private readonly VideoPlayerController _videoPlayer;
    private readonly TvModeCoordinator _tvMode;
    private readonly NexusServerHost _server;
    private readonly RemoteSignalingClient _remoteSignaling;
    private readonly AndroidTvClientService _tvClient;
    private readonly DesktopCaptureStreamer _tvCastStreamer = new();

    private readonly System.Windows.Threading.Dispatcher _uiDispatcher;
    private System.Windows.Threading.DispatcherTimer? _qrCountdownTimer;
    private DateTimeOffset _qrExpiresAt;

    [ObservableProperty] private string _selectedNav = "Dashboard";
    [ObservableProperty] private string _serverStatus = "Starting...";
    [ObservableProperty] private string _securityStatus = "TLS 1.3 + DPAPI Active";
    [ObservableProperty] private string _networkSummary = string.Empty;
    [ObservableProperty] private string _hostName = Environment.MachineName;
    [ObservableProperty] private string _certFingerprint = string.Empty;
    [ObservableProperty] private string _gamepadStatus = "Checking ViGEmBus...";
    [ObservableProperty] private string _remoteSignalingStatus = "Disabled (LAN Only)";
    [ObservableProperty] private string _tvBannerMessage = "Waiting for TV Mode activity...";
    [ObservableProperty] private string _mediaNowPlaying = "No active media";
    [ObservableProperty] private bool _isQrModalOpen;
    [ObservableProperty] private BitmapImage? _qrCodeImage;
    [ObservableProperty] private string _qrCountdownText = "";
    [ObservableProperty] private string _qrManualToken = "";

    [ObservableProperty] private bool _lanDiscoveryEnabled;
    [ObservableProperty] private bool _remoteSignalingEnabled;
    [ObservableProperty] private string _remoteSignalingUrl = "";
    [ObservableProperty] private string _remotePairingCode = "";
    [ObservableProperty] private bool _minimizeToTrayOnClose;
    [ObservableProperty] private bool _transferNotificationsEnabled;

    // Android TV Companion properties
    [ObservableProperty] private DiscoveredTvHost? _selectedTvHost;
    [ObservableProperty] private string _tvManualIp = "";
    [ObservableProperty] private string _tvPairingPin = "";
    [ObservableProperty] private string _tvClientStatus = "Not connected to Android TV";
    [ObservableProperty] private string _tvSendLinkUrl = "";
    [ObservableProperty] private string _tvSendTextDraft = "";
    [ObservableProperty] private bool _isCastingScreenToTv;
    [ObservableProperty] private double _tvMouseSensitivity = 1.4;
    [ObservableProperty] private bool _isTvMouseTakeoverActive;

    private readonly ScreenCapture.WebRtcSignalingSession _remoteRtc = new();

    public ObservableCollection<DiscoveredTvHost> DiscoveredTvHosts { get; } = [];
    public ObservableCollection<ActiveClientSession> ActiveSessions { get; } = [];
    public ObservableCollection<TrustedDeviceItemViewModel> TrustedDevices { get; } = [];
    public ObservableCollection<SessionHistoryRecord> SessionHistory { get; } = [];
    public ObservableCollection<AllowedFolderRecord> AllowedFolders { get; } = [];
    public ObservableCollection<FileTransferHistoryRecord> TransferHistory { get; } = [];
    public ObservableCollection<LinkHistoryRecord> LinkHistory { get; } = [];
    public ObservableCollection<VideoQueueItem> VideoQueue => _videoPlayer.Queue;

    public event Action<string, int, int, byte[]>? PhoneMirrorFrameReady;
    public event Action<string, string>? ClipboardPushNotification;
    public event Action<VideoQueueItem>? OpenVideoPlayerRequested;
    public event Action<string>? ToastNotification;

    public VideoPlayerController VideoController => _videoPlayer;

    public MainViewModel(System.Windows.Threading.Dispatcher uiDispatcher)
    {
        _uiDispatcher = uiDispatcher;
        var dataDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NexusRemote");
        Directory.CreateDirectory(dataDir);

        _db = new NexusDatabase(Path.Combine(dataDir, "nexus.db"));
        var dpapi = new DpapiSecretProtector();
        _identity = new HostIdentityService(dataDir, dpapi);
        _pairing = new PairingManager();
        _tokens = new SessionTokenManager();
        _files = new FileTransferService(_db);
        _input = new Win32InputInjector();
        _gamepad = new VirtualGamepadService();
        _media = new WindowsMediaController();
        _linkService = new SafeLinkService(_db);
        _videoPlayer = new VideoPlayerController();
        _tvMode = new TvModeCoordinator(_input, _videoPlayer, _linkService);
        _remoteSignaling = new RemoteSignalingClient();
        _tvClient = new AndroidTvClientService(dataDir, dpapi);

        _tvClient.StatusChanged += msg => _uiDispatcher.Invoke(() => TvClientStatus = msg);
        _tvClient.Notification += msg => _uiDispatcher.Invoke(() => ToastNotification?.Invoke(msg));

        _server = new NexusServerHost(
            _identity, _pairing, _tokens, _db, _files, _input, _gamepad, _media, _tvMode);

        _discovery = new LanDiscoveryAdvertiser(
            () => new DiscoveryBeacon(
                ProtocolConstants.ProtocolVersion,
                "NEXUS_BEACON",
                _identity.HostId,
                Environment.MachineName,
                Environment.OSVersion.VersionString,
                _server.Port,
                _identity.CertFingerprint,
                true,
                ["input", "screen", "files", "tv", "gamepad"]),
            () => LanDiscoveryEnabled);

        WireEvents();
        LoadSettingsIntoProps();
    }

    public void SetPairingPromptHandler(Func<PairingApprovalRequest, Task<PairingDecision>> handler)
    {
        _pairing.ApprovalPromptHandler = handler;
    }

    private void WireEvents()
    {
        _server.SessionsChanged += () => _uiDispatcher.Invoke(RefreshAllLists);
        _server.PhoneFrameReceived += (dev, w, h, bytes) => PhoneMirrorFrameReady?.Invoke(dev, w, h, bytes);
        _server.ClipboardTextReceived += (dev, text) => _uiDispatcher.Invoke(() => ClipboardPushNotification?.Invoke(dev, text));
        _server.SecurityAlert += msg => _uiDispatcher.Invoke(() => ToastNotification?.Invoke(msg));

        _files.FileReceived += notify => _uiDispatcher.Invoke(() =>
        {
            _tvMode.OnFileReceived(notify);
            RefreshAllLists();
            if (TransferNotificationsEnabled)
                ToastNotification?.Invoke($"File received: {notify.FileName}");
        });

        _linkService.LinkReceived += _ => _uiDispatcher.Invoke(RefreshAllLists);
        _tvMode.TvStatusMessage += msg => _uiDispatcher.Invoke(() => TvBannerMessage = msg);
        _videoPlayer.LoadAndPlayRequested += item => _uiDispatcher.Invoke(() => OpenVideoPlayerRequested?.Invoke(item));
        _videoPlayer.PlaybackError += err => _uiDispatcher.Invoke(() => ToastNotification?.Invoke(err));
        _remoteSignaling.StatusChanged += st => _uiDispatcher.Invoke(() => RemoteSignalingStatus = st);
        _remoteSignaling.SignalingMessageReceived += (type, elem) => _ = HandleRemoteSignalingMessageAsync(type, elem);
    }

    private async Task HandleRemoteSignalingMessageAsync(string type, JsonElement elem)
    {
        switch (type)
        {
            case "host.pairing_code":
                if (elem.TryGetProperty("code", out var codeProp))
                {
                    var code = codeProp.GetString() ?? "";
                    _uiDispatcher.Invoke(() => RemotePairingCode = $"Remote Code: {code} (valid 120s)");
                }
                break;
            case "rtc.offer":
                {
                    var fromDev = elem.TryGetProperty("fromDeviceId", out var fd) ? fd.GetString() ?? "" : "";
                    var sdp = elem.TryGetProperty("sdp", out var sdpP) ? sdpP.GetString() ?? "" : "";
                    if (!string.IsNullOrEmpty(fromDev) && !string.IsNullOrEmpty(sdp))
                    {
                        var answer = await _remoteRtc.HandleOfferAsync(
                            new RtcSignalPayload("remote", "pc_to_phone", Sdp: sdp), "remote", "pc_to_phone");
                        await _remoteSignaling.SendAsync(new
                        {
                            type = "rtc.answer",
                            toDeviceId = fromDev,
                            sdp = answer.Sdp
                        });
                    }
                }
                break;
            case "rtc.ice":
                {
                    var cand = elem.TryGetProperty("candidate", out var c) ? c.GetString() : null;
                    var mid = elem.TryGetProperty("sdpMid", out var m) ? m.GetString() : null;
                    var idx = elem.TryGetProperty("sdpMLineIndex", out var i) && i.TryGetInt32(out var iv) ? iv : 0;
                    if (!string.IsNullOrEmpty(cand))
                    {
                        _remoteRtc.AddIceCandidate(new RtcSignalPayload("remote", "pc_to_phone", Candidate: cand, SdpMid: mid, SdpMLineIndex: idx));
                    }
                }
                break;
            case "relay.envelope":
                if (elem.TryGetProperty("action", out var actProp) && actProp.GetString() == "tv.remote" &&
                    elem.TryGetProperty("key", out var keyProp))
                {
                    _tvMode.HandleTvRemoteKey(keyProp.GetString() ?? "");
                }
                break;
        }
    }

    [RelayCommand]
    private async Task RequestRemotePairingCodeAsync()
    {
        if (!_remoteSignaling.IsConnected)
        {
            ToastNotification?.Invoke("Enable and connect Remote Signaling in Settings first.");
            return;
        }
        await _remoteSignaling.SendAsync(new
        {
            type = "host.create_pairing_code",
            certFingerprint = _identity.CertFingerprint
        });
    }

    private void LoadSettingsIntoProps()
    {
        var s = _db.LoadSettings();
        LanDiscoveryEnabled = s.LanDiscoveryEnabled;
        RemoteSignalingEnabled = s.RemoteSignalingEnabled;
        RemoteSignalingUrl = s.RemoteSignalingUrl;
        MinimizeToTrayOnClose = s.MinimizeToTrayOnClose;
        TransferNotificationsEnabled = s.TransferNotificationsEnabled;
        CertFingerprint = _identity.CertFingerprint;
    }

    public async Task InitializeAsync()
    {
        await _server.StartAsync();
        _discovery.Start();

        _gamepad.TryInitialize();
        GamepadStatus = _gamepad.StatusMessage;

        var ips = HostIdentityService.GetLocalIPv4Addresses();
        NetworkSummary = ips.Length > 0
            ? $"{string.Join(", ", ips)} : {_server.Port}"
            : $"127.0.0.1 : {_server.Port} (No active LAN IPv4)";
        ServerStatus = $"Online on port {_server.Port} (TLS 1.3)";

        if (RemoteSignalingEnabled && !string.IsNullOrWhiteSpace(RemoteSignalingUrl))
        {
            _remoteSignaling.Start(RemoteSignalingUrl, _identity.HostId, Environment.MachineName);
        }

        RefreshAllLists();
        await RefreshMediaStatusAsync();
    }

    [RelayCommand]
    private void Navigate(string section)
    {
        SelectedNav = section;
        RefreshAllLists();
    }

    [RelayCommand]
    public void GeneratePairingQr()
    {
        var payload = _pairing.CreateQrPayload(_identity, _server.Port);
        var json = JsonSerializer.Serialize(payload, NexusJson.Options);
        QrManualToken = payload.PairingToken;
        _qrExpiresAt = DateTimeOffset.FromUnixTimeSeconds(payload.ExpiresAtUnixSeconds);

        using var qrGen = new QRCodeGenerator();
        using var data = qrGen.CreateQrCode(json, QRCodeGenerator.ECCLevel.M);
        using var pngQr = new PngByteQRCode(data);
        var pngBytes = pngQr.GetGraphic(8);

        var bmp = new BitmapImage();
        bmp.BeginInit();
        bmp.CacheOption = BitmapCacheOption.OnLoad;
        bmp.StreamSource = new MemoryStream(pngBytes);
        bmp.EndInit();
        bmp.Freeze();

        QrCodeImage = bmp;
        IsQrModalOpen = true;

        _qrCountdownTimer?.Stop();
        _qrCountdownTimer = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _qrCountdownTimer.Tick += (_, _) =>
        {
            var rem = (int)Math.Ceiling((_qrExpiresAt - DateTimeOffset.UtcNow).TotalSeconds);
            if (rem <= 0)
            {
                QrCountdownText = "Expired — regenerate QR to pair";
                _qrCountdownTimer?.Stop();
            }
            else
            {
                QrCountdownText = $"Expires in {rem}s — confirm prompt on this PC after scanning";
            }
        };
        _qrCountdownTimer.Start();
        QrCountdownText = $"Expires in {ProtocolConstants.PairingTtlSeconds}s";
    }

    [RelayCommand]
    private void CloseQrModal()
    {
        IsQrModalOpen = false;
        _qrCountdownTimer?.Stop();
    }

    [RelayCommand]
    public async Task DisconnectSessionAsync(ActiveClientSession? session)
    {
        if (session is null) return;
        await _server.DisconnectDeviceAsync(session.DeviceId);
        RefreshAllLists();
    }

    [RelayCommand]
    public async Task DisconnectAllAsync()
    {
        await _server.DisconnectAllAsync();
        RefreshAllLists();
    }

    [RelayCommand]
    public async Task RevokeDeviceAsync(TrustedDeviceItemViewModel? item)
    {
        if (item is null) return;
        await _server.RevokeDeviceAsync(item.DeviceId);
        RefreshAllLists();
    }

    [RelayCommand]
    private void AddAllowedFolder()
    {
        using var dlg = new System.Windows.Forms.FolderBrowserDialog
        {
            Description = "Select folder accessible to paired Android devices",
            UseDescriptionForTitle = true
        };
        if (dlg.ShowDialog() == System.Windows.Forms.DialogResult.OK && Directory.Exists(dlg.SelectedPath))
        {
            var dirName = Path.GetFileName(dlg.SelectedPath.TrimEnd(Path.DirectorySeparatorChar));
            if (string.IsNullOrWhiteSpace(dirName)) dirName = dlg.SelectedPath;
            var id = Guid.NewGuid().ToString("N")[..8];
            _db.UpsertAllowedFolder(new AllowedFolderRecord(id, dirName, dlg.SelectedPath, false));
            RefreshAllLists();
        }
    }

    [RelayCommand]
    private void RemoveAllowedFolder(AllowedFolderRecord? folder)
    {
        if (folder is null) return;
        _db.RemoveAllowedFolder(folder.Id);
        RefreshAllLists();
    }

    [RelayCommand]
    private async Task DiscoverTvsAsync()
    {
        TvClientStatus = "Scanning Wi-Fi for Android TVs...";
        var tvs = await _tvClient.DiscoverTvsAsync();
        DiscoveredTvHosts.Clear();
        foreach (var tv in tvs) DiscoveredTvHosts.Add(tv);
        if (SelectedTvHost is null && DiscoveredTvHosts.Count > 0)
            SelectedTvHost = DiscoveredTvHosts[0];
        TvClientStatus = tvs.Count > 0 ? $"Found {tvs.Count} TV(s) on Wi-Fi" : "No TV found automatically. Try entering TV IP.";
    }

    [RelayCommand]
    private async Task ProbeTvByIpAsync()
    {
        if (string.IsNullOrWhiteSpace(TvManualIp)) return;
        TvClientStatus = $"Probing {TvManualIp}...";
        var tv = await _tvClient.ProbeSingleIpAsync(TvManualIp);
        if (tv is null)
        {
            TvClientStatus = $"No Nexus TV responded at {TvManualIp}:48778";
            return;
        }
        var existing = DiscoveredTvHosts.FirstOrDefault(t => t.HostId == tv.HostId);
        if (existing is not null) DiscoveredTvHosts.Remove(existing);
        DiscoveredTvHosts.Insert(0, tv);
        SelectedTvHost = tv;
        TvClientStatus = $"Found {tv.DisplayLabel}. Enter 6-digit PIN (if new) & click Connect.";
    }

    [RelayCommand]
    private async Task ConnectToTvAsync()
    {
        if (SelectedTvHost is null)
        {
            if (!string.IsNullOrWhiteSpace(TvManualIp))
                await ProbeTvByIpAsync();
            if (SelectedTvHost is null) return;
        }
        try
        {
            await _tvClient.ConnectAsync(SelectedTvHost, string.IsNullOrWhiteSpace(TvPairingPin) ? null : TvPairingPin);
            TvPairingPin = "";
        }
        catch (Exception ex)
        {
            TvClientStatus = $"TV connect error: {ex.Message}";
        }
    }

    [RelayCommand]
    private async Task DisconnectFromTvAsync()
    {
        StopCastingToTv();
        await _tvClient.DisconnectAsync();
        TvClientStatus = "Disconnected from TV";
    }

    [RelayCommand]
    private async Task SendTvRemoteAsync(string key) => await _tvClient.SendRemoteKeyAsync(key);

    [RelayCommand]
    private async Task SendTvMediaAsync(string action) => await _tvClient.SendMediaCommandAsync(action);

    [RelayCommand]
    private async Task SendTvTextAsync()
    {
        if (string.IsNullOrEmpty(TvSendTextDraft)) return;
        await _tvClient.SendTextAsync(TvSendTextDraft);
        TvSendTextDraft = "";
    }

    [RelayCommand]
    private async Task SendTvLinkAsync()
    {
        if (string.IsNullOrWhiteSpace(TvSendLinkUrl)) return;
        if (!SafeUrlValidator.TryValidateHttpUrl(TvSendLinkUrl, out var safeUri, out var err) || safeUri is null)
        {
            ToastNotification?.Invoke(err ?? "Invalid URL");
            return;
        }
        await _tvClient.SendLinkAsync(safeUri.ToString());
        TvSendLinkUrl = "";
    }

    [RelayCommand]
    private async Task SendFileToTvAsync()
    {
        if (!_tvClient.IsConnected)
        {
            ToastNotification?.Invoke("Connect to an Android TV first.");
            return;
        }
        var dlg = new Microsoft.Win32.OpenFileDialog { Title = "Select File or Video to Send to TV" };
        if (dlg.ShowDialog() == true)
        {
            await _tvClient.UploadFileToTvAsync(dlg.FileName);
        }
    }

    [RelayCommand]
    private void ToggleCastScreenToTv()
    {
        if (IsCastingScreenToTv)
        {
            StopCastingToTv();
            return;
        }
        if (!_tvClient.IsConnected)
        {
            ToastNotification?.Invoke("Connect to an Android TV first.");
            return;
        }
        _tvCastStreamer.SetPreset(StreamQualityPreset.Balanced);
        _tvCastStreamer.Start(async frameBytes => await _tvClient.SendBinaryFrameAsync(frameBytes));
        IsCastingScreenToTv = true;
        ToastNotification?.Invoke("Casting Windows PC screen to TV!");
    }

    private void StopCastingToTv()
    {
        if (!IsCastingScreenToTv) return;
        _tvCastStreamer.Stop();
        IsCastingScreenToTv = false;
        _ = _tvClient.SendStopStreamAsync();
    }

    [RelayCommand]
    private void TakeControlOfTv()
    {
        if (!_tvClient.IsConnected || _tvClient.ConnectedTv is null)
        {
            ToastNotification?.Invoke("Connect to an Android TV first before taking mouse control.");
            return;
        }
        if (IsTvMouseTakeoverActive) return;

        IsTvMouseTakeoverActive = true;
        var win = new Views.TvMouseCaptureWindow(
            _tvClient,
            _tvClient.ConnectedTv.HostName,
            TvMouseSensitivity,
            () => _uiDispatcher.Invoke(() =>
            {
                IsTvMouseTakeoverActive = false;
                ToastNotification?.Invoke("Returned mouse control to PC.");
            }));
        win.Show();
    }

    public void SendTvTouchpadDelta(short dx, short dy)
    {
        if (!_tvClient.IsConnected) return;
        _ = _tvClient.SendMouseDeltaAsync(dx, dy);
    }

    public void SendTvTouchpadButton(byte button, byte action)
    {
        if (!_tvClient.IsConnected) return;
        _ = _tvClient.SendMouseButtonAsync(button, action);
    }

    public void SendTvTouchpadScroll(short dy)
    {
        if (!_tvClient.IsConnected) return;
        _ = _tvClient.SendMouseScrollAsync(0, dy);
    }

    [RelayCommand]
    private void OpenReceivedLink(LinkHistoryRecord? record)
    {
        if (record is null || record.Blocked) return;
        SafeLinkService.TryOpenInDefaultBrowser(record.Url);
    }

    [RelayCommand]
    private async Task MediaActionAsync(string action)
    {
        await _media.ExecuteCommandAsync(new MediaCommandPayload(action), _input.SendMediaVirtualKey);
        await RefreshMediaStatusAsync();
    }

    [RelayCommand]
    private async Task RefreshMediaStatusAsync()
    {
        var st = await _media.GetCurrentStateAsync();
        MediaNowPlaying = string.IsNullOrWhiteSpace(st.Artist) ? st.Title : $"{st.Title} — {st.Artist}";
    }

    [RelayCommand]
    private void SaveSettings()
    {
        var updated = _db.LoadSettings() with
        {
            LanDiscoveryEnabled = LanDiscoveryEnabled,
            RemoteSignalingEnabled = RemoteSignalingEnabled,
            RemoteSignalingUrl = RemoteSignalingUrl.Trim(),
            MinimizeToTrayOnClose = MinimizeToTrayOnClose,
            TransferNotificationsEnabled = TransferNotificationsEnabled
        };
        _db.SaveSettings(updated);

        if (RemoteSignalingEnabled && !string.IsNullOrWhiteSpace(RemoteSignalingUrl))
        {
            _remoteSignaling.Start(RemoteSignalingUrl.Trim(), _identity.HostId, Environment.MachineName);
        }
        else
        {
            _remoteSignaling.Stop();
            RemoteSignalingStatus = "Disabled (LAN Only)";
        }

        ToastNotification?.Invoke("Settings saved.");
    }

    public void RefreshAllLists()
    {
        ActiveSessions.Clear();
        foreach (var s in _server.GetActiveSessions()) ActiveSessions.Add(s);

        TrustedDevices.Clear();
        foreach (var d in _db.GetTrustedDevices())
        {
            TrustedDevices.Add(new TrustedDeviceItemViewModel(d, _server.UpdateDevicePermissionsAsync));
        }

        SessionHistory.Clear();
        foreach (var h in _db.GetRecentSessions(30)) SessionHistory.Add(h);

        AllowedFolders.Clear();
        foreach (var f in _db.GetAllowedFolders()) AllowedFolders.Add(f);

        TransferHistory.Clear();
        foreach (var t in _db.GetFileTransferHistory(40)) TransferHistory.Add(t);

        LinkHistory.Clear();
        foreach (var l in _db.GetLinkHistory(40)) LinkHistory.Add(l);
    }

    public async ValueTask DisposeAsync()
    {
        _qrCountdownTimer?.Stop();
        await _tvCastStreamer.DisposeAsync();
        await _tvClient.DisposeAsync();
        _remoteSignaling.DisposeAsync().AsTask().GetAwaiter().GetResult();
        _remoteRtc.Dispose();
        await _discovery.DisposeAsync();
        await _server.DisposeAsync();
        _gamepad.Dispose();
        _db.Dispose();
    }
}
