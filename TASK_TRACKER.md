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

## v0.3.0 — KODOS Connect (streaming)
Legend: DONE = observed here · BUILT = compiled/tested but not run against a tablet · NOT DONE

### 01 Preserve v0.2.0
- DONE existing 10 unit tests pass (19 total with 9 new); OpenAI Realtime/Claude/orb/safety code untouched; no KODOS Core. Baseline git tag `v0.2.0-checkpoint`. (Live API regression tests need your keys: NOT RUN.)
### 02 Engine
- DONE Sunshine v2026.914.233613 + Moonlight Android v12.2 selected, both GPL-3.0, versions pinned, SHA-256 of Sunshine zip pinned in the build script and verified, NOTICE + patch published.
- DONE streaming independent from AI; works offline on LAN.
### 03 Windows host
- DONE tray app, mDNS discovery (Sunshine registered its mDNS service), PIN pairing (tray dialog -> Sunshine API), hardware encoder detection (observed: NVENC unavailable on the display GPU of this hybrid laptop; AMD AMF H.264 + HEVC hardware encoders found and selected automatically), startup toggle, diagnostics, per-user installer + uninstaller (install → uninstall → reinstall cycle verified), emergency disconnect (menu), unpair all.
- BUILT capture (DXGI/WGC) and audio capture/input injection are Sunshine's; not exercised without a client.
- NOT DONE monitor selection UI (Sunshine web UI `output_name` only).
### 04 Android client
- DONE KODOS Connect APK built (com.kodos.connect, hardware MediaCodec decode, Native resolution default, manual IP, trusted device pairing, audio, reconnect: all Moonlight features). BUILT not run on the tablet.
- NOT DONE: inside the same APK as KodosTablet (it is a sibling app launched from the Connect card; GPL separation and build risk).
### 05 Display
- BUILT Native request = actual panel size (DisplayPlan, 9 tests incl. same-aspect fallback and letterbox reporting); Sunshine matches host resolution and restores it after the stream. Never stretches.
- NOT DONE virtual display driver, tablet-only/extended modes, DPI scaling helper (needs admin + signed driver; P2).
### 07 Input / 08 Latency / 09 Connectivity
- BUILT (Moonlight features): direct touch + trackpad, right/double click, drag, two-finger scroll, BT/USB keyboard+mouse, shortcuts, adaptive bitrate, frame pacing, packet-loss recovery, 90 FPS option. NOT TESTED on hardware.
- Connectivity: LAN and Tailscale (tablet `lenovo-tab-plus` was online on the tailnet at 100.89.68.99). USB tethering: NOT TESTED.
### 10 AI integration
- DONE orb dims/shrinks while KODOS Connect is in front; can be hidden fully (app screen); voice call and STOP unchanged.
- NOT DONE Windows control target, UI Automation, Windows app launch tools, desktop screenshot reasoning (P2).
### 12 Security — DONE: pairing + revocation, mandatory encryption, DPAPI credential, localhost-only admin UI, no recording, no VPN-less exposure. NOT VERIFIED: independent security review.
### 13 Measurements — **none taken**. No stream has been run; no latency/FPS figures are claimed.
### 14 Tests
- DONE 19 unit tests; `scripts/verify-host.ps1` 8/8 host checks (ports, encoder, auth 401/200, encryption).
- NOT RUN: all physical tests (VS Code typing, Chrome, BT peripherals, native fullscreen, thermal, interruption recovery, concurrent voice+stream). No tablet connected via ADB.
### 15 Delivery
- DONE artifacts: KodosTablet-v0.3.0.apk, KodosConnect-v0.3.0.apk, KodosConnectHost-v0.3.0-Setup.exe (local only; 98 MB, git-ignored).
- DONE host installed and running on this laptop. NOT DONE ADB install on tablet, first physical stream.

