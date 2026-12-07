package com.kodos.tablet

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
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.sqrt

/**
 * Always-listening mode. A microphone foreground service (required by Android for background capture) runs a
 * simple voice-activity detector and hands each finished utterance, as a WAV file, to [onSegment].
 * Transcription itself happens in KODOS Core (/api/voice/transcribe); nothing is recognised on-device or by Android.
 * A persistent notification and the orb's LISTENING state show whenever the mic is open.
 */
class ListenService : Service() {
    companion object {
        @Volatile var running = false
        /** Set while KODOS is speaking so it never transcribes its own voice. */
        @Volatile var paused = false
        var onSegment: ((File) -> Unit)? = null
        var onState: (() -> Unit)? = null
        private const val RATE = 16000
        private const val FRAME = 320            // 20 ms
        private val main = Handler(Looper.getMainLooper())

        /** Returns an error message, or null on success. */
        fun toggle(ctx: Context): String? {
            if (running) { ctx.stopService(Intent(ctx, ListenService::class.java)); return null }
            if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                return "Microphone permission missing — open the KODOS app and tap Grant."
            return try { ctx.startForegroundService(Intent(ctx, ListenService::class.java)); null }
            catch (e: Exception) { "Android blocked starting the mic from here. Open the KODOS app and switch Listening on." }
        }
    }

    @Volatile private var alive = false
    private var thread: Thread? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("listen", "KODOS listening", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "listen").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("KODOS is listening").setContentText("Turn Listening off in the KODOS panel to stop.")
            .setOngoing(true).build()
        startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (!alive) {
            alive = true; running = true; notifyState()
            thread = Thread(::loop, "kodos-listen").also { it.start() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alive = false; running = false; thread?.join(500); notifyState(); super.onDestroy()
    }

    private fun notifyState() { main.post { onState?.invoke() } }

    private fun rms(b: ShortArray, n: Int): Double {
        var s = 0.0; for (i in 0 until n) s += b[i].toDouble() * b[i]; return sqrt(s / n.coerceAtLeast(1))
    }

    @Suppress("MissingPermission")
    private fun loop() {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 8))
        val frame = ShortArray(FRAME)
        val pre = ArrayDeque<ShortArray>()         // 300 ms pre-roll so the first word isn't clipped
        val seg = ArrayList<ShortArray>()
        var floor = 300.0; var loud = 0; var quiet = 0; var speaking = false
        try {
            rec.startRecording()
            while (alive) {
                val n = rec.read(frame, 0, FRAME)
                if (n <= 0) continue
                if (paused) { pre.clear(); seg.clear(); speaking = false; loud = 0; quiet = 0; continue }
                val level = rms(frame, n)
                val threshold = maxOf(floor * 2.8 + 120, 520.0)
                val copy = frame.copyOf(n)
                if (!speaking) {
                    floor = floor * 0.97 + level * 0.03
                    pre.addLast(copy); if (pre.size > 15) pre.removeFirst()
                    loud = if (level > threshold) loud + 1 else 0
                    if (loud >= 4) { speaking = true; seg.addAll(pre); pre.clear(); quiet = 0 }
                } else {
                    seg.add(copy)
                    quiet = if (level < threshold * 0.8) quiet + 1 else 0
                    val ended = quiet >= 55            // ~1.1 s of silence
                    if (ended || seg.size > 1400) {    // or 28 s cap (WAV stays under Core's 1.5 MB limit)
                        val voiced = seg.size - quiet
                        if (voiced >= 15) writeWav(seg)?.let { f -> main.post { onSegment?.invoke(f) ?: f.delete() } }
                        seg.clear(); speaking = false; loud = 0; quiet = 0
                    }
                }
            }
        } catch (_: Exception) {
        } finally { runCatching { rec.stop() }; rec.release() }
    }

    private fun writeWav(frames: List<ShortArray>): File? = try {
        val f = File.createTempFile("utt", ".wav", cacheDir)
        val samples = frames.sumOf { it.size }; val bytes = samples * 2
        RandomAccessFile(f, "rw").use { w ->
            fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
            fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
            w.write("RIFF".toByteArray()); w.write(le32(36 + bytes)); w.write("WAVEfmt ".toByteArray()); w.write(le32(16))
            w.write(le16(1)); w.write(le16(1)); w.write(le32(RATE)); w.write(le32(RATE * 2)); w.write(le16(2)); w.write(le16(16))
            w.write("data".toByteArray()); w.write(le32(bytes))
            val buf = java.nio.ByteBuffer.allocate(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            frames.forEach { fr -> fr.forEach { buf.putShort(it) } }
            w.write(buf.array())
        }
        f
    } catch (_: Exception) { null }
}
