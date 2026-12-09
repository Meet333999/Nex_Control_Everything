# Windows Build & Installer Guide

## Prerequisites

- **.NET 10 SDK** (`x64`) on Windows 10 (1903+) or Windows 11
- **Inno Setup 6** (optional, required only to compile `NexusRemoteSetup.exe`)
- **ViGEmBus Driver** (optional, required only for virtual Xbox 360 Game Controller emulation — download from https://github.com/nefarius/ViGEmBus/releases)

## Building & Testing

From `windows/`:

```powershell
# Restore & build Debug/Release
dotnet build NexusRemote.sln -c Release

# Run all unit & integration tests
dotnet test NexusRemote.sln -c Release

# Publish standalone executable
dotnet publish src\NexusRemote.DesktopApp\NexusRemote.DesktopApp.csproj -c Release -r win-x64 --self-contained false -o artifacts\publish\win-x64
```

## Building the Installer (`NexusRemoteSetup.exe`)

With Inno Setup 6 installed:

```powershell
iscc installer\NexusRemote.iss
```

The installer outputs to `windows\artifacts\installer\NexusRemoteSetup-1.0.0.exe`, includes version metadata, Start Menu / Desktop shortcuts, optional launch-on-startup, firewall port note, and a full Windows uninstaller (`Add or Remove Programs`).

## Virtual Gamepad Driver Note

Windows does not expose a built-in user-mode API to emulate an Xbox 360 / XInput gamepad without a kernel bus driver. NEXUS REMOTE integrates cleanly with **ViGEmBus** (`Nefarius.ViGEm.Client`):
- Touchpad, Keyboard, Media, Screen Mirroring, File Transfer, and TV Mode work out of the box with zero external drivers.
- If ViGEmBus is not installed, Game Controller mode remains cleanly disabled with a status indicator and direct guidance on Windows; keyboard-mapped game profiles can still be used.
