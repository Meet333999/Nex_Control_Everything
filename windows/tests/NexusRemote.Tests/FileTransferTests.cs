using System.Security.Cryptography;
using System.Text;
using NexusRemote.Core;
using NexusRemote.FileTransfer;
using NexusRemote.Settings;
using Xunit;

namespace NexusRemote.Tests;

public class FileTransferTests : IDisposable
{
    private readonly string _tempDir;
    private readonly string _allowedRoot;
    private readonly NexusDatabase _db;
    private readonly FileTransferService _svc;

    public FileTransferTests()
    {
        _tempDir = Path.Combine(Path.GetTempPath(), "nexus_ft_test_" + Guid.NewGuid().ToString("N"));
        _allowedRoot = Path.Combine(_tempDir, "AllowedShare");
        Directory.CreateDirectory(_allowedRoot);

        _db = new NexusDatabase(Path.Combine(_tempDir, "test.db"));
        _db.UpsertAllowedFolder(new AllowedFolderRecord("testroot", "Test Share", _allowedRoot, false));
        _svc = new FileTransferService(_db);
    }

    [Fact]
    public void ResolvePathSafe_BlocksTraversalAndOutsideRoots()
    {
        Assert.Throws<UnauthorizedAccessException>(() => _svc.ResolvePathSafe("testroot", "../../Windows/System32", out _));
        Assert.Throws<UnauthorizedAccessException>(() => _svc.ResolvePathSafe("unknownroot", "", out _));
        var valid = _svc.ResolvePathSafe("testroot", "sub/file.txt", out _);
        Assert.StartsWith(Path.GetFullPath(_allowedRoot), valid, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public async Task ChunkedUpload_SupportsResumeAndSha256Verification()
    {
        var payload = Encoding.UTF8.GetBytes(new string('N', 100_000));
        var sha = Convert.ToHexString(SHA256.HashData(payload)).ToLowerInvariant();

        var init1 = _svc.InitUpload(new UploadInitRequest("sample.bin", payload.Length, sha, "testroot", "", ConflictPolicy.Ask, false, false), "Pixel");
        Assert.Equal("ready", init1.Status);
        Assert.Equal(0, init1.ResumeOffset);

        // Write first half
        await _svc.WriteChunkAsync(init1.TransferId, 0, new MemoryStream(payload[..40_000]), CancellationToken.None);

        // Simulate disconnect and resume init
        var init2 = _svc.InitUpload(new UploadInitRequest("sample.bin", payload.Length, sha, "testroot", "", ConflictPolicy.Ask, false, false), "Pixel");
        Assert.Equal(40_000, init2.ResumeOffset);

        // Write remaining half
        await _svc.WriteChunkAsync(init2.TransferId, 40_000, new MemoryStream(payload[40_000..]), CancellationToken.None);

        var complete = await _svc.CompleteUploadAsync(init2.TransferId, CancellationToken.None);
        Assert.True(complete.Verified);
        Assert.Equal(sha, complete.ActualSha256);
        Assert.True(File.Exists(Path.Combine(_allowedRoot, "sample.bin")));
    }

    [Fact]
    public async Task Upload_ConflictPolicies_WorkCorrectly()
    {
        var existingPath = Path.Combine(_allowedRoot, "doc.txt");
        await File.WriteAllTextAsync(existingPath, "original");

        var newBytes = "updated"u8.ToArray();
        var sha = Convert.ToHexString(SHA256.HashData(newBytes)).ToLowerInvariant();

        var ask = _svc.InitUpload(new UploadInitRequest("doc.txt", newBytes.Length, sha, "testroot", "", ConflictPolicy.Ask, false, false), "Phone");
        Assert.Equal("conflict", ask.Status);

        var skip = _svc.InitUpload(new UploadInitRequest("doc.txt", newBytes.Length, sha, "testroot", "", ConflictPolicy.Skip, false, false), "Phone");
        Assert.Equal("skipped", skip.Status);

        var rename = _svc.InitUpload(new UploadInitRequest("doc.txt", newBytes.Length, sha, "testroot", "", ConflictPolicy.Rename, false, false), "Phone");
        Assert.Equal("ready", rename.Status);
        Assert.Equal("doc (1).txt", rename.ResolvedFileName);
    }

    public void Dispose()
    {
        _db.Dispose();
        try { Directory.Delete(_tempDir, recursive: true); } catch { }
    }
}
