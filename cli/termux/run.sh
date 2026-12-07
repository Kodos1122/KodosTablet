#!/data/data/com.termux/files/usr/bin/sh
# KODOS bridge: invoked by the KODOS app through Termux RUN_COMMAND.  usage: run.sh <claude|codex> <prompt> <mcp-token> | run.sh stop
export PREFIX=/data/data/com.termux/files/usr HOME=/data/data/com.termux/files/home
export PATH=$PREFIX/bin LD_LIBRARY_PATH=$PREFIX/lib TMPDIR=$PREFIX/tmp
mode="$1"; prompt="$2"; token="$3"; effort="$4"   # effort: "low" for quick mechanical tasks, empty = default
case "$mode" in
  stop) pkill -f 'claude -p' ; pkill -f 'codex exec' ; exit 0 ;;
  claude)
    cfg="{\"mcpServers\":{\"kodos-tablet\":{\"type\":\"http\",\"url\":\"http://127.0.0.1:8765\",\"headers\":{\"Authorization\":\"Bearer $token\"}}}}"
    exec proot-distro login ubuntu -- claude -p "$prompt" --mcp-config "$cfg" --strict-mcp-config --allowedTools mcp__kodos-tablet --output-format text ${effort:+--effort $effort} < /dev/null ;;
  codex)
    export KODOS_MCP_TOKEN="$token"; mkdir -p $HOME/work; cd $HOME/work
    exec codex exec --skip-git-repo-check -s read-only -c 'mcp_servers.kodos-tablet.default_tools_approval_mode="approve"' ${effort:+-c model_reasoning_effort=\"$effort\"} "$prompt" < /dev/null 2> /dev/null ;;
  *) echo "unknown engine $mode"; exit 2 ;;
esac
