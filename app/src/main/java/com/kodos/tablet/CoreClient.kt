package com.kodos.tablet

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Client for the existing deployed KODOS Core (kodosspace). Uses only endpoints that exist there:
 * POST /api/auth/signin, POST /api/auth/refresh, POST /api/conversations, POST /api/chat (NDJSON stream).
 * Session cookies (ks_access / ks_refresh) are kept in app-private storage; the password is never stored.
 */
class CoreClient(ctx: Context) {
    companion object { const val BASE = "https://kodos.tail9825a3.ts.net" }
    private val prefs = ctx.getSharedPreferences("kodos_core", Context.MODE_PRIVATE)

    val signedIn get() = prefs.getString("ks_access", null) != null
    val email: String? get() = prefs.getString("email", null)

    private fun cookieHeader() = listOfNotNull(
        prefs.getString("ks_access", null)?.let { "ks_access=$it" },
        prefs.getString("ks_refresh", null)?.let { "ks_refresh=$it" },
    ).joinToString("; ")

    private fun saveCookies(c: HttpURLConnection) {
        val e = prefs.edit()
        c.headerFields["Set-Cookie"]?.forEach { line ->
            val kv = line.substringBefore(';').split('=', limit = 2)
            if (kv.size == 2 && (kv[0] == "ks_access" || kv[0] == "ks_refresh")) e.putString(kv[0], kv[1])
        }
        e.apply()
    }

    private fun open(path: String, method: String, body: String?, timeoutMs: Int = 20000): HttpURLConnection =
        (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 8000; readTimeout = timeoutMs
            setRequestProperty("Content-Type", "application/json"); setRequestProperty("Cookie", cookieHeader())
            // Required by KODOS Core on every non-GET /api request (CSRF guard); without it the server answers 403.
            setRequestProperty("X-Kodos-Request", "1")
            if (body != null) { doOutput = true; outputStream.use { it.write(body.toByteArray()) } }
        }

    suspend fun health(): String = withContext(Dispatchers.IO) {
        try { open("/api/health", "GET", null, 8000).let { "HTTP ${it.responseCode}" } } catch (e: Exception) { "unreachable: ${e.javaClass.simpleName} (is Tailscale connected?)" }
    }

    suspend fun signIn(email: String, password: String): String? = withContext(Dispatchers.IO) {
        try {
            val c = open("/api/auth/signin", "POST", JSONObject().put("email", email).put("password", password).toString())
            if (c.responseCode == 401 || c.responseCode == 400) return@withContext "Wrong email or password."
            if (c.responseCode != 200) return@withContext "Sign-in failed (HTTP ${c.responseCode})"
            saveCookies(c); prefs.edit().putString("email", email).remove("conversation").apply(); null
        } catch (e: Exception) { "Cannot reach KODOS Core: ${e.javaClass.simpleName}. Is Tailscale on?" }
    }

    fun signOut() { prefs.edit().clear().apply() }

    private fun refresh(): Boolean = try {
        val c = open("/api/auth/refresh", "POST", "{}")
        if (c.responseCode == 200) { saveCookies(c); true } else false
    } catch (_: Exception) { false }

    private fun conversationId(): String {
        prefs.getString("conversation", null)?.let { return it }
        val c = open("/api/conversations", "POST", JSONObject().put("title", "KODOS Tablet").toString())
        if (c.responseCode != 200) throw IllegalStateException("conversation HTTP ${c.responseCode}")
        val id = JSONObject(c.inputStream.bufferedReader().readText()).getString("id")
        prefs.edit().putString("conversation", id).apply(); return id
    }

    private fun <T> authed(path: String, method: String, body: String?, timeoutMs: Int, read: (HttpURLConnection) -> T): T {
        var c = open(path, method, body, timeoutMs)
        if (c.responseCode == 401 && refresh()) c = open(path, method, body, timeoutMs)
        if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
        return read(c)
    }

