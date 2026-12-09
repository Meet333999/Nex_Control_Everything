using System.Collections.Concurrent;
using System.Security.Cryptography;
using NexusRemote.Core;
using NexusRemote.Settings;

namespace NexusRemote.FileTransfer;

public sealed record FileEntryDto(
    string Name,
    string RelativePath,
    bool IsDirectory,
    long SizeBytes,
    DateTimeOffset LastModifiedUtc
);

public sealed record UploadInitRequest(
    string FileName,
    long TotalSize,
    string ExpectedSha256,
    string TargetRootId,
    string RelativeDir,
    ConflictPolicy ConflictPolicy,
    bool OpenAfter,
    bool QueueMedia
);

public sealed record UploadInitResponse(
    string TransferId,
    long ResumeOffset,
    string Status, // "ready", "conflict", "skipped", "error"
    string ResolvedFileName,
    string? Message = null
);

public sealed record UploadCompleteResponse(
    bool Verified,
    string FinalPath,
    string ActualSha256,
    long TotalBytes
);

internal sealed class ActiveUploadSession
{
    public required string TransferId { get; init; }
    public required string TempPath { get; init; }
    public required string FinalPath { get; init; }
    public required string ExpectedSha256 { get; init; }
    public required long TotalSize { get; init; }
    public required bool ReplaceExisting { get; init; }
    public required bool OpenAfter { get; init; }
    public required bool QueueMedia { get; init; }
    public required string DeviceName { get; init; }
    public SemaphoreSlim Gate { get; } = new(1, 1);
}

public sealed class FileTransferService
{
    private readonly NexusDatabase _db;
    private readonly ConcurrentDictionary<string, ActiveUploadSession> _uploads = new();

    public event Action<FileNotifyPayload>? FileReceived;

    public FileTransferService(NexusDatabase db)
    {
        _db = db;
    }

    public IReadOnlyList<AllowedFolderRecord> ListRoots() => _db.GetAllowedFolders();

