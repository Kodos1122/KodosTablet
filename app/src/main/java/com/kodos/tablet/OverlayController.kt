package com.kodos.tablet

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import kotlinx.coroutines.*
import java.util.Locale

/** Persistent movable orb + expandable panel, drawn as accessibility overlay windows (no extra permission). */
class OverlayController(private val svc: KodosAccessibilityService) {
    private val NEON = 0xFF00E5FF.toInt()
    private val RED = 0xFFFF1744.toInt()
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dp = svc.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private lateinit var orb: TextView
    private lateinit var panel: LinearLayout
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var confirmRow: LinearLayout
    private lateinit var confirmText: TextView
    private lateinit var stopBtn: Button
    private lateinit var privacyBtn: Button
    private lateinit var orbLp: WindowManager.LayoutParams
    private lateinit var panelLp: WindowManager.LayoutParams
    private var panelOpen = false
    private var confirmation: CompletableDeferred<Boolean>? = null
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null

    val core = CoreClient(svc)
    val agent = Agent(svc, scope, ::appendLog, ::speak, ::askConfirm, ::onRunning, core)

    private fun lp(w: Int, h: Int, focusable: Boolean) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE),
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun box(fill: Int, stroke: Int, radius: Float = 0f, oval: Boolean = false) = GradientDrawable().apply {
        setColor(fill); setStroke(px(2), stroke)
        if (oval) shape = GradientDrawable.OVAL else cornerRadius = radius
    }

    private fun btn(text: String, color: Int = NEON) = Button(svc).apply {
        this.text = text; setTextColor(color); isAllCaps = false; background = box(Color.BLACK, color, px(10).toFloat())
        setPadding(px(10), 0, px(10), 0)
    }

    fun show() {
        tts = TextToSpeech(svc) { if (it == TextToSpeech.SUCCESS) tts?.language = Locale.getDefault() }

        orb = TextView(svc).apply {
            text = "K"; setTextColor(NEON); textSize = 22f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = box(Color.BLACK, NEON, oval = true); elevation = px(8).toFloat()
        }
        orbLp = lp(px(64), px(64), false).apply { x = px(12); y = px(220) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false; var downAt = 0L
        orb.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = orbLp.x; oy = orbLp.y; moved = false; downAt = System.currentTimeMillis() }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (Math.abs(dx) > px(8) || Math.abs(dy) > px(8)) moved = true
                    if (moved) { orbLp.x = ox + dx.toInt(); orbLp.y = oy + dy.toInt(); wm.updateViewLayout(orb, orbLp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    if (System.currentTimeMillis() - downAt > 700 || agent.running) agent.stop() // long-press / tap while running = emergency stop
                    else togglePanel()
                }
            }
            true
        }
        wm.addView(orb, orbLp)

        status = TextView(svc).apply { setTextColor(NEON); textSize = 12f; typeface = Typeface.MONOSPACE }
        log = TextView(svc).apply { setTextColor(Color.WHITE); textSize = 13f; typeface = Typeface.MONOSPACE; setPadding(px(4), px(4), px(4), px(4)) }
        scroll = ScrollView(svc).apply { addView(log) }
        input = EditText(svc).apply {
            hint = "Tell KODOS what to do…"; setHintTextColor(0xFF557788.toInt()); setTextColor(Color.WHITE); textSize = 15f
            setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEND; background = box(Color.BLACK, NEON, px(8).toFloat())
            setPadding(px(10), px(8), px(10), px(8))
            setOnTouchListener { v, e -> if (e.action == MotionEvent.ACTION_DOWN) setFocusableMode(true); v.performClick(); false }
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        val send = btn("Run").apply { setOnClickListener { submit() } }
        val mic = btn("🎤 Hold").apply {
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> startListening()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { recognizer?.stopListening(); v.performClick() }
                }
                true
            }
        }
        stopBtn = btn("■ STOP", RED).apply { setOnClickListener { agent.stop() } }
        privacyBtn = btn("Pause observing").apply {
            setOnClickListener { KodosAccessibilityService.observing = !KodosAccessibilityService.observing; updateStatus() }
        }
        val close = btn("–").apply { setOnClickListener { togglePanel() } }
        confirmText = TextView(svc).apply { setTextColor(0xFFFFD600.toInt()); textSize = 14f }
        confirmRow = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(confirmText)
            addView(LinearLayout(svc).apply {
                addView(btn("Yes, do it").apply { setOnClickListener { resolveConfirm(true) } })
                addView(btn("No", RED).apply { setOnClickListener { resolveConfirm(false) } })
            })
        }
        panel = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; background = box(0xF2000000.toInt(), NEON, px(16).toFloat()); setPadding(px(12), px(10), px(12), px(12))
            visibility = View.GONE
            addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(svc).apply { text = "KODOS"; setTextColor(NEON); textSize = 18f; typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(privacyBtn); addView(close)
            })
            addView(status)
            addView(scroll, LinearLayout.LayoutParams(-1, px(210)))
            addView(confirmRow)
            addView(input, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(svc).apply { addView(send); addView(mic); addView(stopBtn) })
        }
        panelLp = lp(px(380), -2, false).apply { x = px(90); y = px(120); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN }
        wm.addView(panel, panelLp)
        updateStatus()
        appendLog("KODOS ready. Try: open Gmail · what's on the screen · search youtube for lofi · go to example.com")
    }

    fun hide() {
        scope.cancel(); tts?.shutdown(); recognizer?.destroy()
        runCatching { wm.removeView(orb) }; runCatching { wm.removeView(panel) }
    }

    private fun togglePanel() {
        panelOpen = !panelOpen
        panel.visibility = if (panelOpen) View.VISIBLE else View.GONE
        if (!panelOpen) setFocusableMode(false)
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
        status.text = if (obs) "● OBSERVING  ${if (pkg.isEmpty()) "" else AppLauncher.labelFor(svc, pkg)}" else "○ PAUSED — not reading screen"
        status.setTextColor(if (obs) NEON else 0xFFFFAB00.toInt())
        privacyBtn.text = if (obs) "Pause observing" else "Resume observing"
        orb.background = box(Color.BLACK, if (agent.running) RED else if (obs) NEON else 0xFFFFAB00.toInt(), oval = true)
    }

    private fun onRunning(r: Boolean) { updateStatus(); stopBtn.alpha = if (r) 1f else 0.5f }

    private fun submit() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        (svc.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        setFocusableMode(false) // give focus back to the app being controlled
        agent.run(t)
    }

    private fun appendLog(s: String) {
        log.append(s + "\n"); scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        if (log.text.length > 6000) log.text = log.text.takeLast(4000)
    }

    private fun speak(s: String) { tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "kodos") }

    private suspend fun askConfirm(msg: String): Boolean {
        val d = CompletableDeferred<Boolean>(); confirmation = d
        confirmText.text = "⚠ $msg"; confirmRow.visibility = View.VISIBLE
        if (!panelOpen) togglePanel()
        speak("Please confirm. $msg")
        return try { d.await() } finally { confirmRow.visibility = View.GONE; confirmation = null }
    }

    private fun resolveConfirm(v: Boolean) { confirmation?.complete(v) }

    private fun startListening() {
        if (svc.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            appendLog("Microphone permission missing — open the KODOS app and tap 'Grant microphone'."); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(svc)) { appendLog("No speech recognizer available on this device."); return }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(svc).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(r: Bundle?) {
                    val t = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (t.isNullOrBlank()) appendLog("🎤 (nothing heard)") else { appendLog("🎤 \"$t\""); agent.run(t) }
                }
                override fun onError(error: Int) { appendLog("🎤 error $error") }
                override fun onReadyForSpeech(p: Bundle?) { appendLog("🎤 listening…") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
        }
    }
}
