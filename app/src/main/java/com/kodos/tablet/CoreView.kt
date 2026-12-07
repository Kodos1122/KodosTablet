package com.kodos.tablet

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/** Compact "cognitive core": glowing nucleus with counter-rotating arcs, echoing the kodosspace hero. */
class CoreView(ctx: Context) : View(ctx) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 14000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy)
        val pulse = 0.85f + 0.15f * Math.sin(Math.toRadians((t * 6).toDouble())).toFloat()
        glow.shader = RadialGradient(cx, cy, r * 0.95f, intArrayOf(0x8861E8FF.toInt(), 0x2261E8FF, 0x0003091F), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        glow.alpha = (255 * pulse).toInt()
        c.drawCircle(cx, cy, r, glow)
        ring.strokeWidth = r * 0.025f
        fun arc(scale: Float, start: Float, sweep: Float, color: Int, alpha: Int) {
            ring.color = color; ring.alpha = alpha
            box.set(cx - r * scale, cy - r * scale, cx + r * scale, cy + r * scale)
            c.drawArc(box, start, sweep, false, ring)
        }
        arc(0.92f, t, 70f, K.ACCENT, 230); arc(0.92f, t + 180f, 70f, K.ACCENT, 140)
        arc(0.74f, -t * 1.6f, 110f, K.VIOLET, 210); arc(0.74f, -t * 1.6f + 180f, 40f, K.VIOLET, 120)
        arc(0.56f, t * 2.2f, 150f, K.ACCENT, 180)
        glow.shader = null; glow.color = K.TEXT; glow.alpha = 255
        c.drawCircle(cx, cy, r * 0.14f * pulse, glow)
    }
}
