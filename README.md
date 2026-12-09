# NEXUS REMOTE

**Ad-Free, Lightweight, Secure PC Remote Control Ecosystem**

NEXUS REMOTE is an original, open, production-grade remote connectivity suite enabling seamless control, screen mirroring, file transfer, TV-mode media casting, and virtual gamepad input between **Android** devices and **Windows** PCs—over local Wi-Fi (with zero cloud dependencies) or optionally over the internet via a self-hostable signaling and STUN/TURN backend.

## Core Principles

- **Zero Ads & Zero Telemetry**: No ad SDKs, no tracking identifiers, no forced accounts, and no background bloat.
- **Security by Design**: Mutual device identity verification, QR-code pairing with explicit PC confirmation, TLS 1.3 transport encryption with certificate fingerprint pinning, AES-256-GCM payload protection for sensitive channels, DPAPI (Windows) and Android Keystore hardware-backed key storage, and granular per-device permissions.
- **Optimized for Budget Hardware**: Designed to run smoothly on 2 GB–4 GB RAM Android devices using Compose stability patterns, pooled buffers, batched input packets, streaming I/O, and adaptive video bitrates.
- **Full Transparency**: Windows displays a persistent connection indicator, system tray status, and active session audit controls—never hidden or silent control.

## Repository Structure

```
.
├── docs/                   # Architecture, protocol, security, build, and deployment docs
├── windows/                # Windows Desktop App (.NET 10, C#, WPF, MVVM, xUnit tests, Inno Setup)
├── android/                # Android App (Kotlin, Jetpack Compose, Material 3, Room, WebRTC)
└── backend/                # Optional Remote Signaling + STUN/TURN Docker stack (Node.js, TypeScript)
```

## Quick Start

1. **Windows Host**: Build or install the Windows desktop application from [windows-build.md](docs/windows-build.md). Launch Nexus Remote, allow the local firewall prompt for ports `48777/UDP` and `48778/TCP`, and click **Pair New Device** to display the QR code.
2. **Android Client**: Build or install the APK from [android-build.md](docs/android-build.md). Open Nexus Remote on the same Wi-Fi network, tap your discovered PC (or scan the QR code), confirm the pairing prompt on your Windows PC, and start controlling.
3. **Optional Internet Mode**: Deploy the Docker stack in `backend/` following [backend-deployment.md](docs/backend-deployment.md).

## Documentation

- [System Architecture](docs/architecture.md)
- [Communication Protocol (v1)](docs/communication-protocol.md)
- [Security Architecture](docs/security.md)
- [Android Build & Signing Guide](docs/android-build.md)
- [Windows Build & Installer Guide](docs/windows-build.md)
- [Backend Deployment Guide](docs/backend-deployment.md)
- [Troubleshooting](docs/troubleshooting.md)
