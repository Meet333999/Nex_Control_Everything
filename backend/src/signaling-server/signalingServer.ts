import { createHmac } from 'node:crypto';
import { WebSocketServer, WebSocket } from 'ws';
import type { IncomingMessage } from 'node:http';
import { generateChallengeNonce, verifyEcdsaSpkiSignature } from '../authentication/deviceAuth.js';
import { PairingRendezvousStore } from '../device-pairing/pairingStore.js';
import { SessionRepository, SlidingWindowRateLimiter } from '../session-management/sessionStore.js';

export interface SignalingConfig {
  port: number;
  host: string;
  dbPath: string;
  pairingTtlSeconds: number;
  turnHost: string;
  turnPort: number;
  turnSecret: string;
  rateLimitMaxPerMin: number;
}

interface PeerState {
  ws: WebSocket;
  role: 'host' | 'client' | 'unauthenticated';
  hostId?: string;
  hostName?: string;
  deviceId?: string;
  pendingNonce?: string;
  targetHostId?: string;
}

export class NexusSignalingServer {
  private readonly wss: WebSocketServer;
  private readonly hosts = new Map<string, PeerState>();
  private readonly clients = new Map<string, PeerState>();
  private readonly pairing: PairingRendezvousStore;
  private readonly repo: SessionRepository;
  private readonly limiter: SlidingWindowRateLimiter;

  constructor(private readonly config: SignalingConfig) {
    this.pairing = new PairingRendezvousStore(config.pairingTtlSeconds);
    this.repo = new SessionRepository(config.dbPath);
    this.limiter = new SlidingWindowRateLimiter(config.rateLimitMaxPerMin);

    this.wss = new WebSocketServer({
      host: config.host,
      port: config.port,
      maxPayload: 2 * 1024 * 1024
    });

    this.wss.on('connection', (ws, req) => this.handleConnection(ws, req));
  }

  getAddressPort(): number {
    const addr = this.wss.address();
    return typeof addr === 'object' && addr ? addr.port : this.config.port;
  }

  waitUntilReady(): Promise<number> {
    return new Promise((resolve, reject) => {
      const addr = this.wss.address();
      if (typeof addr === 'object' && addr && addr.port > 0) {
        resolve(addr.port);
        return;
      }
      this.wss.once('listening', () => resolve(this.getAddressPort()));
      this.wss.once('error', reject);
    });
  }

  private handleConnection(ws: WebSocket, req: IncomingMessage): void {
    const ip = req.socket.remoteAddress ?? 'unknown';
    const state: PeerState = { ws, role: 'unauthenticated', pendingNonce: generateChallengeNonce() };

    this.send(ws, { type: 'auth.challenge', nonceB64: state.pendingNonce });

    ws.on('message', (raw) => {
      if (!this.limiter.allow(ip)) {
        this.send(ws, { type: 'error', code: 'RATE_LIMITED', message: 'Too many signaling messages.' });
        return;
      }

      let msg: Record<string, unknown>;
      try {
        msg = JSON.parse(raw.toString('utf8')) as Record<string, unknown>;
      } catch {
        this.send(ws, { type: 'error', code: 'BAD_JSON', message: 'Malformed JSON.' });
        return;
      }

      this.handleMessage(state, msg);
    });

    ws.on('close', () => {
      if (state.role === 'host' && state.hostId) {
        if (this.hosts.get(state.hostId)?.ws === ws) {
          this.hosts.delete(state.hostId);
        }
      } else if (state.role === 'client' && state.deviceId) {
        if (this.clients.get(state.deviceId)?.ws === ws) {
          this.clients.delete(state.deviceId);
        }
      }
    });
  }

