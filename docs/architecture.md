# NEXUS REMOTE — System Architecture

## 1. Functional Baseline (Analyzed from Reference Ecosystem)

Inspection of the reference application (`com.monect.portable` v9.1.4) and feature matrix establishes the core user workflows:
1. **Zero-Friction Connection**: Automatic LAN discovery, quick QR pairing, persistent connection indicator, automatic reconnect.
2. **Input & Productivity**: Precision multi-touch trackpad, full QWERTY/Numeric/Function keyboards, clipboard sharing, media & presentation controls.
3. **Display Bridging**: Real-time PC-to-Phone remote desktop with touch-to-mouse interaction, and Phone-to-PC screen projection via Android `MediaProjection`.
4. **File & Media Sharing**: Bidirectional file explorer, bulk transfers, video casting to PC player, and link sharing.
5. **Living Room & Gaming**: Dedicated TV Mode (D-pad remote, touchpad, cast video/files/links) and customizable virtual game controller layouts.

**What NEXUS REMOTE Eliminates**: All advertising SDKs (`AD_ID`, `AudienceNetwork`), in-app billing paywalls, forced cloud logins, and unnecessary background services.

---

## 2. High-Level Topology

```
+-----------------------------------+          LAN (Default, No Internet Needed)          +-----------------------------------+
|         Android Client            | <======= UDP Multicast 239.255.77.77:48777 =======> |        Windows Desktop Host       |
|  Kotlin / Jetpack Compose / M3    | <======= WSS + HTTPS (TLS 1.3) :48778 ============> |     .NET 10 / WPF / Kestrel       |
|  WebRTC / MediaCodec / Keystore   | <======= WebRTC Media (ICE/DTLS/SRTP) ============> |  WGC / SendInput / ViGEm / DPAPI  |
+-----------------------------------+                                                     +-----------------------------------+
                 ^                                                                                         ^
                 |                              Optional Remote Internet Mode                              |
                 +--------------------> [ Node.js TypeScript Signaling + Coturn ] <------------------------+
```

---

## 3. Module Architecture

### 3.1 Android Modules (`android/`)
| Module | Responsibility |
| :--- | :--- |
| `app` | Entry point, navigation shell (Home, Controls, Transfer, TV Mode, Settings), DI container, foreground services |
| `core-ui` | Dark-first Material 3 theme, design tokens, reusable cards, status pills, empty/loading/error components |
| `core-security` | Android Keystore EC P-256 identity, ECDH session secret derivation, AES-256-GCM, TLS cert pinning, QR payload validation |
| `core-storage` | Room database (trusted PCs, transfer history, link history, gamepad profiles) & DataStore preferences |
| `core-network` | WebSocket client (Protocol v1), input event batcher, HTTPS chunked file client, WebRTC peer manager, reconnect state machine |
| `device-discovery` | UDP multicast listener, manual host probe, CameraX/ZXing QR scanner |
| `remote-control` | Trackpad gesture engine, QWERTY/Numeric/Function keyboard, clipboard confirmation, media transport UI |
| `screen-mirroring` | PC-to-Phone remote desktop surface (zoom, pan, touch-to-mouse, adaptive quality) & Phone-to-PC `MediaProjection` streamer |
| `file-transfer` | SAF local file picker/categorizer, remote Windows browser, chunked upload/download queue, conflict UI |
| `tv-mode` | One-handed / landscape TV dashboard (Touchpad, D-pad Remote, Screen Mirror, Video Cast, Send Files, Send Links, Media) |
| `game-controller` | Virtual Xbox/DirectInput gamepad surface, analog sticks, triggers, layout customizer, profile persistence |

### 3.2 Windows Modules (`windows/`)
| Project | Responsibility |
| :--- | :--- |
| `NexusRemote.Core` | Protocol v1 messages, binary frame codec, permission flags, connection state machine, shared models |
| `NexusRemote.Security` | TLS self-signed X.509 cert generator, ECDSA/ECDH identity, DPAPI secure store, QR pairing tokens, session auth |
| `NexusRemote.DeviceDiscovery` | UDP multicast/broadcast announcer on `48777` with NIC change monitoring |
| `NexusRemote.Networking` | TLS 1.3 WebSocket + HTTPS server (`48778`), authenticated session routing, remote signaling client |
| `NexusRemote.RemoteInput` | Win32 `SendInput` (mouse, wheel, keyboard scan codes/Unicode, media keys) & ViGEmBus virtual Xbox 360 gamepad |
| `NexusRemote.ScreenCapture` | Windows Graphics Capture (`WGC`) / DXGI / GDI capture, adaptive encoder, WebRTC & binary stream pipeline, phone viewer |
| `NexusRemote.FileTransfer` | Folder allowlist guard, path-traversal prevention, range-resumable chunked streaming, `.nexuspart` atomic commits, SHA-256 |
| `NexusRemote.MediaStreaming` | Windows GSMTC media control, integrated video player window with playlist/queue, safe HTTP/HTTPS URL opener |
| `NexusRemote.TVMode` | Coordinates TV remote actions, video casting queue, link history, and received-file UX |
| `NexusRemote.Settings` | SQLite persistence for trusted devices, permissions, allowed folders, session history, link history, preferences |
| `NexusRemote.DesktopApp` | WPF MVVM UI, Dark-first theme, Sidebar navigation, System Tray icon, pairing confirmation dialogs |

### 3.3 Optional Backend (`backend/`)
| Component | Responsibility |
| :--- | :--- |
| `signaling-server` | WebSocket SDP/ICE relay & optional encrypted data-channel relay fallback |
| `authentication` | Challenge-response signature verification using device public keys (no user accounts) |
| `device-pairing` | Ephemeral 120-second rendezvous codes for off-LAN pairing |
| `session-management` | Active host presence registry, rate limiting, SQLite storage |

---

## 4. Low-End Mobile Optimization Strategy

1. **Zero Reflection DI**: Manual constructor injection in `AppContainer` avoids startup overhead on 2 GB RAM devices.
2. **Compose Stability**: Immutable `@Immutable` UI state models, `LazyColumn`/`LazyVerticalGrid` with stable keys, and zero heavy `BlurEffect` or elevation shadows.
3. **Input Coalescing**: Touchpad deltas are accumulated in a lock-free buffer and flushed at 60–120 Hz (`8–16 ms`) to slash packet rate and CPU wakeups.
4. **Zero-Copy Streaming**: File transfers stream via 64 KB–256 KB reusable byte arrays (`BufferedInputStream`/`FileChannel`)—never reading whole files into heap.
5. **Adaptive Video**: Automatic resolution/FPS stepping (`1080p@30` -> `720p@30` -> `480p@15`) based on frame decode time and socket backpressure.
