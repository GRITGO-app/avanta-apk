package com.avanta.app

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient

class OverlayController(
    private val ctx: Context,
    private val onClose: () -> Unit
) {
    private var web: WebView? = null
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var bridge: AvantaBridge? = null

    fun show() {
        if (web != null) return
        val v = WebView(ctx)
        v.setBackgroundColor(Color.TRANSPARENT)
        v.settings.javaScriptEnabled = true
        v.settings.domStorageEnabled = true
        v.webViewClient = WebViewClient()
        bridge = AvantaBridge(ctx, { v }, true) {
            onClose()
            destroy()
        }
        v.addJavascriptInterface(bridge!!, "AndroidBridge")
        v.loadUrl(Config.APP_URL)

        val screenHeight = ctx.resources.displayMetrics.heightPixels
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (screenHeight * 0.50).toInt(), // স্ক্রিনের অর্ধেক উচ্চতা
            if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }

        try {
            wm.addView(v, params)
            web = v
        } catch (e: Exception) {
            // যদি লেআউট অ্যাড করতে ব্যর্থ হয়, লগ করবে
            android.util.Log.e("AVANTA", "overlay add failed: ${e.message}")
        }
    }

    fun destroy() {
        val v = web ?: return
        try { bridge?.release() } catch (e: Exception) {}
        try { wm.removeView(v) } catch (e: Exception) {}
        web = null
        bridge = null
    }
}
