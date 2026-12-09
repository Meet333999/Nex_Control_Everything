import Database from 'better-sqlite3';
import { mkdirSync } from 'node:fs';
import { dirname } from 'node:path';

export interface TrustedLink {
  hostId: string;
  deviceId: string;
  devicePublicKeySpkiB64: string;
  createdAtMs: number;
}

export class SessionRepository {
  private readonly db: Database.Database;

  constructor(dbPath: string) {
    if (dbPath !== ':memory:') {
      mkdirSync(dirname(dbPath), { recursive: true });
    }
    this.db = new Database(dbPath);
    this.db.pragma('journal_mode = WAL');
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS paired_links (
        host_id TEXT NOT NULL,
        device_id TEXT NOT NULL,
        device_public_key TEXT NOT NULL,
        created_at INTEGER NOT NULL,
        PRIMARY KEY (host_id, device_id)
      );
    `);
  }

  upsertLink(link: TrustedLink): void {
    this.db
      .prepare(
        `INSERT INTO paired_links (host_id, device_id, device_public_key, created_at)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(host_id, device_id) DO UPDATE SET device_public_key = excluded.device_public_key`
      )
      .run(link.hostId, link.deviceId, link.devicePublicKeySpkiB64, link.createdAtMs);
  }

  getLink(hostId: string, deviceId: string): TrustedLink | null {
    const row = this.db
      .prepare('SELECT host_id, device_id, device_public_key, created_at FROM paired_links WHERE host_id = ? AND device_id = ?')
      .get(hostId, deviceId) as
      | { host_id: string; device_id: string; device_public_key: string; created_at: number }
      | undefined;

    if (!row) return null;
    return {
      hostId: row.host_id,
      deviceId: row.device_id,
      devicePublicKeySpkiB64: row.device_public_key,
      createdAtMs: row.created_at
    };
  }

  removeLink(hostId: string, deviceId: string): void {
    this.db.prepare('DELETE FROM paired_links WHERE host_id = ? AND device_id = ?').run(hostId, deviceId);
  }

  close(): void {
    this.db.close();
  }
}

export class SlidingWindowRateLimiter {
  private readonly hits = new Map<string, number[]>();

  constructor(private readonly maxPerMinute: number) {}

  allow(key: string): boolean {
    const now = Date.now();
    const cutoff = now - 60_000;
    const arr = (this.hits.get(key) ?? []).filter((t) => t > cutoff);
    if (arr.length >= this.maxPerMinute) {
      this.hits.set(key, arr);
      return false;
    }
    arr.push(now);
    this.hits.set(key, arr);
    return true;
  }
}
