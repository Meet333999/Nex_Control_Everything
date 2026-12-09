namespace NexusRemote.Core;

public sealed record DevicePermissions
{
    public bool AllowMouse { get; init; } = true;
    public bool AllowKeyboard { get; init; } = true;
    public bool AllowScreenView { get; init; } = true;
    public bool AllowPhoneMirror { get; init; } = true;
    public bool AllowFileBrowse { get; init; } = true;
    public bool AllowFileTransfer { get; init; } = true;
    public bool AllowMediaControl { get; init; } = true;
    public bool AllowGamepad { get; init; } = true;

    public static DevicePermissions AllEnabled => new();
    public static DevicePermissions InputOnly => new()
    {
        AllowScreenView = false,
        AllowPhoneMirror = false,
        AllowFileBrowse = false,
        AllowFileTransfer = false
    };
}

public enum PermissionCategory
{
    Mouse,
    Keyboard,
    ScreenView,
    PhoneMirror,
    FileBrowse,
    FileTransfer,
    MediaControl,
    Gamepad
}

public enum ConnectionStatus
{
    PcOffline,
    PcOnline,
    Connecting,
    Connected,
    ConnectionLost,
    Reconnecting
}

public enum StreamQualityPreset
{
    Low,
    Balanced,
    High,
    Auto
}

public enum ConflictPolicy
{
    Ask,
    Replace,
    Rename,
    Skip,
    Cancel
}
