# OFFLINE TALK — Native Android Walkie-Talkie

**Developer:** TechieRocky  
**Website:** https://techierocky.com  
**Package ID:** `com.techierocky.offlinetalk`  
**Platform:** Native Android (Kotlin, Jetpack Compose, Material 3, Gradle Kotlin DSL)  
**SDK:** `minSdk 26` (Android 8.0) • `compileSdk 35` • `targetSdk 35`

## 📲 Download APK (v1.0.1)

- **[Download `OFFLINE_TALK-release.apk` (1.9 MB — Android 8.0+)](https://github.com/sroc7/offline-talk/raw/main/releases/OFFLINE_TALK-release.apk)** *(R8 minified, fixes v1.0.0 startup crash, debug-signed for sideload testing)*
- **[Download `OFFLINE_TALK-release.aab` (4.1 MB — App Bundle)](https://github.com/sroc7/offline-talk/raw/main/releases/OFFLINE_TALK-release.aab)**

---

OFFLINE TALK is an internet-free, server-free peer-to-peer group walkie-talkie for nearby Android smartphones. It uses **no Firebase, no WebRTC servers, no cloud APIs, and no internet access**.

---

## Architecture Overview

- **Discovery (Bluetooth LE):** Advertises room beacons using a dedicated 128-bit service UUID (`8e7c5d20-9b4f-4a12-a1b2-0ff1e7a10001`) and serves full room metadata (room name, host name, capacity, Wi-Fi Direct address, Bluetooth Classic address) via a local BLE GATT server.
- **Primary Voice Transport (Wi-Fi Direct):** Host-and-Members topology using Android `WifiP2pManager`. The Host creates a Wi-Fi Direct group (Group Owner), hosts a local TCP control server (`port 45678`), and relays encrypted UDP voice packets (`port 45679`) to all connected members except the original sender.
- **Fallback Voice Transport (Bluetooth Classic RFCOMM):** When Wi-Fi Direct is unavailable or disabled, the app falls back to Bluetooth Classic RFCOMM (`8e7c5d20-9b4f-4a12-a1b2-0ff1e7a1c001`), capped at **4 total devices** (Host + 3 peers) with a clear reduced-capacity indicator in the UI.
- **Audio Engine (Real Opus Codec):**
  - Android `AudioRecord` (`VOICE_COMMUNICATION` with hardware AEC/NS/AGC when available)
  - Real RFC 6716 Opus compression via `io.github.jaredmdobson:concentus:1.0.2` (16 kHz, Mono, 20 ms frames / 320 samples, 16–24 kbps selectable bitrate, in-band FEC enabled)
  - Adaptive sequence-ordered jitter buffer (40–160 ms dynamic depth)
  - Opus Packet-Loss Concealment (PLC) on missing frames
  - Android `AudioTrack` playback muted automatically during local PTT transmit to prevent feedback
  - Synthesized walkie-talkie chirp/roger tones and haptic feedback (no external audio assets)
- **Local Security:**
  - Ephemeral **ECDH (P-256)** key exchange + **RFC 5869 HKDF-SHA256** bound to the Room PIN and fresh random nonces (plaintext PIN is never transmitted)
  - Mutual constant-time HMAC authentication proof
  - **AES-256-GCM** authenticated encryption for both control messages and voice frames with unique monotonic nonces and AAD binding packet headers
  - 64-packet sliding-window replay protection + duplicate drop + failed PIN rate limiting
- **Background Reliability:** Persistent foreground service (`foregroundServiceType="microphone|connectedDevice"`) with ongoing notification and Leave Room action, scoped wake lock, audio focus handling, and incoming phone call detection (when `READ_PHONE_STATE` is already granted).

---

## Project Structure

```text
app/src/main/java/com/techierocky/offlinetalk/
├── OfflineTalkApp.kt
├── MainActivity.kt
├── navigation/Routes.kt
├── data/
│   ├── model/ (Models.kt, ControlMessage.kt)
│   ├── local/SettingsDataStore.kt
│   └── repository/WalkieTalkieRepository.kt
├── bluetooth/ (BleConstants.kt, BluetoothAdvertiser.kt, BluetoothScanner.kt, BluetoothConnectionManager.kt)
├── wifi/ (WifiDirectManager.kt, WifiGroupManager.kt)
├── audio/ (OpusEncoder.kt, OpusDecoder.kt, AdaptiveJitterBuffer.kt, AudioRecorder.kt, AudioPlayer.kt, SoundEffectsManager.kt)
├── network/ (PacketManager.kt, UdpAudioTransport.kt, TcpControlTransport.kt, GroupAudioRouter.kt)
├── security/ (EncryptionManager.kt, SessionManager.kt)
├── service/WalkieTalkieService.kt
├── viewmodel/MainViewModel.kt
├── utils/ (PermissionHelper.kt, SystemMonitors.kt)
└── ui/
    ├── theme/Theme.kt
    ├── components/CommonComponents.kt
    └── screens/ (Splash, Home, CreateRoom, NearbyRooms, WalkieTalkie, Participants, Settings, About)
```

---

## Build Instructions (APK & AAB)

### Build from CLI (Gradle 8.8+ / JDK 17+)
```bash
# Run unit & loopback integration tests
./gradlew testDebugUnitTest

# Build Debug APK
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk

# Build Release APK (R8 minified + resource shrinking)
./gradlew assembleRelease
# Output: app/build/outputs/apk/release/app-release.apk

# Build Release Android App Bundle (AAB for Google Play)
./gradlew bundleRelease
# Output: app/build/outputs/bundle/release/app-release.aab
```

### Production Release Signing
By default (when `keystore.properties` is absent), `release` builds sign with the debug keystore so they can be installed and tested immediately. Before publishing to Google Play, create `keystore.properties` in the project root:
```properties
storeFile=path/to/your-release-key.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```
Never commit `keystore.properties` or `.jks` files to version control.

---

## Real-Device Testing Guide (Minimum 3 Android Phones)

1. **Install the APK** on at least 3 physical Android devices (Android 8.0 / API 26 or newer). Disable mobile data and disconnect from home Wi-Fi routers to verify true offline operation.
2. **Grant permissions** on all 3 devices (Microphone + Nearby Wi-Fi / Bluetooth + Notifications on Android 13+).
3. **Turn ON Bluetooth and Wi-Fi** on all 3 devices (no Wi-Fi router connection needed).
4. **Device A (Host):** Open `OFFLINE TALK` → **Create New Room** → note the 6-digit PIN → tap **Start Offline Room**.
5. **Devices B & C (Members):** Tap **Join Room** → confirm Device A's room appears with name, host, member count, and signal bars → tap **Join** → enter the PIN.
6. **Verify group membership:** Open **Participants** on all 3 phones; all 3 devices should be listed with Host badge on Device A.
7. **Test Push-to-Talk floor control:**
   - Device B holds PTT → verify Device B shows `YOU ARE SPEAKING`, Devices A & C hear Device B clearly and show `Speaker: <Device B>`.
   - While Device B holds PTT, Device C presses PTT → verify Device C shows `WAITING FOR CHANNEL` and cannot interrupt.
   - Release Device B's button → verify roger chirp and floor resets cleanly to `CHANNEL CLEAR`.
8. **Test range & fallback:** Walk apart until signal drops; verify disconnect notification and automatic reconnect attempt. Turn off Wi-Fi on a fresh test to verify Bluetooth Classic fallback (capped at 4 devices, amber banner shown).
9. **Test Host controls & backgrounding:** Lock the screen during an active session (notification stays active). On Host, test removing a participant from the **Participants** screen.

---

## Honest Limitations & Testing Status

- Automated unit & local TCP/UDP loopback tests verify the Opus codec, jitter buffer, ECDH+HKDF+AES-256-GCM cryptography, replay protection, packet framing, and group floor-control router.
- **Physical radio behavior (BLE advertising slots, Wi-Fi Direct group-formation prompts on OEM skins like MIUI/One UI/ColorOS, Bluetooth Classic RFCOMM pairing requirements, acoustic echo cancellation, and 4–8 phone concurrency)** MUST be validated on at least 3 physical Android devices before declaring production readiness.
- Some budget Android phones restrict `BluetoothLeAdvertiser` or require one-time system pairing for Bluetooth Classic RFCOMM fallback.