### Firewall (found while testing remote access)
- ROOT CAUSE: Windows had created two explicit **Block** inbound rules for Sunshine (Private profile) after its first-run prompt was dismissed. Tailscale's network is Private, so remote connections were dropped. Block rules override allows.
- FIX BUILT: `KodosConnectHost.exe --fix-firewall` (also tray menu and offered at install) deletes those blocks and adds program-scoped allow rules limited to LocalSubnet + Tailscale (100.64.0.0/10); web admin port stays closed. Requires one UAC approval (policy = prompt on secure desktop; not bypassed).

## v0.4.0 — CLI runtime & MCP (status as of 2026-12-07)
Tablet was NOT connected via ADB during this work; nothing below was run on the device.
### 02 Android MCP server
- DONE (code, unit-tested 7/7, APK builds): `McpServer`/`McpProtocol` — JSON-RPC over HTTP POST on 127.0.0.1:8765; tools = existing ScreenTools + `screenshot` (JPEG image content).
- DONE security design: loopback-only bind, mandatory random bearer token (rotatable), browser-Origin requests rejected, OFF by default (toggle in app "CLI engines" card), same blocked-app / sensitive-tap confirmation / privacy-pause guards as voice+Claude, orb long-press STOP cancels in-flight MCP calls.
- NOT VERIFIED on device: server start, auth, any real tool call, screenshot capture, Termux→app loopback reachability.
### 01 Local runtime — NOT DONE. `cli/termux-setup.sh` is written but UNRUN. Unknowns (must be tested, not assumed): Termux install, Node on arm64, whether `@anthropic-ai/claude-code` and `@openai/codex` install/run on Android (native deps), subscription login flow in a headless/mobile browser. No startup/latency/RAM numbers exist.
### 03 Agents & skills — DONE (files only): cli/INSTRUCTIONS.md, AGENTS.md, CLAUDE.md, agents/learner.md, agents/operator.md, orchestrate.mjs (syntax-checked, never run), skills/learned/ (empty). Orchestrator engine choice is a simple heuristic; the skill runner executes verified workflows with no LLM calls.
### 04 YouTube learning test, 05 UI engine selector / live activity / Learn button, 06 physical tests — NOT DONE. (MCP calls are logged to the orb panel log; no engine selector yet.)

