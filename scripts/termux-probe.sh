export PREFIX=/data/data/com.termux/files/usr HOME=/data/data/com.termux/files/home
export PATH=$PREFIX/bin LD_LIBRARY_PATH=$PREFIX/lib TMPDIR=$PREFIX/tmp
cd $HOME/work
cp /data/local/tmp/skill.json youtube.json
export KODOS_MCP_TOKEN=$(cat $HOME/.kodos_token)
s=$(date +%s)
codex exec --skip-git-repo-check -s read-only -c mcp_servers.kodos-tablet.default_tools_approval_mode=\"approve\" --json "You are an independent verifier. Here is a skill JSON (a skill for the YouTube Android app learned by another agent): $(cat youtube.json) . Using ONLY the kodos-tablet MCP tools, replay each workflow's steps in order (open_app -> open_app tool, tap -> tap tool with label; if a tap label is not found, report it) and after the last step call observe_screen and check whether the expect marker text appears. Allow a few seconds for screens to load (use the wait tool). Do not open videos. Reply with ONLY lines of the form: <workflow name>: PASS or FAIL (reason)." > out.json 2>err.txt
e=$(date +%s); echo "seconds: $((e-s))"
grep -oE '"tool":"[a-z_]+"' out.json | sort | uniq -c
grep -oE '"text":"[^"]{0,400}' out.json | tail -1
