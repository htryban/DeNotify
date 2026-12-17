package com.trydent.denotify

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import com.trydent.denotify.core.AckParser
import com.trydent.denotify.core.LogEntry
import com.trydent.denotify.core.RuleStore

/**
 * Page Ack: replies to PagerDuty SMS pages with their "Ack" code so PagerDuty doesn't phone.
 * The SMS is not consumed (Messages still shows it); DeNotify posts its own notification per page.
 * Formerly the standalone app com.trydent.pageack.
 */
object PageAck {
    private const val SEEN_MAX = 40
    const val CH_PAGES = "pages"
    const val CH_FAIL = "page_fail"

    /** When the last page arrived; the chat cooldown never mutes Messages right after a page. */
    @Volatile var lastPageAt = 0L

    private fun sp(c: Context): SharedPreferences = c.getSharedPreferences("pageack", Context.MODE_PRIVATE)
    fun enabled(c: Context) = sp(c).getBoolean("enabled", true)
    fun setEnabled(c: Context, on: Boolean) = sp(c).edit().putBoolean("enabled", on).apply()
    fun senders(c: Context): String = sp(c).getString("senders", AckParser.DEFAULT_SENDER) ?: AckParser.DEFAULT_SENDER
    fun setSenders(c: Context, s: String) = sp(c).edit().putString("senders", s.trim()).apply()

    /** When PagerDuty's "acknowledged" reply last arrived; Messages notifications for the thread are cleared after it. */
    @Volatile var confirmedAt = 0L
    fun clearThread(c: Context) = sp(c).getBoolean("clear_thread", true)
    fun setClearThread(c: Context, on: Boolean) = sp(c).edit().putBoolean("clear_thread", on).apply()

    fun isConfirmation(body: String) = AckParser.isConfirmation(body)

    /** Pages whose ack was sent, as "alert:code". */
    fun acked(c: Context): Set<String> = sp(c).getString("acked", "").orEmpty().split('\n').filter { it.isNotEmpty() }.toSet()

    @Synchronized
    fun markAcked(c: Context, key: String) {
        val l = sp(c).getString("acked", "").orEmpty().split('\n').filter { it.isNotEmpty() && it != key }.toMutableList()
        l += key
        while (l.size > SEEN_MAX) l.removeAt(0)
        sp(c).edit().putString("acked", l.joinToString("\n")).apply()
    }

    fun pageKey(body: String, code: String) = AckParser.pageKey(body, code)
    fun allHandled(c: Context, texts: List<String>) = AckParser.allHandled(acked(c), texts)

    /** True the first time a key is seen; guards against a page being delivered twice. */
    @Synchronized
    fun firstTime(c: Context, key: String): Boolean {
        val seen = sp(c).getString("seen", "").orEmpty().split('\n').filter { it.isNotEmpty() }.toMutableList()
        if (key in seen) return false
        seen += key
        while (seen.size > SEEN_MAX) seen.removeAt(0)
        sp(c).edit().putString("seen", seen.joinToString("\n")).apply()
        return true
    }

    fun log(c: Context, what: String, action: String, result: String, body: String = "") {
        Log.i("DeNotify", "Page Ack $what: $action ($result)")
        RuleStore.addLog(LogEntry(System.currentTimeMillis(), "Page Ack", c.packageName,
            "$what${if (body.isNotBlank()) ": " + body.replace('\n', ' ').take(100) else ""}", action, result))
        RuleStore.flushNow()  // a receiver's process may not live until the next scheduled flush
    }

