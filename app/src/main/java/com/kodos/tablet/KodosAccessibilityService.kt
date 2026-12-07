package com.kodos.tablet

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

data class UiItem(val label: String, val kind: String, val clickable: Boolean, val editable: Boolean, val bounds: Rect)
data class Snapshot(val pkg: String, val items: List<UiItem>, val redacted: Int)

class KodosAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: KodosAccessibilityService? = null
        /** Privacy switch: when false KODOS reads nothing from the screen. */
        @Volatile var observing = true
        // Apps KODOS refuses to read or control (credentials / money / auth).
        private val blocked = listOf("bank", "wallet", "authenticator", "password", "keepass", "bitwarden", "1password", "lastpass", "paypal", "settings.intelligence")
        fun isBlocked(pkg: String) = blocked.any { pkg.contains(it, ignoreCase = true) }
    }

    private var overlay: OverlayController? = null
    @Volatile var lastPackage: String = ""
    /** Uptime of the last window/content change; lets tools wait for the UI to settle instead of sleeping a fixed time. */
    @Volatile private var lastEventAt = 0L

    override fun onServiceConnected() {
        instance = this
        overlay = OverlayController(this).also { it.show() }
        registerTestHook()
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: Intent?) {
                if (i?.getBooleanExtra(Intent.EXTRA_REPLACING, false) == true) return
                i?.data?.schemeSpecificPart?.let { overlay?.onNewApp(it) }
            }
        }.also { pkgReceiver = it }, android.content.IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") })
    }
    private var pkgReceiver: android.content.BroadcastReceiver? = null
    private var testReceiver: android.content.BroadcastReceiver? = null

    /** Test hook, usable only from `adb shell` (guarded by the DUMP permission, which no ordinary app holds):
     *  am broadcast -a com.kodos.tablet.TEST --es cmd "play lofi on youtube"   (same path as typing it) */
    private fun registerTestHook() {
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: Intent?) { i?.getStringExtra("cmd")?.let { overlay?.runTyped(it.replace('+', ' ')) } }
        }
        testReceiver = r
        androidx_register(r)
    }
    private fun androidx_register(r: android.content.BroadcastReceiver) {
        val f = android.content.IntentFilter("com.kodos.tablet.TEST")
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, "android.permission.DUMP", null, android.content.Context.RECEIVER_EXPORTED)
        else registerReceiver(r, f, "android.permission.DUMP", null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName != packageName) lastEventAt = android.os.SystemClock.uptimeMillis()
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val p = event.packageName?.toString() ?: return
            if (p != packageName && !p.startsWith("com.android.systemui")) {
                lastPackage = p
                overlay?.updateStatus()
                overlay?.onForeground(p)
            }
        }
    }

    fun overlayController() = overlay

    override fun onInterrupt() { overlay?.agent?.stop() }

    override fun onDestroy() {
        testReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        pkgReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        overlay?.hide(); overlay = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ---------- reading ----------

    /**
     * Root of the foreground app window (never KODOS's own overlay, never a picture-in-picture mini-player).
     * Prefers the active window; otherwise the largest app window.
     */
    private fun appRoot(): AccessibilityNodeInfo? {
        val cands = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !(android.os.Build.VERSION.SDK_INT >= 33 && it.isInPictureInPictureMode) }
            .mapNotNull { w -> w.root?.takeIf { it.packageName != packageName }?.let { r -> w to r } }
        cands.firstOrNull { it.first.isActive }?.let { return it.second }
        cands.maxByOrNull { val r = Rect(); it.first.getBoundsInScreen(r); r.width().toLong() * r.height() }?.let { return it.second }
        rootInActiveWindow?.let { if (it.packageName != packageName) return it }
        return null
    }

    /** Roots of every visible non-KODOS window (used to guard taps wherever they land). */
    private fun allRoots(): List<AccessibilityNodeInfo> = windows.mapNotNull { it.root }.filter { it.packageName != packageName }

    /** Waits (up to [maxMs]) until [pkg] is in the foreground, then lets the UI settle. */
    suspend fun awaitPackage(pkg: String, maxMs: Long = 5000) {
        val end = android.os.SystemClock.uptimeMillis() + maxMs
        while (android.os.SystemClock.uptimeMillis() < end && foregroundPackage() != pkg) kotlinx.coroutines.delay(100)
        settle(250, 1500)
    }

    /** True when the foreground app window cannot be read, so coordinate taps would be blind. */
    fun unreadable(): Boolean = appRoot() == null

    fun foregroundPackage(): String = appRoot()?.packageName?.toString() ?: lastPackage

    fun snapshot(): Snapshot? {
        if (!observing) return null
        val root = appRoot() ?: return null
        val pkg = root.packageName?.toString() ?: ""
        if (isBlocked(pkg)) return Snapshot(pkg, emptyList(), -1)
        val items = ArrayList<UiItem>()
        var redacted = 0
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || items.size > 500) return
            if (n.isVisibleToUser) {
                if (n.isPassword) {
                    redacted++
                } else {
                    val label = (n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                        ?: n.hintText?.toString()?.takeIf { it.isNotBlank() && n.isEditable })
                    if (label != null || n.isClickable || n.isEditable) {
                        val r = Rect(); n.getBoundsInScreen(r)
                        items += UiItem(label ?: "", n.className?.toString()?.substringAfterLast('.') ?: "", n.isClickable, n.isEditable, r)
                    }
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return Snapshot(pkg, items, redacted)
    }

    fun describe(): String {
        if (!observing) return "Observation is paused (privacy mode). Resume it to let me read the screen."
        val s = snapshot() ?: return "I can't see an app window right now."
        if (s.redacted == -1) return "${s.pkg} is on my protected list; I won't read it."
        val labels = s.items.filter { it.label.isNotBlank() }.map { it.label.replace('\n', ' ').take(60) }.distinct()
        val buttons = s.items.filter { it.clickable && it.label.isNotBlank() }.map { it.label.take(40) }.distinct().take(15)
        return buildString {
            append("App: ${AppLauncher.labelFor(this@KodosAccessibilityService, s.pkg)} (${s.pkg}). ")
            append("${s.items.size} elements visible. ")
            if (labels.isNotEmpty()) append("Text: ${labels.take(20).joinToString("; ")}. ")
            if (buttons.isNotEmpty()) append("Tappable: ${buttons.joinToString(", ")}. ")
            if (s.redacted > 0) append("${s.redacted} password field(s) hidden.")
        }
    }

    /** Compact element list for AI models: label, flags and tap coordinates. */
    fun outline(max: Int = 60): String {
        if (!observing) return "Screen observation is paused by the user."
        val s = snapshot() ?: return "No app window is visible. [" + "ria=${rootInActiveWindow?.packageName} " + windows.joinToString { "t${it.type} a${it.isActive} pip${if (android.os.Build.VERSION.SDK_INT >= 33) it.isInPictureInPictureMode else false} root=${it.root?.packageName}" } + "]"
        if (s.redacted == -1) return "${s.pkg} is a protected app; KODOS will not read or control it."
        val m = resources.displayMetrics
        val sb = StringBuilder("App: ${AppLauncher.labelFor(this, s.pkg)} (${s.pkg}). Screen ${m.widthPixels}x${m.heightPixels}. Elements:\n")
        s.items.filter { it.label.isNotBlank() || it.clickable || it.editable }.take(max).forEach {
            val name = if (it.label.isBlank()) "(unlabeled ${it.kind})" else it.label.replace('\n', ' ').take(70)
            sb.append("- ").append(name)
            if (it.clickable) sb.append(" [tappable]"); if (it.editable) sb.append(" [text field]")
            sb.append(" @(").append(it.bounds.centerX()).append(',').append(it.bounds.centerY()).append(")\n")
        }
        if (s.redacted > 0) sb.append("(${s.redacted} password field(s) hidden)\n")
        return sb.toString()
    }

    // ---------- acting ----------

    private fun findNode(label: String): AccessibilityNodeInfo? {
        val root = appRoot() ?: return null
        if (isBlocked(root.packageName?.toString() ?: "")) return null
        var exact: AccessibilityNodeInfo? = null
        var partial: AccessibilityNodeInfo? = null
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 40 || exact != null) return
            if (n.isVisibleToUser && !n.isPassword) {
                val t = n.text?.toString() ?: ""; val c = n.contentDescription?.toString() ?: ""
                if (t.equals(label, true) || c.equals(label, true)) exact = n
                else if (partial == null && (t.contains(label, true) || c.contains(label, true))) partial = n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        walk(root, 0)
        return exact ?: partial
    }

    /** Label + view id of the smallest visible element under a screen point (for guarding coordinate taps). */
    fun labelAt(x: Int, y: Int): String {
        var best: AccessibilityNodeInfo? = null; var bestArea = Long.MAX_VALUE
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 40) return
            if (n.isVisibleToUser) {
                val r = Rect(); n.getBoundsInScreen(r)
                if (r.contains(x, y)) { val a = r.width().toLong() * r.height(); if (a in 1 until bestArea) { best = n; bestArea = a } }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        allRoots().forEach { walk(it, 0) }
        val sb = StringBuilder(); var c = best; var up = 0
        while (c != null && up++ < 3) {
            c.text?.let { sb.append(it).append(' ') }; c.contentDescription?.let { sb.append(it).append(' ') }; c.viewIdResourceName?.let { sb.append(it.substringAfterLast('/')).append(' ') }
            c = c.parent
        }
        return sb.toString().trim()
    }

    suspend fun tap(label: String): Boolean {
        var n = findNode(label) ?: return false
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val r = Rect(); n.getBoundsInScreen(r)
        return tapAt(r.exactCenterX(), r.exactCenterY())
    }

    /** Tap the first likely-clickable video/result item containing any of the hints. */
    suspend fun tapFirstMatching(hints: List<String>): String? {
        val s = snapshot() ?: return null
        val item = s.items.firstOrNull { it.clickable && it.label.isNotBlank() && hints.any { h -> it.label.contains(h, true) } } ?: return null
        return if (tapAt(item.bounds.exactCenterX(), item.bounds.exactCenterY())) item.label else null
    }

    fun tapMatchPeek(re: Regex, skip: Regex?): String? = snapshot()?.items?.firstOrNull { it.clickable && it.label.isNotBlank() && re.containsMatchIn(it.label) && (skip == null || !skip.containsMatchIn(it.label)) }?.label

    /** Taps the first visible tappable element whose label matches [re] (and not [skip]); returns its label, or null. */
    suspend fun tapMatch(re: Regex, skip: Regex?): String? {
        val sn = snapshot() ?: return null
        val item = sn.items.firstOrNull { it.clickable && it.label.isNotBlank() && re.containsMatchIn(it.label) && (skip == null || !skip.containsMatchIn(it.label)) } ?: return null
        return if (tapAt(item.bounds.exactCenterX(), item.bounds.exactCenterY())) item.label else null
    }

    /** Waits until the foreground app stops changing (no events for [quietMs]) — at least [minMs], at most [maxMs]. */
    suspend fun settle(minMs: Long = 200, maxMs: Long = 1800, quietMs: Long = 280) {
        val start = android.os.SystemClock.uptimeMillis()
        kotlinx.coroutines.delay(minMs)
        while (android.os.SystemClock.uptimeMillis() - start < maxMs && android.os.SystemClock.uptimeMillis() - lastEventAt < quietMs) kotlinx.coroutines.delay(50)
    }

    suspend fun longPressAt(x: Float, y: Float): Boolean = gesture(Path().apply { moveTo(x, y) }, 750)

    /** Presses the keyboard's Enter/Search/Send action on the focused field. */
    fun pressEnter(): Boolean {
        val f = appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    suspend fun tapAt(x: Float, y: Float): Boolean = gesture(Path().apply { moveTo(x, y) }, 60)

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 350): Boolean =
        gesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, ms)

    suspend fun scroll(direction: String): Boolean {
        val m = resources.displayMetrics; val w = m.widthPixels.toFloat(); val h = m.heightPixels.toFloat()
        return when (direction) {
            "down" -> swipe(w / 2, h * 0.75f, w / 2, h * 0.25f)
            "up" -> swipe(w / 2, h * 0.25f, w / 2, h * 0.75f)
            "left" -> swipe(w * 0.8f, h / 2, w * 0.2f, h / 2)
            else -> swipe(w * 0.2f, h / 2, w * 0.8f, h / 2)
        }
    }

    private suspend fun gesture(path: Path, ms: Long): Boolean = suspendCancellableCoroutine { cont ->
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    /** Types into the focused editable (or first editable). Refuses password fields. */
    fun typeText(text: String): String? {
        val root = appRoot() ?: return "no app window"
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: run {
                var found: AccessibilityNodeInfo? = null
                fun walk(n: AccessibilityNodeInfo?, d: Int) {
                    if (n == null || d > 40 || found != null) return
                    if (n.isEditable && n.isVisibleToUser) found = n
                    for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
                }
                walk(root, 0); found
            } ?: return "no text field on screen"
        if (target.isPassword) return "refused: password field"
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) null else "field rejected text"
    }

    /** Sets text on the editable field whose hint/label contains [label]; with [orLast], falls back to the last editable on screen. */
    fun typeInto(label: String, text: String, orLast: Boolean = false): String? {
        val root = appRoot() ?: return "no app window"
        val fields = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 40) return
            if (n.isEditable && n.isVisibleToUser && !n.isPassword) fields += n
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        walk(root, 0)
        fun has(n: AccessibilityNodeInfo) = listOf(n.hintText, n.text, n.contentDescription).any { it?.toString()?.contains(label, true) == true }
        val target = fields.firstOrNull { has(it) } ?: (if (orLast) fields.lastOrNull() else null) ?: return "no '$label' field"
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) null else "field rejected text"
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)

    suspend fun screenshot(): String = suspendCancellableCoroutine { cont ->
        val pkg = foregroundPackage()
        if (!observing || isBlocked(pkg)) { cont.resume("Screenshot refused (privacy mode or protected app)."); return@suspendCancellableCoroutine }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val bmp = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                val f = File(getExternalFilesDir(null), "shot-${System.currentTimeMillis()}.png")
                try { bmp?.compress(Bitmap.CompressFormat.PNG, 90, f.outputStream()); r.hardwareBuffer.close() } catch (_: Exception) {}
                if (cont.isActive) cont.resume("Screenshot saved: ${f.absolutePath}")
            }
            override fun onFailure(code: Int) { if (cont.isActive) cont.resume("Screenshot unavailable (code $code; protected screens are refused by Android).") }
        })
    }

    /** Screenshot as a downscaled JPEG (for MCP image content). Returns bytes or an error string. */
    suspend fun screenshotJpeg(maxEdge: Int = 1024): Pair<ByteArray?, String> = suspendCancellableCoroutine { cont ->
        val pkg = foregroundPackage()
        if (!observing || isBlocked(pkg)) { cont.resume(null to "Screenshot refused (privacy mode or protected app)."); return@suspendCancellableCoroutine }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)!!
                    val sw = hw.copy(Bitmap.Config.ARGB_8888, false); r.hardwareBuffer.close()
                    val k = maxEdge.toFloat() / maxOf(sw.width, sw.height)
                    val bmp = if (k < 1f) Bitmap.createScaledBitmap(sw, (sw.width * k).toInt(), (sw.height * k).toInt(), true) else sw
                    val out = java.io.ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
                    if (cont.isActive) cont.resume(out.toByteArray() to "ok")
                } catch (e: Exception) { if (cont.isActive) cont.resume(null to "Screenshot failed: ${e.message}") }
            }
            override fun onFailure(code: Int) { if (cont.isActive) cont.resume(null to "Screenshot unavailable (code $code; protected screens are refused by Android).") }
        })
    }

    fun launch(intent: Intent) { intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(intent) }
}
