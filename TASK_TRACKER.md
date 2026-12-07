# KODOS Tablet — Task Tracker (v0.1.0)

Legend: DONE = observed working · BUILT = compiled, not yet run on device · BLOCKED · TODO

## Phase 1 — Setup
- DONE JDK 19, Android SDK (platforms 28–35, build-tools to 35), ADB present; Gradle 8.10.2 wrapper generated. No installs needed.
- DONE Native Kotlin project (AGP 8.7.3, Kotlin 2.0.21, minSdk 30, targetSdk 35).
- BLOCKED Tablet detection: `adb devices -l` lists **no device**. Needs USB cable + Developer options > USB debugging, then accept the RSA prompt (or wireless debugging pair).
- NOTE: repo `KodosTablet` did not exist; project lives in `c:\Users\laith\KODOSTab`.

## Phase 2 — Interface
- BUILT Black/neon-blue UI, floating orb (accessibility overlay, no extra permission), drag to move, panel, text commands, push-to-talk (hold), TTS replies, live progress log, STOP button (also orb long-press / tap while running).

## Phase 3 — Screen understanding
- BUILT AccessibilityService: foreground app, visible text/buttons, password fields redacted, protected-app blocklist, screenshot command (Android refuses FLAG_SECURE screens), `● OBSERVING` status + Pause observing toggle.

## Phase 4 — Control
- BUILT Launch apps, tap by label, scroll/swipe, type, back, home, verify after each action (foreground package check), cancel via coroutine job.

## Phase 5 — Intelligence
- DONE (verified) KODOS Core is deployed: `https://kodos.tail9825a3.ts.net/api/health` -> HTTP 200 from this PC (Hostinger VPS, Tailscale Serve; per kodosspace/codex/memory/2026-11-21-hostinger-production.md). Tablet `lenovo-tab-plus` is on the tailnet but showed *offline, last seen 6d ago*.
- Real endpoints used (read from kodosspace/backend/main.py): POST /api/auth/signin, /api/auth/refresh, /api/conversations, /api/chat (NDJSON stream; `delta` events). No Android-action endpoint exists; none invented.
- BUILT `CoreClient` + `CloudPlan`: unknown commands -> chat with goal + screen summary -> ONE strictly validated JSON step per round (max 8), execute, re-observe, repeat. Unknown/unsafe actions and non-https URLs rejected (6 unit tests). Password never stored; session cookies in app-private prefs.
- NOT TESTED live: sign-in and chat from the tablet (needs Tailscale on tablet + owner credentials entered in the app). Core chat may not reliably return bare JSON; unverified.
- DONE Local parser fallback (10 unit tests). Confirmation before send/submit/pay/delete taps. Email = draft only.

## Phase 6 — Build & install
- DONE `gradlew :app:testDebugUnitTest :app:assembleDebug` — BUILD SUCCESSFUL, 16/16 tests.
- DONE `artifacts/KodosTablet-v0.1.0.apk` (debug-signed).
- BLOCKED adb install / launch / permissions walkthrough — no device.

## Phase 7 — Physical testing
- NOT RUN (no device). No results claimed.

## v0.1.1
- FIXED KODOS Core sign-in 403: server middleware requires header `X-Kodos-Request: 1` on non-GET /api calls (kodosspace backend/main.py). Verified with curl: without header 403, with header the request reaches auth (401 for a fake login). Not yet verified with the owner's real login on the tablet.
- UI redesigned with kodosspace tokens (colours, glass cards, cyan gradient button, eyebrow labels, welcome copy, animated cognitive core), 8dp grid, 48dp touch targets, edge-to-edge insets, centered max-width column, snap-to-edge orb. Not visually verified on device (no ADB device available to me); built and unit-tested only.
- Artifact: artifacts/KodosTablet-v0.1.1.apk

## v0.1.2 — AI voice and Claude brain
- Voice in: hold-to-talk records AAC and sends it to KODOS Core `/api/voice/transcribe` (AI transcription), replacing Android SpeechRecognizer.
- Voice out: replies play from Core `/api/voice/speak` (KODOS voice). Android TTS is only a fallback when signed out / Core unreachable.
- Brain: "Use Claude" button sets `provider=claude` via Core `PUT /api/assistant/settings`; status read back from the server. Claude only answers if ANTHROPIC_API_KEY is configured on the server (Core reports a visible fallback otherwise).
- Built and unit-tested only; not run on a device. Voice round-trip, Claude switch and TTS playback unverified.

## v0.1.3 — always-listening
- Hold-to-talk replaced by an ON/OFF Listening switch (panel + app screen). Microphone foreground service with energy-based voice detection; each utterance (WAV, 16 kHz) goes to Core `/api/voice/transcribe`; reply spoken via Core `/api/voice/speak` (the KODOS voice from account settings).
- Mic is paused while KODOS speaks (no self-transcription). Persistent notification + LISTENING status while open.
- Android may refuse to start the mic service from the overlay in the background; then the panel says to switch it on from the app screen. UNVERIFIED on device: VAD thresholds, background mic behaviour, transcription accuracy, false triggers from room noise (sensitive actions still need on-screen confirmation).

## v0.2.0 — direct AI (KODOS Core removed from the app)
- Removed the KODOS Core client. Added: encrypted API-key storage (Keystore AES-GCM), OpenAI Realtime voice call (WebSocket, 24 kHz PCM, semantic VAD, interruption, echo cancel), shared ScreenTools (observe/tap/tap_at/type/scroll/back/home/open_app/open_url/email draft/wait; results include fresh screen state), Claude tool-use loop (claude-sonnet-5-5), emergency stop covering call tool work.
- Realtime event shapes taken from kodosspace's working voice client (session.update, response.done function_call items). Built and unit-tested only. UNVERIFIED on device: call connection, audio quality/echo, tool round-trips, Claude model id acceptance, background mic start.
- Limitation: ChatGPT/Claude consumer subscriptions have no third-party login; API keys are required.
