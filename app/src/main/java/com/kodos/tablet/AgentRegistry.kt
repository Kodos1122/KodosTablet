package com.kodos.tablet

import android.content.Context
import java.io.File

/** The agent role files (Orchestrator, Learner, Skill Builder, Repairer, Optimizer, QA). Roles are injected into a prompt only when the task needs them. */
class AgentRegistry(private val ctx: Context) {
    companion object {
        val ALL = listOf("orchestrator", "learner", "skill_builder", "repairer", "optimizer", "qa")
        val BLURB = mapOf("orchestrator" to "default: reuse a verified skill or finish the task", "learner" to "explores a new app's navigation and capabilities",
            "skill_builder" to "turns a successful task into a universal parameterised skill", "repairer" to "fixes a verified skill after an app update broke it",
            "optimizer" to "shortens/hardens a skill", "qa" to "independent verification by the other engine")
        val MODES = mapOf("task" to listOf("orchestrator", "skill_builder"), "learn" to listOf("learner", "skill_builder"), "repair" to listOf("repairer"), "optimize" to listOf("optimizer"), "qa" to listOf("qa"))
    }
    val dir = File(ctx.filesDir, "agents").also { it.mkdirs() }
    private val prefs = ctx.getSharedPreferences("kodos_agents", Context.MODE_PRIVATE)

    fun seed() {
        for (n in ALL) File(dir, "$n.md").let { if (!it.isFile) it.writeText(ctx.assets.open("agents/$n.md").bufferedReader().readText()) }
    }
    fun text(name: String): String = File(dir, "$name.md").takeIf { it.isFile }?.readText().orEmpty()
    fun enabled(name: String) = prefs.getBoolean("on_$name", true)
    fun setEnabled(name: String, v: Boolean) = prefs.edit().putBoolean("on_$name", v).apply()
    fun lastUsed(name: String) = prefs.getLong("used_$name", 0)
    fun uses(name: String) = prefs.getInt("n_$name", 0)

    /** Role text for [mode], only for enabled agents; marks them used. */
    fun roles(mode: String): String = (MODES[mode] ?: emptyList()).filter { enabled(it) }.also { l -> l.forEach { prefs.edit().putLong("used_$it", System.currentTimeMillis()).putInt("n_$it", uses(it) + 1).apply() } }
        .joinToString("\n\n") { text(it) }
}
