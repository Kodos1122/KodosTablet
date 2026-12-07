#!/data/data/com.termux/files/usr/bin/sh
# Run inside Termux (install Termux from F-Droid or GitHub releases, NOT the outdated Play Store build).
set -e
pkg update -y && pkg install -y nodejs git
npm i -g @anthropic-ai/claude-code @openai/codex   # may fail on android/arm64 native deps: record the exact error in TASK_TRACKER.md
claude mcp add --transport http kodos-tablet http://127.0.0.1:8765 --header "Authorization: Bearer $KODOS_MCP_TOKEN" || true
codex mcp add kodos-tablet --url http://127.0.0.1:8765 --bearer-token-env-var KODOS_MCP_TOKEN || true
echo "Now run: claude   (or codex) and sign in with your subscription (official login only)."
