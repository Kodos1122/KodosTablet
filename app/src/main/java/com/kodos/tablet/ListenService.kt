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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Hosts the live OpenAI Realtime voice call. A microphone foreground service is what lets Android keep the mic open
 * while other apps are on screen. The persistent notification and the orb's CALL state show whenever the mic is live.
 */
class ListenService : Service() {
    companion object {
        @Volatile var session: RealtimeSession? = null
        /** Wired by the overlay: screen tools and a UI logger (both main-thread safe). */
        var tools: ScreenTools? = null
        var log: (String) -> Unit = {}
        var onState: (() -> Unit)? = null
        private val main = Handler(Looper.getMainLooper())

        val running get() = session?.connected == true

        /** Returns an error message, or null on success. Toggles the call on/off. */
        fun toggle(ctx: Context): String? {
            if (running) { ctx.stopService(Intent(ctx, ListenService::class.java)); return null }
            if (Secrets.get(ctx, Secrets.OPENAI) == null) return "Add your OpenAI API key in the KODOS app first."
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "Microphone permission missing — tap Grant in the KODOS app."
            if (KodosAccessibilityService.instance == null || tools == null) return "Enable the KODOS accessibility service first."
            return try { ctx.startForegroundService(Intent(ctx, ListenService::class.java)); null }
            catch (e: Exception) { "Android blocked starting the mic from here. Open the KODOS app and start the call there." }
        }
    }

    private var scope: CoroutineScope? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("call", "KODOS voice call", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "call").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("KODOS voice call is live").setContentText("The microphone is open. End the call in the KODOS panel.")
            .setOngoing(true).build()
        startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        val key = Secrets.get(this, Secrets.OPENAI); val t = tools
        if (key == null || t == null) { stopSelf(); return START_NOT_STICKY }
        if (session == null) {
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scope = it }
            session = RealtimeSession(key, t, sc, { s -> main.post { log(s) } }, { _ -> main.post { onState?.invoke() }; }).also { it.start() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        session?.stop(); session = null; scope?.cancel(); scope = null
        main.post { onState?.invoke() }
        super.onDestroy()
    }
}
