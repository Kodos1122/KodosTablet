package com.kodos.tablet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Claude (Anthropic Messages API, tool use) driving the same screen tools: observe -> act -> verify, up to [maxTurns]. */
class ClaudeBrain(
    private val apiKey: String,
    private val tools: ScreenTools,
    private val log: (String) -> Unit,
    private val model: String = "claude-sonnet-5-5",
    private val maxTurns: Int = 15,
) {
    private suspend fun post(body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val c = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 10000; readTimeout = 90000
            setRequestProperty("x-api-key", apiKey); setRequestProperty("anthropic-version", "2023-06-01"); setRequestProperty("content-type", "application/json")
            outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
        if (c.responseCode !in 200..299) throw IllegalStateException("Claude HTTP ${c.responseCode}" + if (c.responseCode == 401) " (check your Claude API key)" else ": " + text.take(160))
        JSONObject(text)
    }

    /** Runs the goal to completion and returns Claude's final spoken-style answer. */
    suspend fun run(goal: String): String {
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", goal))
        repeat(maxTurns) {
            currentCoroutineContext().ensureActive()
            val r = post(JSONObject().put("model", model).put("max_tokens", 1024).put("system", ScreenTools.INSTRUCTIONS + " Reply in plain short sentences.")
                .put("tools", ScreenTools.anthropicTools()).put("messages", messages))
            val content = r.getJSONArray("content")
            messages.put(JSONObject().put("role", "assistant").put("content", content))
            val results = JSONArray(); val said = StringBuilder()
            for (i in 0 until content.length()) {
                val b = content.getJSONObject(i)
                when (b.optString("type")) {
                    "text" -> said.append(b.optString("text"))
                    "tool_use" -> {
                        val out = try { tools.call(b.getString("name"), b.optJSONObject("input") ?: JSONObject()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "Error: ${e.message}" }
                        results.put(JSONObject().put("type", "tool_result").put("tool_use_id", b.getString("id")).put("content", out.take(6000)))
                    }
                }
            }
            if (said.isNotBlank()) log("Claude: ${said.toString().trim()}")
            if (results.length() == 0) return said.toString().trim().ifEmpty { "Done." }
            messages.put(JSONObject().put("role", "user").put("content", results))
        }
        return "I stopped after $maxTurns steps."
    }
}
