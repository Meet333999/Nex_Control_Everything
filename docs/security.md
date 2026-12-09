# NEXUS REMOTE — Security Architecture

## 1. Threat Model & Mitigations

| Threat | Mitigation |
| :--- | :--- |
| **Unauthorized LAN Control** | Every control & file endpoint rejects unauthenticated sessions; pairing requires scanning a time-limited QR token AND explicit interactive confirmation on the Windows desktop. |
| **MITM / Rogue Host on Wi-Fi** | Windows generates a dedicated ECDSA P-256 TLS certificate on first run. Its SHA-256 fingerprint is embedded in the pairing QR code and pinned by Android's `X509TrustManager`. |
| **Replay / Token Theft** | Mutual authentication uses a fresh 256-bit random server nonce signed by the Android device's hardware-backed ECDSA key (Android Keystore) plus short-lived session bearer tokens bound to `deviceId`. |
| **Plaintext Secret Storage** | Windows encrypts private keys, device registry secrets, and session tokens using **Windows DPAPI** (`ProtectedData.Protect` with `DataProtectionScope.CurrentUser`). Android stores asymmetric keys in **Android Keystore** and encrypted preferences/tokens with AES-256-GCM wrapped by a Keystore master key. |
| **Path Traversal & File Overwrite** | All PC file operations resolve against an explicit allowlist of user-configured root folders (`Path.GetFullPath`), rejecting `..`, symlinks/junctions escaping roots, and invalid filename characters. Conflicts obey `Replace / Rename / Skip / Cancel`—never silent overwrite. |
| **Malicious File Execution** | Received files are NEVER automatically executed. Open-after-transfer uses safe shell intent only if explicitly enabled and only for non-executable extensions, or prompts the user. |
| **Dangerous URL Schemes** | Received links strictly allow `http://` and `https://` (`Uri.TryCreate` + scheme check). `javascript:`, `file:`, `data:`, `ms-msdt:`, `cmd:`, etc. are rejected and logged as blocked. |
| **Keystroke Logging** | Keyboard events are forwarded directly to Win32 `SendInput` in memory and are NEVER written to disk, SQLite, or logs. |
| **Stealth Surveillance / UAC Bypass** | Windows always displays active session status in the Dashboard and System Tray with one-click **Disconnect** and **Revoke**. No service runs hidden UAC bypasses. |

---

## 2. QR Pairing Flow

1. User clicks **Pair New Device** on Windows.
2. Windows generates a 32-byte cryptographically random `pairingToken` valid for **120 seconds** (`DateTimeOffset.UtcNow.AddSeconds(120)`).
3. Windows renders a QR code containing:
   ```json
   {
     "v": 1,
     "hostId": "...",
     "hostName": "...",
     "ips": ["192.168.1.42"],
     "port": 48778,
     "certFp": "sha256:...",
     "pairingToken": "...",
     "expiresAt": 1733640120
   }
   ```
4. Android scans the QR code, connects via TLS (verifying the server certificate matches `certFp`), and sends `auth.pair_request` containing Android's `deviceId`, `deviceName`, `publicKeySpkiB64` (from Android Keystore), and `pairingToken`.
5. Windows validates the token is unexpired and unused, then prompts the Windows user: **"Allow device '<Name>' to pair?"** with selectable default permissions.
6. Upon user approval, Windows persists the device's public key and granted permissions (DPAPI-protected) and returns `auth.pair_result(approved=true)`.

---

## 3. Granular Device Permissions

Each paired Android device has independent boolean permissions editable in real time on Windows:
- `AllowMouse` (Touchpad & Touch-to-Mouse)
- `AllowKeyboard` (Keyboard & Clipboard)
- `AllowScreenView` (PC-to-Phone screen mirroring)
- `AllowPhoneMirror` (Phone-to-PC projection)
- `AllowFileBrowse` (Directory listing & search)
- `AllowFileTransfer` (Upload & Download)
- `AllowMediaControl` (Media keys, TV remote, video casting, link sharing)
- `AllowGamepad` (Virtual game controller)

Disabling any permission immediately rejects matching packets and notifies the connected client via `sys.permissions_updated`.
