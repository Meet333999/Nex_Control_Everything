# NEXUS REMOTE — Communication Protocol (v1)

## 1. Transport Layer Overview

| Channel | Transport | Port | Purpose |
| :--- | :--- | :--- | :--- |
| **LAN Discovery** | UDP Multicast (`239.255.77.77`) + Subnet Broadcast | `48777` | PC presence beacons and probe responses |
| **Control & Signaling** | WebSocket over TLS 1.3 (`wss://`) | `48778` | Authentication, commands, WebRTC SDP/ICE, binary fallback |
| **UDP Input Fast-Path** | AES-256-GCM Encrypted UDP | `48779` | Sub-millisecond mouse, keyboard, and gamepad frames (auto-probed, falls back to WSS) |
| **File Transfer** | HTTPS (`https://`, TLS 1.3) | `48778` | Directory listing, chunked resumable upload/download, SHA-256 verification |
| **Media Streaming** | WebRTC (DTLS-SRTP) / WSS Binary Frame Channel | Ephemeral UDP / `48778` | Real-time PC-to-Phone and Phone-to-PC video streams |

---

## 2. Discovery Packet (UDP JSON, Port 48777)

Android sends a `NEXUS_PROBE` or listens for periodic `NEXUS_BEACON` broadcasts (every 2.5s when discovery is enabled):

```json
{
  "proto": 1,
  "type": "NEXUS_BEACON",
  "hostId": "pc-uuid-v4",
  "hostName": "WORKSTATION-01",
  "osVersion": "Windows 11 24H2",
  "wsPort": 48778,
  "certFingerprint": "sha256:AB12CD...",
  "pairingRequired": true,
  "capabilities": ["input", "screen", "files", "tv", "gamepad"]
}
```

---

## 3. Control Envelope (WebSocket Text / Binary)

### 3.1 Text Messages (JSON)
All control and signaling messages share a versioned envelope:

```json
{
  "v": 1,
  "id": "msg-uuid",
  "type": "auth.hello",
  "ts": 1733640000000,
  "payload": {}
}
```

#### Key Message Types
- **Authentication & Pairing**:
  - `auth.pair_request` `{ deviceId, deviceName, publicKeySpkiB64, pairingToken, requestedPermissions }`
  - `auth.pair_result` `{ approved, sessionToken, expiresAt, grantedPermissions, reason }`
  - `auth.hello` `{ deviceId, nonceSignatureB64, clientVersion }`
  - `auth.challenge` `{ nonceB64 }`
  - `auth.welcome` `{ sessionId, hostName, permissions, serverCapabilities }`
- **Session & Keepalive**:
  - `sys.ping` / `sys.pong` `{ clientTs, serverTs }`
  - `sys.permissions_updated` `{ permissions }`
  - `sys.disconnect` `{ reason }`
- **Media & TV Control**:
  - `media.command` `{ action: "play"|"pause"|"play_pause"|"stop"|"next"|"prev"|"vol_up"|"vol_down"|"mute"|"seek"|"fullscreen", value?: number }`
  - `media.state` `{ title, artist, isPlaying, volume, muted, positionSec, durationSec }`
  - `tv.remote` `{ key: "up"|"down"|"left"|"right"|"ok"|"back"|"home"|"menu" }`
  - `tv.video_control` `{ action: "play"|"pause"|"stop"|"next"|"prev"|"seek"|"volume"|"fullscreen", value?: number, itemId?: string }`
  - `tv.link_send` `{ url, title? }` -> PC validates `http://` or `https://` only and adds to history / prompts open
- **Clipboard**:
  - `clipboard.push` `{ text }` (sent only after explicit user tap on phone; subject to PC Keyboard/Clipboard permission)
- **WebRTC Signaling**:
  - `rtc.offer` / `rtc.answer` / `rtc.ice` `{ streamId, direction: "pc_to_phone"|"phone_to_pc", sdp?, candidate? }`
  - `stream.control` `{ direction, action: "start"|"pause"|"resume"|"stop"|"quality", preset: "LOW"|"BALANCED"|"HIGH"|"AUTO", width?, height?, fps?, bitrateKbps? }`
