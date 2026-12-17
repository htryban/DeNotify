package com.trydent.denotify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import com.trydent.denotify.core.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A reply that was decided on: sent now, or waiting for its delay (see ReplyScheduler). */
@Serializable
data class PendingReply(
    val id: String, val ruleId: String, val source: ReplySource, val due: Long,
    val to: String,          // SMS number, or the sender's name for CHAT
    val sender: String, val senderId: String, val subId: Int,
    val key: String,         // CHAT: source notification key
    val pkg: String, val conv: String,   // CHAT: package and conversation title, to find the notification again
    val reply: String, val title: String, val message: String, val dedupeKey: String,
    val tries: Int = 0,
)

/** What the listener or SMS receiver saw. */
class Incoming(
    val sender: String, val to: String, val message: String, val subId: Int = -1,
    val key: String = "", val pkg: String = "", val conv: String = "",
    val action: Notification.Action? = null, val open: PendingIntent? = null,
)

/** Windows (per rule, 60 s) in which a conversation of that rule may be cleared once fully handled. */
object ReplyClear {
    const val WINDOW_MS = 60_000L
    private val until = ConcurrentHashMap<String, Long>()
    fun open(ruleId: String) { until[ruleId] = System.currentTimeMillis() + WINDOW_MS }
    fun active(): Set<String> {
        if (until.isEmpty()) return emptySet()
        val now = System.currentTimeMillis()
        until.entries.removeIf { it.value < now }
        return until.keys.toSet()
    }
}

/** Decides, sends and reports auto-replies for both sources. */
object ReplyEngine {
    const val CH_REPLIES = "replies"
    const val CH_PENDING = "reply_pending"
    const val CH_FAIL = "reply_fail"
    private val json = Json { ignoreUnknownKeys = true }

    /** When an SMS from a watched sender last arrived; the chat cooldown never mutes Messages right after. */
    @Volatile var lastSmsAt = 0L

    fun rule(id: String) = RuleStore.replies.value.firstOrNull { it.id == id }

    /** True if an SMS rule that matches specific text (not "anything") would answer this: not a code to copy. */
    fun isAutoHandled(text: String) = RuleStore.replies.value.any {
        it.enabled && it.source == ReplySource.SMS && it.match != ReplyMatch.ANY && ReplyMatcher.match(it, text, null) != null
    }

    fun log(ctx: Context, name: String, pkg: String, title: String, result: String) {
        Log.i("DeNotify", "Reply $name: $result")
        RuleStore.addLog(LogEntry(System.currentTimeMillis(), name, pkg, title.replace('\n', ' ').take(100), "reply", result))
        RuleStore.flushNow()  // a receiver's process may not live until the next scheduled flush
    }