    /** AI speech (Core /api/voice/speak, the user's KODOS voice). Returns an mp3 file, or null on failure. */
    suspend fun speak(text: String, dir: File): File? = withContext(Dispatchers.IO) {
        try {
            authed("/api/voice/speak", "POST", JSONObject().put("text", text.take(780)).toString(), 30000) { c ->
                File.createTempFile("kodos", ".mp3", dir).also { f -> c.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } } }
            }
        } catch (_: Exception) { null }
    }

    /** AI speech-to-text (Core /api/voice/transcribe). Audio must be audio/mp4 and under 1.5 MB. */
    suspend fun transcribe(audio: File, mime: String = "audio/wav"): String = withContext(Dispatchers.IO) {
        fun call(): HttpURLConnection = (URL(BASE + "/api/voice/transcribe").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 8000; readTimeout = 40000; doOutput = true
            setRequestProperty("Content-Type", mime); setRequestProperty("Cookie", cookieHeader()); setRequestProperty("X-Kodos-Request", "1")
            outputStream.use { it.write(audio.readBytes()) }
        }
        var c = call()
        if (c.responseCode == 401 && refresh()) c = call()
        if (c.responseCode != 200) throw IllegalStateException("transcribe HTTP ${c.responseCode}")
        JSONObject(c.inputStream.bufferedReader().readText()).optString("text").trim()
    }

    /** Which model answers: reads Core's assistant settings. */
    suspend fun brain(): String = withContext(Dispatchers.IO) {
        try {
            authed("/api/assistant/settings", "GET", null, 15000) { c ->
                val o = JSONObject(c.inputStream.bufferedReader().readText()); val r = o.getJSONObject("resolved")
                val fb = r.optString("fallback", "").takeIf { it.isNotEmpty() && it != "null" }
                "Active: ${r.optString("used")} (${o.optJSONObject("providers")?.optJSONObject(r.optString("used"))?.optString("model") ?: "?"})" + (fb?.let { " — $it" } ?: "")
            }
        } catch (e: Exception) { "Unavailable (${e.message})" }
    }

    suspend fun setBrain(provider: String): String = withContext(Dispatchers.IO) {
        try { authed("/api/assistant/settings", "PUT", JSONObject().put("provider", provider).toString(), 15000) { } ; brain() }
        catch (e: Exception) { "Could not switch (${e.message})" }
    }

    /** Sends one message to KODOS Core chat and returns the concatenated streamed answer text. */
    suspend fun chat(message: String): String = withContext(Dispatchers.IO) {
        if (!signedIn) throw IllegalStateException("not signed in to KODOS Core")
        fun call(): HttpURLConnection = open("/api/chat", "POST",
            JSONObject().put("conversation_id", conversationId()).put("message", message.take(5900)).put("channel", "text").toString(), 60000)
        var c = call()
        if (c.responseCode == 401 && refresh()) c = call()
        if (c.responseCode != 200) throw IllegalStateException("KODOS Core chat HTTP ${c.responseCode}")
        val sb = StringBuilder()
        c.inputStream.bufferedReader().forEachLine { line ->
            runCatching { JSONObject(line) }.getOrNull()?.let { if (it.optString("type") == "delta") sb.append(it.optString("text")) }
        }
        sb.toString()
    }
}

/** Strict validation of model-proposed steps. Anything outside this schema is rejected. */
object CloudPlan {
    sealed class Step { data class Do(val action: Action) : Step(); data class Done(val say: String) : Step() }

    val SCHEMA = """Reply with ONLY one JSON object, no prose. Allowed:
{"action":"open_app","name":"..."} {"action":"tap","label":"<exact visible text>"} {"action":"type","text":"..."}
{"action":"scroll","direction":"up|down|left|right"} {"action":"back"} {"action":"home"} {"action":"url","url":"https://..."}
{"action":"done","say":"short spoken answer or summary"}
Use done when the goal is achieved or you cannot continue. Never include passwords. Never send, pay or delete unless the user asked."""

    fun parse(answer: String): Step? {
        val s = answer.indexOf('{'); val e = answer.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        val o = runCatching { JSONObject(answer.substring(s, e + 1)) }.getOrNull() ?: return null
        fun str(k: String) = o.optString(k, "").trim().takeIf { it.isNotEmpty() && it.length <= 500 }
        return when (o.optString("action")) {
            "open_app" -> str("name")?.let { Step.Do(Action.OpenApp(it)) }
            "tap" -> str("label")?.let { Step.Do(Action.Tap(it)) }
            "type" -> str("text")?.let { Step.Do(Action.TypeText(it)) }
            "scroll" -> str("direction")?.takeIf { it in setOf("up", "down", "left", "right") }?.let { Step.Do(Action.Scroll(it)) }
            "back" -> Step.Do(Action.Back)
            "home" -> Step.Do(Action.Home)
            "url" -> str("url")?.takeIf { it.startsWith("https://") }?.let { Step.Do(Action.OpenUrl(it)) }
            "done" -> Step.Done(o.optString("say", "Done.").take(300))
            else -> null
        }
    }
}