- **File Conflict / Notification**:
  - `file.notify` `{ path, size, sha256, openAfter, queueMedia }`

### 3.2 High-Frequency Binary Frames (Low-Latency Fast Path)
To eliminate JSON allocation/parsing overhead for 120 Hz mouse, gamepad, and fallback video frames, binary WebSocket frames use a compact little-endian header:

| Offset | Size | Field | Description |
| :--- | :--- | :--- | :--- |
| `0` | `1` byte | `Version` | `0x01` |
| `1` | `1` byte | `FrameType` | `0x01`=MouseDelta, `0x02`=MouseButton, `0x03`=MouseScroll, `0x04`=MouseAbsTouch, `0x05`=KeyEvent, `0x06`=GamepadState, `0x10`=VideoFramePcToPhone, `0x11`=VideoFramePhoneToPc |
| `2` | `2` bytes | `Flags` | Type-specific flags (e.g., key down/up, modifier mask, video keyframe) |
| `4` | `N` bytes | `Payload` | Fixed-width structs for input (`8–24` bytes) or `[4B width, 4B height, 4B seq, JPEG/H264 bytes]` |

#### Binary Payloads
- **MouseDelta (`0x01`, 8 bytes total)**: `int16 dx`, `int16 dy` (batched sub-pixel scaled deltas)
- **MouseButton (`0x02`, 6 bytes total)**: `uint8 button` (`1`=Left, `2`=Right, `3`=Middle), `uint8 action` (`1`=Down, `2`=Up, `3`=Click, `4`=DoubleClick)
- **MouseScroll (`0x03`, 8 bytes total)**: `int16 deltaX`, `int16 deltaY`
- **MouseAbsTouch (`0x04`, 10 bytes total)**: `uint16 normX` (`0..65535`), `uint16 normY` (`0..65535`), `uint8 action` (`0`=Move, `1`=Down, `2`=Up, `3`=RightClick)
- **KeyEvent (`0x05`, 10 bytes total)**: `uint16 vkCode`, `uint16 modifiers` (`1`=Ctrl, `2`=Shift, `4`=Alt, `8`=Win), `uint8 action` (`1`=Down, `2`=Up, `3`=Tap), `uint8 reserved`, plus optional UTF-8 rune if `Flags & 0x01`
- **GamepadState (`0x06`, 20 bytes total)**: `uint16 buttonsMask`, `int16 lx`, `int16 ly`, `int16 rx`, `int16 ry`, `uint8 lt`, `uint8 rt`, `uint32 seq`

---

## 4. File Transfer HTTPS Endpoints (`https://<host>:48778/api/v1/files`)

Every request must carry `Authorization: Bearer <sessionToken>` and `X-Nexus-Device: <deviceId>`:

- `GET /roots` — List user-configured allowed PC root folders (and drives if explicitly enabled).
- `GET /list?rootId=<id>&path=<rel>&q=<search>` — Browse or search within allowed roots.
- `GET /download?rootId=<id>&path=<rel>` — Supports standard HTTP `Range: bytes=<start>-` for pause/resume; returns `X-Content-Sha256`.
- `POST /upload/init` — `{ fileName, totalSize, sha256, targetRootId, relativeDir, conflictPolicy: "ask"|"replace"|"rename"|"skip", openAfter, queueMedia }` -> returns `{ transferId, resumeOffset, status }`.
- `PUT /upload/chunk?transferId=<id>&offset=<n>` — Streams raw chunk (`application/octet-stream`) directly to `.nexuspart` file on disk.
- `POST /upload/complete?transferId=<id>` — Verifies SHA-256 of assembled file and atomically renames `.nexuspart` to final filename.
- `DELETE /upload?transferId=<id>` — Cancels transfer and cleans up `.nexuspart`.
