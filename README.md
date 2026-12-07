# KODOS Tablet

Native Kotlin Android app (minSdk 30) that puts a floating KODOS orb over every app and lets you control the tablet by text or voice. It reads the screen through an AccessibilityService and acts on it (launch apps, tap, type, scroll, back/home), verifying after each step.

Status: v0.3.0 MVP. Builds and passes unit tests; physical-device testing is tracked in [TASK_TRACKER.md](TASK_TRACKER.md).

## Install (any Android 11+ device)
Download `artifacts/KodosTablet-v0.3.0.apk` (debug-signed), or:
```
adb install -r artifacts/KodosTablet-v0.3.0.apk
```
Then open KODOS, enable its accessibility service, grant the microphone, and (optional) sign in to your own KODOS Core. Android 13+ may require App info > ⋮ > *Allow restricted settings* first.

## Build
JDK 17+ and the Android SDK (`local.properties` with `sdk.dir`), then `./gradlew assembleDebug testDebugUnitTest`.

## How the AI works
- **Voice call:** OpenAI Realtime (`gpt-realtime`) over WebSocket; the model hears you, speaks back, and calls screen tools (observe, tap, type, scroll, open app/URL, back, home, email draft).
- **Claude:** typed panel commands the local parser doesn't know go to Claude (Anthropic Messages API tool use) with the same tools.
- **Keys:** you paste your own OpenAI / Claude **API keys** in the app (encrypted with Android Keystore). ChatGPT/Claude app subscriptions cannot be used by third-party apps. Nothing is stored in this repo.

## Privacy and safety
Password fields and banking/wallet/password-manager apps are never read. Sending/paying/deleting needs on-screen confirmation. Email commands only open a draft. A visible status shows when KODOS can read the screen; STOP (panel, or long-press the orb) cancels immediately. Screen text is sent to the AI provider you chose while it works.

## KODOS Connect (v0.3.0): Windows desktop on the tablet
Streaming uses **Sunshine** (host) and **Moonlight** (client), so video is hardware-encoded/decoded and never touches the AI APIs.

1. **Laptop:** run `artifacts/KodosConnectHost-v0.3.0-Setup.exe` (per-user, no admin; rebuild with `scripts/build-host-installer.ps1`). A cyan **K** appears in the tray. Allow Windows Firewall access if prompted.
2. **Tablet:** install `artifacts/KodosTablet-v0.3.0.apk` and `artifacts/KodosConnect-v0.3.0.apk` (rebuild with `connect-client/build-connect-client.ps1`).
3. Open **KODOS Connect** → the laptop appears (or add its IP; over Tailscale use its 100.x address) → tap it → a 4-digit PIN is shown.
4. Laptop tray → **Pair a device (enter PIN)…** → enter the PIN. Then tap **Desktop** on the tablet.
5. Verify the host any time: `scripts/verify-host.ps1`.

See `ARCHITECTURE.md` for design and limits.
