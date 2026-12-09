using NexusRemote.Core;
using NexusRemote.MediaStreaming;
using NexusRemote.Settings;
using NexusRemote.TVMode;
using Xunit;

namespace NexusRemote.Tests;

public class TvModeAndDbTests : IDisposable
{
    private readonly string _tempDir;
    private readonly NexusDatabase _db;

    public TvModeAndDbTests()
    {
        _tempDir = Path.Combine(Path.GetTempPath(), "nexus_tv_test_" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(_tempDir);
        _db = new NexusDatabase(Path.Combine(_tempDir, "nexus.db"));
    }

    [Fact]
    public void TvModeCoordinator_MapsDpadKeysAndBlocksUnsafeLinks()
    {
        var input = new FakeInputInjector();
        var video = new VideoPlayerController();
        var links = new SafeLinkService(_db);
        var tv = new TvModeCoordinator(input, video, links);

        tv.HandleTvRemoteKey("ok");
        Assert.Equal((ushort)0x0D, input.LastVk);

        tv.HandleTvRemoteKey("back");
        Assert.Equal((ushort)0x1B, input.LastVk);

        var blocked = tv.HandleIncomingLink(new TvLinkSendPayload("data:text/html,xss"), "Phone");
        Assert.False(blocked.Accepted);

        var allowed = tv.HandleIncomingLink(new TvLinkSendPayload("https://nexus.example.org/movie"), "Phone");
        Assert.True(allowed.Accepted);

        var history = _db.GetLinkHistory();
        Assert.Equal(2, history.Count);
        Assert.Contains(history, h => h.Blocked);
        Assert.Contains(history, h => !h.Blocked && h.Url == "https://nexus.example.org/movie");
    }

    [Fact]
    public void NexusDatabase_PersistsAndRevokesTrustedDevices()
    {
        var rec = new TrustedDeviceRecord(
            "dev-99",
            "Galaxy A14",
            "SPKI_BASE64",
            DevicePermissions.InputOnly,
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow);

        _db.UpsertTrustedDevice(rec);
        var loaded = _db.GetTrustedDevice("dev-99");
        Assert.NotNull(loaded);
        Assert.False(loaded!.Permissions.AllowFileTransfer);
        Assert.True(loaded.Permissions.AllowMouse);

        _db.RevokeTrustedDevice("dev-99");
        Assert.Empty(_db.GetTrustedDevices(includeRevoked: false));
    }

    public void Dispose()
    {
        _db.Dispose();
        try { Directory.Delete(_tempDir, recursive: true); } catch { }
    }
}
