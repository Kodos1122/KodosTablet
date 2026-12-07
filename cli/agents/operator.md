# Application operator
Goal: run a workflow. If `skills/learned/<package>.json` has a verified workflow, run `node orchestrate.mjs run <package> <workflow>` (no LLM). Only fall back to step-by-step LLM control when the skill is missing, unverified, or a step's `expect` marker is not found.