  private handleMessage(state: PeerState, msg: Record<string, unknown>): void {
    const type = String(msg.type ?? '');

    if (type === 'host.register') {
      const hostId = String(msg.hostId ?? '');
      const hostName = String(msg.hostName ?? 'Windows Host');
      if (!hostId) return;

      state.role = 'host';
      state.hostId = hostId;
      state.hostName = hostName;
      this.hosts.set(hostId, state);
      this.send(state.ws, {
        type: 'host.registered',
        hostId,
        iceServers: this.buildIceCredentials(hostId)
      });
      return;
    }

    if (type === 'host.create_pairing_code' && state.role === 'host' && state.hostId) {
      const certFp = String(msg.certFingerprint ?? '');
      const offer = this.pairing.createOffer(state.hostId, state.hostName ?? 'Host', certFp);
      this.send(state.ws, { type: 'host.pairing_code', ...offer });
      return;
    }

    if (type === 'client.pair_with_code') {
      const code = String(msg.code ?? '');
      const deviceId = String(msg.deviceId ?? '');
      const publicKeySpkiB64 = String(msg.publicKeySpkiB64 ?? '');
      if (!code || !deviceId || !publicKeySpkiB64) {
        this.send(state.ws, { type: 'error', code: 'INVALID_PAIR', message: 'Missing fields.' });
        return;
      }

      const offer = this.pairing.consumeOffer(code);
      if (!offer) {
        this.send(state.ws, { type: 'client.pair_result', ok: false, reason: 'Invalid or expired pairing code.' });
        return;
      }

      this.repo.upsertLink({
        hostId: offer.hostId,
        deviceId,
        devicePublicKeySpkiB64: publicKeySpkiB64,
        createdAtMs: Date.now()
      });

      state.role = 'client';
      state.deviceId = deviceId;
      state.targetHostId = offer.hostId;
      this.clients.set(deviceId, state);

      this.send(state.ws, {
        type: 'client.pair_result',
        ok: true,
        hostId: offer.hostId,
        hostName: offer.hostName,
        certFingerprint: offer.certFingerprint,
        iceServers: this.buildIceCredentials(deviceId)
      });
      return;
    }

    if (type === 'client.auth_hello') {
      const hostId = String(msg.hostId ?? '');
      const deviceId = String(msg.deviceId ?? '');
      const signatureB64 = String(msg.nonceSignatureB64 ?? '');
      const link = this.repo.getLink(hostId, deviceId);

      if (!link || !state.pendingNonce || !verifyEcdsaSpkiSignature(link.devicePublicKeySpkiB64, state.pendingNonce, signatureB64)) {
        this.send(state.ws, { type: 'client.auth_result', ok: false, reason: 'Authentication failed.' });
        return;
      }

      state.role = 'client';
      state.deviceId = deviceId;
      state.targetHostId = hostId;
      this.clients.set(deviceId, state);

      const hostPeer = this.hosts.get(hostId);
      this.send(state.ws, {
        type: 'client.auth_result',
        ok: true,
        hostOnline: Boolean(hostPeer),
        iceServers: this.buildIceCredentials(deviceId)
      });
      return;
    }

    // Forward WebRTC SDP / ICE / encrypted relay frames strictly between authenticated paired peers
    if (type === 'rtc.offer' || type === 'rtc.answer' || type === 'rtc.ice' || type === 'relay.envelope') {
      if (state.role === 'client' && state.targetHostId && state.deviceId) {
        const host = this.hosts.get(state.targetHostId);
        if (!host) {
          this.send(state.ws, { type: 'error', code: 'HOST_OFFLINE', message: 'Target host is offline.' });
          return;
        }
        this.send(host.ws, { ...msg, fromDeviceId: state.deviceId });
      } else if (state.role === 'host' && state.hostId) {
        const toDeviceId = String(msg.toDeviceId ?? '');
        const client = this.clients.get(toDeviceId);
        if (client && client.targetHostId === state.hostId) {
          this.send(client.ws, { ...msg, fromHostId: state.hostId });
        }
      }
    }
  }

  private buildIceCredentials(peerId: string): Array<Record<string, unknown>> {
    const servers: Array<Record<string, unknown>> = [
      { urls: [`stun:${this.config.turnHost}:${this.config.turnPort}`] }
    ];
    if (this.config.turnSecret) {
      const expiry = Math.floor(Date.now() / 1000) + 3600;
      const username = `${expiry}:${peerId}`;
      const credential = createHmac('sha1', this.config.turnSecret).update(username).digest('base64');
      servers.push({
        urls: [`turn:${this.config.turnHost}:${this.config.turnPort}`],
        username,
        credential
      });
    }
    return servers;
  }

  private send(ws: WebSocket, payload: unknown): void {
    if (ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(payload));
    }
  }

  async close(): Promise<void> {
    await new Promise<void>((resolve) => this.wss.close(() => resolve()));
    this.repo.close();
  }
}
