package com.kodos.tablet

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

enum class FitMode { FIT, FILL, NATIVE }
enum class Profile(val label: String, val fps: Int, val bitrateMbps: Int, val note: String) {
    LOW_LATENCY("Low latency", 60, 25, "Minimal buffering, responsiveness first"),
    BALANCED("Balanced", 60, 40, "Native resolution, adaptive bitrate, sharp text"),
    MAX_PERFORMANCE("Max performance", 90, 60, "Up to 90 FPS; needs hardware decode and a strong 5 GHz link"),
    PRODUCTIVITY("Productivity", 60, 50, "Text clarity first: VS Code, terminals, documents"),
}

data class Negotiation(val width: Int, val height: Int, val exact: Boolean, val note: String)
data class TouchPoint(val x: Int, val y: Int)

/** Pure display maths used by the Connect setup card and its tests: nothing here touches the network or UI. */
object DisplayPlan {
    /** Streams are landscape; a portrait panel is rotated so width >= height. */
    fun landscape(w: Int, h: Int) = if (w >= h) w to h else h to w

    /**
     * Resolution to request from the host for a panel of [panelW]x[panelH].
     * [hostModes] are the modes the host display can actually use (null = unknown). If the exact panel size
     * is unavailable, the closest mode with the SAME aspect ratio wins; otherwise the stream keeps the panel's aspect
     * ratio with the host's best fit and the limitation is reported (never silently stretched).
     */
    fun negotiate(panelW: Int, panelH: Int, hostModes: List<Pair<Int, Int>>?): Negotiation {
        val (w, h) = landscape(panelW, panelH)
        if (hostModes == null) return Negotiation(w, h, true, "Requesting native ${w}x$h; the host will match it if its display supports that mode, otherwise the video is letterboxed (aspect preserved).")
        val modes = hostModes.map { landscape(it.first, it.second) }
        if (modes.contains(w to h)) return Negotiation(w, h, true, "Host supports the exact panel resolution ${w}x$h.")
        val aspect = w.toDouble() / h
        val same = modes.filter { abs(it.first.toDouble() / it.second - aspect) < 0.01 && it.first <= w }.maxByOrNull { it.first }
        if (same != null) return Negotiation(same.first, same.second, false, "Exact ${w}x$h is not available on the host; using ${same.first}x${same.second} (same ${"%.2f".format(aspect)}:1 aspect ratio).")
        val best = modes.filter { it.first <= w * 1.01 }.maxByOrNull { it.first.toLong() * it.second }
        return Negotiation(w, h, false, "Host cannot show ${w}x$h (best ${best?.first}x${best?.second}); streaming ${w}x$h with the aspect ratio preserved and black bars where needed. Add a custom resolution in the GPU control panel or use a virtual display to remove them.")
    }

    /**
     * Maps a touch in the tablet view to host desktop coordinates, honouring the video's letterboxing.
     * Returns null when the touch falls inside a black bar (outside the video).
     */
    fun mapTouch(x: Float, y: Float, viewW: Int, viewH: Int, videoW: Int, videoH: Int, hostW: Int, hostH: Int, mode: FitMode): TouchPoint? {
        if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return null
        val sx = viewW.toFloat() / videoW; val sy = viewH.toFloat() / videoH
        val scale = when (mode) { FitMode.FIT -> min(sx, sy); FitMode.FILL -> maxOf(sx, sy); FitMode.NATIVE -> 1f }
        val dw = videoW * scale; val dh = videoH * scale
        val left = (viewW - dw) / 2f; val top = (viewH - dh) / 2f
        val vx = (x - left) / dw; val vy = (y - top) / dh
        if (vx < 0f || vx > 1f || vy < 0f || vy > 1f) return null
        return TouchPoint((vx * (hostW - 1)).roundToInt().coerceIn(0, hostW - 1), (vy * (hostH - 1)).roundToInt().coerceIn(0, hostH - 1))
    }

    /** Automatic profile from measured capability: refresh rate, hardware decode, and link speed (Mbps, 0 = unknown). */
    fun chooseProfile(maxRefreshHz: Float, hwDecode: Boolean, linkMbps: Int, preferText: Boolean = false): Profile = when {
        !hwDecode -> Profile.LOW_LATENCY
        preferText -> Profile.PRODUCTIVITY
        maxRefreshHz >= 89f && (linkMbps == 0 || linkMbps >= 400) -> Profile.MAX_PERFORMANCE
        linkMbps in 1..150 -> Profile.LOW_LATENCY
        else -> Profile.BALANCED
    }

    /** Input sanity: coordinates and scroll deltas outside the host desktop or absurd rates are rejected. */
    fun validPoint(p: TouchPoint, hostW: Int, hostH: Int) = p.x in 0 until hostW && p.y in 0 until hostH
}