    public string ResolvePathSafe(string rootId, string? relativePath, out AllowedFolderRecord root)
    {
        root = _db.GetAllowedFolders().FirstOrDefault(r => string.Equals(r.Id, rootId, StringComparison.Ordinal))
            ?? throw new UnauthorizedAccessException($"Root '{rootId}' is not in the allowed folders list.");

        var rootFull = Path.GetFullPath(root.FullPath).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        var rel = (relativePath ?? string.Empty).Replace('/', Path.DirectorySeparatorChar).TrimStart(Path.DirectorySeparatorChar);

        if (rel.Contains("..", StringComparison.Ordinal))
            throw new UnauthorizedAccessException("Path traversal is not permitted.");

        var combined = string.IsNullOrEmpty(rel)
            ? rootFull
            : Path.GetFullPath(Path.Combine(rootFull, rel));

        var prefix = rootFull + Path.DirectorySeparatorChar;
        if (!string.Equals(combined, rootFull, StringComparison.OrdinalIgnoreCase) &&
            !combined.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
        {
            throw new UnauthorizedAccessException("Resolved path escapes allowed root.");
        }

        return combined;
    }

    public IReadOnlyList<FileEntryDto> ListDirectory(string rootId, string? relativePath, string? searchQuery)
    {
        var fullDir = ResolvePathSafe(rootId, relativePath, out var root);
        if (!Directory.Exists(fullDir))
            throw new DirectoryNotFoundException("Directory does not exist.");

        var rootFull = Path.GetFullPath(root.FullPath).TrimEnd(Path.DirectorySeparatorChar);
        var entries = new List<FileEntryDto>();
        var searchOption = string.IsNullOrWhiteSpace(searchQuery) ? SearchOption.TopDirectoryOnly : SearchOption.AllDirectories;
        var pattern = string.IsNullOrWhiteSpace(searchQuery) ? "*" : $"*{searchQuery.Trim()}*";

        var dirInfo = new DirectoryInfo(fullDir);
        foreach (var d in dirInfo.EnumerateDirectories(pattern, new EnumerationOptions
        {
            IgnoreInaccessible = true,
            RecurseSubdirectories = searchOption == SearchOption.AllDirectories,
            MaxRecursionDepth = 4
        }))
        {
            entries.Add(new FileEntryDto(
                d.Name,
                Path.GetRelativePath(rootFull, d.FullName).Replace('\\', '/'),
                true,
                0,
                d.LastWriteTimeUtc));
        }

        foreach (var f in dirInfo.EnumerateFiles(pattern, new EnumerationOptions
        {
            IgnoreInaccessible = true,
            RecurseSubdirectories = searchOption == SearchOption.AllDirectories,
            MaxRecursionDepth = 4
        }))
        {
            if (f.Name.EndsWith(ProtocolConstants.TempPartExtension, StringComparison.OrdinalIgnoreCase))
                continue;

            entries.Add(new FileEntryDto(
                f.Name,
                Path.GetRelativePath(rootFull, f.FullName).Replace('\\', '/'),
                false,
                f.Length,
                f.LastWriteTimeUtc));
        }

        return entries;
    }

    public UploadInitResponse InitUpload(UploadInitRequest req, string deviceName)
    {
        var targetDir = ResolvePathSafe(req.TargetRootId, req.RelativeDir, out var root);
        if (root.ReadOnly)
            throw new UnauthorizedAccessException("Target folder is marked read-only.");

        Directory.CreateDirectory(targetDir);

        var safeFileName = SanitizeFileName(req.FileName);
        var candidateFinalPath = Path.Combine(targetDir, safeFileName);
        var replaceExisting = false;

        if (File.Exists(candidateFinalPath))
        {
            switch (req.ConflictPolicy)
            {
                case ConflictPolicy.Ask:
                    return new UploadInitResponse(string.Empty, 0, "conflict", safeFileName, "A file with this name already exists.");
                case ConflictPolicy.Skip:
                    return new UploadInitResponse(string.Empty, 0, "skipped", safeFileName, "Skipped existing file.");
                case ConflictPolicy.Cancel:
                    return new UploadInitResponse(string.Empty, 0, "error", safeFileName, "Cancelled due to file conflict.");
                case ConflictPolicy.Replace:
                    replaceExisting = true;
                    break;
                case ConflictPolicy.Rename:
                    candidateFinalPath = GenerateUniquePath(candidateFinalPath);
                    safeFileName = Path.GetFileName(candidateFinalPath);
                    break;
            }
        }

        var transferId = BuildTransferId(req.ExpectedSha256, candidateFinalPath);
        var tempPath = candidateFinalPath + ProtocolConstants.TempPartExtension;
        long resumeOffset = 0;
        if (File.Exists(tempPath))
        {
            var info = new FileInfo(tempPath);
            if (info.Length <= req.TotalSize)
                resumeOffset = info.Length;
            else
                File.Delete(tempPath);
        }

        var session = new ActiveUploadSession
        {
            TransferId = transferId,
            TempPath = tempPath,
            FinalPath = candidateFinalPath,
            ExpectedSha256 = req.ExpectedSha256?.Trim().ToLowerInvariant() ?? string.Empty,
            TotalSize = req.TotalSize,
            ReplaceExisting = replaceExisting,
            OpenAfter = req.OpenAfter,
            QueueMedia = req.QueueMedia,
            DeviceName = deviceName
        };
        _uploads[transferId] = session;

        return new UploadInitResponse(transferId, resumeOffset, "ready", safeFileName);
    }

    public async Task<long> WriteChunkAsync(string transferId, long offset, Stream inputStream, CancellationToken ct)
    {
        if (!_uploads.TryGetValue(transferId, out var session))
            throw new KeyNotFoundException("Unknown transferId.");

        await session.Gate.WaitAsync(ct);
        try
        {
            await using var fs = new FileStream(
                session.TempPath,
                FileMode.OpenOrCreate,
                FileAccess.Write,
                FileShare.None,
                bufferSize: 128 * 1024,
                useAsync: true);

            if (offset < 0 || offset > fs.Length)
                throw new InvalidOperationException($"Invalid chunk offset {offset} (current file length {fs.Length}).");

            fs.Seek(offset, SeekOrigin.Begin);
            await inputStream.CopyToAsync(fs, 128 * 1024, ct);
            await fs.FlushAsync(ct);
            return fs.Length;
        }
        finally
        {
            session.Gate.Release();
        }
    }

    public async Task<UploadCompleteResponse> CompleteUploadAsync(string transferId, CancellationToken ct)
    {
        if (!_uploads.TryRemove(transferId, out var session))
            throw new KeyNotFoundException("Unknown transferId.");

        await session.Gate.WaitAsync(ct);
        try
        {
            if (!File.Exists(session.TempPath))
                throw new FileNotFoundException("Temporary upload file missing.");

            var actualSha = await ComputeFileSha256Async(session.TempPath, ct);
            if (!string.IsNullOrEmpty(session.ExpectedSha256) &&
                !string.Equals(actualSha, session.ExpectedSha256, StringComparison.OrdinalIgnoreCase))
            {
                File.Delete(session.TempPath);
                _db.AddFileTransferHistory(Path.GetFileName(session.FinalPath), "Phone -> PC", session.TotalSize, "SHA256 Mismatch", actualSha, session.DeviceName);
                throw new InvalidDataException($"Integrity check failed: expected {session.ExpectedSha256}, got {actualSha}.");
            }

            var finalPath = session.FinalPath;
            if (File.Exists(finalPath) && !session.ReplaceExisting)
                finalPath = GenerateUniquePath(finalPath);

            File.Move(session.TempPath, finalPath, overwrite: session.ReplaceExisting);
            var size = new FileInfo(finalPath).Length;

            _db.AddFileTransferHistory(Path.GetFileName(finalPath), "Phone -> PC", size, "Completed", actualSha, session.DeviceName);

            FileReceived?.Invoke(new FileNotifyPayload(
                finalPath,
                Path.GetFileName(finalPath),
                size,
                actualSha,
                session.OpenAfter,
                session.QueueMedia));

            return new UploadCompleteResponse(true, finalPath, actualSha, size);
        }
        finally
        {
            session.Gate.Release();
        }
    }

    public bool CancelUpload(string transferId)
    {
        if (!_uploads.TryRemove(transferId, out var session))
            return false;
        try
        {
            if (File.Exists(session.TempPath))
                File.Delete(session.TempPath);
        }
        catch
        {
            // Ignore cleanup failure
        }
        return true;
    }

    public static async Task<string> ComputeFileSha256Async(string filePath, CancellationToken ct = default)
    {
        await using var fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.Read, 128 * 1024, useAsync: true);
        var hash = await SHA256.HashDataAsync(fs, ct);
        return Convert.ToHexString(hash).ToLowerInvariant();
    }

