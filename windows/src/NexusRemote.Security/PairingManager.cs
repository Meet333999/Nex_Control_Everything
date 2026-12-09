using System.Collections.Concurrent;
using System.Security.Cryptography;
using NexusRemote.Core;

namespace NexusRemote.Security;

public sealed record ActivePairingCode(
    string Token,
    DateTimeOffset ExpiresAtUtc
);

public sealed record PairingApprovalRequest(
    string DeviceId,
    string DeviceName,
    string PublicKeySpkiB64
);

public sealed record PairingDecision(
    bool Approved,
    DevicePermissions GrantedPermissions,
    string? Reason = null
);

public sealed class PairingManager
{
    private readonly ConcurrentDictionary<string, DateTimeOffset> _activeTokens = new();

    public Func<PairingApprovalRequest, Task<PairingDecision>>? ApprovalPromptHandler { get; set; }

    public ActivePairingCode CreatePairingCode(int ttlSeconds = ProtocolConstants.PairingTtlSeconds)
    {
        CleanupExpired();
        var bytes = RandomNumberGenerator.GetBytes(24);
        var token = Convert.ToBase64String(bytes)
            .Replace('+', '-')
            .Replace('/', '_')
            .TrimEnd('=');

        var expires = DateTimeOffset.UtcNow.AddSeconds(ttlSeconds);
        _activeTokens[token] = expires;
        return new ActivePairingCode(token, expires);
    }

    public QrPairingPayload CreateQrPayload(HostIdentityService identity, int port)
    {
        var code = CreatePairingCode();
        return new QrPairingPayload(
            ProtocolConstants.ProtocolVersion,
            identity.HostId,
            Environment.MachineName,
            HostIdentityService.GetLocalIPv4Addresses(),
            port,
            identity.CertFingerprint,
            code.Token,
            code.ExpiresAtUnixSeconds());
    }

    public bool TryConsumeToken(string token)
    {
        CleanupExpired();
        if (string.IsNullOrWhiteSpace(token)) return false;
        if (!_activeTokens.TryRemove(token, out var expiresAt))
            return false;

        return DateTimeOffset.UtcNow <= expiresAt;
    }

    public async Task<PairingDecision> RequestUserApprovalAsync(PairingApprovalRequest request, CancellationToken ct)
    {
        if (ApprovalPromptHandler is null)
        {
            return new PairingDecision(false, DevicePermissions.AllEnabled, "Host pairing prompt handler is unavailable.");
        }
        return await ApprovalPromptHandler(request).WaitAsync(ct);
    }

    private void CleanupExpired()
    {
        var now = DateTimeOffset.UtcNow;
        foreach (var kv in _activeTokens)
        {
            if (kv.Value < now)
                _activeTokens.TryRemove(kv.Key, out _);
        }
    }
}

public static class ActivePairingCodeExtensions
{
    public static long ExpiresAtUnixSeconds(this ActivePairingCode code) => code.ExpiresAtUtc.ToUnixTimeSeconds();
}
