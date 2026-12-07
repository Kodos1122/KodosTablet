cd /root
s=$(date +%s%N)
claude -p 'You are the application learner. Using ONLY the kodos-tablet MCP tools, explore the YouTube Android app: open_app YouTube, then visit its main bottom/side navigation sections (e.g. Home, Shorts, Subscriptions, You) by tapping their labels, observing each screen, and going back as needed. Do NOT open any video, do not sign in, do not change settings, do not read or record any video titles, channel names, account names or emails. At most 14 tool calls. Then output ONLY a JSON object (no prose) of the form {"app":"YouTube","package":"<package seen in observe_screen>","verified":false,"screens":[{"name":"","reach":["tap:<label>"],"markers":["<generic UI label visible on that screen>"]}],"workflows":[{"name":"open_<section>","steps":[{"do":"open_app","arg":"YouTube"},{"do":"tap","arg":"<label>"}],"expect":"<marker>"}]} — structure only, no user content.' --allowedTools mcp__kodos-tablet --verbose --output-format stream-json > /root/out.json 2>&1
e=$(date +%s%N); echo "total_ms: $(( (e-s)/1000000 ))"
node -e '
const L=require("fs").readFileSync("/root/out.json","utf8").split("\n").filter(Boolean);let n=0;
for(const l of L){try{const j=JSON.parse(l);
 if(j.type==="assistant")for(const c of j.message.content){if(c.type==="tool_use"){n++;console.log("TOOL",c.name.replace("mcp__kodos-tablet__",""),JSON.stringify(c.input));}}
 if(j.type==="result"){console.log("TOOLCALLS",n,"dur_ms",j.duration_ms);require("fs").writeFileSync("/root/youtube.raw",j.result||"");}}catch{}}'
cat /root/youtube.raw
