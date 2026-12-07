package com.kodos.tablet

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs Claude Code / Codex CLI inside Termux through Termux's RUN_COMMAND service and returns their stdout.
 * Needs: Termux installed, `allow-external-apps=true` in ~/.termux/termux.properties, the RUN_COMMAND permission granted
 * to this app, and ~/.kodos/run.sh (see cli/termux-setup.sh). Tool calls the CLI makes arrive on the MCP server.
 */
object TermuxBridge {
    const val PERM = "com.termux.permission.RUN_COMMAND"
    const val HOME = "/data/data/com.termux/files/home"
    const val SCRIPT = "$HOME/.kodos/run.sh"
    data class Out(val exit: Int, val text: String)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Out>>()
    private val ids = AtomicInteger(100)

    fun installed(c: Context) = try { c.packageManager.getPackageInfo("com.termux", 0); true } catch (_: Exception) { false }
    fun permitted(c: Context) = c.checkSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED
    fun ready(c: Context) = installed(c) && permitted(c)

    fun complete(id: Int, out: Out) { pending.remove(id)?.complete(out) }

    private fun send(c: Context, args: Array<String>, id: Int?): String? {
        val i = Intent("com.termux.RUN_COMMAND").setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", SCRIPT).putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME).putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        if (id != null) {
            val r = Intent(c, TermuxResultReceiver::class.java).putExtra("id", id)
            i.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", PendingIntent.getBroadcast(c, id, r, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        return try { c.startForegroundService(i); null } catch (e: Exception) { "Could not reach Termux: ${e.message}" }
    }

    /** engine = "claude" | "codex". Waits up to [timeoutMs] for the CLI to finish. */
    suspend fun run(c: Context, engine: String, prompt: String, token: String, effort: String = "", timeoutMs: Long = 240_000): Out {
        if (!ready(c)) return Out(-1, "Termux bridge not ready (install Termux, grant the Run-commands permission).")
        val id = ids.incrementAndGet(); val d = CompletableDeferred<Out>(); pending[id] = d
        send(c, arrayOf(engine, prompt, token, effort), id)?.let { pending.remove(id); return Out(-1, it) }
        return withTimeoutOrNull(timeoutMs) { d.await() }.also { if (it == null) pending.remove(id) } ?: Out(-2, "$engine timed out after ${timeoutMs / 1000}s.")
    }

    /** Kills any running CLI (emergency stop). */
    fun stop(c: Context) { if (ready(c)) send(c, arrayOf("stop"), null) }
}

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("id", -1)
        val b = i.getBundleExtra("result")
        val exit = b?.getInt("exitCode", -1) ?: -1
        val out = (b?.getString("stdout") ?: "").trim()
        val err = (b?.getString("stderr") ?: "").trim()
        TermuxBridge.complete(id, TermuxBridge.Out(exit, if (out.isNotEmpty()) out else err.takeLast(400)))
    }
}
