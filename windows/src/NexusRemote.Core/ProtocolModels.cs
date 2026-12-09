using System.Text.Json;
using System.Text.Json.Serialization;

namespace NexusRemote.Core;

public sealed record DiscoveryBeacon(
    [property: JsonPropertyName("proto")] int Proto,
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("hostId")] string HostId,
    [property: JsonPropertyName("hostName")] string HostName,
    [property: JsonPropertyName("osVersion")] string OsVersion,
    [property: JsonPropertyName("wsPort")] int WsPort,
    [property: JsonPropertyName("certFingerprint")] string CertFingerprint,
    [property: JsonPropertyName("pairingRequired")] bool PairingRequired,
    [property: JsonPropertyName("capabilities")] string[] Capabilities
);

public sealed record DiscoveryProbe(
    [property: JsonPropertyName("proto")] int Proto,
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("deviceId")] string DeviceId,
    [property: JsonPropertyName("deviceName")] string DeviceName
);

public sealed record QrPairingPayload(
    [property: JsonPropertyName("v")] int Version,
    [property: JsonPropertyName("hostId")] string HostId,
    [property: JsonPropertyName("hostName")] string HostName,
    [property: JsonPropertyName("ips")] string[] Ips,
    [property: JsonPropertyName("port")] int Port,
    [property: JsonPropertyName("certFp")] string CertFingerprint,
    [property: JsonPropertyName("pairingToken")] string PairingToken,
    [property: JsonPropertyName("expiresAt")] long ExpiresAtUnixSeconds
);

public sealed record ControlEnvelope(
    [property: JsonPropertyName("v")] int Version,
    [property: JsonPropertyName("id")] string Id,
    [property: JsonPropertyName("type")] string Type,
    [property: JsonPropertyName("ts")] long TimestampMs,
    [property: JsonPropertyName("payload")] JsonElement Payload
)
{
    public static ControlEnvelope Create<T>(string type, T payload)
    {
        var json = JsonSerializer.SerializeToElement(payload, NexusJson.Options);
        return new ControlEnvelope(
            ProtocolConstants.ProtocolVersion,
            Guid.NewGuid().ToString("N"),
            type,
            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            json);
    }
}

public sealed record PairRequestPayload(
    [property: JsonPropertyName("deviceId")] string DeviceId,
    [property: JsonPropertyName("deviceName")] string DeviceName,
    [property: JsonPropertyName("publicKeySpkiB64")] string PublicKeySpkiB64,
    [property: JsonPropertyName("pairingToken")] string PairingToken
);

public sealed record PairResultPayload(
    [property: JsonPropertyName("approved")] bool Approved,
    [property: JsonPropertyName("sessionToken")] string? SessionToken,
    [property: JsonPropertyName("expiresAt")] long? ExpiresAtUnixSeconds,
    [property: JsonPropertyName("grantedPermissions")] DevicePermissions? GrantedPermissions,
    [property: JsonPropertyName("reason")] string? Reason,
    [property: JsonPropertyName("udpPort")] int? UdpPort = null,
    [property: JsonPropertyName("udpSessionId")] uint? UdpSessionId = null,
    [property: JsonPropertyName("udpKeyB64")] string? UdpKeyB64 = null
);

public sealed record AuthChallengePayload(
    [property: JsonPropertyName("nonceB64")] string NonceB64
);

public sealed record AuthHelloPayload(
    [property: JsonPropertyName("deviceId")] string DeviceId,
    [property: JsonPropertyName("deviceName")] string DeviceName,
    [property: JsonPropertyName("nonceSignatureB64")] string NonceSignatureB64,
    [property: JsonPropertyName("clientVersion")] string ClientVersion
);

public sealed record AuthWelcomePayload(
    [property: JsonPropertyName("sessionId")] string SessionId,
    [property: JsonPropertyName("sessionToken")] string SessionToken,
    [property: JsonPropertyName("hostName")] string HostName,
    [property: JsonPropertyName("permissions")] DevicePermissions Permissions,
    [property: JsonPropertyName("serverCapabilities")] string[] ServerCapabilities,
    [property: JsonPropertyName("udpPort")] int? UdpPort = null,
    [property: JsonPropertyName("udpSessionId")] uint? UdpSessionId = null,
    [property: JsonPropertyName("udpKeyB64")] string? UdpKeyB64 = null
);

public sealed record PingPongPayload(
    [property: JsonPropertyName("clientTs")] long ClientTs,
    [property: JsonPropertyName("serverTs")] long ServerTs
);

public sealed record MediaCommandPayload(
    [property: JsonPropertyName("action")] string Action,
    [property: JsonPropertyName("value")] double? Value = null
);

public sealed record MediaStatePayload(
    [property: JsonPropertyName("title")] string Title,
    [property: JsonPropertyName("artist")] string Artist,
    [property: JsonPropertyName("isPlaying")] bool IsPlaying,
    [property: JsonPropertyName("volume")] int Volume,
    [property: JsonPropertyName("muted")] bool Muted,
    [property: JsonPropertyName("positionSec")] double PositionSec,
    [property: JsonPropertyName("durationSec")] double DurationSec
);

public sealed record TvRemotePayload(
    [property: JsonPropertyName("key")] string Key
);

public sealed record TvVideoControlPayload(
    [property: JsonPropertyName("action")] string Action,
    [property: JsonPropertyName("value")] double? Value = null,
    [property: JsonPropertyName("itemId")] string? ItemId = null
);

public sealed record TvLinkSendPayload(
    [property: JsonPropertyName("url")] string Url,
    [property: JsonPropertyName("title")] string? Title = null
);

public sealed record ClipboardPushPayload(
    [property: JsonPropertyName("text")] string Text
);

public sealed record StreamControlPayload(
    [property: JsonPropertyName("direction")] string Direction,
    [property: JsonPropertyName("action")] string Action,
    [property: JsonPropertyName("preset")] string? Preset = null,
    [property: JsonPropertyName("width")] int? Width = null,
    [property: JsonPropertyName("height")] int? Height = null,
    [property: JsonPropertyName("fps")] int? Fps = null,
    [property: JsonPropertyName("bitrateKbps")] int? BitrateKbps = null
);

public sealed record RtcSignalPayload(
    [property: JsonPropertyName("streamId")] string StreamId,
    [property: JsonPropertyName("direction")] string Direction,
    [property: JsonPropertyName("sdp")] string? Sdp = null,
    [property: JsonPropertyName("candidate")] string? Candidate = null,
    [property: JsonPropertyName("sdpMid")] string? SdpMid = null,
    [property: JsonPropertyName("sdpMLineIndex")] int? SdpMLineIndex = null
);

public sealed record FileNotifyPayload(
    [property: JsonPropertyName("path")] string Path,
    [property: JsonPropertyName("fileName")] string FileName,
    [property: JsonPropertyName("size")] long Size,
    [property: JsonPropertyName("sha256")] string Sha256,
    [property: JsonPropertyName("openAfter")] bool OpenAfter,
    [property: JsonPropertyName("queueMedia")] bool QueueMedia
);

public static class NexusJson
{
    public static readonly JsonSerializerOptions Options = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull
    };
}