    fun time(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

    /** Applies the safety rails, then sends or schedules. True if the message was answered. */
    fun fire(ctx: Context, rule: ReplyRule, hit: ReplyHit, inc: Incoming): Boolean {
        val now = System.currentTimeMillis()
        val sid = ReplyLimits.senderId(inc.sender)
        val pkg = inc.pkg.ifEmpty { ctx.packageName }
        if (hit.reply.isBlank()) { log(ctx, rule.name, pkg, inc.message, "reply renders blank, not sent"); return false }
        if (ReplyLimits.tooSoon(ReplyState.lastAnswered(rule.id, sid), rule.oncePerSenderMin, now)) return false
        if (rule.capRate && ReplyLimits.rateLimited(ReplyState.sentTimes(sid), now)) {
            log(ctx, rule.name, pkg, inc.message, "rate limited"); return false
        }
        if (!ReplyState.firstTime(rule.id, hit.dedupeKey)) {
            if (rule.source == ReplySource.SMS) log(ctx, rule.name, pkg, inc.message, "duplicate, skipped")
            return false
        }
        ReplyState.noteAnswered(rule.id, sid, now)
        val p = PendingReply(
            UUID.randomUUID().toString().take(12), rule.id, rule.source, now + rule.delayMin * 60_000L, inc.to, inc.sender, sid,
            inc.subId, inc.key, inc.pkg, inc.conv, hit.reply, ReplyMatcher.title(rule, hit, inc.sender), inc.message, hit.dedupeKey,
        )
        if (rule.delayMin > 0) {
            ReplyScheduler.add(ctx, p, rule, inc.action, inc.open)
            log(ctx, rule.name, pkg, inc.message, "scheduled for ${time(p.due)}")
        } else deliver(ctx, p, rule, inc.action, inc.open)
        return true
    }

    /** Sends now. CHAT needs [action]; SMS reports back through SentReceiver. */
    fun deliver(ctx: Context, p: PendingReply, rule: ReplyRule?, action: Notification.Action?, open: PendingIntent?) {
        if (p.source == ReplySource.SMS) { sendSms(ctx, p); return }
        val err = if (action == null) "no reply action" else sendChat(ctx, action, p.reply)
        if (err == null) sentOk(ctx, p, open) else fail(ctx, p, err, open)
    }

    fun sendChat(ctx: Context, action: Notification.Action, text: String): String? {
        val ri = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: return "no reply field"
        return try {
            val fill = Intent()
            RemoteInput.addResultsToIntent(arrayOf(ri), fill, Bundle().apply { putCharSequence(ri.resultKey, text) })
            RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
            action.actionIntent.send(ctx, 0, fill)
            null
        } catch (e: PendingIntent.CanceledException) { "canceled" } catch (e: Exception) { e.toString() }
    }

    private fun sendSms(ctx: Context, p: PendingReply) {
        try {
            var sms = ctx.getSystemService(SmsManager::class.java)
            if (SubscriptionManager.isValidSubscriptionId(p.subId)) sms = sms.createForSubscriptionId(p.subId)
            val sent = Intent(ctx, SentReceiver::class.java).putExtra("p", json.encodeToString(PendingReply.serializer(), p))
            val pi = PendingIntent.getBroadcast(ctx, p.id.hashCode(), sent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val parts = sms.divideMessage(p.reply)
            if (parts.size > 1) {
                val intents = ArrayList<PendingIntent?>(parts.map { null }).also { it[it.lastIndex] = pi }
                sms.sendMultipartTextMessage(p.to, null, parts, intents, null)
            } else sms.sendTextMessage(p.to, null, p.reply, pi, null)
        } catch (e: Exception) { fail(ctx, p, e.toString(), null) }
    }

    fun decode(s: String?): PendingReply? = s?.let { runCatching { json.decodeFromString(PendingReply.serializer(), it) }.getOrNull() }

    private fun name(p: PendingReply) = rule(p.ruleId)?.name ?: "Reply"

    fun sentOk(ctx: Context, p: PendingReply, open: PendingIntent?) {
        ReplyState.markReplied(p.ruleId, p.dedupeKey)
        RuleStore.recordReplyHit(p.ruleId, System.currentTimeMillis())
        if (p.source == ReplySource.CHAT) ChatReplies.noteOwn(p.key, p.reply)
        log(ctx, name(p), p.pkg.ifEmpty { ctx.packageName }, p.message, "sent to ${p.sender}")
        if (rule(p.ruleId)?.notify == ReplyNotify.OFF) return
        post(ctx, CH_REPLIES, p, p.title, p.message, "Replied: ${p.reply}", open, false)
    }

    fun fail(ctx: Context, p: PendingReply, why: String, open: PendingIntent?) {
        // The reply never went out: let the same message be answered again.
        ReplyState.forget(p.ruleId, p.senderId, p.dedupeKey)
        log(ctx, name(p), p.pkg.ifEmpty { ctx.packageName }, p.message, "failed: $why")
        post(ctx, CH_FAIL, p, "Could not reply to ${p.sender}", "Send by hand: ${p.reply}", "Send by hand: ${p.reply}\n\n${p.message}\n($why)", open, true)
    }

    private fun post(ctx: Context, channel: String, p: PendingReply, title: String, text: String, big: String, open: PendingIntent?, failed: Boolean) {
        val tap = open ?: if (p.source == ReplySource.SMS)
            PendingIntent.getActivity(ctx, p.to.hashCode(), Intent(Intent.ACTION_VIEW, Uri.parse("sms:${p.to}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        else ctx.packageManager.getLaunchIntentForPackage(p.pkg)?.let { PendingIntent.getActivity(ctx, p.pkg.hashCode(), it, PendingIntent.FLAG_IMMUTABLE) }
        val n = Notification.Builder(ctx, channel)
            .setSmallIcon(if (failed) android.R.drawable.stat_notify_error else R.drawable.ic_stat)
            .setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(big))
            .setContentIntent(tap).setShowWhen(true).setOnlyAlertOnce(true).setAutoCancel(true)
            .setCategory(if (failed) Notification.CATEGORY_ERROR else Notification.CATEGORY_STATUS)
            .build()
        nm(ctx).notify((p.ruleId + p.dedupeKey).hashCode(), n)
    }

    fun nm(c: Context): NotificationManager {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REPLIES, "Replies", NotificationManager.IMPORTANCE_LOW).apply {
            description = "One per automatic reply that was sent."
        })
        nm.createNotificationChannel(NotificationChannel(CH_PENDING, "Pending replies", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_FAIL, "Reply failures", NotificationManager.IMPORTANCE_HIGH))
        return nm
    }
}
