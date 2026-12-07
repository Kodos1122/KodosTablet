package com.kodos.tablet

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.media.MediaPlayer
import java.io.File
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import kotlinx.coroutines.*
import java.util.Locale

/** Persistent movable orb + expandable panel, drawn as accessibility overlay windows (no extra permission). */
class OverlayController(private val svc: KodosAccessibilityService) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private fun dp(v: Int) = svc.dp(v)

    private lateinit var orb: TextView
    private lateinit var panel: LinearLayout
    private lateinit var chat: ChatView
    private lateinit var engineChip: TextView
    private lateinit var input: EditText
    private lateinit var statusDot: View
    private lateinit var status: TextView
    private lateinit var confirmBox: LinearLayout
    private lateinit var confirmText: TextView
    private lateinit var stopBtn: Button
    private lateinit var micBtn: Button
    private lateinit var privacyBtn: Button
    private lateinit var orbLp: WindowManager.LayoutParams
    private lateinit var panelLp: WindowManager.LayoutParams
    private var pulse: ObjectAnimator? = null
    private var panelOpen = false
    private var confirmation: CompletableDeferred<Boolean>? = null
    private var player: MediaPlayer? = null

    private val tools = ScreenTools({ KodosAccessibilityService.instance }, ::askConfirm, { s -> scope.launch { appendLog(s) } })
    private var claudeJob: Job? = null
    /** Text of the last CLI answer (used to read QA verdicts). */
    @Volatile private var lastAnswer = ""
    val agent = Agent(svc, scope, ::appendLog, ::speak, ::askConfirm, ::onRunning, ::aiFallback)

    val store = SkillStore(java.io.File(svc.filesDir, "skills")).also { seedSkills(it) }
    val agents = AgentRegistry(svc).also { it.seed(); Stats.init(svc) }
    private val skillTools = SkillTools(store, tools) { s -> scope.launch { appendLog(s) } }

    private fun seedSkills(st: SkillStore) {
        if (st.read(SkillStore.INSTRUCTIONS) == null) {
            val txt = svc.assets.open("INSTRUCTIONS.md").bufferedReader().readText()
            java.io.File(st.dir, SkillStore.INSTRUCTIONS).writeText(txt)
        }
        for (n in listOf("AGENTS.md", "CLAUDE.md", "SECURITY.md")) if (st.read(n) == null) java.io.File(st.dir, n).writeText(svc.assets.open(n).bufferedReader().readText())
        for (n in svc.assets.list("skills") ?: emptyArray()) if (st.read(n) == null) java.io.File(st.dir, n).writeText(svc.assets.open("skills/$n").bufferedReader().readText())
    }

    private val ui get() = svc.getSharedPreferences("kodos_ui", Context.MODE_PRIVATE)
    /** Engine: api (direct OpenAI/Claude API), auto, claude, codex. Defaults to auto when the Termux bridge is ready. */
    private fun engine(): String = ui.getString("engine", null) ?: if (TermuxBridge.ready(svc)) Engines.AUTO else Engines.API
    private fun engineLabel(e: String) = when (e) { Engines.AUTO -> "Auto (Codex/Claude)"; Engines.CLAUDE -> "Claude CLI"; Engines.CODEX -> "Codex CLI"; else -> "Direct API" }
    private fun cycleEngine() {
        val order = listOf(Engines.API, Engines.AUTO, Engines.CLAUDE, Engines.CODEX)
        val next = order[(order.indexOf(engine()) + 1) % order.size]
        ui.edit().putString("engine", next).apply(); updateStatus(); appendLog("⚙ engine → ${engineLabel(next)}")
    }

    /** Anything the local parser doesn't know goes to the chosen engine (live call → CLI engines → direct Claude API). */
    private suspend fun aiFallback(goal: String) {
        ListenService.session?.takeIf { it.connected }?.let { it.sendText(goal); appendLog("  → sent to the live call"); return }
        val e = engine()
        if (e != Engines.API) { if (cliRun(goal, e)) return }
        val key = Secrets.get(svc, Secrets.ANTHROPIC)
        if (key == null) { appendLog("  ? Set up the CLI engines or add a Claude API key in the KODOS app for open-ended commands."); return }
        appendLog("  ☁ Claude API is working…")
        val answer = try { ClaudeBrain(key, tools, { s -> scope.launch { appendLog(s) } }).run(goal) } catch (e: CancellationException) { throw e } catch (e: Exception) { "Claude error: ${e.message}" }
        chat.assistant(answer, "Claude API"); speak(answer)
    }

    /** Runs the task on Claude/Codex CLI in Termux (with fallback to the other CLI). Returns true if an engine produced an answer. */
    private fun prompt(goal: String, mode: String = "task") = PromptBuilder.build(store.read(SkillStore.INSTRUCTIONS) ?: "", store.index(), store.lessons(), goal,
        shared = (store.read("AGENTS.md") ?: "") + "\n" + (store.read("SECURITY.md") ?: ""), roles = agents.roles(mode))

    private suspend fun cliRun(goal: String, pref: String, rawPrompt: Boolean = false): Boolean {
        if (!TermuxBridge.ready(svc)) { appendLog("  ⚠ Termux bridge not ready (see KODOS app → CLI engines)."); return false }
        if (!McpServer.running) startMcp() // self-heal if it died
        if (!McpServer.running) { appendLog("  ⚠ MCP server is off — enable it in the KODOS app."); return false }
        val prompt = if (rawPrompt) goal else prompt(goal)
        val token = McpServer.token(svc)
        val fast = !rawPrompt && Engines.isMechanical(goal)
        for (eng in Engines.order(pref, goal)) {
            val name = if (eng == Engines.CODEX) "Codex" else "Claude"
            appendLog("  🖥 $name CLI working…")
            val t0 = android.os.SystemClock.elapsedRealtime()
            val out = TermuxBridge.run(svc, eng, prompt, token, effort = if (fast) "low" else "")
            if (Engines.shouldFallBack(out.exit, out.text)) { appendLog("  ✗ $name: ${out.text.lines().firstOrNull().orEmpty().take(140).ifBlank { "failed (exit ${out.exit})" }}"); continue }
            val sec = (android.os.SystemClock.elapsedRealtime() - t0) / 1000.0
            Stats.aiCall(eng, android.os.SystemClock.elapsedRealtime() - t0, true)
            lastAnswer = out.text
            chat.assistant(out.text, "$name CLI · %.0fs".format(sec)); speak(out.text.take(600))
            skillTools.verifyDirty()
            return true
        }
        return false
    }

    /** Entry for typed and spoken commands: a verified skill that explains the command runs with no AI at all. */
    private fun runCommand(text: String) {
        // "teach <task>" / "learn how to <task>": the AI does the task once and writes a reusable skill for it.
        Regex("^(?:teach|learn)(?:\\s+(?:how\\s+)?to)?[:\\s]+(.{6,})$", RegexOption.IGNORE_CASE).find(text.trim())?.let { m ->
            chat.user(text)
            agent.runCustom { cliRun(prompt(PromptBuilder.teach(m.groupValues[1]), "learn"), engine().let { if (it == Engines.API) Engines.AUTO else it }, rawPrompt = true) }
            return
        }
        val refs = store.workflows()
        val hit = SkillMatcher.matchTrigger(text, refs)
        val ref = hit?.first ?: SkillMatcher.match(text, refs)
        if (ref == null) { agent.run(text); return }
        val params = hit?.second ?: emptyMap()
        chat.user(text)
        agent.runCustom {
            appendLog("  ⚡ skill ${ref.app} › ${ref.id.ifBlank { ref.workflow }}${if (params.isEmpty()) "" else " " + params.values.joinToString(", ") { "“$it”" }} (no AI)")
            val r = skillTools.runRef(ref, params)
            if (r.ok) {
                Stats.aiAvoided()
                chat.assistant("Done — ${ref.workflow.replace('_', ' ')} in ${ref.app}.", "skill · %.1fs%s".format(r.ms / 1000.0, if (r.recovered) " · recovered" else "")); speak("Done.")
            } else {
                appendLog("  ✗ skill failed (${r.msg})")
                store.markBroken(ref.pkg, ref.workflow)
                // Self-repair: the Repairer role fixes the workflow, the app re-verifies it, then the original request is retried.
                val j = store.read(ref.file) ?: ""
                appendLog("  🔧 asking the AI to repair ${ref.workflow}, then re-verify…")
                if (cliRun(prompt(PromptBuilder.repair(j, ref.workflow, r.msg), "repair"), engine().let { if (it == Engines.API) Engines.AUTO else it }, rawPrompt = true)) {
                    val fixed = store.workflows().firstOrNull { it.pkg == ref.pkg && it.workflow == ref.workflow && it.verified }
                    if (fixed != null) { appendLog("  ✓ repaired and re-verified — running it again (no AI)"); val r2 = skillTools.runRef(fixed, params); if (r2.ok) { chat.assistant("Done after repairing the skill.", "skill · repaired"); speak("Done."); return@runCustom } }
                }
                aiFallback(text)
            }
        }
    }

    /** Same path as typing a command in the panel (used by the adb test hook). */
    fun runTyped(text: String) { scope.launch(Dispatchers.Main) { if (text.startsWith("!qa:")) { val p = text.split(":"); if (p.size == 4) qaVerify(p[1], p[2], p[3]) } else if (text.startsWith("!verify")) { text.removePrefix("!verify").trim(':', ' ').takeIf { it.isNotEmpty() }?.let { store.dirty.add(it) } ?: store.requeueUnverified(); agent.runCustom { skillTools.verifyDirty(); appendLog("🔎 verification finished") } } else runCommand(text) } }

    /** New launcher app installed: tell the user; learn it automatically only if the user enabled auto-learning. */
    fun onNewApp(pkg: String) {
        if (pkg == svc.packageName) return
        val label = AppLauncher.labelFor(svc, pkg)
        if (svc.packageManager.getLaunchIntentForPackage(pkg) == null) return
        chat.note("New app installed: $label. Open the KODOS app → Library → Apps to learn it" + if (ui.getBoolean("auto_learn", false)) " — auto-learning is on, starting now." else ".")
        if (ui.getBoolean("auto_learn", false) && !agent.running) learnApp(label, pkg)
    }

    fun learnApp(label: String, pkg: String) {
        appendLog("🎓 Learning $label ($pkg)…")
        agent.runCustom { cliRun(prompt(PromptBuilder.learn(label, pkg), "learn"), engine().let { if (it == Engines.API) Engines.AUTO else it }, rawPrompt = true) }
    }

    fun optimizeWorkflow(file: String, wf: String) {
        val j = store.read(file) ?: return
        appendLog("⚙ Optimizer working on $wf…")
        agent.runCustom { cliRun(prompt(PromptBuilder.optimize(j, wf), "optimize"), engine().let { if (it == Engines.API) Engines.AUTO else it }, rawPrompt = true) }
    }

    /** Independent verification by [eng] (the QA role). A failed verdict triggers one Repairer pass and a second QA run. */
    fun qaVerify(file: String, wfId: String, eng: String, repair: Boolean = true) {
        appendLog("🧪 QA: $eng verifying $wfId independently…")
        agent.runCustom { qaLoop(file, wfId, eng, repair) }
    }

    private suspend fun qaLoop(file: String, wfId: String, eng: String, repair: Boolean) {
        val j = store.read(file) ?: return
        if (!cliRun(prompt(PromptBuilder.qa(j, wfId), "qa"), eng, rawPrompt = true)) return
        val line = lastAnswer.lines().lastOrNull { it.contains("QA_RESULT") }.orEmpty()
        val pass = line.contains("PASS") && !line.contains("FAIL")
        store.noteQa(file, wfId, eng, pass, line.take(200))
        appendLog(if (pass) "  ✓ QA PASS by $eng" else "  ✗ QA FAIL by $eng: ${line.ifBlank { "no verdict returned" }.take(200)}")
        if (pass || !repair || line.isBlank()) return
        val name = store.workflowById(wfId)?.second?.optString("name") ?: wfId
        appendLog("  🔧 Repairer fixing $wfId using the QA finding…")
        val fixer = if (eng == Engines.CLAUDE) Engines.CODEX else Engines.CLAUDE
        if (cliRun(prompt(PromptBuilder.repair(store.read(file) ?: "", name, "an independent QA run failed: " + line.take(300)), "repair"), fixer, rawPrompt = true)) {
            appendLog("  ↻ re-running independent QA after the repair…")
            qaLoop(file, wfId, eng, false)
        }
    }

    /** Learn the app that is in front (the CLI explores it and writes a skill; the app then verifies it by replay). */
    private fun learnCurrentApp() {
        val pkg = KodosAccessibilityService.instance?.foregroundPackage().orEmpty()
        if (pkg.isEmpty() || pkg == svc.packageName || pkg == "com.zui.launcher") { appendLog("🎓 Open the app you want me to learn first, then tap Learn app."); return }
        val label = AppLauncher.labelFor(svc, pkg)
        appendLog("🎓 Learning $label ($pkg)…")
        agent.runCustom { cliRun(prompt(PromptBuilder.learn(label, pkg), "learn"), engine().let { if (it == Engines.API) Engines.AUTO else it }, rawPrompt = true) }
    }

    private fun showSkills() { chat.assistant("Learned skills (✓ = verified, replayable with no AI):\n" + store.index().trim() + "\n\nLessons: " + store.lessons().replace("\n", " ").take(300), "skills")
        store.requeueUnverified()
        if (store.dirty.isNotEmpty()) agent.runCustom { appendLog("🔎 verifying unverified skills (no AI) — STOP cancels"); skillTools.verifyDirty(); appendLog("🔎 verification finished") }
    }

    /** One spoken command: OpenAI transcription → same path as typed text. */
    private fun speakCommand() {
        if (CaptureService.active) { CaptureService.cancel(svc); appendLog("🎙 cancelled"); return }
        val err = CaptureService.start(svc, { s -> appendLog(s) }) { text, info ->
            if (text == null) appendLog("⚠ 🎙 $info") else runCommand(text)
        }
        if (err != null) appendLog("🎙 $err")
    }

    private fun params(w: Int, h: Int, focusable: Boolean) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE),
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    /** Glowing orb: radial core, accent ring. */
    private fun orbDrawable(ring: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = dp(32).toFloat()
        colors = intArrayOf((ring and 0x00FFFFFF) or 0x66000000, K.BG)
        setStroke(dp(2), ring)
    }

    fun show() {
        buildOrb(); buildPanel()
        setOrbHidden(svc.getSharedPreferences("kodos_ui", Context.MODE_PRIVATE).getBoolean("orb_hidden", false))
        ListenService.tools = tools; ListenService.log = { s -> appendLog(s) }; ListenService.onState = { updateStatus() }
        McpServer.onActivity = { s -> scope.launch { appendLog(s) } }; McpServer.start(svc, tools, skillTools)
        updateStatus()
        chat.assistant("Hi — I can see and control this tablet. Type or tap 🎙 and tell me what to do.\n- open Gmail\n- what's on the screen\n- find my latest unread email and summarize it", "ready")
    }

    private fun buildOrb() {
        orb = TextView(svc).apply {
            text = "K"; setTextColor(K.ACCENT); setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 24f); typeface = K.MONO
            gravity = Gravity.CENTER; background = orbDrawable(K.ACCENT); elevation = dp(8).toFloat()
            contentDescription = "KODOS orb. Tap to open the command panel, long-press to stop."
            outlineSpotShadowColor = K.ACCENT; outlineAmbientShadowColor = K.ACCENT
        }
        orbLp = params(dp(64), dp(64), false).apply { x = dp(16); y = dp(240) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false; var downAt = 0L
        orb.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = orbLp.x; oy = orbLp.y; moved = false; downAt = System.currentTimeMillis() }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) moved = true
                    if (moved) { orbLp.x = ox + dx.toInt(); orbLp.y = oy + dy.toInt(); wm.updateViewLayout(orb, orbLp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    v.performClick()
                    if (System.currentTimeMillis() - downAt > 700 || agent.running) stopAll() else togglePanel()
                } else snapToEdge()
            }
            true
        }
        wm.addView(orb, orbLp)
        breathe(true)
    }

    private fun snapToEdge() {
        val w = svc.resources.displayMetrics.widthPixels
        val target = if (orbLp.x + dp(32) < w / 2) dp(8) else w - dp(64) - dp(8)
        ValueAnimator.ofInt(orbLp.x, target).apply {
            duration = 180
            addUpdateListener { orbLp.x = it.animatedValue as Int; if (orb.isAttachedToWindow) wm.updateViewLayout(orb, orbLp) }
        }.start()
    }

    /** Idle: slow breathing glow. Running: faster red pulse. */
    private var streaming = false
    private fun breathe(idle: Boolean) {
        pulse?.cancel()
        val hi = if (streaming) 0.4f else 1f
        pulse = ObjectAnimator.ofFloat(orb, View.ALPHA, hi, if (idle) hi * 0.6f else hi * 0.45f).apply {
            duration = if (idle) 1800 else 520; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start()
        }
    }

    private fun chip(text: String, kind: String = "ghost", onClick: () -> Unit) = svc.button(text, kind, onClick).apply {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f); minWidth = 0; minimumWidth = 0; setPadding(dp(6), 0, dp(6), 0); maxLines = 1
    }

    private fun buildPanel() {
        val screenW = svc.resources.displayMetrics.widthPixels
        val panelW = minOf(dp(440), screenW - dp(32))

        statusDot = svc.dot(K.OK)
        status = svc.label("", 12f, K.ACCENT, mono = true).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = dp(190) }
        privacyBtn = chip("Pause") { KodosAccessibilityService.observing = !KodosAccessibilityService.observing; updateStatus() }.apply { contentDescription = "Pause or resume screen observation" }
        val minimize = chip("–") { togglePanel() }.apply { contentDescription = "Minimize panel" }
        engineChip = svc.label("", 11f, K.ACCENT, mono = true).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5)); background = svc.shape(K.ACCENT_DIM, K.LINE_STRONG, 14); contentDescription = "AI engine; tap to change"
            setOnClickListener { cycleEngine() }
        }

        val logo = svc.label("K", 16f, K.ACCENT, mono = true).apply { gravity = Gravity.CENTER; background = svc.shape(K.ACCENT_DIM, K.ACCENT, 12) }
        val header = row(svc).apply {
            addView(logo, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(10) })
            addView(LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL
                addView(svc.label("KODOS", 16f, K.TEXT, mono = true).apply { letterSpacing = 0.18f })
                addView(row(svc).apply {
                    addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(6) }); addView(status)
                }, lp().margins(svc, t = 3))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(privacyBtn, LinearLayout.LayoutParams(dp(72), dp(40)).apply { rightMargin = dp(6) })
            addView(minimize, LinearLayout.LayoutParams(dp(40), dp(40)))
        }

        chat = ChatView(svc)

        confirmText = svc.label("", 14f, K.WARN, bold = true)
        confirmBox = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = svc.shape(0x22FFB300, K.WARN, 14); setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(confirmText)
            addView(row(svc).apply {
                addView(svc.button("Yes, do it", "primary") { resolveConfirm(true) }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
                addView(svc.button("No", "danger") { resolveConfirm(false) }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
            }, lp().margins(svc, t = 10))
        }

        // Input pill: mic · text · send
        input = svc.field("Message KODOS…", InputType.TYPE_CLASS_TEXT).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND; background = null; setPadding(dp(4), 0, dp(4), 0)
            setOnTouchListener { v, e -> if (e.action == MotionEvent.ACTION_DOWN) setFocusableMode(true); v.performClick(); false }
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        val micInline = svc.label("🎙", 18f, K.ACCENT).apply { gravity = Gravity.CENTER; contentDescription = "Speak a command (OpenAI transcription)"; setOnClickListener { speakCommand() } }
        val sendInline = svc.label("➤", 16f, K.ON_ACCENT).apply {
            gravity = Gravity.CENTER; contentDescription = "Send"
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF8CF0FF.toInt(), K.ACCENT_2)).apply { cornerRadius = dp(18).toFloat() }
            setOnClickListener { submit() }
        }
        val inputRow = row(svc).apply {
            background = svc.shape(0xBF030A14.toInt(), K.LINE_STRONG, 24); setPadding(dp(6), dp(4), dp(6), dp(4))
            addView(micInline, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(input, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(sendInline, LinearLayout.LayoutParams(dp(40), dp(40)))
        }

        micBtn = chip("📞 Call") { toggleListening() }.apply { contentDescription = "Start or end the live AI voice call" }
        stopBtn = chip("■ STOP", "danger") { stopAll() }
        val actions = row(svc).apply {
            val w = { LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) } }
            addView(micBtn, w()); addView(chip("🎓 Learn") { learnCurrentApp() }, w()); addView(chip("📚 Skills") { showSkills() }, w())
            addView(stopBtn, LinearLayout.LayoutParams(0, dp(40), 1f))
        }

        panel = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF5081426.toInt(), 0xF5030A14.toInt())).apply { cornerRadius = dp(24).toFloat(); setStroke(dp(1), K.LINE_STRONG) }
            elevation = dp(16).toFloat(); setPadding(dp(16), dp(14), dp(16), dp(16))
            addView(header)
            addView(engineChip, lp(w = -2).margins(svc, t = 10))
            addView(chat.view, lp(h = dp(300)).margins(svc, t = 10))
            addView(confirmBox, lp().margins(svc, t = 8))
            addView(inputRow, lp().margins(svc, t = 10))
            addView(actions, lp().margins(svc, t = 10))
        }
        panelLp = params(panelW, -2, false).apply { x = dp(16); y = dp(120); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN }
        wm.addView(panel, panelLp)
    }

    /** While the Windows desktop (KODOS Connect) is in front the orb shrinks and dims so it never covers work. */
    fun onForeground(pkg: String) {
        val now = pkg == "com.kodos.connect"
        if (now == streaming) return
        streaming = now
        val size = if (now) dp(44) else dp(64)
        orbLp.width = size; orbLp.height = size
        if (orb.isAttachedToWindow) wm.updateViewLayout(orb, orbLp)
        if (now && panelOpen) togglePanel()
        breathe(!agent.running)
    }

    /** Completely hide (or restore) the orb; the voice call keeps working while hidden. */
    fun setOrbHidden(hidden: Boolean) {
        orb.visibility = if (hidden) View.GONE else View.VISIBLE
        if (hidden && panelOpen) togglePanel()
        svc.getSharedPreferences("kodos_ui", Context.MODE_PRIVATE).edit().putBoolean("orb_hidden", hidden).apply()
    }

    fun hide() {
        McpServer.stop(); McpServer.onActivity = null
        ListenService.onState = null; ListenService.tools = null; pulse?.cancel(); scope.cancel(); player?.release()
        runCatching { wm.removeView(orb) }; runCatching { wm.removeView(panel) }
    }

    private fun togglePanel() {
        panelOpen = !panelOpen
        if (panelOpen) {
            // Open beside the orb, kept fully on screen.
            val m = svc.resources.displayMetrics
            val pw = panelLp.width
            panelLp.x = if (orbLp.x + dp(32) < m.widthPixels / 2) orbLp.x + dp(72) else orbLp.x - pw - dp(8)
            panelLp.x = panelLp.x.coerceIn(dp(8), (m.widthPixels - pw - dp(8)).coerceAtLeast(dp(8)))
            panelLp.y = orbLp.y.coerceIn(dp(24), (m.heightPixels - dp(520)).coerceAtLeast(dp(24)))
            wm.updateViewLayout(panel, panelLp)
        } else setFocusableMode(false)
        panel.visibility = if (panelOpen) View.VISIBLE else View.GONE
        updateStatus()
    }

    private var yBeforeTyping = -1
    private fun setFocusableMode(f: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        // Overlay windows are not resized by the keyboard, so lift the panel to the top while typing and put it back afterwards.
        if (f && yBeforeTyping < 0) { yBeforeTyping = panelLp.y; panelLp.y = dp(8) } else if (!f && yBeforeTyping >= 0) { panelLp.y = yBeforeTyping; yBeforeTyping = -1 }
        panelLp.flags = if (f) panelLp.flags and flag.inv() else panelLp.flags or flag
        if (panel.isAttachedToWindow) wm.updateViewLayout(panel, panelLp)
    }

    fun updateStatus() {
        val obs = KodosAccessibilityService.observing
        val pkg = svc.lastPackage
        val app = if (pkg.isEmpty()) "" else AppLauncher.labelFor(svc, pkg)
        val color = if (agent.running) K.DANGER else if (obs) K.OK else K.WARN
        status.text = if (agent.running) "WORKING…" else if (obs) "OBSERVING  $app".trim() else "PAUSED · not reading screen"
        status.setTextColor(if (obs && !agent.running) K.ACCENT else color)
        (statusDot.background as GradientDrawable).setColor(color)
        privacyBtn.text = if (obs) "Pause" else "Resume"
        engineChip.text = "⚙  " + engineLabel(engine())
        val lis = ListenService.running
        micBtn.text = if (lis) "📞 End" else "📞 Call"; micBtn.applyKind(if (lis) "primary" else "ghost")
        if (lis && !agent.running) status.text = status.text.toString() + "  ·  📞 LIVE CALL"
        val ring = if (agent.running) K.DANGER else if (obs) K.ACCENT else K.WARN
        orb.background = orbDrawable(ring); orb.setTextColor(ring)
        outlineColors(ring)
    }

    private fun outlineColors(c: Int) { orb.outlineSpotShadowColor = c; orb.outlineAmbientShadowColor = c }

    private fun onRunning(r: Boolean) { updateStatus(); stopBtn.alpha = if (r) 1f else 0.55f; breathe(!r); chat.working(r) }

    private fun submit() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        (svc.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        setFocusableMode(false) // return focus to the app being controlled
        runCommand(t)
    }

    private val recent = java.util.ArrayDeque<String>()
    fun recentLog(): List<String> = synchronized(recent) { recent.toList() }
    private val logFile by lazy { java.io.File(svc.filesDir, "kodos.log") }
    private fun appendLog(s: String) { try { if (logFile.length() > 200_000) logFile.writeText(""); logFile.appendText(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + " " + s.replace("\n", " | ") + "\n") } catch (_: Exception) {}; synchronized(recent) { s.lines().filter { it.isNotBlank() }.forEach { recent.add(it.trim().take(160)); if (recent.size > 30) recent.removeFirst() } }; s.lines().forEach { chat.line(it) } }

    /** Run a verified workflow from the Library with no AI (same engine as the voice/typed fast path). */
    fun runSkill(ref: SkillStore.Ref, params: Map<String, String>) {
        agent.runCustom {
            appendLog("  ⚡ skill ${ref.app} › ${ref.id.ifBlank { ref.workflow }} (no AI)")
            val r = skillTools.runRef(ref, params)
            if (r.ok) { Stats.aiAvoided(); appendLog("  ✓ done in %.1fs%s".format(r.ms / 1000.0, if (r.recovered) " (recovered)" else "")) } else appendLog("  ✗ ${r.msg}")
        }
    }

    /** Spoken replies for typed/local commands via OpenAI speech. During a live call the model speaks for itself. */
    private fun speak(text: String) {
        if (ListenService.running) return
        val key = Secrets.get(svc, Secrets.OPENAI) ?: return
        scope.launch {
            val f = withContext(Dispatchers.IO) {
                try {
                    val c = (java.net.URL("https://api.openai.com/v1/audio/speech").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"; doOutput = true; connectTimeout = 8000; readTimeout = 30000
                        setRequestProperty("Authorization", "Bearer $key"); setRequestProperty("Content-Type", "application/json")
                        outputStream.use { it.write(org.json.JSONObject().put("model", "gpt-4o-mini-tts").put("voice", "marin").put("input", text.take(600)).put("response_format", "mp3").toString().toByteArray()) }
                    }
                    if (c.responseCode != 200) null else File.createTempFile("say", ".mp3", svc.cacheDir).also { f -> c.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } } }
                } catch (_: Exception) { null }
            } ?: return@launch
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(f.absolutePath)
                setOnCompletionListener { it.release(); f.delete(); if (player === it) player = null }
                setOnErrorListener { mp, _, _ -> mp.release(); f.delete(); true }
                setOnPreparedListener { it.start() }; prepareAsync()
            }
        }
    }

    /** Always runs on the main thread (callers include the MCP server's IO threads). Auto-declines after 90 s. */
    private suspend fun askConfirm(msg: String): Boolean = withContext(Dispatchers.Main.immediate) {
        confirmation?.complete(false)
        val d = CompletableDeferred<Boolean>(); confirmation = d
        confirmText.text = "⚠  $msg"; confirmBox.visibility = View.VISIBLE
        if (!panelOpen) togglePanel()
        speak("Please confirm. $msg")
        try { withTimeoutOrNull(90_000) { d.await() } ?: false } finally { confirmBox.visibility = View.GONE; if (confirmation === d) confirmation = null }
    }

    private fun resolveConfirm(v: Boolean) { confirmation?.complete(v) }

    /** Start or end the live OpenAI Realtime voice call. */
    /** Emergency stop: local commands, Claude, and any tool work in the live call. The call itself stays connected. */
    fun startMcp() { McpServer.onActivity = { s -> scope.launch { appendLog(s) } }; McpServer.start(svc, tools, skillTools) }

    private fun stopAll() { McpServer.cancelAll(); TermuxBridge.stop(svc); CaptureService.cancel(svc); agent.stop(); ListenService.session?.cancelWork(); player?.release(); player = null; appendLog("■ everything stopped") }

    private fun toggleListening() {
        val wasRunning = ListenService.running
        val err = ListenService.toggle(svc)
        if (err != null) appendLog("📞 $err") else if (!wasRunning) appendLog("📞 connecting…")
        updateStatus()
    }

    private companion object { const val ViewGroup_WRAP = android.view.ViewGroup.LayoutParams.WRAP_CONTENT }
}
