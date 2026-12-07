package com.kodos.tablet

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** MCP tools that let Claude/Codex read, write and run learned skills. Execution reuses ScreenTools (same guards). */
class SkillTools(private val store: SkillStore, private val tools: ScreenTools, private val log: (String) -> Unit) {
    private val gate = kotlinx.coroutines.sync.Mutex() // one replay/verification at a time
    companion object {
        private fun def(name: String, desc: String, props: Map<String, Pair<String, String>>, req: List<String>) =
            JSONObject().put("name", name).put("description", desc).put("inputSchema", JSONObject().put("type", "object")
                .put("properties", JSONObject().also { p -> props.forEach { (k, v) -> p.put(k, JSONObject().put("type", v.first).put("description", v.second)) } })
                .put("required", JSONArray(req)))

        fun mcpTools() = JSONArray()
            .put(def("skill_list", "List learned skills (✓ = verified workflow) and note files.", emptyMap(), emptyList()))
            .put(def("skill_read", "Read a skill/notes file by name.", mapOf("name" to ("string" to "e.g. com.google.android.youtube.json or LESSONS.md")), listOf("name")))
            .put(def("skill_write", "Create/update a learned skill (<package>.json), an app note (<name>.md) or append to LESSONS.md. Structure only, never personal content. Skills are stored unverified; the app verifies them by replay.",
                mapOf("name" to ("string" to "file name"), "content" to ("string" to "file content"), "append" to ("boolean" to "append instead of replace (notes/lessons)")), listOf("name", "content")))
            .put(def("skill_run", "Run a VERIFIED workflow of a learned skill without any AI reasoning.", mapOf("package" to ("string" to "Android package"), "workflow" to ("string" to "workflow name")), listOf("package", "workflow")))
    }

    val names = setOf("skill_list", "skill_read", "skill_write", "skill_run")

    suspend fun call(name: String, a: JSONObject): String = when (name) {
        "skill_list" -> store.index() + "\nFiles: " + store.list().joinToString(", ")
        "skill_read" -> store.read(a.optString("name")) ?: "Error: no such file."
        "skill_write" -> store.write(a.optString("name"), a.optString("content"), a.optBoolean("append", false)).also { log("  📝 skill_write ${a.optString("name")}: ${it.take(60)}") }
        "skill_run" -> {
            val hit = store.workflow(a.optString("package"), a.optString("workflow"))
            when {
                hit == null -> "Error: unknown skill workflow."
                !hit.second.optBoolean("verified") -> "Refused: that workflow is not verified yet. Use the normal tools instead."
                else -> { val (ok, msg) = gate.withLock { replay(hit.second) }; if (ok) "Workflow completed; expected marker seen.\n$msg" else "Workflow failed: $msg" }
            }
        }
        else -> "Unknown tool '$name'."
    }

    /** Zero-LLM fast path for a verified workflow found by [SkillMatcher]. */
    suspend fun runRef(r: SkillStore.Ref): Pair<Boolean, String> {
        val w = store.workflow(r.pkg, r.workflow)?.second ?: return false to "workflow missing"
        return gate.withLock { replay(w) }
    }

    /** Replays a workflow with no AI. Returns (markerSeen, last screen outline or reason). */
    suspend fun replay(wf: JSONObject): Pair<Boolean, String> {
        val steps = wf.optJSONArray("steps") ?: return false to "no steps"
        for (i in 0 until steps.length()) {
            val s = steps.getJSONObject(i); val arg = s.optString("arg")
            val r = when (s.optString("do")) {
                "open_app" -> tools.call("open_app", JSONObject().put("name", arg))
                "tap" -> {
                    // A resumed app may still be loading or sit on a sub-screen: wait once, then back out (max twice) and retry.
                    var r0 = tools.call("tap", JSONObject().put("label", arg))
                    if (r0.startsWith("No element")) { delay(700); r0 = tools.call("tap", JSONObject().put("label", arg)) }
                    var tries = 0
                    while (r0.startsWith("No element") && tries++ < 2) { tools.call("go_back", JSONObject()); r0 = tools.call("tap", JSONObject().put("label", arg)) }
                    r0
                }
                "type" -> tools.call("type_text", JSONObject().put("text", arg))
                "scroll" -> tools.call("scroll", JSONObject().put("direction", arg))
                "back" -> tools.call("go_back", JSONObject())
                else -> return false to "unknown step '${s.optString("do")}'"
            }
            if (r.startsWith("No ") || r.startsWith("Refused") || r.startsWith("Error") || r.startsWith("The user declined")) return false to "step ${i + 1} failed: ${r.lines().first()}"
        }
        val expect = wf.optString("expect"); var screen = ""
        repeat(4) { if (!screen.contains(expect)) { delay(1200); screen = tools.call("observe_screen", JSONObject()) } }
        return (expect.isNotEmpty() && screen.contains(expect)) to (if (screen.contains(expect)) "marker '$expect' present" else "marker '$expect' not found")
    }

    /** Verify every workflow of freshly written skills (LLM-free replay) and record the result. */
    suspend fun verifyDirty() = gate.withLock {
        for (file in (store.takeDirty() + store.pending()).distinct()) {
            val j = store.skill(file) ?: continue
            val wfs = j.optJSONArray("workflows") ?: continue
            val results = linkedMapOf<String, Boolean>()
            for (i in 0 until wfs.length()) {
                val w = wfs.getJSONObject(i); val n = w.optString("name")
                log("  🔎 verifying $n …"); val (ok, msg) = replay(w); results[n] = ok
                log("  ${if (ok) "✓" else "✗"} $n — $msg")
            }
            store.markVerified(file, results, "KODOS app LLM-free replay")
        }
    }
}
