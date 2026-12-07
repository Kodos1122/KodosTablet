#!/usr/bin/env node
// Lightweight orchestrator + skill runner for Termux. Node 18+, no dependencies.
// Env: KODOS_MCP_TOKEN (from the KODOS app), KODOS_MCP_URL (default http://127.0.0.1:8765)
// Usage: node orchestrate.mjs call <tool> '<json args>' | pick "<goal>" | run <package> <workflow> | learn <app> | verify <package>
import fs from 'node:fs'; import { spawnSync } from 'node:child_process';
const URL_ = process.env.KODOS_MCP_URL || 'http://127.0.0.1:8765', TOK = process.env.KODOS_MCP_TOKEN;
if (!TOK) { console.error('Set KODOS_MCP_TOKEN (shown in the KODOS app, CLI engines card).'); process.exit(2); }
let rid = 0;
const rpc = async (method, params) => { const r = await fetch(URL_, { method: 'POST', headers: { 'content-type': 'application/json', authorization: 'Bearer ' + TOK }, body: JSON.stringify({ jsonrpc: '2.0', id: ++rid, method, params }) }); if (!r.ok) throw new Error('HTTP ' + r.status); return (await r.json()); };
const tool = async (name, args = {}) => { const j = await rpc('tools/call', { name, arguments: args }); if (j.error) throw new Error(j.error.message); return j.result.content.filter(c => c.type === 'text').map(c => c.text).join('\n'); };
const skillPath = p => new URL(`skills/learned/${p}.json`, import.meta.url);
const [cmd, a, b] = process.argv.slice(2);
if (cmd === 'call') console.log(await tool(a, b ? JSON.parse(b) : {}));
else if (cmd === 'pick') { // choose engine: Codex for short mechanical goals, Claude for open-ended ones
  const engine = /verify|check|replay|run skill/i.test(a) || a.length < 40 ? 'codex' : 'claude'; console.log(engine);
} else if (cmd === 'run') {
  const sk = JSON.parse(fs.readFileSync(skillPath(a), 'utf8')); const wf = sk.workflows.find(w => w.name === b);
  if (!wf) { console.error('no such workflow'); process.exit(1); } if (!sk.verified || wf.verified === false) { console.error('skill/workflow not verified; refusing LLM-free run'); process.exit(1); }
  for (const s of wf.steps) { const o = s.do === 'open_app' ? ['open_app', { name: s.arg }] : s.do === 'tap' ? ['tap', { label: s.arg }] : s.do === 'type' ? ['type_text', { text: s.arg }] : s.do === 'scroll' ? ['scroll', { direction: s.arg }] : ['go_back', {}]; console.log(o[0], await tool(...o).then(t => t.split('\n')[0])); }
  let screen = ''; for (let i = 0; i < 4 && !screen.includes(wf.expect); i++) { await new Promise(r => setTimeout(r, 1200)); screen = await tool('observe_screen'); } console.log(screen.includes(wf.expect) ? 'OK: expected marker present' : 'FAIL: marker "' + wf.expect + '" not found'); process.exit(screen.includes(wf.expect) ? 0 : 1);
} else if (cmd === 'learn') { // Claude Code explores via MCP and writes the skill
  const r = spawnSync('claude', ['-p', `Follow agents/learner.md. Learn the app "${a}" with the kodos-tablet MCP tools and write skills/learned/<package>.json.`, '--allowedTools', 'mcp__kodos-tablet'], { stdio: 'inherit' }); process.exit(r.status ?? 1);
} else if (cmd === 'verify') { // Codex independently replays every workflow
  const r = spawnSync('codex', ['exec', `Verify skills/learned/${a}.json using the kodos-tablet MCP tools: replay each workflow, confirm each expect marker, and set "verified": true only if all pass. Follow INSTRUCTIONS.md.`], { stdio: 'inherit' }); process.exit(r.status ?? 1);
} else console.log('usage: call|pick|run|learn|verify');
