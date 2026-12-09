using System.Text.Json;
using Microsoft.Data.Sqlite;
using NexusRemote.Core;

namespace NexusRemote.Settings;

public sealed class NexusDatabase : IDisposable
{
    private readonly string _connectionString;
    private readonly object _gate = new();

    public NexusDatabase(string dbPath)
    {
        var dir = Path.GetDirectoryName(dbPath);
        if (!string.IsNullOrEmpty(dir))
            Directory.CreateDirectory(dir);

        _connectionString = new SqliteConnectionStringBuilder
        {
            DataSource = dbPath,
            Mode = SqliteOpenMode.ReadWriteCreate,
            Cache = SqliteCacheMode.Shared
        }.ToString();

        InitializeSchema();
        SeedDefaultAllowedFolders();
    }

    private SqliteConnection Open()
    {
        var conn = new SqliteConnection(_connectionString);
        conn.Open();
        return conn;
    }

    private void InitializeSchema()
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                PRAGMA journal_mode=WAL;
                CREATE TABLE IF NOT EXISTS trusted_devices (
                    device_id TEXT PRIMARY KEY,
                    device_name TEXT NOT NULL,
                    public_key_spki TEXT NOT NULL,
                    permissions_json TEXT NOT NULL,
                    paired_at TEXT NOT NULL,
                    last_seen TEXT NOT NULL,
                    is_revoked INTEGER NOT NULL DEFAULT 0
                );
                CREATE TABLE IF NOT EXISTS allowed_folders (
                    id TEXT PRIMARY KEY,
                    display_name TEXT NOT NULL,
                    full_path TEXT NOT NULL UNIQUE,
                    read_only INTEGER NOT NULL DEFAULT 0
                );
                CREATE TABLE IF NOT EXISTS session_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    device_id TEXT NOT NULL,
                    device_name TEXT NOT NULL,
                    remote_endpoint TEXT NOT NULL,
                    connected_at TEXT NOT NULL,
                    disconnected_at TEXT,
                    disconnect_reason TEXT
                );
                CREATE TABLE IF NOT EXISTS link_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    url TEXT NOT NULL,
                    title TEXT,
                    sender_device_name TEXT NOT NULL,
                    received_at TEXT NOT NULL,
                    opened INTEGER NOT NULL DEFAULT 0,
                    blocked INTEGER NOT NULL DEFAULT 0
                );
                CREATE TABLE IF NOT EXISTS file_transfer_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    file_name TEXT NOT NULL,
                    direction TEXT NOT NULL,
                    total_bytes INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    sha256 TEXT NOT NULL,
                    device_name TEXT NOT NULL,
                    timestamp_utc TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS app_settings (
                    key TEXT PRIMARY KEY,
                    value_json TEXT NOT NULL
                );
                """;
            cmd.ExecuteNonQuery();
        }
    }

    private void SeedDefaultAllowedFolders()
    {
        if (GetAllowedFolders().Count > 0) return;

        var candidates = new (string Id, string Name, Environment.SpecialFolder Folder)[]
        {
            ("downloads", "Downloads", Environment.SpecialFolder.UserProfile),
            ("documents", "Documents", Environment.SpecialFolder.MyDocuments),
            ("videos", "Videos", Environment.SpecialFolder.MyVideos),
            ("pictures", "Pictures", Environment.SpecialFolder.MyPictures)
        };

        foreach (var (id, name, folder) in candidates)
        {
            var path = folder == Environment.SpecialFolder.UserProfile
                ? Path.Combine(Environment.GetFolderPath(folder), "Downloads")
                : Environment.GetFolderPath(folder);

            if (!string.IsNullOrWhiteSpace(path) && Directory.Exists(path))
            {
                UpsertAllowedFolder(new AllowedFolderRecord(id, name, Path.GetFullPath(path), false));
            }
        }
    }

    public List<TrustedDeviceRecord> GetTrustedDevices(bool includeRevoked = false)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = includeRevoked
                ? "SELECT device_id, device_name, public_key_spki, permissions_json, paired_at, last_seen, is_revoked FROM trusted_devices ORDER BY last_seen DESC"
                : "SELECT device_id, device_name, public_key_spki, permissions_json, paired_at, last_seen, is_revoked FROM trusted_devices WHERE is_revoked = 0 ORDER BY last_seen DESC";

            var result = new List<TrustedDeviceRecord>();
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                var perms = JsonSerializer.Deserialize<DevicePermissions>(reader.GetString(3), NexusJson.Options) ?? DevicePermissions.AllEnabled;
                result.Add(new TrustedDeviceRecord(
                    reader.GetString(0),
                    reader.GetString(1),
                    reader.GetString(2),
                    perms,
                    DateTimeOffset.Parse(reader.GetString(4)),
                    DateTimeOffset.Parse(reader.GetString(5)),
                    reader.GetInt32(6) != 0));
            }
            return result;
        }
    }

    public TrustedDeviceRecord? GetTrustedDevice(string deviceId)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT device_id, device_name, public_key_spki, permissions_json, paired_at, last_seen, is_revoked FROM trusted_devices WHERE device_id = $id";
            cmd.Parameters.AddWithValue("$id", deviceId);
            using var reader = cmd.ExecuteReader();
            if (!reader.Read()) return null;
            var perms = JsonSerializer.Deserialize<DevicePermissions>(reader.GetString(3), NexusJson.Options) ?? DevicePermissions.AllEnabled;
            return new TrustedDeviceRecord(
                reader.GetString(0),
                reader.GetString(1),
                reader.GetString(2),
                perms,
                DateTimeOffset.Parse(reader.GetString(4)),
                DateTimeOffset.Parse(reader.GetString(5)),
                reader.GetInt32(6) != 0);
        }
    }

    public void UpsertTrustedDevice(TrustedDeviceRecord device)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                INSERT INTO trusted_devices (device_id, device_name, public_key_spki, permissions_json, paired_at, last_seen, is_revoked)
                VALUES ($id, $name, $pk, $perms, $paired, $seen, $revoked)
                ON CONFLICT(device_id) DO UPDATE SET
                    device_name = excluded.device_name,
                    public_key_spki = excluded.public_key_spki,
                    permissions_json = excluded.permissions_json,
                    last_seen = excluded.last_seen,
                    is_revoked = excluded.is_revoked
                """;
            cmd.Parameters.AddWithValue("$id", device.DeviceId);
            cmd.Parameters.AddWithValue("$name", device.DeviceName);
            cmd.Parameters.AddWithValue("$pk", device.PublicKeySpkiB64);
            cmd.Parameters.AddWithValue("$perms", JsonSerializer.Serialize(device.Permissions, NexusJson.Options));
            cmd.Parameters.AddWithValue("$paired", device.PairedAtUtc.ToString("O"));
            cmd.Parameters.AddWithValue("$seen", device.LastSeenUtc.ToString("O"));
            cmd.Parameters.AddWithValue("$revoked", device.IsRevoked ? 1 : 0);
            cmd.ExecuteNonQuery();
        }
    }

    public void UpdateDevicePermissions(string deviceId, DevicePermissions permissions)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "UPDATE trusted_devices SET permissions_json = $perms WHERE device_id = $id";
            cmd.Parameters.AddWithValue("$perms", JsonSerializer.Serialize(permissions, NexusJson.Options));
            cmd.Parameters.AddWithValue("$id", deviceId);
            cmd.ExecuteNonQuery();
        }
    }

    public void RevokeTrustedDevice(string deviceId)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "UPDATE trusted_devices SET is_revoked = 1 WHERE device_id = $id";
            cmd.Parameters.AddWithValue("$id", deviceId);
            cmd.ExecuteNonQuery();
        }
    }

    public List<AllowedFolderRecord> GetAllowedFolders()
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT id, display_name, full_path, read_only FROM allowed_folders ORDER BY display_name";
            var list = new List<AllowedFolderRecord>();
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                list.Add(new AllowedFolderRecord(
                    reader.GetString(0),
                    reader.GetString(1),
                    reader.GetString(2),
                    reader.GetInt32(3) != 0));
            }
            return list;
        }
    }

    public void UpsertAllowedFolder(AllowedFolderRecord folder)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                INSERT INTO allowed_folders (id, display_name, full_path, read_only)
                VALUES ($id, $name, $path, $ro)
                ON CONFLICT(id) DO UPDATE SET
                    display_name = excluded.display_name,
                    full_path = excluded.full_path,
                    read_only = excluded.read_only
                """;
            cmd.Parameters.AddWithValue("$id", folder.Id);
            cmd.Parameters.AddWithValue("$name", folder.DisplayName);
            cmd.Parameters.AddWithValue("$path", Path.GetFullPath(folder.FullPath));
            cmd.Parameters.AddWithValue("$ro", folder.ReadOnly ? 1 : 0);
            cmd.ExecuteNonQuery();
        }
    }

    public void RemoveAllowedFolder(string folderId)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "DELETE FROM allowed_folders WHERE id = $id";
            cmd.Parameters.AddWithValue("$id", folderId);
            cmd.ExecuteNonQuery();
        }
    }

    public long AddSessionStart(string deviceId, string deviceName, string remoteEndpoint)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                INSERT INTO session_history (device_id, device_name, remote_endpoint, connected_at)
                VALUES ($id, $name, $ep, $at);
                SELECT last_insert_rowid();
                """;
            cmd.Parameters.AddWithValue("$id", deviceId);
            cmd.Parameters.AddWithValue("$name", deviceName);
            cmd.Parameters.AddWithValue("$ep", remoteEndpoint);
            cmd.Parameters.AddWithValue("$at", DateTimeOffset.UtcNow.ToString("O"));
            return Convert.ToInt64(cmd.ExecuteScalar());
        }
    }

    public void EndSession(long sessionRowId, string reason)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "UPDATE session_history SET disconnected_at = $at, disconnect_reason = $reason WHERE id = $id";
            cmd.Parameters.AddWithValue("$at", DateTimeOffset.UtcNow.ToString("O"));
            cmd.Parameters.AddWithValue("$reason", reason);
            cmd.Parameters.AddWithValue("$id", sessionRowId);
            cmd.ExecuteNonQuery();
        }
    }

    public List<SessionHistoryRecord> GetRecentSessions(int limit = 50)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT id, device_id, device_name, remote_endpoint, connected_at, disconnected_at, disconnect_reason FROM session_history ORDER BY id DESC LIMIT $limit";
            cmd.Parameters.AddWithValue("$limit", limit);
            var list = new List<SessionHistoryRecord>();
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                list.Add(new SessionHistoryRecord(
                    reader.GetInt64(0),
                    reader.GetString(1),
                    reader.GetString(2),
                    reader.GetString(3),
                    DateTimeOffset.Parse(reader.GetString(4)),
                    reader.IsDBNull(5) ? null : DateTimeOffset.Parse(reader.GetString(5)),
                    reader.IsDBNull(6) ? null : reader.GetString(6)));
            }
            return list;
        }
    }

    public void AddLinkHistory(string url, string? title, string senderDeviceName, bool opened, bool blocked)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                INSERT INTO link_history (url, title, sender_device_name, received_at, opened, blocked)
                VALUES ($url, $title, $sender, $at, $opened, $blocked)
                """;
            cmd.Parameters.AddWithValue("$url", url);
            cmd.Parameters.AddWithValue("$title", (object?)title ?? DBNull.Value);
            cmd.Parameters.AddWithValue("$sender", senderDeviceName);
            cmd.Parameters.AddWithValue("$at", DateTimeOffset.UtcNow.ToString("O"));
            cmd.Parameters.AddWithValue("$opened", opened ? 1 : 0);
            cmd.Parameters.AddWithValue("$blocked", blocked ? 1 : 0);
            cmd.ExecuteNonQuery();
        }
    }

    public List<LinkHistoryRecord> GetLinkHistory(int limit = 50)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT id, url, title, sender_device_name, received_at, opened, blocked FROM link_history ORDER BY id DESC LIMIT $limit";
            cmd.Parameters.AddWithValue("$limit", limit);
            var list = new List<LinkHistoryRecord>();
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                list.Add(new LinkHistoryRecord(
                    reader.GetInt64(0),
                    reader.GetString(1),
                    reader.IsDBNull(2) ? null : reader.GetString(2),
                    reader.GetString(3),
                    DateTimeOffset.Parse(reader.GetString(4)),
                    reader.GetInt32(5) != 0,
                    reader.GetInt32(6) != 0));
            }
            return list;
        }
    }

    public void AddFileTransferHistory(string fileName, string direction, long totalBytes, string status, string sha256, string deviceName)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                INSERT INTO file_transfer_history (file_name, direction, total_bytes, status, sha256, device_name, timestamp_utc)
                VALUES ($fn, $dir, $bytes, $st, $sha, $dev, $ts)
                """;
            cmd.Parameters.AddWithValue("$fn", fileName);
            cmd.Parameters.AddWithValue("$dir", direction);
            cmd.Parameters.AddWithValue("$bytes", totalBytes);
            cmd.Parameters.AddWithValue("$st", status);
            cmd.Parameters.AddWithValue("$sha", sha256);
            cmd.Parameters.AddWithValue("$dev", deviceName);
            cmd.Parameters.AddWithValue("$ts", DateTimeOffset.UtcNow.ToString("O"));
            cmd.ExecuteNonQuery();
        }
    }

    public List<FileTransferHistoryRecord> GetFileTransferHistory(int limit = 50)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT id, file_name, direction, total_bytes, status, sha256, device_name, timestamp_utc FROM file_transfer_history ORDER BY id DESC LIMIT $limit";
            cmd.Parameters.AddWithValue("$limit", limit);
            var list = new List<FileTransferHistoryRecord>();
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                list.Add(new FileTransferHistoryRecord(
                    reader.GetInt64(0),
                    reader.GetString(1),
                    reader.GetString(2),
                    reader.GetInt64(3),
                    reader.GetString(4),
                    reader.GetString(5),
                    reader.GetString(6),
                    DateTimeOffset.Parse(reader.GetString(7))));
            }
            return list;
        }
    }

    public HostSettings LoadSettings()
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT value_json FROM app_settings WHERE key = 'host_settings'";
            var raw = cmd.ExecuteScalar() as string;
            if (string.IsNullOrWhiteSpace(raw)) return new HostSettings();
            return JsonSerializer.Deserialize<HostSettings>(raw, NexusJson.Options) ?? new HostSettings();
        }
    }

    public void SaveSettings(HostSettings settings)
    {
        lock (_gate)
        {
            using var conn = Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                INSERT INTO app_settings (key, value_json)
                VALUES ('host_settings', $val)
                ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json
                """;
            cmd.Parameters.AddWithValue("$val", JsonSerializer.Serialize(settings, NexusJson.Options));
            cmd.ExecuteNonQuery();
        }
    }

    public void Dispose()
    {
        SqliteConnection.ClearAllPools();
    }
}
