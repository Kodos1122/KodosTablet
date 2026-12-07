package com.kodos.tablet

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The overlay's conversation surface: chat bubbles for you and KODOS, quiet one-line chips for tool activity,
 * coloured notes for problems, and an animated "working" indicator. All log lines from the agents are classified
 * here, so every engine (local parser, CLI engines, direct API, live call) renders the same way.
 */
class ChatView(private val ctx: Context) {
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dp(10), ctx.dp(10), ctx.dp(10), ctx.dp(10)) }
    val view = ScrollView(ctx).apply {
        background = ctx.shape(0x99030A14.toInt(), K.LINE, 16); isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
        addView(list)
    }
    private var typing: TextView? = null
    private var typingAnim: ValueAnimator? = null
    private var lastTool: TextView? = null
    private var toolCount = 0

    private fun add(v: View, gravity: Int = Gravity.START, top: Int = 6) {
        val p = LinearLayout.LayoutParams(-2, -2).apply { this.gravity = gravity; topMargin = ctx.dp(top) }
        val t = typing; if (t != null) list.addView(v, list.indexOfChild(t), p) else list.addView(v, p)
        while (list.childCount > 90) list.removeViewAt(0)
        view.post { view.fullScroll(View.FOCUS_DOWN) }
    }

    private fun text(s: String, sp: Float, color: Int, tf: Typeface = K.SANS) = TextView(ctx).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color); typeface = tf; setLineSpacing(0f, 1.18f); includeFontPadding = false
    }

    private fun bubble(fill: Int, stroke: Int, tl: Float, tr: Float, br: Float, bl: Float) = GradientDrawable().apply {
        setColor(fill); if (stroke != 0) setStroke(ctx.dp(1), stroke)
        val d = ctx.resources.displayMetrics.density
        cornerRadii = floatArrayOf(tl * d, tl * d, tr * d, tr * d, br * d, br * d, bl * d, bl * d)
    }

    /** Light markdown clean-up for spoken-style answers: **bold**, `code`, leading "- " bullets. */
    private fun tidy(s: String) = s.replace("**", "").replace("`", "").lines().joinToString("\n") { if (it.trimStart().startsWith("- ") || it.trimStart().startsWith("* ")) "•  " + it.trimStart().drop(2) else it }.trim()

    fun user(t: String) {
        val v = text(t, 15f, K.ON_ACCENT, K.SANS_MED).apply { background = bubble(0xFF7DEBFF.toInt(), 0, 16f, 16f, 4f, 16f); setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(14), ctx.dp(10)); maxWidth = ctx.dp(300) }
        add(v, Gravity.END, 10); lastTool = null
    }

    fun assistant(t: String, meta: String = "") {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; background = bubble(K.SURFACE_HI, K.LINE_STRONG, 16f, 16f, 16f, 4f); setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(14), ctx.dp(10))
        }
        col.addView(text("KODOS" + if (meta.isNotEmpty()) "  ·  $meta" else "", 10f, K.ACCENT, K.MONO).apply { letterSpacing = 0.12f })
        col.addView(text(tidy(t), 15f, K.TEXT).apply { setTextIsSelectable(false) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(4) })
        col.setOnLongClickListener { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("KODOS", t)); note("Copied", K.OK); true }
        col.measure(0, 0)
        add(col, Gravity.START, 10); lastTool = null
    }

    /** One quiet line per tool call; repeated calls collapse into a single counter chip. */
    fun tool(t: String) {
        val clean = t.trim().removePrefix("🛠").trim()
        val prev = lastTool
        if (prev != null && prev.tag == clean) { toolCount++; prev.text = "⚙  $clean  ×$toolCount"; return }
        toolCount = 1
        val v = text("⚙  $clean", 11f, K.MUTED, Typeface.MONOSPACE).apply { tag = clean; setPadding(ctx.dp(8), ctx.dp(3), ctx.dp(8), ctx.dp(3)); background = ctx.shape(0x1A61E8FF, 0, 8) }
        add(v, Gravity.START, 3); lastTool = v
    }

    fun note(t: String, color: Int = K.MUTED) {
        val v = text(t.trim(), 12f, color).apply { setPadding(ctx.dp(10), ctx.dp(4), ctx.dp(10), ctx.dp(4)) }
        add(v, Gravity.START, 4); lastTool = null
    }

    fun error(t: String) {
        val v = text(t.trim(), 13f, K.DANGER).apply { background = ctx.shape(0x1FFF7A90, 0x66FF7A90, 10); setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8)) }
        add(v, Gravity.START, 6); lastTool = null
    }

    fun clear() { list.removeAllViews(); typing = null; lastTool = null }

    /** Animated three-dot "working" bubble; kept at the bottom while on. */
    fun working(on: Boolean) {
        if (on && typing == null) {
            val v = text("●", 14f, K.ACCENT).apply { background = bubble(K.SURFACE_HI, K.LINE, 16f, 16f, 16f, 4f); setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8)) }
            typing = v
            list.addView(v, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(8) })
            typingAnim = ValueAnimator.ofInt(0, 3).apply {
                duration = 900; repeatCount = ValueAnimator.INFINITE
                addUpdateListener { v.text = "● ".repeat(((it.animatedValue as Int) + 1)).trim() }; start()
            }
            view.post { view.fullScroll(View.FOCUS_DOWN) }
        } else if (!on && typing != null) {
            typingAnim?.cancel(); typingAnim = null; list.removeView(typing); typing = null
        }
    }

    /** Routes the legacy "status line" strings emitted by Agent / tools / bridges to the right visual. */
    fun line(raw: String) {
        val s = raw.trim(); if (s.isEmpty()) return
        when {
            s.startsWith("▶ ") -> user(s.removePrefix("▶ "))
            s.contains("🛠") -> tool(s)
            s.startsWith("MCP ") -> note(s, K.MUTED)
            s.startsWith("✖") || s.startsWith("✗") || s.contains("error:", true) -> error(s.removePrefix("✖").removePrefix("✗").trim())
            s.startsWith("⚠") || s.startsWith("?") -> note(s, K.WARN)
            s.startsWith("■") -> note(s, K.DANGER)
            s.startsWith("✓") || s.startsWith("🔎") || s.startsWith("🎓") || s.startsWith("📝") || s.startsWith("⚡") -> note(s, K.OK)
            else -> note(s)
        }
    }
}
