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

## Universal self-learning skills (v0.7.0)
KODOS learns a task once with Claude or Codex, stores it as a **parameterised skill**, and runs it again with **no AI** (no model call, no screenshot analysis): accessibility labels + Android intents only.
- Say or type `teach: open YouTube, search for lofi and play the first result` → the AI does it, then writes `youtube.search_and_play` with `{{query}}`, trigger phrases and tests.
- Next time `play jazz on YouTube` is matched locally (trigger text → parameter), executed by the deterministic workflow engine, and verified (`expect` marker, foreground-app guard, retries, 90 s timeout, automatic recovery, cancellable with STOP).
- A new skill is only trusted after the app replays its tests itself; another engine can verify it independently (Library → QA), and a failed QA or a broken workflow triggers the Repairer, then re-verification. Old versions are kept (5).
- Library (KODOS app → *Open library*): skills per app, agents (Orchestrator, Learner, Skill Builder, Repairer, Optimizer, QA — loaded into a prompt only when needed), app learning (new installs are detected; auto-learn is off by default), usage (AI calls vs calls avoided, success rate, speed).
- Safety: skills are declarative (open_app, tap, tap_match, type `{{param}}`, press_enter, scroll, back, wait, assert, run) — no scripts. Send/pay/delete-type taps are refused in skills and always need a live confirmation. `INSTRUCTIONS.md`, `AGENTS.md`, `CLAUDE.md`, `SECURITY.md` are user-owned; agents cannot write them.
