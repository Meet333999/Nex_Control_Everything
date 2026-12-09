import { NexusSignalingServer } from './signaling-server/signalingServer.js';

const config = {
  port: Number(process.env.PORT ?? 8443),
  host: process.env.HOST ?? '0.0.0.0',
  dbPath: process.env.DB_PATH ?? './data/nexus-signaling.db',
  pairingTtlSeconds: Number(process.env.PAIRING_TTL_SECONDS ?? 120),
  turnHost: process.env.TURN_HOST ?? 'stun.l.google.com',
  turnPort: Number(process.env.TURN_PORT ?? 19302),
  turnSecret: process.env.TURN_SECRET ?? '',
  rateLimitMaxPerMin: Number(process.env.RATE_LIMIT_MAX_PER_MIN ?? 120)
};

const server = new NexusSignalingServer(config);
console.log(`[NEXUS SIGNALING] Listening on ws://${config.host}:${server.getAddressPort()}`);

const shutdown = async () => {
  await server.close();
  process.exit(0);
};
process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