    private fun nm(c: Context): NotificationManager {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_PAGES, "Acknowledged pages", NotificationManager.IMPORTANCE_LOW).apply {
            description = "One per page that was acknowledged. Stays until you dismiss it."
        })
        nm.createNotificationChannel(NotificationChannel(CH_FAIL, "Page ack failures", NotificationManager.IMPORTANCE_HIGH))
        return nm
    }

    /** state: "sending", "sent" or "failed: why". */
    fun notify(c: Context, what: String, code: String, to: String, body: String, state: String) {
        val failed = state.startsWith("failed")
        val title = when {
            failed -> "Could not acknowledge $what"
            state == "sent" -> "Acknowledged $what ($code)"
            else -> "Acknowledging $what ($code)…"
        }
        val text = if (failed) "Reply $code by hand (${state.removePrefix("failed:").trim()})" else body
        val open = PendingIntent.getActivity(c, to.hashCode(),
            Intent(Intent.ACTION_VIEW, Uri.parse("sms:$to")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, if (failed) CH_FAIL else CH_PAGES)
            .setSmallIcon(if (failed) android.R.drawable.stat_notify_error else R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(if (failed) "$text\n\n$body" else body))
            .setContentIntent(open)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setCategory(if (failed) Notification.CATEGORY_ERROR else Notification.CATEGORY_STATUS)
            .build()
        nm(c).notify(what.hashCode(), n)
    }
}

/** Replies with the "Ack" code to pages from the watched sender(s). Does not consume the SMS. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return
        val from = parts[0].displayOriginatingAddress
        if (!AckParser.senderMatches(PageAck.senders(c), from)) return
        PageAck.lastPageAt = System.currentTimeMillis()
        val body = parts.mapNotNull { it?.displayMessageBody }.joinToString("")

        val code = AckParser.ackCode(body)
        val alert = AckParser.alertId(body)
        val what = if (alert != null) "#$alert" else "page"
        if (code == null) {
            if (PageAck.isConfirmation(body)) {
                PageAck.confirmedAt = System.currentTimeMillis()
                PageAck.log(c, "reply", "confirmed", "PagerDuty acknowledged", body)
                // Messages posts its notification for this reply in a moment; the listener clears it then.
                DeNotifyListener.instance?.clearPagerThread()
            } else PageAck.log(c, what, "no ack code", "ignored", body)
            return
        }
        if (!PageAck.enabled(c)) { PageAck.log(c, what, "ack $code", "off, not sent", body); return }
        val key = PageAck.pageKey(body, code)
        if (!PageAck.firstTime(c, key)) { PageAck.log(c, what, "ack $code", "duplicate, skipped", body); return }

        val subId = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.getDefaultSmsSubscriptionId())
        try {
            var sms = c.getSystemService(SmsManager::class.java)
            if (SubscriptionManager.isValidSubscriptionId(subId)) sms = sms.createForSubscriptionId(subId)
            val sent = Intent(c, SentReceiver::class.java)
                .putExtra("what", what).putExtra("code", code).putExtra("to", from).putExtra("body", body).putExtra("key", key)
            val pi = PendingIntent.getBroadcast(c, key.hashCode(), sent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            PageAck.notify(c, what, code, from, body, "sending")
            sms.sendTextMessage(from, null, code, pi, null)
            PageAck.log(c, what, "ack $code", "sending to $from", body)
        } catch (e: Exception) {
            PageAck.log(c, what, "ack $code", "send failed: $e", body)
            PageAck.notify(c, what, code, from, body, "failed: ${e.message}")
        }
    }
}

/** Logs the send result and updates the page's notification. */
class SentReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val what = intent.getStringExtra("what") ?: "page"
        val code = intent.getStringExtra("code").orEmpty()
        val to = intent.getStringExtra("to").orEmpty()
        val body = intent.getStringExtra("body").orEmpty()
        val rc = resultCode
        if (rc == Activity.RESULT_OK) {
            intent.getStringExtra("key")?.let { PageAck.markAcked(c, it) }
            PageAck.log(c, what, "ack $code", "sent")
            PageAck.notify(c, what, code, to, body, "sent")
        } else {
            PageAck.log(c, what, "ack $code", "FAILED (result code $rc)")
            PageAck.notify(c, what, code, to, body, "failed: result code $rc")
        }
    }
}
