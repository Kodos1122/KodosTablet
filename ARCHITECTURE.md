# KODOS Tablet — Architecture (v0.3.0)

```
                 ┌────────────────────────── Windows laptop ──────────────────────────┐
                 │ KODOS Connect Host (tray, C#/.NET 6)                                │
                 │   supervises ──► Sunshine v2026.914.233613 (GPL-3.0, unmodified)    │
                 │                    DXGI/WGC capture → NVENC/AMF/QSV H.264+HEVC,     │
                 │                    WASAPI audio, mouse/keyboard/touch injection,    │
                 │                    PIN pairing, AES-GCM encrypted RTP, display-dd   │
                 └───────────────▲──────────────────────────────────────────────────────┘
                                 │ Moonlight/GameStream protocol (LAN or Tailscale)
 ┌───────────────────────────────┴──────────────── Lenovo Tab Plus ───────────────────┐
 │ KODOS Connect (Moonlight Android v12.2 + patch, GPL-3.0, com.kodos.connect)         │
 │   MediaCodec hardware decode → SurfaceView, low-latency frame pacing, audio, input  │
 │ KodosTablet (com.kodos.tablet) — floating orb, OpenAI Realtime voice call, Claude,  │
 │   screen tools, Connect card (display plan, launcher), DisplayPlan maths + tests    │
 └──────────────────────────────────────────────────────────────────────────────────────┘
```

## Decisions
- **No custom video protocol.** Streaming = Sunshine + Moonlight (mature, hardware-accelerated, encrypted). Reasoning: a from-scratch protocol cannot match their capture/encode/pacing/FEC work.
- **Streaming is separate from AI.** The video path never touches OpenAI/Claude; it works offline on a LAN. AI features are in KodosTablet and use their own network calls and threads.
- **Per-user, no-admin install.** Sunshine "lite" build runs in the user session; the host app supervises it. Trade-off: no Windows service, so it cannot capture the secure desktop (UAC/login) — also a security boundary we respect.
- **Resolution matching** is delegated to Sunshine's display-device manager (`dd_resolution_option=auto`, `dd_refresh_rate_option=auto`), which also restores the previous display configuration after each stream. The client requests the tablet's native panel size ("Native").
- **Signed virtual display driver:** not installed (needs admin + a vetted signed driver). Driver-signing enforcement is never touched.
- **Licensing:** GPL-3.0 components are redistributed unmodified (Sunshine) or as a published patch (Moonlight, `connect-client/`). See `host/KodosConnectHost/NOTICE.txt`.

## Security
Sunshine pairing is PIN + certificate exchange; stream encryption mandatory (`lan_encryption_mode=2`); web UI limited to localhost (`origin_web_ui_allowed=pc`) with a random password stored via Windows DPAPI (current user); no ports are opened to the internet (UPnP disabled); remote use only via an authenticated VPN (Tailscale). Tray menu: paired devices, unpair all, emergency disconnect, no session recording ever.

## Not implemented in v0.3.0
Virtual/extended monitor, tablet-only mode, Windows UI-Automation AI tools, Android↔Windows AI control switch, in-app (same-APK) streaming, USB-tether transport, per-stage latency telemetry beyond what Moonlight's overlay shows. See TASK_TRACKER.md.
