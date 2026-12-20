package com.avanta.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import java.util.Locale

/** The object the web page sees as window.AndroidBridge. Used by the app screen and by the popup. */
class AvantaBridge(
    private val ctx: Context,
    private val web: () -> WebView?,
    private val popup: Boolean,
    private val onClose: () -> Unit
) {
    private val ui = Handler(Looper.getMainLooper())
    private val actions = DeviceActions(ctx)
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null

    init {
        tts = TextToSpeech(ctx) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { if (id == "avanta_end") js("window.endSpeak&&window.endSpeak()") }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { if (id == "avanta_end") js("window.endSpeak&&window.endSpeak()") }
                })
            }
        }
    }

    private fun js(code: String) { ui.post { web()?.evaluateJavascript(code, null) } }

    fun release() {
        recognizer?.destroy(); recognizer = null
        tts?.shutdown(); tts = null
    }

    @JavascriptInterface
    fun sendToAndroid(json: String) {
        ui.post {
            Log.d("AVANTA", actions.handle(json))
            if (popup) {
                val a = try { JSONObject(json).optString("action") } catch (e: Exception) { "" }
                if (a in listOf("open_app", "call_contact", "reply_message", "send_email")) ui.postDelayed({ onClose() }, 1500)
            }
        }
    }

    @JavascriptInterface
    fun speak(text: String) {
        ui.post {
            val t = tts ?: return@post
            val bn = text.any { it in '\u0980'..'\u09FF' }
            t.language = if (bn) Locale("bn", "BD") else Locale.US
            val max = minOf(TextToSpeech.getMaxSpeechInputLength() - 100, 3500)
            val parts = mutableListOf<String>()
            var cur = StringBuilder()
            text.split(Regex("(?<=[.!?\\n\\u0964])\\s*")).filter { it.isNotBlank() }.forEach { s ->
                if (cur.length + s.length > max && cur.isNotEmpty()) { parts.add(cur.toString()); cur = StringBuilder() }
                cur.append(s).append(' ')
            }
            if (cur.isNotBlank()) parts.add(cur.toString())
            if (parts.isEmpty()) { js("window.endSpeak&&window.endSpeak()"); return@post }
            t.stop()
            parts.forEachIndexed { i, p ->
                t.speak(
                    p,
                    if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                    null,
                    if (i == parts.lastIndex) "avanta_end" else "avanta_$i"
                )
            }
        }
    }

    @JavascriptInterface
    fun copy(text: String) {
        ui.post {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("avanta", text))
        }
    }

    @JavascriptInterface fun startListening() { ui.post { listen() } }
    @JavascriptInterface fun stopListening() { ui.post { recognizer?.cancel() } }
    @JavascriptInterface fun closePopup() { ui.post { onClose() } }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { js("window.onSpeechEnd&&window.onSpeechEnd()"); return }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(ctx).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle?) {
                    val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                    js("window.onSpeech(" + JSONObject.quote(t) + ")")
                }
                override fun onError(e: Int) { js("window.onSpeechEnd&&window.onSpeechEnd()") }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            r.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            )
        }
    }

    /* ---------- wake word and popup ---------- */

    @JavascriptInterface
    fun setWakeConfig(accessKey: String, enabled: Boolean) {
        ctx.getSharedPreferences("avanta", Context.MODE_PRIVATE).edit()
            .putString("pico_key", accessKey.trim()).putBoolean("wake", enabled).apply()
        ui.post { WakeService.restart(ctx) }
    }

    @JavascriptInterface fun showPopup() { ui.post { WakeService.show(ctx) } }
    @JavascriptInterface fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(ctx)
    @JavascriptInterface fun wakeStatus(): String = WakeService.status

    @JavascriptInterface
    fun openSetting(kind: String) {
        ui.post {
            val pkg = Uri.parse("package:" + ctx.packageName)
            val i: Intent? = when (kind) {
                "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
                "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
                "notifications" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                else -> null
            }
            if (i != null) {
                try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (e: Exception) { Log.e("AVANTA", "settings: ${e.message}") }
            }
        }
    }
}