### Physical results on TB351FU (2026-12-07, measured/observed)
- DONE MCP server on device: no-token request rejected (401); tools/list returns 12 tools; `open_app Gmail` opened Gmail and returned its screen outline (driven by direct HTTP via `adb forward`, not by an LLM); `screenshot` returned a 43 KB JPEG.
- DONE Termux v0.118.3 (GitHub build) installed; needed `apt upgrade` before Node ran (initial: "cannot locate symbol _ZNSt6__ndk113__hash_memoryEPKvm"). Node 26.14.0 / npm 12.2.3 on android-arm64.
- Codex CLI 0.174.0: `npm i -g @openai/codex` installs only the JS launcher (the linux-arm64 binary is an optional dep skipped on android). Workaround: `npm pack @openai/codex@0.174.0-linux-arm64` → static musl binary runs. `--version` ≈ 50 ms native, ≈ 96 ms via proot. Native binary cannot resolve DNS (no /etc/resolv.conf on Android) → run through `proot -b $PREFIX/etc/resolv.conf:/etc/resolv.conf`. ChatGPT-subscription device login SUCCEEDED. Codex registered the MCP server (`codex mcp list` shows enabled, bearer auth).
- **BLOCKER: first real `codex exec` prompt failed — "You've hit your usage limit … try again at Dec 10th, 2026 8:13 PM" (ChatGPT plan quota). No prompt completed; no response-latency number exists. Not bypassed.**
- Claude Code 2.1.337: native install impossible on Termux — "Native binaries for linux-arm64-android are not available on this release channel." Trying proot-distro Ubuntu (glibc linux-arm64); result pending.
- RAM: device total 7836 MB, ~170 MB free before any CLI ran (OS caches); no per-CLI RAM measured yet.
- Claude Code 2.1.337 RUNS inside `proot-distro` Ubuntu (aarch64, Node 22.22.1): `claude --version` ≈ 228 ms. Not yet signed in; no prompt run; not yet connected to MCP (Termux loopback is shared with proot, so http://127.0.0.1:8765 should be reachable — untested).

### Claude + MCP physical results (2026-12-07)
- DONE Claude Code signed in with the user's claude.ai subscription (official OAuth login) inside proot Ubuntu; `claude mcp list` shows kodos-tablet connected over http://127.0.0.1:8765.
- DONE **Claude → MCP → Android**: `claude -p` ran go_home, open_app Gmail, observe_screen and correctly reported Gmail Primary inbox; 3 tool calls, 12.6 s wall (Claude-reported 9.5 s). An earlier first attempt ended in Chrome instead of Gmail — not reproduced, cause not diagnosed (single-run variance; do not claim 100% reliability).
- DONE **Learning**: Claude explored YouTube (6 MCP calls, 22.6 s) and emitted structure-only skill `cli/skills/learned/com.google.android.youtube.json` (4 screens, 4 workflows; no video titles/accounts in it — device screens did contain them, the prompt forbade recording them).
- Replay of the skill WITHOUT any LLM (orchestrate.mjs on the PC through adb forward, ~4.7–5.4 s/workflow incl. 1.2 s settle polling): open_home, open_subscriptions, open_you passed in repeated runs; open_shorts passed 1 of 3 (marker "Remix" content-dependent) → marked verified:false for that workflow. Fixed along the way: markers that depended on user content (e.g. "Downloads") were replaced with stable UI labels; added settle/retry to the runner.
- **NOT DONE: independent Codex verification and Codex navigating YouTube** — Codex quota exhausted until Dec 10 20:13. The "verified" flag is set by LLM-free replay only.
- NOT DONE: engine selector / live activity UI / Learn button in the app; cancel & service-recovery tests; regression pass of voice/Claude/Connect features; CPU and per-CLI RAM numbers. Snapshot only: KODOS app PSS 75 MB; device Used RAM 3.6 GB / 7.8 GB with Termux idle.
- Codex command used through MCP: `codex mcp list` shows kodos-tablet enabled (bearer). Tool calls by Codex unverified.

### Codex physical results (second ChatGPT account, 2026-12-07)
- DONE Codex signed in with a different ChatGPT account (device-code login). `codex exec` "Reply PONG" worked, ~1.4 s wall incl. proot start.
- DONE **Codex → MCP → Android**: opened YouTube, tapped Subscriptions, observe_screen, correctly reported "Subscriptions tab". Required per-server `default_tools_approval_mode="approve"` (exec mode cannot prompt; without it every MCP call was refused as "interactive approval unavailable"). Scoped to kodos-tablet only; the app's own on-screen confirmation for sensitive taps still applies.
- DONE **Independent verification**: Codex replayed Claude's skill (~60 s, ~10 tool calls per run incl. waits): open_home PASS, open_subscriptions PASS, open_you PASS, open_shorts FAIL (Remix marker absent) — matches the LLM-free replay exactly. Skill's verified_by updated.
- Limitation: Codex `-s read-only` sandbox fails inside proot (file reads blocked), so skill content was passed inline in the prompt.
- Still NOT DONE: in-app engine selector / activity view / Learn button, cancel & recovery tests, regression check, CPU/RAM per CLI.

## v0.5.0 — CLI engines end to end (2026-12-07, verified on the TB351FU unless noted)
- DONE engine selector in the orb panel (Direct API / Auto / Claude CLI / Codex CLI; Auto = short mechanical → Codex first, else Claude first, automatic fallback to the other on failure/quota). Default is Auto when the Termux bridge is ready, else Direct API (old behaviour preserved).
- DONE typed command → local parser → unknown goes to CLI engine via Termux RUN_COMMAND (`~/.kodos/run.sh`), CLI calls the app's MCP server, answer is shown in the orb log and read aloud with OpenAI TTS. Observed: "what app is the first icon in the dock" → Claude CLI → MCP go_home + screenshot → "the first dock icon is Google".
- DONE Codex path: "show me the Subscriptions tab in YouTube" → Codex → `skill_run open_subscriptions` (no reasoning) → tap Subscriptions → "YouTube is open to the Subscriptions tab".
- DONE voice: Speak button → mic (foreground service) → OpenAI gpt-4o-mini-transcribe → same routing. Observed it transcribe a (accidental, mis-triggered) utterance as "Jo." and route it to the Claude CLI. A deliberate spoken-command test (and listening to the TTS output) was NOT done by me — I can't speak to the tablet.
- DONE learning loop: the **Learn app** button asked Claude to explore YouTube; Claude wrote `com.google.android.youtube.json` and a lesson via the MCP `skill_write` tool; the app stored it as UNVERIFIED, then replayed every workflow with no AI and marked 4/4 verified itself ("KODOS app LLM-free replay"). Caveat: the "Shorts" workflow's marker ("Explore Menu") is weak — replay passing is not proof it is specific to Shorts.
- Safety design: agents can only write `<name>.json` skills / `<name>.md` notes / append LESSONS.md; INSTRUCTIONS.md is user-owned and not agent-writable; `verified` flags are set only by the app; content with emails/long numbers is rejected; ≤24 KB; skills/lessons are injected into prompts as untrusted hints. Termux→app uses loopback + bearer token passed per call (rotating the token in the app does not break the CLIs).
- Tests: 37 unit tests pass (SkillStore, Engines, PromptBuilder, MCP protocol, parser, display plan).
- NOT DONE / NOT VERIFIED: a deliberate voice command from start to finish; STOP-button cancellation of a running CLI job (code kills `claude -p`/`codex exec` in Termux, untested); behaviour when Termux is killed by Android; timing/RAM/CPU numbers per engine; regression pass of voice call (Realtime), Connect and parser flows after this change; Termux setup script `cli/termux-setup.sh` has not been executed end to end; Learn app on an app other than YouTube.
- Honest limitations: each CLI task costs ~10–40 s (Termux RUN_COMMAND + CLI startup + model); live Realtime voice call remains the low-latency path. Claude/Codex usage counts against the user's subscriptions.
- **BUG FOUND BY USER, FIXED (2026-12-07)**: after pressing STOP the CLI engines failed with `CONNECT_TIMEOUT` to kodos-tablet. Root cause: `McpServer.cancelAll()` cancelled every child of the server scope, including the accept loop, so the port stayed open but nothing answered. Fix: accept loop and per-connection jobs are separate scopes (STOP cancels only connections); `running` now also requires a live accept job; `start()` replaces a half-dead server; `cliRun` restarts the server if it is not running. Verified on device: STOP pressed → ping still answered → a Claude CLI task ("what time does the clock widget show") completed. This also confirms STOP cancels in-flight MCP calls without breaking the server (CLI process kill still untested).

## v0.6.0 — stability, speed and UI overhaul (2026-12-07, verified on the TB351FU unless noted)
Triggered by the user's report: asking for an email draft/send through Claude/Codex lagged and the app restarted.
- ROOT CAUSE 1 (crash): the confirm prompt for sensitive taps (Send) was created from an MCP worker thread → `CalledFromWrongThreadException`, app restart. Fixed: confirm runs on Main with a 90 s timeout. Verified: Send tap shows the in-app card, answering No leaves the draft unsent, no FATAL in the crash log.
- ROOT CAUSE 2 (Codex broken in-app): `run.sh` was written with CRLF, breaking its `#!` line. Fixed (LF, `.gitattributes`); Codex PONG verified.
- ROOT CAUSE 3 (confirmation bypass): `tap_at` on the unlabeled Send icon skipped the "Send?" confirm — a real test email was sent to the user's own address during testing. Fixed: `tap_at`/`long_press` look up the element under the point (`labelAt`, includes view id like `compose_toolbar`) and require confirmation; they now REFUSE when the screen is unreadable.
- ROOT CAUSE 4 (why Claude/Codex drifted into blind coordinate taps): Gmail's `mailto:` compose screen (`ComposeActivityGmailExternal`) exposes NO accessibility tree on this device (root = null; uiautomator can see it, accessibility cannot). `compose_email_draft` now opens Gmail normally, taps Compose and fills To/Subject/Body with field-targeted `typeInto`. Verified: ~9 s, all three fields correct, not sent.
- Also fixed: picture-in-picture YouTube window was mistaken for the foreground app (`appRoot` now ignores PiP, prefers the active window); `open_app`/draft wait for the target package (`awaitPackage`) instead of fixed sleeps; accessibility event settling replaces fixed delays.
- NEW UI: chat-style overlay (user/assistant bubbles, tool chips, typing indicator, engine chip, Learn/Skills/Call/STOP chips), card UI on the main screen; zero-AI fast path for learned skills ("open YouTube subscriptions" → 7.7 s, no LLM).
- Tests: 46 unit tests pass.
- NOT DONE / NOT VERIFIED: STOP killing the CLI process in Termux; a deliberate spoken command and hearing the TTS; per-engine RAM/CPU numbers; full regression of Realtime call and KODOS Connect after these changes; `cli/termux-setup.sh` end to end; learning apps other than YouTube/Gmail (Gmail skill written but not end-to-end verified); any real KODOS Connect stream.
- SECURITY NOTE for the user: the Gmail inbox/home-screen widget shows what looks like an OpenRouter API key (`sk-or-v1-…`) in a message preview — rotate it. Claude/Codex can read whatever is on screen.

## v0.7.0 — Universal Self-Learning Skill Engine (2026-12-07, verified on the TB351FU unless noted)
Built: skill format v2 (parameterised workflows, `{param}` triggers, composition via `run`, versions + history, `expect`, `tests`), a deterministic local engine (accessibility labels/regex, no screenshots, retry/optional/skip, 90 s timeout, foreground-app guard, home+retry recovery), local trigger matching with parameter extraction, AI Repairer/Optimizer/QA roles (Claude or Codex), protected AGENTS/CLAUDE/INSTRUCTIONS/SECURITY.md, stats (AI calls, avoided, success rate, recoveries), and a Library screen (Skills / Agents / Apps / Usage + live log). 60 unit tests pass.
Physical results (real, from `kodos.log`, `kodos_stats.xml`, `dumpsys media_session`):
- Claude learned `youtube.search_and_play` (via `teach:`). App-side AI-free verification passed. Codex independent QA first FAILED (weak `expect`), the Repairer fixed it (v3), re-QA by Codex PASSED.
- Clean sequential acceptance run, 5 different queries, `ai_calls` 6 → 6 (zero AI calls): ocean waves, chess openings, guitar tutorial, space documentary, rainy day lofi. Each played a matching video (media-session metadata). Times 16–29 s each (the 24–38 s figures include ~8 s idle wait).
- Recovery: 4 of the 5 runs hit "no text field on screen" at the type step and recovered automatically (home + retry, no AI); `recovered` counter rose 19 → 23. The engine is therefore reliable but flaky on the first attempt; the search-box timing is not fixed.
- An earlier self-repair (Claude wrote v4 after a failure, app re-verified and re-ran with no AI) was also observed.
NOT DONE / NOT VERIFIED / DEVIATIONS:
- Supabase sync is NOT implemented; only a draft schema `docs/supabase_skills.sql` (not applied — it needs the user's approval and project).
- Per-skill six files (SKILL.md, INSTRUCTIONS.md, manifest/workflow/selectors/tests.json) are NOT separate files: one JSON per app package holds those sections, and SKILL.md is generated.
- Not tested on device: Library UI visual check, new-app auto-discovery, Optimizer, QA by Claude, learning apps other than YouTube; the Gmail skill is unverified.
- `expect` for YouTube is a weak marker; correctness of the played video was checked by media-session metadata, not by the skill.
- The adb test hook (`com.kodos.tablet.TEST`) is guarded by the DUMP permission.
- Reminder: rotate the OpenRouter key visible in the Gmail widget.
