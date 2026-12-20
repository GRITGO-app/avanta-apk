package com.avanta.app

import ai.picovoice.porcupine.PorcupineManager
import ai.picovoice.porcupine.PorcupineManagerCallback
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File

/** Background service: listens for "Hey Avanta" and shows the floating assistant popup. */
class WakeService : Service() {

    companion object {
        const val ACTION_SHOW = "com.avanta.app.SHOW"
        private const val CH = "avanta_wake"
        @Volatile var status = "stopped"

        private fun micOk(ctx: Context) =
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun start(ctx: Context) {
            if (!micOk(ctx)) return
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, WakeService::class.java)) }
            catch (e: Exception) { Log.e("AVANTA", "wake start: ${e.message}") }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WakeService::class.java)) }

        fun restart(ctx: Context) {
            stop(ctx)
            Handler(Looper.getMainLooper()).postDelayed({ start(ctx) }, 400)
        }

        fun show(ctx: Context) {
            if (!micOk(ctx)) return
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, WakeService::class.java).setAction(ACTION_SHOW)) }
            catch (e: Exception) { Log.e("AVANTA", "wake show: ${e.message}") }
        }
    }

    private var porcupine: PorcupineManager? = null
    private var overlay: OverlayController? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!goForeground()) { stopSelf(); return }
        startWake()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SHOW) showOverlay()
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CH, "AVANTA assistant", NotificationManager.IMPORTANCE_LOW))
        }
        val wake = getSharedPreferences("avanta", MODE_PRIVATE).getBoolean("wake", false)
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setColor(0xFF00E5FF.toInt())
            .setContentTitle("AVANTA")
            .setContentText(if (wake) "Say \"Hey Avanta\" or tap Ask" else "Tap Ask to talk")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_btn_speak_now, "ASK AVANTA", Notif.askPending(this))
            .build()
        return try {
            ServiceCompat.startForeground(this, 1001, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            true
        } catch (e: Exception) {
            Log.e("AVANTA", "foreground: ${e.message}")
            false
        }
    }

    private fun startWake() {
        val p = getSharedPreferences("avanta", MODE_PRIVATE)
        val key = p.getString("pico_key", "") ?: ""
        if (!p.getBoolean("wake", false) || key.isBlank()) { status = "ask button only"; return }
        try {
            val f = File(filesDir, "hey-avanta.ppn")
            assets.open("hey-avanta.ppn").use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            porcupine = PorcupineManager.Builder()
                .setAccessKey(key)
                .setKeywordPath(f.absolutePath)
                .setSensitivity(0.7f)
                .build(applicationContext, PorcupineManagerCallback { _ -> showOverlay() })
            porcupine?.start()
            status = "listening for Hey Avanta"
        } catch (e: Exception) {
            status = "wake error: ${e.message}"
            Log.e("AVANTA", status)
        }
    }

    private fun showOverlay() {
        main.post {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return@post
            }
            try { porcupine?.stop() } catch (e: Exception) { }      // free the microphone for the popup
            if (overlay == null) {
                overlay = OverlayController(this) { try { porcupine?.start() } catch (e: Exception) { } }
            }
            overlay?.show()
        }
    }

    override fun onDestroy() {
        try { porcupine?.stop(); porcupine?.delete() } catch (e: Exception) { }
        overlay?.destroy()
        status = "stopped"
        super.onDestroy()
    }
}
