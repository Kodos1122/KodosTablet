package com.kodos.tablet

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * One-shot voice command: records until you stop talking (or 15 s), sends the audio to OpenAI transcription
 * (gpt-4o-mini-transcribe) and hands the text to [onResult]. A microphone foreground service keeps the mic legal
 * while another app is on screen; the notification is visible for the few seconds the mic is open.
 */
class CaptureService : Service() {
    companion object {
        @Volatile var onStatus: ((String) -> Unit)? = null
        @Volatile var onResult: ((String?, String) -> Unit)? = null   // (text or null, error/info)
        @Volatile var active = false
        private val main = Handler(Looper.getMainLooper())

        fun start(ctx: Context, status: (String) -> Unit, result: (String?, String) -> Unit): String? {
            if (active) return "Already listening."
            if (Secrets.get(ctx, Secrets.OPENAI) == null) return "Add your OpenAI API key in the KODOS app (used for transcription)."
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "Microphone permission missing."
            onStatus = status; onResult = result
            return try { ctx.startForegroundService(Intent(ctx, CaptureService::class.java)); null } catch (e: Exception) { "Android blocked the microphone from here: ${e.message}" }
        }
        fun cancel(ctx: Context) { job?.cancel(); ctx.stopService(Intent(ctx, CaptureService::class.java)) }
        private var job: Job? = null

        /** 16-bit PCM mono → WAV bytes. */
        fun wav(pcm: ByteArray, rate: Int): ByteArray {
            val o = ByteArrayOutputStream(); fun i32(v: Int) = o.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
            fun i16(v: Int) = o.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
            o.write("RIFF".toByteArray()); i32(36 + pcm.size); o.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
            o.write("data".toByteArray()); i32(pcm.size); o.write(pcm); return o.toByteArray()
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("cap", "KODOS voice command", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "cap").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("KODOS is listening for one command").setOngoing(true).build()
        startForeground(8, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        active = true
        job = CoroutineScope(Dispatchers.IO).launch {
            var text: String? = null; var info = ""
            try {
                main.post { onStatus?.invoke("🎙 Listening… speak now") }
                val pcm = record()
                if (pcm == null) info = "I didn't hear anything."
                else {
                    main.post { onStatus?.invoke("📝 Transcribing…") }
                    val r = transcribe(wav(pcm, 16000)); text = r.first; info = r.second
                }
            } catch (e: CancellationException) { info = "cancelled" } catch (e: Exception) { info = "Voice error: ${e.message}" }
            active = false
            val cb = onResult; main.post { cb?.invoke(text, info) }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { active = false; job?.cancel(); super.onDestroy() }

    /** Records until ~1.2 s of silence after speech, 6 s with no speech, or 15 s total. Returns null if no speech. */
    private suspend fun record(): ByteArray? {
        val rate = 16000
        val buf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf * 2)
        val out = ByteArrayOutputStream(); val b = ShortArray(rate / 10) // 100 ms frames
        var noise = 0.0; var frames = 0; var spoke = false; var quiet = 0
        rec.startRecording()
        try {
            while (currentCoroutineContext().isActive && frames < 150) {
                val n = rec.read(b, 0, b.size); if (n <= 0) continue
                var s = 0.0; for (i in 0 until n) s += b[i] * b[i].toDouble(); val rms = Math.sqrt(s / n)
                for (i in 0 until n) { out.write(b[i].toInt() and 0xFF); out.write((b[i].toInt() shr 8) and 0xFF) }
                frames++
                if (frames <= 3) { noise = maxOf(noise, rms); continue }
                val thr = maxOf(700.0, noise * 3.0)
                if (rms > thr) { spoke = true; quiet = 0 } else if (spoke) quiet++
                if (spoke && quiet >= 12) break
                if (!spoke && frames > 60) return null
            }
        } finally { rec.stop(); rec.release() }
        return if (spoke) out.toByteArray() else null
    }

    private fun transcribe(wav: ByteArray): Pair<String?, String> {
        val key = Secrets.get(this, Secrets.OPENAI) ?: return null to "No OpenAI key."
        val boundary = "kodos" + UUID.randomUUID().toString().replace("-", "")
        val c = (URL("https://api.openai.com/v1/audio/transcriptions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 8000; readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $key"); setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        c.outputStream.use { o ->
            fun part(name: String, v: String) = o.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$v\r\n".toByteArray())
            part("model", "gpt-4o-mini-transcribe"); part("response_format", "json")
            o.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"cmd.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
            o.write(wav); o.write("\r\n--$boundary--\r\n".toByteArray())
        }
        if (c.responseCode != 200) return null to "Transcription failed (HTTP ${c.responseCode})."
        val t = JSONObject(c.inputStream.bufferedReader().readText()).optString("text").trim()
        return if (t.isEmpty()) null to "I couldn't make out any words." else t to "ok"
    }
}
