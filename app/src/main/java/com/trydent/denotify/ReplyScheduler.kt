package com.trydent.denotify

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trydent.denotify.core.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Delayed replies. Pending replies live in files/pending.json and have an AlarmManager alarm each, so they
 * survive process death and reboots (re-armed from DeNotifyApp). The CHAT reply action is kept in memory only;
 * after process death the conversation is looked up again in the active notifications.
 */
object ReplyScheduler {
    const val ACT_DUE = "com.trydent.denotify.REPLY_DUE"
    const val ACT_SEND = "com.trydent.denotify.REPLY_SEND"
    const val ACT_CANCEL = "com.trydent.denotify.REPLY_CANCEL"
    const val EXACT_COMMAND = "appops set com.trydent.denotify SCHEDULE_EXACT_ALARM allow"
    private const val STALE_MS = 6 * 3_600_000L
    private const val RETRY_MS = 15_000L
    private const val MAX_TRIES = 4

    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    private val items = LinkedHashMap<String, PendingReply>()
    private val actions = HashMap<String, Notification.Action>()
    private val opens = HashMap<String, PendingIntent>()

    fun canExact(ctx: Context) = ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** App start: load pending.json and arm everything again. Overdue by over 6 h is dropped, else sent shortly. */
    @Synchronized
    fun init(ctx: Context) {
        file = File(ctx.filesDir, "pending.json")
        val loaded = file!!.takeIf { it.exists() }?.let {
            runCatching { json.decodeFromString(ListSerializer(PendingReply.serializer()), it.readText()) }.getOrNull()
        }.orEmpty()
        items.clear()
        loaded.forEach { items[it.id] = it }
        val now = System.currentTimeMillis()
        for (p in loaded) {
            if (now - p.due > STALE_MS) drop(ctx, p, "overdue by hours, dropped")
            else { arm(ctx, p.id, maxOf(p.due, now + 3_000)); postPending(ctx, p) }
        }
    }

    private fun save() {
        runCatching { file?.writeText(json.encodeToString(ListSerializer(PendingReply.serializer()), items.values.toList())) }
    }

    @Synchronized
    fun add(ctx: Context, p: PendingReply, rule: ReplyRule, action: Notification.Action?, open: PendingIntent?) {
        items[p.id] = p
        action?.let { actions[p.id] = it }
        open?.let { opens[p.id] = it }
        save()
        arm(ctx, p.id, p.due)
        postPending(ctx, p)
    }

    private fun alarmIntent(ctx: Context, id: String, act: String) = PendingIntent.getBroadcast(
        ctx, id.hashCode(), Intent(ctx, ReplyAlarmReceiver::class.java).setAction(act).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun arm(ctx: Context, id: String, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = alarmIntent(ctx, id, ACT_DUE)
        try {
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun disarm(ctx: Context, id: String) {
        ctx.getSystemService(AlarmManager::class.java).cancel(alarmIntent(ctx, id, ACT_DUE))
        ReplyEngine.nm(ctx).cancel(notifId(id))
    }

    private fun notifId(id: String) = id.hashCode()

    private fun postPending(ctx: Context, p: PendingReply) {
        val mins = maxOf(1L, (p.due - System.currentTimeMillis() + 59_999) / 60_000)
        fun act(label: String, a: String) = Notification.Action.Builder(null, label, alarmIntent(ctx, p.id, a)).build()
        val n = Notification.Builder(ctx, ReplyEngine.CH_PENDING)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Replying to ${p.sender} in $mins min")
            .setContentText(p.reply)
            .setStyle(Notification.BigTextStyle().bigText("${p.reply}\n\n${p.message}"))
            .setWhen(p.due).setShowWhen(true).setOnlyAlertOnce(true).setOngoing(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .addAction(act("Send now", ACT_SEND)).addAction(act("Cancel", ACT_CANCEL))
            .build()
        ReplyEngine.nm(ctx).notify(notifId(p.id), n)
    }

    @Synchronized
    private fun remove(p: PendingReply) { items.remove(p.id); actions.remove(p.id); opens.remove(p.id); save() }

    private fun name(p: PendingReply) = ReplyEngine.rule(p.ruleId)?.name ?: "Reply"

    /** Drops a pending reply without sending; the same message may be answered again. */
    private fun drop(ctx: Context, p: PendingReply, why: String) {
        remove(p); disarm(ctx, p.id)
        ReplyState.forget(p.ruleId, p.senderId, p.dedupeKey)
        ReplyEngine.log(ctx, name(p), p.pkg.ifEmpty { ctx.packageName }, p.message, why)
    }

    fun cancel(ctx: Context, id: String) { items[id]?.let { drop(ctx, it, "cancelled") } ?: disarm(ctx, id) }

    /** Due, or "Send now". */
    fun fire(ctx: Context, id: String) {
        val p = synchronized(this) { items[id] } ?: run { disarm(ctx, id); return }
        val rule = ReplyEngine.rule(p.ruleId)
        if (rule == null || !rule.enabled) { drop(ctx, p, "rule off, dropped"); return }
        if (p.source == ReplySource.SMS) { remove(p); disarm(ctx, id); ReplyEngine.deliver(ctx, p, rule, null, null); return }

        val l = DeNotifyListener.instance
        val active = l?.let { runCatching { it.activeNotifications }.getOrNull() }
        if (active == null) {
            // Listener not connected yet (the process was just started): try again shortly.
            if (p.tries < MAX_TRIES) {
                synchronized(this) { items[id] = p.copy(tries = p.tries + 1); save() }
                arm(ctx, id, System.currentTimeMillis() + RETRY_MS)
            } else { remove(p); disarm(ctx, id); ReplyEngine.fail(ctx, p, "notification access not connected", null) }
            return
        }
        if (rule.skipIfRead && active.none { it.key == p.key }) { drop(ctx, p, "read first, dropped"); return }

        val kept = actions[id]
        val open = opens[id]
        remove(p); disarm(ctx, id)
        if (kept != null && ReplyEngine.sendChat(ctx, kept, p.reply) == null) { ReplyEngine.sentOk(ctx, p, open); return }
        // Gone with the process, or canceled: find the conversation again.
        val found = active.firstOrNull { it.packageName == p.pkg && ChatReplies.conversation(it.notification) == p.conv }
        val action = found?.let { ChatReplies.replyAction(it.notification) }
        if (found == null || action == null) { ReplyEngine.fail(ctx, p, "conversation not found", open); return }
        ReplyEngine.deliver(ctx, p, rule, action, found.notification.contentIntent)
    }
}

class ReplyAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        when (intent.action) {
            ReplyScheduler.ACT_CANCEL -> ReplyScheduler.cancel(c, id)
            ReplyScheduler.ACT_DUE, ReplyScheduler.ACT_SEND -> ReplyScheduler.fire(c, id)
        }
    }
}