    public static string SanitizeFileName(string rawName)
    {
        var nameOnly = Path.GetFileName(rawName).Trim();
        if (string.IsNullOrWhiteSpace(nameOnly))
            return $"file_{DateTimeOffset.UtcNow:yyyyMMdd_HHmmss}";

        var invalid = Path.GetInvalidFileNameChars();
        var cleaned = new string(nameOnly.Select(ch => invalid.Contains(ch) ? '_' : ch).ToArray());
        return cleaned.Trim('.', ' ') is { Length: > 0 } res ? res : "nexus_file";
    }

    private static string GenerateUniquePath(string fullPath)
    {
        var dir = Path.GetDirectoryName(fullPath)!;
        var stem = Path.GetFileNameWithoutExtension(fullPath);
        var ext = Path.GetExtension(fullPath);
        int i = 1;
        string candidate;
        do
        {
            candidate = Path.Combine(dir, $"{stem} ({i}){ext}");
            i++;
        } while (File.Exists(candidate));
        return candidate;
    }

    private static string BuildTransferId(string sha256, string finalPath)
    {
        var input = System.Text.Encoding.UTF8.GetBytes($"{sha256}|{finalPath}");
        return Convert.ToHexString(SHA256.HashData(input))[..24].ToLowerInvariant();
    }
}
