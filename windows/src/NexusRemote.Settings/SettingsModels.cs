using NexusRemote.Core;

namespace NexusRemote.Settings;

public sealed record TrustedDeviceRecord(
    string DeviceId,
    string DeviceName,
    string PublicKeySpkiB64,
    DevicePermissions Permissions,
    DateTimeOffset PairedAtUtc,
    DateTimeOffset LastSeenUtc,
    bool IsRevoked = false
);

public sealed record AllowedFolderRecord(
    string Id,
    string DisplayName,
    string FullPath,
    bool ReadOnly = false
);

public sealed record SessionHistoryRecord(
    long Id,
    string DeviceId,
    string DeviceName,
    string RemoteEndpoint,
    DateTimeOffset ConnectedAtUtc,
    DateTimeOffset? DisconnectedAtUtc,
    string? DisconnectReason
);

public sealed record LinkHistoryRecord(
    long Id,
    string Url,
    string? Title,
    string SenderDeviceName,
    DateTimeOffset ReceivedAtUtc,
    bool Opened,
    bool Blocked = false
);

public sealed record FileTransferHistoryRecord(
    long Id,
    string FileName,
    string Direction,
    long TotalBytes,
    string Status,
    string Sha256,
    string DeviceName,
    DateTimeOffset TimestampUtc
);

public sealed record HostSettings
{
    public bool LanDiscoveryEnabled { get; init; } = true;
    public bool RemoteSignalingEnabled { get; init; } = false;
    public string RemoteSignalingUrl { get; init; } = string.Empty;
    public bool MinimizeToTrayOnClose { get; init; } = true;
    public bool LaunchOnWindowsStartup { get; init; } = false;
    public bool TransferNotificationsEnabled { get; init; } = true;
    public ConflictPolicy DefaultConflictPolicy { get; init; } = ConflictPolicy.Ask;
    public string DefaultReceiveFolderId { get; init; } = "downloads";
    public StreamQualityPreset DefaultStreamQuality { get; init; } = StreamQualityPreset.Balanced;
    public int MaxStreamFps { get; init; } = 30;
    public int ConnectionTimeoutSeconds { get; init; } = 15;
    public string Language { get; init; } = "English";
}
