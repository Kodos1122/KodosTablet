package com.kodos.tablet

import android.content.Context
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * Local MCP server (Streamable-HTTP style: POST JSON-RPC, JSON response) on 127.0.0.1:PORT only.
 * Security: loopback bind, mandatory bearer token, rejects browser Origin headers, off unless the user enables it,
 * same ScreenTools guards as the voice/Claude brains (blocked apps, sensitive-tap confirmation, privacy pause),
 * and the orb's long-press / Stop button cancels in-flight calls via [cancelAll].
 */
object McpServer {
    const val PORT = 8765
    private const val PREFS = "kodos_mcp"
    private var server: ServerSocket? = null
    private var scope: CoroutineScope? = null      // accept loop only
    private var conns: CoroutineScope? = null      // one child per connection; STOP cancels these, never the accept loop
    private var acceptJob: Job? = null
    @Volatile var onActivity: ((String) -> Unit)? = null

    fun enabled(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)
    fun setEnabled(c: Context, on: Boolean) { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", on).apply() }

    fun token(c: Context): String {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.getString("token", null)?.let { return it }
        val b = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }.also { p.edit().putString("token", it).apply() }
    }
    fun rotateToken(c: Context): String { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("token").apply(); return token(c) }

    val running get() = server?.isClosed == false && acceptJob?.isActive == true

    fun start(c: Context, tools: ScreenTools, skills: SkillTools) {
        if (running || !enabled(c)) return
        if (server != null) stop() // a half-dead server (listening but not accepting) is replaced
        val eh = CoroutineExceptionHandler { _, e -> onActivity?.invoke("MCP server error: ${e.javaClass.simpleName}: ${e.message}") }
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO + eh); scope = sc
        val cs = CoroutineScope(SupervisorJob() + Dispatchers.IO + eh); conns = cs
        val tok = token(c)
        val proto = McpProtocol({ ScreenTools.mcpTools().also { a -> val k = SkillTools.mcpTools(); for (i in 0 until k.length()) a.put(k.get(i)) } }) { name, args ->
            try {
                withTimeout(120_000) {
                    if (name == "screenshot") {
                        val s = KodosAccessibilityService.instance
                        if (s == null) McpProtocol.McpResult("Error: accessibility service is not running.", isError = true)
                        else { val (jpg, msg) = s.screenshotJpeg(); if (jpg != null) McpProtocol.McpResult("Screenshot captured.", jpg) else McpProtocol.McpResult(msg, isError = true) }
                    } else if (name in skills.names) {
                        val t = skills.call(name, args)
                        McpProtocol.McpResult(t, isError = t.startsWith("Error") || t.startsWith("Refused") || t.startsWith("Workflow failed"))
                    } else {
                        val t = tools.call(name, args)
                        McpProtocol.McpResult(t, isError = t.startsWith("Error") || t.startsWith("Refused") || t.startsWith("Unknown"))
                    }
                }
            } catch (e: TimeoutCancellationException) { McpProtocol.McpResult("Error: tool '$name' timed out after 120 s.", isError = true)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { McpProtocol.McpResult("Error: $name failed (${e.javaClass.simpleName}: ${e.message}).", isError = true) }
        }
        val ss = try { ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1")) } catch (e: Exception) { onActivity?.invoke("MCP server failed to start: ${e.message}"); return }
        server = ss
        acceptJob = sc.launch { while (isActive && !ss.isClosed) { val s = try { ss.accept() } catch (_: Exception) { if (ss.isClosed) break else continue }; cs.launch { serve(s, tok, proto) } } }
        onActivity?.invoke("MCP server listening on 127.0.0.1:$PORT")
    }

    fun stop() { try { server?.close() } catch (_: Exception) {}; server = null; scope?.cancel(); scope = null; conns?.cancel(); conns = null; acceptJob = null }

    /** Emergency stop: cancel in-flight tool calls but keep the server up. */
    fun cancelAll() { conns?.coroutineContext?.get(Job)?.children?.forEach { if (it.isActive) it.cancel() }; onActivity?.invoke("MCP ■ in-flight calls cancelled") }

    private suspend fun serve(sock: Socket, token: String, proto: McpProtocol) = withContext(Dispatchers.IO) {
        sock.use {
            it.soTimeout = 30_000
            val inp = it.getInputStream().buffered(); val out = it.getOutputStream()
            fun reply(code: Int, body: String = "", type: String = "application/json") {
                val b = body.toByteArray()
                out.write("HTTP/1.1 $code ${if (code == 200) "OK" else if (code == 202) "Accepted" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); out.write(b); out.flush()
            }
            val lines = ArrayList<String>()
            while (true) { val l = readLine(inp) ?: return@use; if (l.isEmpty()) break; lines.add(l); if (lines.size > 64) return@use }
            val h = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { i -> i > 0 }?.let { i -> l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim() } }.toMap()
            val method = lines.firstOrNull()?.substringBefore(' ') ?: return@use
            if (h["origin"] != null) return@use reply(403, "{\"error\":\"browser origins are not allowed\"}")
            if (h["authorization"] != "Bearer $token") return@use reply(401, "{\"error\":\"unauthorized\"}")
            if (method != "POST") return@use reply(405, "{\"error\":\"POST only\"}")
            val len = h["content-length"]?.toIntOrNull() ?: return@use reply(400, "{\"error\":\"content-length required\"}")
            if (len > 1_000_000) return@use reply(413)
            val body = ByteArray(len); var n = 0; while (n < len) { val r = inp.read(body, n, len - n); if (r < 0) return@use; n += r }
            val req = try { JSONObject(String(body)) } catch (_: Exception) { return@use reply(400, "{\"error\":\"bad json\"}") }
            val res = try { proto.handle(req) } catch (e: CancellationException) { JSONObject().put("jsonrpc", "2.0").put("id", req.opt("id")).put("error", JSONObject().put("code", -32800).put("message", "cancelled")) }
            if (res == null) reply(202) else reply(200, res.toString())
        }
    }

    private fun readLine(i: java.io.InputStream): String? {
        val sb = StringBuilder()
        while (true) { val c = i.read(); if (c < 0) return null; if (c == '\n'.code) break; if (c != '\r'.code) sb.append(c.toChar()); if (sb.length > 8192) return null }
        return sb.toString()
    }
}
