package com.kodos.tablet

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    private val NEON = 0xFF00E5FF.toInt()
    private lateinit var info: TextView
    private lateinit var core: CoreClient
    private var coreStatus = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        fun btn(t: String, f: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; setTextColor(NEON)
            background = GradientDrawable().apply { setColor(Color.BLACK); setStroke(3, NEON); cornerRadius = 24f }
            setOnClickListener { f() }
        }
        core = CoreClient(this)
        fun field(h: String, pw: Boolean = false) = EditText(this).apply {
            hint = h; setHintTextColor(0xFF557788.toInt()); setTextColor(Color.WHITE); setSingleLine()
            inputType = if (pw) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val email = field("KODOS email"); val pass = field("KODOS password", true)
        info = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f; setPadding(0, 30, 0, 30) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); setPadding(60, 80, 60, 40); gravity = Gravity.TOP
            addView(TextView(context).apply { text = "KODOS Tablet  v0.1.0"; setTextColor(NEON); textSize = 30f })
            addView(info)
            addView(btn("1. Enable KODOS accessibility service") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
            addView(btn("2. Grant microphone") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })
            addView(email); addView(pass)
            addView(btn("3. Sign in to KODOS Core") {
                val e = email.text.toString().trim(); val p = pass.text.toString(); pass.setText("")
                kotlinx.coroutines.MainScope().launch { coreStatus = core.signIn(e, p) ?: "signed in ✓"; refresh() }
            })
            addView(btn("Check KODOS Core connection") { kotlinx.coroutines.MainScope().launch { coreStatus = core.health(); refresh() } })
            addView(btn("Sign out of Core") { core.signOut(); coreStatus = "signed out"; refresh() })
            addView(TextView(context).apply {
                setTextColor(0xFF88AABB.toInt()); setPadding(0, 30, 0, 0)
                text = "After enabling, the glowing K orb appears over every app. Tap = open panel, drag = move, long-press or tap while running = STOP.\n\nKODOS never reads password fields or protected apps, never sends email without your confirmation, and shows ● OBSERVING whenever it can read the screen."
            })
        }
        setContentView(root)
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val a11y = KodosAccessibilityService.instance != null
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        info.text = "Accessibility: ${if (a11y) "ON ✓" else "OFF ✗"}\nMicrophone: ${if (mic) "granted ✓" else "not granted ✗"}\nKODOS Core: ${if (core.signedIn) "signed in as ${core.email}" else "not signed in (local commands only)"}  $coreStatus (needs Tailscale on this tablet)"
    }
}
