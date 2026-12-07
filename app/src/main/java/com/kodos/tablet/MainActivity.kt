package com.kodos.tablet

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    private val scope = MainScope()
    private lateinit var core: CoreClient
    private var coreNote = ""

    private class StatusRow(val dot: View, val state: TextView, val action: View)
    private lateinit var a11y: StatusRow
    private lateinit var mic: StatusRow
    private lateinit var coreRow: StatusRow
    private lateinit var coreMsg: TextView
    private lateinit var brainMsg: TextView
    private lateinit var listenBtn: android.widget.Button

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        core = CoreClient(this)

        // ---- Header: cognitive core + kodosspace welcome copy ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(CoreView(context), LinearLayout.LayoutParams(dp(168), dp(168)))
            addView(label("KODOS", 26f, K.TEXT).apply { letterSpacing = 0.3f; typeface = K.SANS_MED }, lp(w = -2).margins(this@MainActivity, t = 8))
            addView(caption("Your personal intelligence  ·  Tablet v0.1.3", K.ACCENT), lp(w = -2).margins(this@MainActivity, t = 8))
        }

        // ---- System status card ----
        a11y = statusRow("Accessibility", "Enable") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        mic = statusRow("Microphone", "Grant") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 1) }
        coreRow = statusRow("KODOS Core", "Check") { checkCore() }
        val statusCard = card().apply {
            addView(caption("System"))
            listOf(a11y, mic, coreRow).forEach { addView(rowView(it), lp().margins(this@MainActivity, t = 8)) }
        }

        // ---- Sign-in card ----
        val email = field("Email", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS).apply {
            setAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
        }
        val pass = field("Password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        coreMsg = label("", 13f, K.MUTED)
        fun signIn() {
            val e = email.text.toString().trim(); val p = pass.text.toString()
            if (e.isEmpty() || p.isEmpty()) { coreNote = "Enter email and password."; render(); return }
            pass.setText(""); coreNote = "Signing in…"; render()
            scope.launch { coreNote = core.signIn(e, p) ?: "Signed in."; render() }
        }
        pass.setOnEditorActionListener { _, _, _ -> signIn(); true }
        val signCard = card().apply {
            addView(label(if (core.signedIn) "Welcome back." else "Welcome to KODOS.", 28f, K.TEXT).apply { letterSpacing = -0.03f }, lp().margins(this@MainActivity, t = 0))
            addView(label("Your conversations, your memory, your workspace. One account to bring it all together.", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            addView(caption("Email"), lp().margins(this@MainActivity, t = 20))
            addView(email, lp().margins(this@MainActivity, t = 8))
            addView(caption("Password"), lp().margins(this@MainActivity, t = 16))
            addView(pass, lp().margins(this@MainActivity, t = 8))
            addView(button("Enter workspace  →", "primary") { signIn() }, lp().margins(this@MainActivity, t = 20))
            addView(button("Sign out") { core.signOut(); coreNote = "Signed out."; render() }, lp().margins(this@MainActivity, t = 8))
            addView(coreMsg, lp().margins(this@MainActivity, t = 12))
            addView(caption("Secure sign-in  ·  Your private KODOS account").apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp().margins(this@MainActivity, t = 16))
        }

        // ---- AI brain: choose which model KODOS Core uses (existing /api/assistant/settings) ----
        brainMsg = label("Sign in to choose the AI model.", 13f, K.MUTED)
        fun brain(p: String?) { if (!core.signedIn) { brainMsg.text = "Sign in first."; return }
            brainMsg.text = "Working…"; scope.launch { brainMsg.text = if (p == null) core.brain() else core.setBrain(p) } }
        val brainCard = card().apply {
            addView(caption("AI brain"))
            addView(label("Claude plans each step and answers; voice uses KODOS AI speech (not Android's voice).", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            addView(row(context).apply {
                addView(button("Use Claude", "primary") { brain("claude") }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
                addView(button("Use OpenAI") { brain("openai") }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
            }, lp().margins(this@MainActivity, t = 12))
            addView(brainMsg, lp().margins(this@MainActivity, t = 12))
            addView(caption("Voice"), lp().margins(this@MainActivity, t = 20))
            addView(label("Always-listening: KODOS hears you hands-free, transcribes with KODOS AI and answers in your KODOS voice. The mic is open only while this is ON.", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            listenBtn = button("🎙  Listening OFF") {
                val err = ListenService.toggle(this@MainActivity); if (err != null) brainMsg.text = err; render()
            }
            addView(listenBtn, lp().margins(this@MainActivity, t = 12))
        }

        // ---- Guide / privacy ----
        val guide = card().apply {
            addView(caption("How it works"))
            addView(label("Enable accessibility, then the glowing K orb floats over every app.\nTap: open panel · Drag: move · Long-press: STOP.", 14f, K.TEXT),
                lp().margins(this@MainActivity, t = 8))
            addView(label("KODOS never reads password fields or protected apps, never sends email without confirmation, and shows ● OBSERVING whenever it can read the screen.", 13f, K.MUTED),
                lp().margins(this@MainActivity, t = 8))
        }

        // ---- Centered, max-width column; scrolls; respects system bars ----
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            listOf<View>(header, signCard, brainCard, statusCard, guide).forEachIndexed { i, v ->
                addView(v, lp().margins(this@MainActivity, t = if (i == 0) 0 else 16))
            }
        }
        val frame = FrameLayout(this)
        frame.addView(column, FrameLayout.LayoutParams(dp(560), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        val scroll = ScrollView(this).apply {
            setBackgroundColor(K.BG); isFillViewport = true; clipToPadding = false
            addView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            setOnApplyWindowInsetsListener { v, ins ->
                val bars = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
                v.setPadding(dp(16) + bars.left, dp(24) + bars.top, dp(16) + bars.right, dp(24) + bars.bottom); ins
            }
        }
        // Column should shrink on narrow screens: cap width at 560dp but never exceed the screen.
        scroll.viewTreeObserver.addOnGlobalLayoutListener {
            val avail = scroll.width - scroll.paddingLeft - scroll.paddingRight
            val w = minOf(avail, dp(560))
            val p = column.layoutParams
            if (p.width != w && w > 0) { p.width = w; column.layoutParams = p }
        }
        setContentView(scroll)
        window.setDecorFitsSystemWindows(false)
        render()
    }

    private fun statusRow(name: String, actionText: String, onAction: () -> Unit): StatusRow {
        val d = dot(K.MUTED)
        val state = label("", 13f, K.MUTED)
        val action = button(actionText) { onAction() }
        return StatusRow(d, state, action).also { tags[it] = name }
    }
    private val tags = HashMap<StatusRow, String>()

    private fun rowView(r: StatusRow): View = row(this).apply {
        minimumHeight = dp(K.TOUCH)
        addView(r.dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(tags[r] ?: "", 15f, K.TEXT, bold = true))
            addView(r.state, lp().margins(this@MainActivity, t = 2))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(r.action, LinearLayout.LayoutParams(dp(104), dp(K.TOUCH)))
    }

    private fun set(r: StatusRow, ok: Boolean, warn: Boolean, text: String) {
        val c = if (ok) K.OK else if (warn) K.WARN else K.DANGER
        (r.dot.background as android.graphics.drawable.GradientDrawable).setColor(c)
        r.state.text = text; r.state.setTextColor(if (ok) K.OK else K.MUTED)
    }

    private fun render() {
        val on = KodosAccessibilityService.instance != null
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        set(a11y, on, false, if (on) "Active — orb is running" else "Off — tap Enable, then turn on KODOS")
        set(mic, micOk, false, if (micOk) "Granted" else "Not granted — voice disabled")
        set(coreRow, core.signedIn, true, if (core.signedIn) "Signed in as ${core.email}" else "Not signed in — local commands only")
        a11y.action.visibility = if (on) View.INVISIBLE else View.VISIBLE
        mic.action.visibility = if (micOk) View.INVISIBLE else View.VISIBLE
        listenBtn.text = if (ListenService.running) "🎙  Listening ON — tap to turn off" else "🎙  Listening OFF — tap to turn on"
        listenBtn.applyKind(if (ListenService.running) "primary" else "ghost")
        coreMsg.text = coreNote.ifEmpty { "Needs Tailscale connected on this tablet." }
    }

    private fun checkCore() { coreNote = "Checking…"; render(); scope.launch { coreNote = "Server: " + core.health(); render() } }

    override fun onResume() { super.onResume(); ListenService.onState = { render() }; render() }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(c, p, r); render() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
