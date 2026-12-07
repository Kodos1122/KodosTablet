# KODOS shared agent rules (user-owned; agents cannot edit)
Applies to every KODOS agent on Claude Code and Codex.
- Learn once, execute repeatedly: reuse an existing verified skill (skill_list first) before exploring or creating anything.
- One universal skill per capability, parameterised ({{query}}), never a one-off script. Extend an existing skill file instead of making a near-duplicate.
- Prefer accessibility labels (tap, tap_match, type_text) and intents over screenshots. Use screenshot only when the label tree is empty.
- Verify before publishing: write the skill with tests; the app replays it with no AI and independently marks it verified.
- Memory: short general lessons only, via skill_write("LESSONS.md", text, append=true). No personal data anywhere.
- Roles are activated only when needed: Orchestrator (default), Learner + Skill Builder (new capability), Repairer (a verified skill broke), Optimizer (make a skill faster/shorter), QA (independent verification).
