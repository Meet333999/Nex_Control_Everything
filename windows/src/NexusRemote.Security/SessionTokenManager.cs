using System.Collections.Concurrent;
using System.Security.Cryptography;

namespace NexusRemote.Security;

public sealed record SessionTokenEntry(
    string Token,
    string DeviceId,
    string DeviceName,
    DateTimeOffset ExpiresAtUtc
);

public sealed class SessionTokenManager
{
    private readonly ConcurrentDictionary<string, SessionTokenEntry> _tokens = new();

    public SessionTokenEntry IssueToken(string deviceId, string deviceName, TimeSpan? lifetime = null)
    {
        var token = Convert.ToBase64String(RandomNumberGenerator.GetBytes(32))
            .Replace('+', '-')
            .Replace('/', '_')
            .TrimEnd('=');

        var entry = new SessionTokenEntry(
            token,
            deviceId,
            deviceName,
            DateTimeOffset.UtcNow.Add(lifetime ?? TimeSpan.FromHours(12)));

        _tokens[token] = entry;
        return entry;
    }

    public bool ValidateToken(string? token, string? expectedDeviceId, out SessionTokenEntry? entry)
    {
        entry = null;
        if (string.IsNullOrWhiteSpace(token)) return false;
        if (!_tokens.TryGetValue(token, out var found)) return false;

        if (DateTimeOffset.UtcNow > found.ExpiresAtUtc)
        {
            _tokens.TryRemove(token, out _);
            return false;
        }

        if (!string.IsNullOrWhiteSpace(expectedDeviceId) &&
            !string.Equals(found.DeviceId, expectedDeviceId, StringComparison.Ordinal))
        {
            return false;
        }

        entry = found;
        return true;
    }

    public void RevokeDeviceTokens(string deviceId)
    {
        foreach (var kv in _tokens)
        {
            if (string.Equals(kv.Value.DeviceId, deviceId, StringComparison.Ordinal))
                _tokens.TryRemove(kv.Key, out _);
        }
    }
}
