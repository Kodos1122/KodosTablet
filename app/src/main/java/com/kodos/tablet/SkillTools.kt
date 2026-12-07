package com.kodos.tablet

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

data class RunResult(val ok: Boolean, val msg: String, val ms: Long, val recovered: Boolean = false)

/**
 * Deterministic workflow engine + the MCP tools that let Claude/Codex read, write and run learned skills.
 * Execution goes through ScreenTools (same guards, same confirmations) — never through an AI and never through screenshots.
 * Steps: open_app, tap, tap_match, type ({{param}} only), press_enter, scroll, back, wait, run (compose another workflow by id).
 * Per step: retry (0–3), optional. Per workflow: expect (text or "re:regex"), automatic recovery (go home + one full retry), 90 s timeout.
 */
class SkillTools(private val store: SkillStore, private val tools: ScreenTools, private val log: (String) -> Unit) {
    private val gate = kotlinx.coroutines.sync.Mutex() // one workflow run / verification at a time
    companion object {
        const val TIMEOUT_MS = 90_000L
        private fun def(name: String, desc: String, props: Map<String, Pair<String, String>>, req: List<String>) =
            JSONObject().put("name", name).put("description", desc).put("inputSchema", JSONObject().put("type", "object")
                .put("properties", JSONObject().also { p -> props.forEach { (k, v) -> p.put(k, JSONObject().put("type", v.first).put("description", v.second)) } })
                .put("required", JSONArray(req)))

        fun mcpTools() = JSONArray()
            .put(def("skill_list", "List learned skills (✓ = verified workflow, name(params)) and note files. ALWAYS check this before creating a skill: reuse or extend an existing one.", emptyMap(), emptyList()))
            .put(def("skill_read", "Read a skill/notes file by name.", mapOf("name" to ("string" to "e.g. com.google.android.youtube.json or LESSONS.md")), listOf("name")))
            .put(def("skill_write", "Create/update a learned skill (<package>.json), an app note (<name>.md) or append to LESSONS.md. Writing an existing skill file MERGES by workflow name and bumps its version. Structure only, never personal content; user inputs are {{params}}. Stored unverified; the app verifies it by replay (running the workflow's tests) with no AI.",
                mapOf("name" to ("string" to "file name"), "content" to ("string" to "file content"), "append" to ("boolean" to "append instead of replace (notes/lessons)")), listOf("name", "content")))
            .put(def("skill_run", "Run a VERIFIED workflow of a learned skill with no AI reasoning. Identify it by id (e.g. youtube.search_and_play) or by package+workflow name; pass params as an object.",
                mapOf("id" to ("string" to "workflow id"), "package" to ("string" to "Android package"), "workflow" to ("string" to "workflow name"), "params" to ("object" to "values for the workflow's {{params}}")), emptyList()))
    }

    val names = setOf("skill_list", "skill_read", "skill_write", "skill_run")

