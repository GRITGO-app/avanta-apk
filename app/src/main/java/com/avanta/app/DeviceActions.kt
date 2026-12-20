package com.avanta.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

class DeviceActions(private val ctx: Context) {

    private val countryCode = "880"   // change if you live in another country

    private fun has(p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun handle(json: String): String = try {
        val o = JSONObject(json)
        val p = o.optJSONObject("params") ?: JSONObject()
        when (o.optString("action")) {
            "call_contact"  -> call(p.optString("name"), p.optString("number"))
            "open_app"      -> openApp(p.optString("app"))
            "reply_message" -> message(p.optString("to"), p.optString("text"))
            "send_email"    -> email(p.optString("to"), p.optString("subject"), p.optString("body"))
            "show_popup"    -> { Notif.post(ctx, p.optString("title", "AVANTA"), p.optString("message")); "notified" }
            else            -> "unsupported action"
        }
    } catch (e: Exception) {
        "error: ${e.message}"
    }

    private fun findNumber(name: String): String? {
        if (name.isBlank() || !has(Manifest.permission.READ_CONTACTS)) return null
        val c = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"), null
        )
        c?.use { if (it.moveToFirst()) return it.getString(0) }
        return null
    }

    private fun start(i: Intent) = ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** Calls directly only when the number comes from your contacts. Otherwise opens the dialer. */
    private fun call(name: String, number: String): String {
        val saved = findNumber(name)
        val n = (saved ?: number).replace(" ", "")
        if (n.isBlank()) return "no number for $name"
        val direct = saved != null && has(Manifest.permission.CALL_PHONE)
        start(Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n))))
        return if (direct) "calling $name" else "dialer opened"
    }

    private fun openApp(name: String): String {
        val pm = ctx.packageManager
        val q = name.lowercase().trim()
        if (q.isBlank()) return "no app name"
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val hit = pm.queryIntentActivities(main, 0)
            .firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            ?: return "app not found: $name"
        val i = pm.getLaunchIntentForPackage(hit.activityInfo.packageName) ?: return "cannot launch"
        start(i)
        return "opened ${hit.loadLabel(pm)}"
    }

    /** Opens the WhatsApp chat with the message typed in. You tap Send. */
    private fun message(to: String, text: String): String {
        var num = (if (to.any { it.isDigit() }) to else findNumber(to))
            ?.filter { it.isDigit() } ?: return "no number for $to"
        if (num.startsWith("0")) num = countryCode + num.drop(1)
        start(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$num?text=" + Uri.encode(text))))
        return "WhatsApp draft opened"
    }

    /** Opens an email draft. You tap Send. */
    private fun email(to: String, subject: String, body: String): String {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            if (to.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        return try { start(i); "email draft opened" } catch (e: Exception) { "no email app found" }
    }
}

object Notif {
    private const val CH = "avanta"

    /** The "ASK AVANTA" button on a notification opens the popup. */
    fun askPending(ctx: Context): PendingIntent {
        val i = Intent(ctx, WakeService::class.java).setAction(WakeService.ACTION_SHOW)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(ctx, 1, i, flags)
               else PendingIntent.getService(ctx, 1, i, flags)
    }

    fun post(ctx: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "AVANTA", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setColor(0xFF00E5FF.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_btn_speak_now, "ASK AVANTA", askPending(ctx))
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), n)
    }
}
