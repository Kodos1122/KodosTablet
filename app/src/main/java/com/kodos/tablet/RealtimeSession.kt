package com.kodos.tablet

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A live voice call with OpenAI's Realtime model (gpt-realtime) over WebSocket.
 * Microphone audio streams up continuously; the model speaks back and calls [ScreenTools] to see and control the screen.
 */
class RealtimeSession(
    private val apiKey: String,
    private val tools: ScreenTools,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val onState: (Boolean) -> Unit,
    private val model: String = "gpt-realtime",
    private val voice: String = "marin",
) {
    private companion object { const val RATE = 24000; const val FRAME = 960 } // 40 ms

    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var ws: WebSocket? = null
    @Volatile private var alive = false
    private var capture: Thread? = null
    private var playback: Thread? = null
    private val queue = LinkedBlockingQueue<ByteArray>()
    private var track: AudioTrack? = null
    private val work = SupervisorJob()
    private val pendingCalls = HashSet<String>()

    val connected get() = alive

    fun start() {
        alive = true
        ws = http.newWebSocket(
            Request.Builder().url("wss://api.openai.com/v1/realtime?model=$model").header("Authorization", "Bearer $apiKey").build(),
            object : WebSocketListener() {
                override fun onOpen(w: WebSocket, r: Response) { send(sessionUpdate()); startAudio(); onState(true); log("📞 call connected — just talk") }
                override fun onMessage(w: WebSocket, text: String) { runCatching { handle(JSONObject(text)) } }
                override fun onFailure(w: WebSocket, t: Throwable, r: Response?) {
                    log("📞 call failed: ${r?.code?.let { "HTTP $it" } ?: t.message}" + if (r?.code == 401) " (check your OpenAI API key)" else "")
                    stop()
                }
                override fun onClosed(w: WebSocket, code: Int, reason: String) { stop() }
            })
    }

    fun stop() {
        if (!alive && ws == null) return
        alive = false; work.cancelChildren()
        runCatching { ws?.close(1000, "bye") }; ws = null
        queue.clear(); runCatching { track?.pause(); track?.flush() }
        scope.launch { delay(300); runCatching { track?.release() }; track = null }
        onState(false); log("📞 call ended")
    }

    /** Emergency stop: cancel running tool work and the model's current answer, keep the call open. */
    fun cancelWork() { work.cancelChildren(); pendingCalls.clear(); send(JSONObject().put("type", "response.cancel")); queue.clear(); runCatching { track?.pause(); track?.flush(); track?.play() } }

    fun sendText(text: String) {
        send(JSONObject().put("type", "conversation.item.create").put("item", JSONObject().put("type", "message").put("role", "user")
            .put("content", JSONArray().put(JSONObject().put("type", "input_text").put("text", text)))))
        send(JSONObject().put("type", "response.create"))
    }

    private fun send(o: JSONObject) { ws?.send(o.toString()) }

    private fun sessionUpdate() = JSONObject().put("type", "session.update").put("session", JSONObject()
        .put("type", "realtime").put("model", model)
        .put("output_modalities", JSONArray().put("audio"))
        .put("instructions", ScreenTools.INSTRUCTIONS)
        .put("tools", ScreenTools.openAiTools()).put("tool_choice", "auto")
        .put("audio", JSONObject()
            .put("input", JSONObject()
                .put("format", JSONObject().put("type", "audio/pcm").put("rate", RATE))
                .put("noise_reduction", JSONObject().put("type", "near_field"))
                .put("transcription", JSONObject().put("model", "gpt-4o-mini-transcribe"))
                .put("turn_detection", JSONObject().put("type", "semantic_vad").put("eagerness", "auto").put("create_response", true).put("interrupt_response", true)))
            .put("output", JSONObject().put("format", JSONObject().put("type", "audio/pcm").put("rate", RATE)).put("voice", voice))))

    private fun handle(e: JSONObject) {
        when (e.optString("type")) {
            "response.output_audio.delta", "response.audio.delta" -> queue.put(Base64.decode(e.optString("delta"), Base64.DEFAULT))
            "input_audio_buffer.speech_started" -> { queue.clear(); runCatching { track?.pause(); track?.flush(); track?.play() } }
            "conversation.item.input_audio_transcription.completed" -> e.optString("transcript").trim().takeIf { it.isNotEmpty() }?.let { log("🎤 $it") }
            "response.output_audio_transcript.done" -> e.optString("transcript").trim().takeIf { it.isNotEmpty() }?.let { log("KODOS: $it") }
            "response.done" -> {
                val out = e.optJSONObject("response")?.optJSONArray("output") ?: return
                val calls = (0 until out.length()).map { out.getJSONObject(it) }.filter { it.optString("type") == "function_call" }
                if (calls.isEmpty()) return
                scope.launch(work) {
                    for (c in calls) {
                        val id = c.optString("call_id")
                        val args = runCatching { JSONObject(c.optString("arguments", "{}")) }.getOrDefault(JSONObject())
                        val result = try { tools.call(c.optString("name"), args) } catch (ex: CancellationException) { throw ex } catch (ex: Exception) { "Error: ${ex.message}" }
                        send(JSONObject().put("type", "conversation.item.create").put("item", JSONObject()
                            .put("type", "function_call_output").put("call_id", id).put("output", result.take(6000))))
                    }
                    send(JSONObject().put("type", "response.create"))
                }
            }
            "error" -> log("⚠ ${e.optJSONObject("error")?.optString("message") ?: e}")
        }
    }

    @Suppress("MissingPermission")
    private fun startAudio() {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 8))
        if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true }
        if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(rec.audioSessionId)?.enabled = true }
        val out = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(RATE * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
        track = out; out.play()
        capture = Thread({
            val buf = ByteArray(FRAME * 2)
            try {
                rec.startRecording()
                while (alive) {
                    var n = 0
                    while (n < buf.size && alive) { val r = rec.read(buf, n, buf.size - n); if (r <= 0) break; n += r }
                    if (n == buf.size) send(JSONObject().put("type", "input_audio_buffer.append").put("audio", Base64.encodeToString(buf, Base64.NO_WRAP)))
                }
            } catch (_: Exception) {} finally { runCatching { rec.stop() }; rec.release() }
        }, "kodos-mic").also { it.start() }
        playback = Thread({
            while (alive) { val c = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue; runCatching { out.write(c, 0, c.size) } }
        }, "kodos-speaker").also { it.start() }
    }
}
