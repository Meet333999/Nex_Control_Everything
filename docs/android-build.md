# Android Build & Signing Guide

## Prerequisites

- **JDK 17** (Temurin / Eclipse Adoptium 17)
- **Android SDK Platform 34** (`compileSdk = 34`, `targetSdk = 34`, `minSdk = 26`)
- **Android Build Tools 34.0.0**
- Set `ANDROID_HOME` (or `local.properties` `sdk.dir=`) to your Android SDK path.

## Building Debug & Release APKs

From the `android/` directory:

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build Debug APK
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk

# Build Release APK (unsigned or signed via keystore.properties)
./gradlew assembleRelease
# Output: app/build/outputs/apk/release/app-release.apk
```

On Windows PowerShell:
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease
```

## Signing Configuration

For production distribution, generate an upload/release keystore (never commit `.jks` files or passwords to git):

```powershell
keytool -genkeypair -v -keystore nexus-release.jks -alias nexusremote -keyalg RSA -keysize 2048 -validity 10000
```

Create `android/keystore.properties`:
```properties
storeFile=../nexus-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=nexusremote
keyPassword=YOUR_KEY_PASSWORD
```

When `keystore.properties` is present, `app/build.gradle.kts` automatically signs `release` builds with your keystore. Otherwise, `release` uses a local debug/self-signing fallback only if explicitly configured for local testing, or outputs an unsigned APK you can sign with `apksigner`.

## Installing via ADB

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
