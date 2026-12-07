package com.kodos.tablet

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.*

/**
 * Command agent: local parser first; unknown commands go to the deployed KODOS Core chat for an
 * observe -> reason -> execute -> verify loop (one validated JSON step per round, max 8).
 */
class Agent(
    private val svc: KodosAccessibilityService,
    private val scope: CoroutineScope,
    private val progress: (String) -> Unit,
    private val say: (String) -> Unit,
    private val confirm: suspend (String) -> Boolean,
    private val onRunning: (Boolean) -> Unit,
    private val fallback: (suspend (String) -> Unit)? = null,
) {
    private var job: Job? = null
    val running get() = job?.isActive == true

    fun stop() {
        if (running) { job?.cancel(); progress("■ STOPPED by user"); say("Stopped.") }
        onRunning(false)
    }

    fun run(command: String) {
        if (running) { progress("Already running; press STOP first."); return }
        val actions = CommandParser.parse(command)
        if (actions.singleOrNull() is Action.Stop) { stop(); return }
        progress("▶ $command")
        onRunning(true)
        job = scope.launch {
            try {
                for (a in actions) { ensureActive(); execute(a) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { progress("✖ error: ${e.message}"); say("Something went wrong.") }
            finally { onRunning(false) }
        }
    }

    /** Run an arbitrary suspending task under the same STOP / running-state control (used by Learn app). */
    fun runCustom(block: suspend () -> Unit) {
        if (running) { progress("Already running; press STOP first."); return }
        onRunning(true)
        job = scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { progress("✖ error: ${e.message}") } finally { onRunning(false) }
        }
    }

    private suspend fun settle() = delay(1200)

    private suspend fun verify(expectPkg: String? = null, what: String): Boolean {
        settle()
        val fg = svc.foregroundPackage()
        val ok = expectPkg == null || fg == expectPkg || fg.contains(expectPkg.substringAfterLast('.'), true)
        progress(if (ok) "  ✓ verified: $what (foreground: $fg)" else "  ✖ not verified: $what (foreground: $fg)")
        return ok
    }

    private suspend fun execute(a: Action) {
        when (a) {
            is Action.OpenApp -> {
                val app = AppLauncher.find(svc, a.name)
                if (app == null) { progress("  ✖ no installed app matches '${a.name}'"); say("I couldn't find ${a.name}."); return }
                progress("  → launching ${app.label}")
                svc.launch(AppLauncher.launchIntent(svc, app) ?: return)
                say(if (verify(app.pkg, "${app.label} open")) "Opened ${app.label}." else "I tried to open ${app.label} but couldn't confirm it.")
            }
            Action.Describe -> { progress("  → reading screen"); val d = svc.describe(); progress("  $d"); say(d.take(300)) }
            is Action.Tap -> {
                if (CommandParser.isSensitiveLabel(a.label) && !confirm("Tap '${a.label}'? This may send or commit something.")) {
                    progress("  ✖ declined"); say("Cancelled."); return
                }
                progress("  → tapping '${a.label}'")
                if (!svc.tap(a.label)) { progress("  ✖ '${a.label}' not found on screen"); say("I can't find ${a.label}."); return }
                verify(null, "tapped '${a.label}'"); say("Tapped ${a.label}.")
            }
            is Action.TypeText -> {
                progress("  → typing")
                val err = svc.typeText(a.text)
                if (err != null) { progress("  ✖ $err"); say("I couldn't type: $err") } else { verify(null, "typed text"); say("Typed.") }
            }
            is Action.Scroll -> { progress("  → scroll ${a.direction}"); svc.scroll(a.direction); verify(null, "scrolled ${a.direction}") }
            Action.Back -> { svc.back(); verify(null, "back") }
            Action.Home -> { svc.home(); verify(null, "home") }
            is Action.OpenUrl -> {
                progress("  → opening ${a.url}")
                svc.launch(Intent(Intent.ACTION_VIEW, Uri.parse(a.url)).setPackage("com.android.chrome").also {
                    if (it.resolveActivity(svc.packageManager) == null) it.setPackage(null)
                })
                say(if (verify(null, "page requested")) "Opened ${a.url}." else "Done.")
            }
            is Action.YouTube -> {
                progress("  → searching YouTube: ${a.query}")
                val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(a.query))
                svc.launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.youtube").also {
                    if (it.resolveActivity(svc.packageManager) == null) it.setPackage(null)
                })
                delay(3500); currentCoroutineContext().ensureActive()
                progress("  → selecting a result")
                var hit = svc.tapFirstMatching(listOf("play video", "views", "watch"))
                if (hit == null) { delay(2000); hit = svc.tapFirstMatching(listOf("play video", "views", "watch")) }
                if (hit == null) { progress("  ✖ could not find a result to play"); say("I searched but couldn't pick a video."); return }
                progress("  → tapped: ${hit.take(80)}")
                verify(null, "video opened"); say("Playing a result for ${a.query}.")
            }
            is Action.Email -> {
                progress("  → opening Gmail draft (will NOT send)")
                val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + a.to))
                    .putExtra(Intent.EXTRA_SUBJECT, a.subject).putExtra(Intent.EXTRA_TEXT, a.body)
                    .setPackage("com.google.android.gm")
                if (i.resolveActivity(svc.packageManager) == null) i.setPackage(null)
                svc.launch(i)
                verify(null, "compose window")
                progress("  Draft populated. Sending requires your explicit confirmation.")
                say("Draft ready. I won't send it unless you tell me to and confirm.")
            }
            Action.Screenshot -> { val r = svc.screenshot(); progress("  $r"); say(r.take(100)) }
            Action.Stop -> stop()
            is Action.Unknown -> {
                if (fallback != null) fallback.invoke(a.raw)
                else { progress("  ? I don't understand: '${a.raw}'"); say("Sorry, I don't know how to do that yet.") }
            }
        }
    }
}
