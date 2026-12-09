import { describe, it, expect, afterEach } from 'vitest';
import { generateKeyPairSync, sign } from 'node:crypto';
import WebSocket from 'ws';
import { NexusSignalingServer } from '../src/signaling-server/signalingServer.js';

function nextJson(ws: WebSocket): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    const onMsg = (data: WebSocket.RawData) => {
      ws.off('error', onErr);
      resolve(JSON.parse(data.toString('utf8')) as Record<string, unknown>);
    };
    const onErr = (err: Error) => {
      ws.off('message', onMsg);
      reject(err);
    };
    ws.once('message', onMsg);
    ws.once('error', onErr);
  });
}

describe('NexusSignalingServer', () => {
  let server: NexusSignalingServer | null = null;

  afterEach(async () => {
    if (server) {
      await server.close();
      server = null;
    }
  });

  it('pairs via rendezvous code, authenticates via ECDSA challenge, and relays WebRTC offers', async () => {
    server = new NexusSignalingServer({
      port: 0,
      host: '127.0.0.1',
      dbPath: ':memory:',
      pairingTtlSeconds: 120,
      turnHost: '127.0.0.1',
      turnPort: 3478,
      turnSecret: 'test-secret',
      rateLimitMaxPerMin: 120
    });

    const port = await server.waitUntilReady();
    const hostWs = new WebSocket(`ws://127.0.0.1:${port}`);
    const hostChallenge = await nextJson(hostWs);
    expect(hostChallenge.type).toBe('auth.challenge');

    hostWs.send(JSON.stringify({ type: 'host.register', hostId: 'pc-1', hostName: 'MyPC' }));
    const reg = await nextJson(hostWs);
    expect(reg.type).toBe('host.registered');

    hostWs.send(JSON.stringify({ type: 'host.create_pairing_code', certFingerprint: 'sha256:ABC' }));
    const offer = await nextJson(hostWs);
    expect(offer.type).toBe('host.pairing_code');

    const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
    const spkiB64 = (publicKey.export({ type: 'spki', format: 'der' }) as Buffer).toString('base64');

    const clientWs = new WebSocket(`ws://127.0.0.1:${port}`);
    await nextJson(clientWs); // challenge

    clientWs.send(JSON.stringify({
      type: 'client.pair_with_code',
      code: offer.code,
      deviceId: 'phone-1',
      publicKeySpkiB64: spkiB64
    }));
    const pairRes = await nextJson(clientWs);
    expect(pairRes.ok).toBe(true);
    expect(pairRes.hostId).toBe('pc-1');

    // Reconnect and authenticate using ECDSA challenge-response
    clientWs.close();
    const clientWs2 = new WebSocket(`ws://127.0.0.1:${port}`);
    const c2Challenge = await nextJson(clientWs2);
    const sig = sign('SHA256', Buffer.from(String(c2Challenge.nonceB64), 'base64'), privateKey).toString('base64');

    clientWs2.send(JSON.stringify({
      type: 'client.auth_hello',
      hostId: 'pc-1',
      deviceId: 'phone-1',
      nonceSignatureB64: sig
    }));
    const authRes = await nextJson(clientWs2);
    expect(authRes.ok).toBe(true);
    expect(authRes.hostOnline).toBe(true);

    // Relay WebRTC SDP offer from phone to PC
    clientWs2.send(JSON.stringify({ type: 'rtc.offer', sdp: 'v=0...' }));
    const forwarded = await nextJson(hostWs);
    expect(forwarded.type).toBe('rtc.offer');
    expect(forwarded.fromDeviceId).toBe('phone-1');

    hostWs.close();
    clientWs2.close();
  });
});
