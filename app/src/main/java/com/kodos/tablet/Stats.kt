package com.kodos.tablet

import android.content.Context

/** Local usage counters: how often an AI engine was needed vs a learned skill ran with zero AI. */
object Stats {
    private var ctx: Context? = null
    fun init(c: Context) { ctx = c.applicationContext }
    private fun p() = ctx?.getSharedPreferences("kodos_stats", Context.MODE_PRIVATE)
    private fun add(k: String, v: Long = 1) { p()?.let { it.edit().putLong(k, it.getLong(k, 0) + v).apply() } }
    fun skillRun(ok: Boolean, ms: Long, recovered: Boolean) { add("skill_runs"); if (ok) add("skill_ok"); add("skill_ms", ms); if (recovered) add("recovered"); if (recovered && ok) add("recovered_ok") }
    fun aiAvoided() = add("ai_avoided")
    fun aiCall(engine: String, ms: Long, ok: Boolean) { add("ai_calls"); add("ai_ms", ms); if (ok) add("ai_ok"); add("ai_$engine") }
    fun get(k: String) = p()?.getLong(k, 0) ?: 0
    fun summary(): String {
        val runs = get("skill_runs"); val ai = get("ai_calls")
        return "AI calls: $ai (avg ${if (ai > 0) get("ai_ms") / ai / 1000 else 0}s) · AI calls avoided: ${get("ai_avoided")}\n" +
            "Skill runs: $runs · success ${if (runs > 0) get("skill_ok") * 100 / runs else 0}% · avg ${if (runs > 0) get("skill_ms") / runs / 1000.0 else 0.0}s · recovered ${get("recovered_ok")}/${get("recovered")}"
    }
}
