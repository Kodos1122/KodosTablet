package com.kodos.tablet

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** KODOS design tokens: 8dp grid, one accent, semantic status colours, minimum 48dp touch targets. */
object K {
    // Tokens taken from kodosspace (src/base.css, tailwind.config.ts, live/auth-command.css)
    const val BG = 0xFF030712.toInt()
    const val SURFACE = 0xFF0A1424.toInt()
    const val SURFACE_HI = 0xFF0E1D31.toInt()
    const val LINE = 0x2E71E2FF            // rgba(113,226,255,.18)
    const val LINE_STRONG = 0xB3205F7A.toInt()
    const val ACCENT = 0xFF61E8FF.toInt()  // --cyan
    const val ACCENT_2 = 0xFF3CC8FF.toInt()
    const val VIOLET = 0xFF9C8CFF.toInt()
    const val ACCENT_DIM = 0x3361E8FF
    const val ON_ACCENT = 0xFF00111A.toInt()
    const val TEXT = 0xFFE9F8FF.toInt()
    const val MUTED = 0xFF8498AD.toInt()
    const val OK = 0xFF5FE9C6.toInt()
    const val WARN = 0xFFFFD166.toInt()
    const val DANGER = 0xFFFF7A90.toInt()

    val MONO: Typeface = Typeface.create("monospace", Typeface.BOLD)
    val SANS: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val SANS_MED: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    const val TOUCH = 48 // dp, minimum touch target
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.shape(fill: Int, stroke: Int = 0, radiusDp: Int = 14, strokeDp: Int = 1) = GradientDrawable().apply {
    setColor(fill); cornerRadius = dp(radiusDp).toFloat()
    if (stroke != 0) setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
}

private fun Context.ripple(base: GradientDrawable) =
    RippleDrawable(ColorStateList.valueOf(K.ACCENT_DIM), base, null)

fun Context.label(text: String, sp: Float = 14f, color: Int = K.TEXT, bold: Boolean = false, mono: Boolean = false) =
    TextView(this).apply {
        this.text = text; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (mono) typeface = K.MONO else if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

/** Section caption: small, letter-spaced, uppercase, muted. */
fun Context.caption(text: String, color: Int = K.MUTED) = label(text.uppercase(), 10f, color).apply { letterSpacing = 0.15f; typeface = K.SANS_MED }

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xE60E2038.toInt(), 0xE5050C1B.toInt())).apply {
        cornerRadius = dp(22).toFloat(); setStroke(dp(1), K.LINE_STRONG)
    }
    elevation = dp(6).toFloat()
    val p = dp(22); setPadding(p, p, p, p)
}

/** Card heading: tinted icon tile + title (+ optional status pill text on the right). */
fun Context.cardTitle(icon: String, title: String, pill: String = "", pillColor: Int = K.OK): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    addView(label(icon, 16f, K.ACCENT).apply { gravity = Gravity.CENTER; background = shape(K.ACCENT_DIM, K.LINE_STRONG, 12) }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) })
    addView(label(title, 16f, K.TEXT).apply { typeface = K.SANS_MED }, LinearLayout.LayoutParams(0, -2, 1f))
    if (pill.isNotEmpty()) addView(label(pill, 11f, pillColor, mono = true).apply { setPadding(dp(10), dp(5), dp(10), dp(5)); background = shape((pillColor and 0x00FFFFFF) or 0x22000000, (pillColor and 0x00FFFFFF) or 0x66000000, 12) })
}

/** primary = filled accent; ghost = outlined; danger = red outline. Always >= 48dp tall. */
fun Context.button(text: String, kind: String = "ghost", onClick: () -> Unit) = Button(this).apply {
    this.text = text; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); typeface = K.SANS_MED
    minHeight = dp(K.TOUCH); minimumHeight = dp(K.TOUCH); stateListAnimator = null; elevation = 0f
    applyKind(kind)
    setPadding(dp(16), 0, dp(16), 0)
    setOnClickListener { onClick() }
}

fun Context.field(hint: String, type: Int): EditText = EditText(this).apply {
    this.hint = hint; setHintTextColor(K.MUTED); setTextColor(K.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
    inputType = type; setSingleLine(); minHeight = dp(K.TOUCH + 8); typeface = K.SANS
    background = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(0xBF030A14.toInt(), K.ACCENT, 9, 1))
        addState(intArrayOf(), shape(0xBF030A14.toInt(), K.LINE_STRONG, 9, 1))
    }
    setPadding(dp(16), 0, dp(16), 0)
}

/** Round status dot used in status rows and the overlay header. */
fun Context.dot(color: Int, sizeDp: Int = 10): View = View(this).apply {
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f) =
    LinearLayout.LayoutParams(w, h, weight)

fun LinearLayout.LayoutParams.margins(ctx: Context, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = apply {
    setMargins(ctx.dp(l), ctx.dp(t), ctx.dp(r), ctx.dp(b))
}

fun row(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

fun Button.applyKind(kind: String) {
    val base: GradientDrawable; val fg: Int
    when (kind) {
        "primary" -> { base = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF8CF0FF.toInt(), K.ACCENT_2)).apply { cornerRadius = context.dp(10).toFloat() }; fg = K.ON_ACCENT }
        "danger" -> { base = context.shape(0x22FF7A90, K.DANGER, 10); fg = K.DANGER }
        else -> { base = context.shape(0x1461E8FF, K.LINE_STRONG, 10); fg = K.ACCENT }
    }
    setTextColor(fg); background = RippleDrawable(ColorStateList.valueOf(K.ACCENT_DIM), base, null)
}
