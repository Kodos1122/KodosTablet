package com.kodos.tablet

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject

/** Universal Skill Library · Agents Manager · Application Learning Manager · usage statistics. */
class LibraryActivity : Activity() {
    private lateinit var body: LinearLayout
    private lateinit var live: TextView
    private var tab = "skills"
    private val tabBtns = LinkedHashMap<String, Button>()
    private val h = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable { override fun run() { live.text = liveText(); if (tab == "stats") render(); h.postDelayed(this, 2000) } }
    private val oc get() = KodosAccessibilityService.instance?.overlayController()
    private val store get() = oc?.store
    private var shown: String? = null // skill file whose SKILL.md is expanded

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        live = label("", 12f, K.MUTED, mono = true).apply { setLineSpacing(0f, 1.25f) }
        val tabs = row(this).apply {
            listOf("skills" to "📚 Skills", "agents" to "🤖 Agents", "apps" to "🎓 Apps", "stats" to "📊 Usage").forEach { (k, t) ->
                val btn = button(t, "ghost") { tab = k; shown = null; render() }; tabBtns[k] = btn
                addView(btn, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
            }
        }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row(this@LibraryActivity).apply {
                addView(button("←") { finish() }, LinearLayout.LayoutParams(dp(56), dp(K.TOUCH)))
                addView(label("Library", 24f, K.TEXT).apply { typeface = K.SANS_MED }, lp(w = 0, weight = 1f).margins(this@LibraryActivity, l = 12))
            })
            addView(card().apply { addView(cardTitle("⚡", "Live")); addView(live, lp().margins(this@LibraryActivity, t = 8)) }, lp().margins(this@LibraryActivity, t = 16))
            addView(tabs, lp().margins(this@LibraryActivity, t = 16))
            addView(body, lp().margins(this@LibraryActivity, t = 16))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(K.BG); isFillViewport = true
            addView(FrameLayout(context).apply { addView(column, FrameLayout.LayoutParams(dp(720), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)) })
            setOnApplyWindowInsetsListener { v, ins -> val bars = ins.getInsets(android.view.WindowInsets.Type.systemBars()); v.setPadding(dp(16) + bars.left, dp(16) + bars.top, dp(16) + bars.right, dp(24) + bars.bottom); ins }
        })
    }

    override fun onResume() { super.onResume(); render(); h.post(ticker) }
    override fun onPause() { super.onPause(); h.removeCallbacks(ticker) }

    private fun liveText() = oc?.recentLog()?.takeLast(6)?.joinToString("\n")?.ifBlank { null } ?: "Idle. Learning and skill runs show up here."

    private fun add(v: View, topDp: Int = 12) = body.addView(v, lp().margins(this, t = topDp))

    private fun render() {
        body.removeAllViews()
        tabBtns.forEach { (k, b) -> b.applyKind(if (k == tab) "primary" else "ghost") }
        if (oc == null || store == null) { add(label("Turn on the KODOS accessibility service first — the library lives in it.", 14f, K.WARN)); return }
        when (tab) { "skills" -> skills(); "agents" -> agents(); "apps" -> apps(); else -> stats() }
    }

    // ---------- skills ----------
    private fun skills() {
        val st = store!!; val files = st.list().filter { it.endsWith(".json") }
        if (files.isEmpty()) add(label("No skills yet. Ask Claude or Codex to do a task, or learn an app in the Apps tab.", 14f, K.MUTED))
        for (f in files) {
            val j = st.skill(f) ?: continue; val w = j.optJSONArray("workflows") ?: continue
            val ok = (0 until w.length()).count { w.getJSONObject(it).optBoolean("verified") }
            add(card().apply {
                addView(cardTitle("📚", j.optString("app", f), "v${j.optInt("version", 1)} · $ok/${w.length()} ✓", if (ok == w.length()) K.OK else K.WARN))
                addView(label(j.optString("package") + (if (st.history(f).isNotEmpty()) "   · ${st.history(f).size} older version(s) kept" else ""), 11f, K.MUTED, mono = true), lp().margins(this@LibraryActivity, t = 6))
                for (i in 0 until w.length()) addView(workflowRow(f, j, w.getJSONObject(i)), lp().margins(this@LibraryActivity, t = 12))
                addView(button(if (shown == f) "Hide SKILL.md" else "View SKILL.md") { shown = if (shown == f) null else f; render() }, lp().margins(this@LibraryActivity, t = 12))
                if (shown == f) addView(label(SkillDocs.render(j), 12f, K.TEXT, mono = true).apply { setLineSpacing(0f, 1.2f); setTextIsSelectable(true) }, lp().margins(this@LibraryActivity, t = 8))
            })
        }
        val l = st.lessons(); if (l != "(none yet)") add(card().apply { addView(cardTitle("🧠", "Lessons (shared memory)")); addView(label(l, 12f, K.MUTED), lp().margins(this@LibraryActivity, t = 8)) })
    }

    private fun workflowRow(file: String, j: JSONObject, w: JSONObject): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)); background = shape(0x1461E8FF, K.LINE, 12)
        val id = w.optString("id").ifBlank { w.optString("name") }
        val ver = w.optBoolean("verified")
        addView(row(context).apply {
            addView(label(id, 14f, K.TEXT, mono = true), lp(w = 0, weight = 1f))
            addView(label(if (ver) "✓ verified" else if (w.optBoolean("tried")) "✗ failed" else "… pending", 11f, if (ver) K.OK else K.WARN, mono = true))
        })
        val ps = w.optJSONArray("params"); val params = (0 until (ps?.length() ?: 0)).map { ps!!.opt(it).let { p -> if (p is JSONObject) p.optString("name") else p.toString() } }
        val trig = w.optJSONArray("triggers")
        if (trig != null && trig.length() > 0) addView(label("say: " + (0 until trig.length()).joinToString("  ·  ") { "“" + trig.getString(it) + "”" }, 12f, K.MUTED), lp().margins(this@LibraryActivity, t = 4))
        w.optJSONObject("qa")?.let { addView(label("independent QA by ${it.optString("by")}: ${if (it.optBoolean("pass")) "PASS" else "FAIL"}", 11f, if (it.optBoolean("pass")) K.OK else K.DANGER, mono = true), lp().margins(this@LibraryActivity, t = 4)) }
        val input = if (params.isNotEmpty()) field(params.first(), InputType.TYPE_CLASS_TEXT).also { addView(it, lp().margins(this@LibraryActivity, t = 8)) } else null
        addView(row(context).apply {
            addView(button("▶ Run (no AI)", "primary") {
                val r = store!!.workflows().firstOrNull { it.file == file && (it.id == id || it.workflow == id) } ?: return@button
                val pm = if (params.isNotEmpty()) mapOf(params.first() to SkillStore.clean(input?.text?.toString().orEmpty())) else emptyMap()
                if (params.isNotEmpty() && pm.values.first().isBlank()) { Toast.makeText(context, "Enter ${params.first()} first", Toast.LENGTH_SHORT).show(); return@button }
                oc?.runSkill(r, pm)
            }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
            addView(button("⚙ Optimize") { oc?.optimizeWorkflow(file, w.optString("name")) }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
            addView(button("🧪 QA · Codex") { oc?.qaVerify(file, id, Engines.CODEX) }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
            addView(button("🧪 QA · Claude") { oc?.qaVerify(file, id, Engines.CLAUDE) }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
        }, lp().margins(this@LibraryActivity, t = 8))
    }

    // ---------- agents ----------
    private fun agents() {
        val ag = oc!!.agents
        add(label("Roles are loaded into a prompt only when the task needs them. Shared rules: AGENTS.md, CLAUDE.md, INSTRUCTIONS.md, SECURITY.md (user-owned — agents cannot edit them).", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) })
        for (n in AgentRegistry.ALL) add(card().apply {
            addView(row(context).apply {
                addView(cardTitle("🤖", n.replace('_', ' ').replaceFirstChar { it.uppercase() }), lp(w = 0, weight = 1f))
                addView(Switch(context).apply { isChecked = ag.enabled(n); setOnCheckedChangeListener { _, v -> ag.setEnabled(n, v) } })
            })
            addView(label(AgentRegistry.BLURB[n].orEmpty(), 13f, K.TEXT), lp().margins(this@LibraryActivity, t = 8))
            addView(label("used ${ag.uses(n)}× " + (if (ag.lastUsed(n) > 0) "· last " + android.text.format.DateUtils.getRelativeTimeSpanString(ag.lastUsed(n)) else "· never"), 11f, K.MUTED, mono = true), lp().margins(this@LibraryActivity, t = 4))
            addView(label(ag.text(n), 12f, K.MUTED).apply { setLineSpacing(0f, 1.25f) }, lp().margins(this@LibraryActivity, t = 8))
        })
    }

    // ---------- apps ----------
    private fun apps() {
        val st = store!!; val prefs = getSharedPreferences("kodos_ui", MODE_PRIVATE)
        add(card().apply {
            addView(row(context).apply {
                addView(label("Auto-learn newly installed apps", 14f, K.TEXT), lp(w = 0, weight = 1f))
                addView(Switch(context).apply { isChecked = prefs.getBoolean("auto_learn", false); setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("auto_learn", v).apply() } })
            })
            addView(label("Off by default: learning uses your Claude/Codex subscription. New apps are always detected and listed here.", 12f, K.MUTED), lp().margins(this@LibraryActivity, t = 6))
        })
        val learned = st.workflows().groupBy { it.pkg }
        val installed = AppLauncher.installed(this).filter { it.pkg != packageName }.distinctBy { it.pkg }
        for (a in installed.sortedWith(compareBy({ learned.containsKey(it.pkg) }, { it.label.lowercase() }))) {
            val wfs = learned[a.pkg].orEmpty()
            add(row(this).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10)); background = shape(0x1461E8FF, K.LINE, 12)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label(a.label, 14f, K.TEXT))
                    addView(label(if (wfs.isEmpty()) "not learned yet" else wfs.joinToString("  ") { (it.id.ifBlank { it.workflow }) + if (it.verified) "✓" else "?" }, 11f, if (wfs.isEmpty()) K.MUTED else K.OK, mono = true), lp().margins(this@LibraryActivity, t = 2))
                }, lp(w = 0, weight = 1f))
                addView(button(if (wfs.isEmpty()) "Learn" else "Re-learn", if (wfs.isEmpty()) "primary" else "ghost") { oc?.learnApp(a.label, a.pkg); Toast.makeText(context, "Learning ${a.label} — watch the Live box", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(dp(110), dp(K.TOUCH)))
            }, 8)
        }
    }

    // ---------- stats ----------
    private fun stats() {
        add(card().apply { addView(cardTitle("📊", "Execution & AI usage")); addView(label(Stats.summary(), 14f, K.TEXT, mono = true).apply { setLineSpacing(0f, 1.4f) }, lp().margins(this@LibraryActivity, t = 12))
            addView(label("Claude CLI calls: ${Stats.get("ai_claude")} · Codex CLI calls: ${Stats.get("ai_codex")}", 12f, K.MUTED, mono = true), lp().margins(this@LibraryActivity, t = 8)) })
        add(label("“AI calls avoided” counts commands that a verified skill ran locally with no Claude/Codex call and no screenshot analysis.", 12f, K.MUTED))
    }
}
