package com.kodos.tablet

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private class StatusRow(val name: String, val dot: View, val state: TextView, val action: Button)

    private lateinit var a11y: StatusRow
    private lateinit var mic: StatusRow
    private lateinit var openai: StatusRow
    private lateinit var claude: StatusRow
    private lateinit var callBtn: Button
    private lateinit var note: TextView
    private lateinit var connectNote: TextView
    private lateinit var orbBtn: Button
    private lateinit var openaiField: EditText
    private lateinit var claudeField: EditText

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(CoreView(context), LinearLayout.LayoutParams(dp(168), dp(168)))
            addView(label("KODOS", 26f, K.TEXT).apply { letterSpacing = 0.3f; typeface = K.SANS_MED }, lp(w = -2).margins(this@MainActivity, t = 8))
            addView(caption("AI that sees and controls your screen  ·  v0.7.0", K.ACCENT), lp(w = -2).margins(this@MainActivity, t = 8))
        }

        // ---- Voice call ----
        note = label("", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }
        callBtn = button("📞  Start voice call", "primary") {
            val err = ListenService.toggle(this); if (err != null) note.text = err; render()
        }
        val callCard = card().apply {
            addView(cardTitle("📞", "Live voice call"))
            addView(label("Talk to ChatGPT's realtime voice. It sees your screen and operates apps while you speak; interrupt it any time.", 14f, K.TEXT).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            addView(callBtn, lp().margins(this@MainActivity, t = 16))
            addView(note, lp().margins(this@MainActivity, t = 12))
        }

        // ---- KODOS Connect: Windows desktop ----
        val bounds = windowManager.maximumWindowMetrics.bounds
        val (pw, ph) = DisplayPlan.landscape(bounds.width(), bounds.height())
        val maxHz = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f
        val neg = DisplayPlan.negotiate(pw, ph, null)
        val prof = DisplayPlan.chooseProfile(maxHz, hwDecoderAvailable(), 0)
        val connectCard = card().apply {
            addView(cardTitle("🖥", "KODOS Connect", "WINDOWS DESKTOP", K.ACCENT))
            addView(label("Your laptop's real desktop, fullscreen on this tablet, streamed over your local network with hardware video. No internet or AI needed.", 14f, K.TEXT).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            val info = listOf("Panel ${pw}×${ph} · up to ${maxHz.toInt()} Hz", "Request ${neg.width}×${neg.height} · profile ${prof.label} (${prof.fps} fps, ${prof.bitrateMbps} Mbps)", neg.note)
            addView(label(info.joinToString(System.lineSeparator()), 12f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 12))
            connectNote = label("", 13f, K.MUTED)
            addView(button("🖥  Open KODOS Connect", "primary") { openConnect() }, lp().margins(this@MainActivity, t = 16))
            addView(connectNote, lp().margins(this@MainActivity, t = 8))
            orbBtn = button("Hide KODOS orb") {
                val hide = getSharedPreferences("kodos_ui", MODE_PRIVATE).getBoolean("orb_hidden", false).not()
                getSharedPreferences("kodos_ui", MODE_PRIVATE).edit().putBoolean("orb_hidden", hide).apply()
                KodosAccessibilityService.instance?.overlayController()?.setOrbHidden(hide); render()
            }
            addView(orbBtn, lp().margins(this@MainActivity, t = 8))
        }

        // ---- AI accounts (API keys) ----
        fun keyField(h: String) = field(h, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply { setAutofillHints(View.AUTOFILL_HINT_PASSWORD) }
        openaiField = keyField("OpenAI API key (sk-…)"); claudeField = keyField("Claude API key (sk-ant-…)")
        fun save(name: String, f: EditText, who: String) {
            val v = f.text.toString().trim()
            if (v.length < 20) { note.text = "That doesn't look like a $who API key."; return }
            Secrets.put(this, name, v); f.setText(""); note.text = "$who key saved, encrypted on this device."; render()
        }
        val keysCard = card().apply {
            addView(cardTitle("🔑", "AI accounts"))
            addView(label("Paste an API key from platform.openai.com (ChatGPT realtime voice) and/or console.anthropic.com (Claude). Keys are encrypted with Android Keystore and never leave this tablet except to call that provider. ChatGPT / Claude app subscriptions can't be used; API usage is billed per use.", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            addView(caption("OpenAI"), lp().margins(this@MainActivity, t = 16))
            addView(openaiField, lp().margins(this@MainActivity, t = 8))
            addView(row(context).apply {
                addView(button("Save", "primary") { save(Secrets.OPENAI, openaiField, "OpenAI") }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
                addView(button("Remove") { Secrets.remove(this@MainActivity, Secrets.OPENAI); render() }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
            }, lp().margins(this@MainActivity, t = 8))
            addView(caption("Claude"), lp().margins(this@MainActivity, t = 16))
            addView(claudeField, lp().margins(this@MainActivity, t = 8))
            addView(row(context).apply {
                addView(button("Save", "primary") { save(Secrets.ANTHROPIC, claudeField, "Claude") }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f).apply { rightMargin = dp(8) })
                addView(button("Remove") { Secrets.remove(this@MainActivity, Secrets.ANTHROPIC); render() }, LinearLayout.LayoutParams(0, dp(K.TOUCH), 1f))
            }, lp().margins(this@MainActivity, t = 8))
        }

        // ---- CLI engines (local MCP server) ----
        val mcpInfo = label("", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }
        lateinit var mcpToggle: Button
        val termuxInfo = label("", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }
        fun termuxRender() {
            termuxInfo.text = "Termux: " + (if (TermuxBridge.installed(this)) "installed" else "NOT installed") + " · run-command permission: " + (if (TermuxBridge.permitted(this)) "granted" else "not granted") +
                "\nPick the engine (Direct API / Auto / Claude CLI / Codex CLI) in the orb panel. Setup: cli/termux-setup.sh in the repo."
        }
        termuxRefresh = ::termuxRender; termuxRender()
        fun mcpRender() {
            val on = McpServer.enabled(this)
            mcpToggle.text = if (on) "Disable MCP server" else "Enable MCP server"
            mcpInfo.text = if (on) "Listening on 127.0.0.1:${McpServer.PORT} (this tablet only). Bearer token: ${McpServer.token(this)}" else "Off. When on, Claude Code / Codex CLI running in Termux on this tablet can observe and control the screen through MCP."
        }
        mcpToggle = button("", "primary") { McpServer.setEnabled(this, !McpServer.enabled(this)); if (!McpServer.enabled(this)) McpServer.stop() else KodosAccessibilityService.instance?.overlayController()?.startMcp(); mcpRender() }
        val mcpCard = card().apply {
            addView(cardTitle("⚙", "CLI engines · Claude & Codex", if (McpServer.enabled(this@MainActivity)) "MCP ON" else "MCP OFF", if (McpServer.enabled(this@MainActivity)) K.OK else K.WARN))
            addView(mcpInfo, lp().margins(this@MainActivity, t = 8))
            addView(termuxInfo, lp().margins(this@MainActivity, t = 8))
            addView(button("Allow Termux commands") { requestPermissions(arrayOf(TermuxBridge.PERM), 2) }, lp().margins(this@MainActivity, t = 8))
            addView(mcpToggle, lp().margins(this@MainActivity, t = 12))
            addView(button("New token") { McpServer.rotateToken(this@MainActivity); McpServer.stop(); KodosAccessibilityService.instance?.overlayController()?.startMcp(); mcpRender() }, lp().margins(this@MainActivity, t = 8))
        }
        mcpRender(); termuxRender()
        val libCard = card().apply {
            addView(cardTitle("📚", "Skill library · agents · learning"))
            addView(label("Skills Claude and Codex learned, the agents that build and repair them, apps to learn, and how many AI calls were avoided.", 14f, K.TEXT).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            addView(button("Open library", "primary") { startActivity(Intent(this@MainActivity, LibraryActivity::class.java)) }, lp().margins(this@MainActivity, t = 16))
        }

        // ---- System status ----
        a11y = statusRow("Accessibility", "Enable") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        mic = statusRow("Microphone", "Grant") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 1) }
        openai = statusRow("OpenAI (voice call)", "") {}
        claude = statusRow("Claude (typed commands)", "") {}
        val statusCard = card().apply {
            addView(cardTitle("🛡", "System"))
            listOf(a11y, mic, openai, claude).forEach { addView(rowView(it), lp().margins(this@MainActivity, t = 8)) }
        }

        val guide = card().apply {
            addView(cardTitle("💡", "How it works"))
            addView(label("Enable accessibility, and the glowing K orb floats over every app. Tap it for the panel, drag to move, long-press to STOP everything.", 14f, K.TEXT).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
            addView(label("KODOS never reads password fields or protected apps, asks you to confirm before sending, paying or deleting, only opens email drafts, and shows OBSERVING whenever it can read the screen. Screen text is sent to the AI provider you chose while it is working.", 13f, K.MUTED).apply { setLineSpacing(0f, 1.3f) }, lp().margins(this@MainActivity, t = 8))
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            listOf<View>(header, connectCard, callCard, libCard, keysCard, mcpCard, statusCard, guide).forEachIndexed { i, v -> addView(v, lp().margins(this@MainActivity, t = if (i == 0) 0 else 16)) }
        }
        val frame = FrameLayout(this).apply { addView(column, FrameLayout.LayoutParams(dp(560), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)) }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(K.BG); isFillViewport = true; clipToPadding = false
            addView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            setOnApplyWindowInsetsListener { v, ins ->
                val bars = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
                v.setPadding(dp(16) + bars.left, dp(24) + bars.top, dp(16) + bars.right, dp(24) + bars.bottom); ins
            }
        }
        scroll.viewTreeObserver.addOnGlobalLayoutListener {
            val w = minOf(scroll.width - scroll.paddingLeft - scroll.paddingRight, dp(560))
            val p = column.layoutParams
            if (p.width != w && w > 0) { p.width = w; column.layoutParams = p }
        }
        setContentView(scroll)
        window.setDecorFitsSystemWindows(false)
        render()
    }

    private fun hwDecoderAvailable(): Boolean = try {
        android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).codecInfos.any { !it.isEncoder && it.isHardwareAccelerated && it.supportedTypes.any { t -> t.equals("video/hevc", true) || t.equals("video/avc", true) } }
    } catch (_: Exception) { false }

    private fun openConnect() {
        val i = packageManager.getLaunchIntentForPackage("com.kodos.connect")
        if (i == null) connectNote.text = "KODOS Connect isn't installed yet. Install KodosConnect-v0.3.0.apk from the repo's artifacts folder, then try again."
        else { connectNote.text = "Opening… (add your laptop by name or IP, then enter the PIN in the KODOS Connect Host tray icon)"; startActivity(i) }
    }

    private fun statusRow(name: String, actionText: String, onAction: () -> Unit) =
        StatusRow(name, dot(K.MUTED), label("", 13f, K.MUTED), button(actionText) { onAction() })

    private fun rowView(r: StatusRow): View = row(this).apply {
        minimumHeight = dp(K.TOUCH)
        addView(r.dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(r.name, 15f, K.TEXT, bold = true))
            addView(r.state, lp().margins(this@MainActivity, t = 2))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(r.action, LinearLayout.LayoutParams(dp(104), dp(K.TOUCH)))
    }

    private fun set(r: StatusRow, ok: Boolean, text: String, showAction: Boolean) {
        (r.dot.background as GradientDrawable).setColor(if (ok) K.OK else K.WARN)
        r.state.text = text; r.state.setTextColor(if (ok) K.OK else K.MUTED)
        r.action.visibility = if (showAction && !ok) View.VISIBLE else View.GONE
    }

    private var termuxRefresh: (() -> Unit)? = null
    private fun render() {
        termuxRefresh?.invoke()
        val on = KodosAccessibilityService.instance != null
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        set(a11y, on, if (on) "Active — orb is running" else "Off — tap Enable, then turn on KODOS", true)
        set(mic, micOk, if (micOk) "Granted" else "Not granted — voice disabled", true)
        val oa = Secrets.has(this, Secrets.OPENAI); val cl = Secrets.has(this, Secrets.ANTHROPIC)
        set(openai, oa, if (oa) "Key saved" else "No key — voice call unavailable", false)
        set(claude, cl, if (cl) "Key saved" else "No key — optional", false)
        orbBtn.text = if (getSharedPreferences("kodos_ui", MODE_PRIVATE).getBoolean("orb_hidden", false)) "Show KODOS orb" else "Hide KODOS orb"
        val live = ListenService.running
        callBtn.text = if (live) "📞  End call" else "📞  Start voice call"
        callBtn.applyKind(if (live) "danger" else "primary")
    }

    override fun onResume() { super.onResume(); ListenService.onState = { render() }; render() }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(c, p, r); render() }
}
