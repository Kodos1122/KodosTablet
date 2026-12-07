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
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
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
    val agent = Agent(svc, scope, ::appendLog, ::speak, ::askConfirm, ::onRunning, ::aiFallback)

    val store = SkillStore(java.io.File(svc.filesDir, "skills")).also { seedSkills(it) }
    private val skillTools = SkillTools(store, tools) { s -> scope.launch { appendLog(s) } }
    private lateinit var engineBtn: Button

    private fun seedSkills(st: SkillStore) {
        if (st.read(SkillStore.INSTRUCTIONS) == null) {
            val txt = svc.assets.open("INSTRUCTIONS.md").bufferedReader().readText()
            java.io.File(st.dir, SkillStore.INSTRUCTIONS).writeText(txt)
        }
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
        appendLog("  ✓ $answer"); speak(answer)
    }

    /** Runs the task on Claude/Codex CLI in Termux (with fallback to the other CLI). Returns true if an engine produced an answer. */
    private suspend fun cliRun(goal: String, pref: String, rawPrompt: Boolean = false): Boolean {
        if (!TermuxBridge.ready(svc)) { appendLog("  ⚠ Termux bridge not ready (see KODOS app → CLI engines)."); return false }
        if (!McpServer.running) startMcp() // self-heal if it died
        if (!McpServer.running) { appendLog("  ⚠ MCP server is off — enable it in the KODOS app."); return false }
        val prompt = if (rawPrompt) goal else PromptBuilder.build(store.read(SkillStore.INSTRUCTIONS) ?: "", store.index(), store.lessons(), goal)
        val token = McpServer.token(svc)
        for (eng in Engines.order(pref, goal)) {
            appendLog("  🖥 ${if (eng == Engines.CODEX) "Codex" else "Claude"} CLI working…")
            val out = TermuxBridge.run(svc, eng, prompt, token)
            if (Engines.shouldFallBack(out.exit, out.text)) { appendLog("  ✗ $eng: ${out.text.lines().firstOrNull().orEmpty().take(140)}"); continue }
            appendLog("  ✓ ${out.text}"); speak(out.text.take(600))
            skillTools.verifyDirty()
            return true
        }
        return false
    }

    /** Learn the app that is in front (the CLI explores it and writes a skill; the app then verifies it by replay). */
    private fun learnCurrentApp() {
        val pkg = KodosAccessibilityService.instance?.foregroundPackage().orEmpty()
        if (pkg.isEmpty() || pkg == svc.packageName || pkg == "com.zui.launcher") { appendLog("🎓 Open the app you want me to learn first, then tap Learn app."); return }
        val label = AppLauncher.labelFor(svc, pkg)
        appendLog("🎓 Learning $label ($pkg)…")
        agent.runCustom { cliRun(PromptBuilder.build(store.read(SkillStore.INSTRUCTIONS) ?: "", store.index(), store.lessons(), PromptBuilder.learn(label, pkg)), engine().let { if (it == Engines.API) Engines.AUTO else it }, rawPrompt = true) }
    }

    private fun showSkills() { appendLog("📚 Skills (✓ verified):\n" + store.index().trim() + "\nLessons: " + store.lessons().replace("\n", " ").take(200)) }

    /** One spoken command: OpenAI transcription → same path as typed text. */
    private fun speakCommand() {
        if (CaptureService.active) { CaptureService.cancel(svc); appendLog("🎙 cancelled"); return }
        val err = CaptureService.start(svc, { s -> appendLog(s) }) { text, info ->
            if (text == null) appendLog("🎙 $info") else { appendLog("🎙 “$text”"); agent.run(text) }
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
        appendLog("KODOS ready.\nTry: open Gmail · what's on the screen · search youtube for lofi · go to example.com")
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

    private fun buildPanel() {
        val screenW = svc.resources.displayMetrics.widthPixels
        val panelW = minOf(dp(420), screenW - dp(32))

        statusDot = svc.dot(K.OK)
        status = svc.label("", 12f, K.ACCENT, mono = true)
        privacyBtn = svc.button("Pause") { KodosAccessibilityService.observing = !KodosAccessibilityService.observing; updateStatus() }
            .apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f); minWidth = 0; minimumWidth = 0; contentDescription = "Pause or resume screen observation" }
        val minimize = svc.button("–") { togglePanel() }.apply { minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0); contentDescription = "Minimize panel" }

        val header = row(svc).apply {
            addView(svc.label("KODOS", 18f, K.ACCENT, mono = true).apply { letterSpacing = 0.18f }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(privacyBtn, LinearLayout.LayoutParams(-2, dp(K.TOUCH)).apply { rightMargin = dp(8) })
            addView(minimize, LinearLayout.LayoutParams(dp(K.TOUCH), dp(K.TOUCH)))
        }
        val statusRow = row(svc).apply {
            addView(statusDot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(8) })
            addView(status)
        }

        log = svc.label("", 13f, K.TEXT, mono = true).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); setLineSpacing(0f, 1.15f); typeface = android.graphics.Typeface.MONOSPACE }
        scroll = ScrollView(svc).apply { background = svc.shape(K.BG, K.LINE, 12); addView(log) }

        confirmText = svc.label("", 14f, K.WARN, bold = true)
        confirmBox = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = svc.shape(0x22FFB300, K.WARN, 12); setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(confirmText)
            addView(row(svc).apply {
                addView(svc.button("Yes, do it", "primary") { resolveConfirm(true) }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
                addView(svc.button("No", "danger") { resolveConfirm(false) }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
            }, lp().margins(svc, t = 8))
        }

        input = svc.field("Tell KODOS what to do…", InputType.TYPE_CLASS_TEXT).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnTouchListener { v, e -> if (e.action == MotionEvent.ACTION_DOWN) setFocusableMode(true); v.performClick(); false }
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        val run = svc.button("Run", "primary") { submit() }
        val inputRow = row(svc).apply {
            addView(input, LinearLayout.LayoutParams(0, ViewGroup_WRAP, 1f).apply { rightMargin = dp(8) })
            addView(run, LinearLayout.LayoutParams(dp(88), dp(K.TOUCH + 8)))
        }

        micBtn = svc.button("📞  Start voice call") { toggleListening() }.apply { contentDescription = "Start or end the live AI voice call" }
        val mic = micBtn
        stopBtn = svc.button("■  STOP", "danger") { stopAll() }
        val actions = row(svc).apply {
            addView(mic, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
            addView(stopBtn, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
        }

        engineBtn = svc.button("") { cycleEngine() }.apply { contentDescription = "Choose the AI engine" }
        val voiceRow = row(svc).apply {
            addView(svc.button("🎙  Speak") { speakCommand() }.apply { contentDescription = "Speak one command; transcribed with OpenAI" }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
            addView(engineBtn, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
        }
        val learnRow = row(svc).apply {
            addView(svc.button("🎓  Learn app") { learnCurrentApp() }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
            addView(svc.button("📚  Skills") { showSkills() }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
        }
        panel = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = svc.shape(0xF2060C14.toInt(), K.ACCENT, 20, 1); elevation = dp(12).toFloat()
            setPadding(dp(16), dp(12), dp(16), dp(16))
            addView(header)
            addView(statusRow, lp().margins(svc, t = 4))
            addView(scroll, lp(h = dp(200)).margins(svc, t = 12))
            addView(confirmBox, lp().margins(svc, t = 8))
            addView(inputRow, lp().margins(svc, t = 12))
            addView(actions, lp().margins(svc, t = 8))
            addView(voiceRow, lp().margins(svc, t = 8))
            addView(learnRow, lp().margins(svc, t = 8))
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

    private fun setFocusableMode(f: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        panelLp.flags = if (f) panelLp.flags and flag.inv() else panelLp.flags or flag
        if (panel.isAttachedToWindow) wm.updateViewLayout(panel, panelLp)
    }

    fun updateStatus() {
        val obs = KodosAccessibilityService.observing
        val pkg = svc.lastPackage
        val app = if (pkg.isEmpty()) "" else AppLauncher.labelFor(svc, pkg)
        val color = if (agent.running) K.DANGER else if (obs) K.OK else K.WARN
        status.text = if (agent.running) "RUNNING" else if (obs) "OBSERVING  $app".trim() else "PAUSED · not reading screen"
        status.setTextColor(if (obs && !agent.running) K.ACCENT else color)
        (statusDot.background as GradientDrawable).setColor(color)
        privacyBtn.text = if (obs) "Pause" else "Resume"
        engineBtn.text = "⚙  " + engineLabel(engine())
        val lis = ListenService.running
        micBtn.text = if (lis) "📞  End call" else "📞  Start voice call"; micBtn.applyKind(if (lis) "primary" else "ghost")
        if (lis && !agent.running) status.text = status.text.toString() + "  ·  📞 LIVE CALL"
        val ring = if (agent.running) K.DANGER else if (obs) K.ACCENT else K.WARN
        orb.background = orbDrawable(ring); orb.setTextColor(ring)
        outlineColors(ring)
    }

    private fun outlineColors(c: Int) { orb.outlineSpotShadowColor = c; orb.outlineAmbientShadowColor = c }

    private fun onRunning(r: Boolean) { updateStatus(); stopBtn.alpha = if (r) 1f else 0.5f; breathe(!r) }

    private fun submit() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        (svc.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        setFocusableMode(false) // return focus to the app being controlled
        agent.run(t)
    }

    private fun appendLog(s: String) {
        log.append(s + "\n"); scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        if (log.text.length > 6000) log.text = log.text.takeLast(4000)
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

    private suspend fun askConfirm(msg: String): Boolean {
        val d = CompletableDeferred<Boolean>(); confirmation = d
        confirmText.text = "⚠  $msg"; confirmBox.visibility = View.VISIBLE
        if (!panelOpen) togglePanel()
        speak("Please confirm. $msg")
        return try { d.await() } finally { confirmBox.visibility = View.GONE; confirmation = null }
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
