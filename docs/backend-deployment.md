# Backend Deployment Guide (Optional Remote Internet Connectivity)

NEXUS REMOTE **does not require** this backend for local Wi-Fi usage. Deploy it only when you want to connect across different networks over the internet.

## Components

- **Signaling & Relay Service** (`backend/`): Node.js 22 + TypeScript WebSocket signaling server with ECDSA challenge-response device auth, 120s pairing codes, and optional end-to-end-encrypted relay fallback.
- **Coturn STUN/TURN Server**: Configured in `docker-compose.yml` for NAT traversal.

## Environment Variables

Copy `backend/.env.example` to `backend/.env`:

```env
PORT=8443
HOST=0.0.0.0
DB_PATH=/data/nexus-signaling.db
PAIRING_TTL_SECONDS=120
TURN_HOST=your.domain.com
TURN_PORT=3478
TURN_SECRET=change-this-to-a-strong-random-secret
RATE_LIMIT_MAX_PER_MIN=120
```

## Docker Deployment

```bash
cd backend
cp .env.example .env
# Edit .env with your domain and TURN_SECRET
docker compose up -d --build
```

Place Caddy, Nginx, or Traefik with TLS 1.3 in front of port `8443` for `wss://signaling.yourdomain.com`.

## Privacy Guarantee

- No user accounts or passwords are created.
- No files, clipboard contents, keystrokes, or screen video frames are stored or logged on the server.
- Only public device keys, ephemeral presence sockets, and temporary 120-second pairing codes exist in memory/SQLite.