    suspend fun call(name: String, a: JSONObject): String = when (name) {
        "skill_list" -> store.index() + "\nFiles: " + store.list().joinToString(", ")
        "skill_read" -> store.read(a.optString("name")) ?: "Error: no such file."
        "skill_write" -> store.write(a.optString("name"), a.optString("content"), a.optBoolean("append", false)).also { log("  📝 skill_write ${a.optString("name")}: ${it.take(70)}") }
        "skill_run" -> {
            val id = a.optString("id")
            val hit = if (id.isNotBlank()) store.workflowById(id) else store.workflow(a.optString("package"), a.optString("workflow"))
            val params = a.optJSONObject("params")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } } ?: emptyMap()
            when {
                hit == null -> "Error: unknown skill workflow."
                !hit.second.optBoolean("verified") -> "Refused: that workflow is not verified yet. Use the normal tools instead."
                else -> { val r = gate.withLock { execute(hit.second, params, store.skill(hit.first)?.optString("package").orEmpty()) }; if (r.ok) "Workflow completed; expected marker seen (${r.ms} ms${if (r.recovered) ", after automatic recovery" else ""}).\n${r.msg}" else "Workflow failed: ${r.msg}" }
            }
        }
        else -> "Unknown tool '$name'."
    }

    /** Zero-AI path for a workflow found by [SkillMatcher]. */
    suspend fun runRef(r: SkillStore.Ref, params: Map<String, String> = emptyMap()): RunResult {
        val w = store.workflow(r.pkg, r.workflow)?.second ?: return RunResult(false, "workflow missing", 0)
        return gate.withLock { execute(w, params, r.pkg) }
    }

    /** One run with timeout and one automatic recovery (go home, start over). */
    suspend fun execute(wf: JSONObject, params: Map<String, String>, pkg: String = ""): RunResult {
        val t0 = android.os.SystemClock.elapsedRealtime()
        suspend fun once(): Pair<Boolean, String> = try { withTimeout(TIMEOUT_MS) { attempt(wf, params, 0, pkg) } } catch (e: TimeoutCancellationException) { false to "timed out after ${TIMEOUT_MS / 1000}s" }
        var (ok, msg) = once(); var recovered = false
        if (!ok) {
            log("  ↻ ${wf.optString("name")}: $msg — recovering (home, then retry once)")
            tools.call("go_home", JSONObject()); delay(700); recovered = true
            val r2 = once(); ok = r2.first; msg = r2.second
        }
        val ms = android.os.SystemClock.elapsedRealtime() - t0
        Stats.skillRun(ok, ms, recovered)
        return RunResult(ok, msg, ms, recovered)
    }

    private fun failed(r: String) = listOf("No ", "Refused", "Error", "The user declined", "Could not", "Tap failed", "Swipe failed", "Long press failed", "Cannot", "Only https").any { r.startsWith(it) }

    private suspend fun doStep(d: String, arg: String, skip: String, params: Map<String, String>, depth: Int, pkg: String, lenient: Boolean = false): String = when (d) {
        "open_app" -> tools.call("open_app", JSONObject().put("name", arg))
        "tap" -> if (lenient) tools.call("tap", JSONObject().put("label", arg)) else {
            // A resumed app may still be loading or sit on a sub-screen: wait once, then back out (max twice) and retry.
            var r0 = tools.call("tap", JSONObject().put("label", arg))
            if (r0.startsWith("No element")) { delay(700); r0 = tools.call("tap", JSONObject().put("label", arg)) }
            var tries = 0
            while (r0.startsWith("No element") && tries++ < 2) { tools.call("go_back", JSONObject()); r0 = tools.call("tap", JSONObject().put("label", arg)) }
            r0
        }
        "tap_match" -> {
            val a = JSONObject().put("pattern", arg).put("skip", skip)
            var r0 = tools.call("tap_match", a)
            if (r0.startsWith("No element")) { delay(900); r0 = tools.call("tap_match", a) }
            r0
        }
        "type" -> {
            // The field may need a moment to appear/focus after the tap that opens it.
            var r0 = tools.call("type_text", JSONObject().put("text", arg)); var n = 0
            while (r0.startsWith("Could not type") && n++ < 4) { delay(500); r0 = tools.call("type_text", JSONObject().put("text", arg)) }
            r0
        }
        "press_enter" -> tools.call("press_enter", JSONObject())
        "scroll" -> tools.call("scroll", JSONObject().put("direction", arg))
        "back" -> tools.call("go_back", JSONObject())
        "assert" -> {
            // The screen must show [arg] (e.g. the search text) before the workflow goes on; prevents acting on the wrong screen.
            var seen = false
            repeat(4) { if (!seen) { seen = tools.call("observe_screen", JSONObject()).contains(arg, ignoreCase = true); if (!seen) delay(800) } }
            if (seen) "ok" else "Error: the screen does not show '$arg'"
        }
        "wait" -> { delay((arg.toLongOrNull() ?: 500L).coerceIn(0, 5000)); "Waited." }
        "run" -> {
            val sub = store.workflowById(arg)?.second
            when {
                depth >= 3 -> "Error: workflows nested too deeply."
                sub == null -> "Error: unknown workflow '$arg'."
                else -> { val (ok, m) = attempt(sub, params, depth + 1, pkg); if (ok) "ok" else "Error: sub-workflow '$arg' failed: $m" }
            }
        }
        else -> "Error: unknown step '$d'"
    }

    /** Runs the steps once and checks the expected marker. Returns (markerSeen, reason or marker note). */
    private suspend fun attempt(wf: JSONObject, params: Map<String, String>, depth: Int, pkg: String): Pair<Boolean, String> {
        val steps = wf.optJSONArray("steps") ?: return false to "no steps"
        for (i in 0 until steps.length()) {
            val s = steps.getJSONObject(i); val d = s.optString("do")
            val arg = SkillStore.fill(s.optString("arg"), params) ?: return false to "step ${i + 1}: missing parameter value"
            var r = ""; var ok = false
            for (t in 0..s.optInt("retry", 0).coerceIn(0, 3)) {
                // Never act outside the app the skill belongs to (a wrong foreground app would make label taps hit unrelated screens).
                val fg = KodosAccessibilityService.instance?.foregroundPackage().orEmpty()
                if (pkg.isNotBlank() && d != "open_app" && d != "run" && d != "wait" && fg != pkg) { r = "Refused: left the app (now in $fg, expected $pkg)"; ok = false; break }
                r = doStep(d, arg, s.optString("skip"), params, depth, pkg, lenient = s.optBoolean("optional"))
                if (!failed(r)) { ok = true; break }
                delay(600)
            }
            if (!ok && !s.optBoolean("optional")) return false to "step ${i + 1} ($d) failed: ${r.lines().first()}"
        }
        val expect = wf.optString("expect"); val re = if (expect.startsWith("re:")) Regex(expect.removePrefix("re:"), RegexOption.IGNORE_CASE) else null
        fun seen(s: String) = if (re != null) re.containsMatchIn(s) else s.contains(expect)
        var screen = ""
        repeat(4) { if (!seen(screen)) { delay(1200); screen = tools.call("observe_screen", JSONObject()) } }
        return (expect.isNotEmpty() && seen(screen)) to (if (seen(screen)) "marker '$expect' present" else "marker '$expect' not found")
    }

    /** Test cases of a workflow: its "tests" param sets, or one empty set when it has no params. */
    private fun cases(w: JSONObject): List<Map<String, String>> {
        val t = w.optJSONArray("tests") ?: return listOf(emptyMap())
        val l = (0 until t.length()).map { k -> t.optJSONObject(k)?.optJSONObject("params")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } } ?: emptyMap() }
        return l.ifEmpty { listOf(emptyMap()) }
    }

    /** Verify every workflow of freshly written / repaired skills (LLM-free replay of its tests) and record the result. */
    suspend fun verifyDirty() = gate.withLock {
        for (file in (store.takeDirty() + store.pending()).distinct()) {
            val j = store.skill(file) ?: continue
            val wfs = j.optJSONArray("workflows") ?: continue
            val results = linkedMapOf<String, Boolean>()
            for (i in 0 until wfs.length()) {
                val w = wfs.getJSONObject(i); val n = w.optString("name")
                log("  🔎 verifying $n …")
                var all = true; var last = ""
                for (c in cases(w)) { val r = execute(w, c, j.optString("package")); last = r.msg; if (!r.ok) { all = false; break } }
                results[n] = all
                log("  ${if (all) "✓" else "✗"} $n — $last")
            }
            store.markVerified(file, results, "KODOS app LLM-free replay")
            SkillDocs.write(store, file)
        }
    }
}
