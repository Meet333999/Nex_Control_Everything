# NEXUS REMOTE — Troubleshooting

## 1. Android Cannot Discover Windows PC on Wi-Fi
- **Check Network Profile**: Ensure Windows Wi-Fi/Ethernet is set to **Private** (not Public), or allow UDP ports `48777` (discovery), `48779` (encrypted low-latency input fast-path), and TCP port `48778` in Windows Defender Firewall.
- **AP / Client Isolation**: Some guest Wi-Fi routers or hotel networks block multicast/peer-to-peer LAN traffic. Use **QR Pairing** or **Manual IP Entry**, or enable a mobile hotspot / remote backend.
- **Multiple Network Adapters**: VPNs or virtual adapters (Hyper-V/WSL) can bind the wrong subnet. Nexus Remote enumerates all active IPv4 NICs, and you can view all local IPs in the Windows **Dashboard -> Network Information** card.

## 2. Pairing Rejected or Expired
- Pairing QR codes expire after **120 seconds** for security. Click **Regenerate QR** on Windows and scan again.
- Confirm the **"Allow Device Pairing"** prompt on your Windows PC screen.

## 3. Screen Mirroring Shows Black Screen or Low FPS
- **PC-to-Phone**: Protected DRM windows (e.g., Netflix in Edge) appear black due to OS content protection. Switch to **Balanced (720p)** or **Low (480p)** in Settings if your phone has 2–3 GB RAM or weak Wi-Fi.
- **Phone-to-PC**: Android apps marked `FLAG_SECURE` (banking apps, DRM video) appear black under `MediaProjection`; this is enforced by Android OS security.

## 4. File Transfer Fails or Access Denied
- By default, Windows only exposes folders you explicitly add to **Allowed Folders** (e.g., `Documents`, `Downloads`, `Videos`). Add target folders in Windows **File Transfer -> Allowed Folders**.
- If a file already exists, choose **Replace**, **Rename**, **Skip**, or **Cancel** in the conflict dialog.

## 5. Game Controller Does Not Register in Games
- Install the **ViGEmBus** driver on Windows so Xbox 360 virtual controller emulation is active. Check the **ViGEmBus Status** badge in Windows Settings / Game Controller status.
