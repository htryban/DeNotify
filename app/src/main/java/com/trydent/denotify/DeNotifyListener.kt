package com.trydent.denotify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.trydent.denotify.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A notification as shown in the Live tab. */
data class LiveItem(
    val key: String,
    val pkg: String,
    val title: String,
    val body: String,
    val ongoing: Boolean,
    val clearable: Boolean,
    val silent: Boolean,
    val channel: String,
    val snoozed: Boolean,
    val postTime: Long,
)

data class LiveState(val connected: Boolean = false, val active: List<LiveItem> = emptyList(), val snoozed: List<LiveItem> = emptyList())

class DeNotifyListener : NotificationListenerService() {
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refreshLive() }
    private val unhidden = HashSet<String>()
    /** Conversation -> when it last alerted (cooldown rules). */
    private val lastAlert = HashMap<String, Long>()
    /** Notification key -> when we snoozed it to mute it; its return from snooze is ignored. */
    private val muting = HashMap<String, Long>()
    /** Notification key -> hash of its text the last time a cooldown rule saw it; unchanged reposts are not new messages. */
    private val lastText = HashMap<String, Int>()
    private val clearHints = Runnable { runCatching { requestListenerHints(0) } }

    override fun onListenerConnected() {
        instance = this
        try {
            val active = activeNotifications ?: emptyArray()
            // Newest first, so an older code still in the shade never replaces a newer one.
            for (sbn in active.sortedByDescending { it.postTime }) process(sbn, initial = true)
        } catch (_: Exception) {}
        if (liveVisible) refreshLive() else _live.value = LiveState(connected = true)
    }

    override fun onListenerDisconnected() {
        handler.removeCallbacks(clearHints)
        instance = null
        RuleStore.flushNow()
        _live.value = LiveState(connected = false)
        runCatching { requestRebind(ComponentName(this, DeNotifyListener::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        process(sbn, initial = false)
        if (liveVisible) scheduleRefresh()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        unhidden.remove(sbn.key)
        if (liveVisible) scheduleRefresh()
    }

    private fun scheduleRefresh() {
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 300)
    }

    // ---- hot path ----
    private fun process(sbn: StatusBarNotification, initial: Boolean) {
        if (RuleStore.paused) return
        val pkg = sbn.packageName
        if (pkg == packageName) return
        val idx = RuleStore.index
        if (!idx.anyApp && pkg !in idx.packages) return
        if (sbn.key in unhidden) return
        if (!initial) {
            val m = muting[sbn.key]
            if (m != null) {
                if (System.currentTimeMillis() - m < MUTE_GRACE_MS) return  // back from our mute snooze, or regrouped
                muting.remove(sbn.key)
            }
        }

        val text = extractText(sbn.notification)
        var removed = false
        for (rule in idx.rules) {
            if (rule.packages.isNotEmpty() && pkg !in rule.packages) continue
            if (!RuleMatcher.matchesText(rule, text)) continue
            when (rule.action) {
                Action.COPY_CODE -> {
                    if (initial && System.currentTimeMillis() - sbn.postTime > CODE_TTL_MS) continue
                    handleCode(rule, sbn, text)
                }
                Action.COOLDOWN -> {
                    if (initial || removed) continue
                    cooldown(rule, sbn, text)
                }
                Action.DISMISS, Action.HIDE -> {
                    if (removed) continue
                    removed = true
                    val result = removeFromShade(sbn)
                    hit(rule, sbn, text, result)
                }
            }
        }
    }

    /**
     * BuzzKill-style mute: if this conversation alerted less than cooldownSec ago, snooze the notification for a
     * split second. Removing it stops its sound and vibration; it then comes back to the shade.
     */
    private fun cooldown(rule: Rule, sbn: StatusBarNotification, text: NotifText) {
        val r = Ranking()
        if (runCatching { currentRanking.getRanking(sbn.key, r) }.getOrDefault(false) &&
            r.importance < NotificationManager.IMPORTANCE_DEFAULT) return  // quiet anyway
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        // Never quiet a page: Messages' notification for a PagerDuty SMS lands right after SmsReceiver sees it.
        if (System.currentTimeMillis() - PageAck.lastPageAt < 30_000) return
        if (text.any.contains(PAGER_SENDER) || AckParser.ackCode(text.any) != null) return
        val h = text.any.hashCode()
        if (lastText.put(sbn.key, h) == h) return  // same text: an update or regroup, not a new message
        if (lastText.size > 300) lastText.clear()
        val conv = sbn.packageName + "|" + (n.shortcutId ?: sbn.key)
        val now = System.currentTimeMillis()
        val last = lastAlert[conv]
        if (last == null || now - last >= rule.cooldownSec * 1000L) {
            lastAlert[conv] = now
            if (lastAlert.size > 200) lastAlert.entries.removeIf { now - it.value > 3600_000 }
            return
        }
        muting[sbn.key] = now
        // Silence notification effects while it is snoozed and comes back (a returning notification alerts again).
        runCatching { requestListenerHints(HINT_HOST_DISABLE_NOTIFICATION_EFFECTS) }
        handler.removeCallbacks(clearHints)
        handler.postDelayed(clearHints, MUTE_SNOOZE_MS + HINT_EXTRA_MS)
        val result = try { snoozeNotification(sbn.key, MUTE_SNOOZE_MS); "muted" } catch (e: Exception) { muting.remove(sbn.key); "failed: ${e.javaClass.simpleName}" }
        hit(rule, sbn, text, result, "cooldown")
    }

    private fun removeFromShade(sbn: StatusBarNotification): String = try {
        if (sbn.isClearable) {
            cancelNotification(sbn.key); "cancelled"
        } else {
            snoozeNotification(sbn.key, SNOOZE_MS); "snoozed"
        }
    } catch (e: Exception) {
        "failed: ${e.javaClass.simpleName}"
    }

    private fun hit(rule: Rule, sbn: StatusBarNotification, text: NotifText, result: String, actionLabel: String? = null) {
        val now = System.currentTimeMillis()
        RuleStore.recordHit(rule.id, now)
        RuleStore.addLog(
            LogEntry(now, rule.name ?: rule.patterns.firstOrNull() ?: "rule", sbn.packageName,
                text.title.take(120), actionLabel ?: rule.action.name.lowercase(), result)
        )
    }

    private fun handleCode(rule: Rule, sbn: StatusBarNotification, text: NotifText) {
        if (text.title.contains(PAGER_SENDER) || text.body.contains(PAGER_SENDER)) return
        val code = CodeDetector.extract(text.any) ?: return
        if (LastCode.key == sbn.key && LastCode.code == code) return
        if (sbn.postTime < LastCode.postTime) return
        LastCode.code = code; LastCode.at = System.currentTimeMillis(); LastCode.pkg = sbn.packageName; LastCode.key = sbn.key; LastCode.postTime = sbn.postTime
        copyToClipboard(this, code)
        val label = appLabel(this, sbn.packageName)
        postCodeNotification(this, code, label)
        AutoPaste.arm(this, code, sbn.packageName)
        hit(rule, sbn, text, "copied $code", "copy code")
    }

    // ---- live state ----
    fun refreshLive() {
        val ranking = try { currentRanking } catch (_: Exception) { null }
        fun build(sbn: StatusBarNotification, snoozed: Boolean): LiveItem {
            val n = sbn.notification
            val t = extractText(n)
            val r = Ranking()
            val ok = ranking?.getRanking(sbn.key, r) == true
            val ch = if (ok) r.channel?.name?.toString().orEmpty() else ""
            val silent = ok && r.importance <= NotificationManager.IMPORTANCE_LOW
            return LiveItem(
                sbn.key, sbn.packageName, t.title, t.body,
                ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0,
                clearable = sbn.isClearable, silent = silent, channel = ch, snoozed = snoozed, postTime = sbn.postTime,
            )
        }
        val active = try { (activeNotifications ?: emptyArray()).map { build(it, false) } } catch (_: Exception) { emptyList() }
        val snoozed = try { (snoozedNotifications ?: emptyArray()).map { build(it, true) } } catch (_: Exception) { emptyList() }
        _live.value = LiveState(true, active.sortedByDescending { it.postTime }, snoozed.sortedByDescending { it.postTime })
    }

    /** Re-run the rules over what is currently posted (after a rule is added or edited). */
    fun applyToActive() {
        try { for (sbn in activeNotifications ?: emptyArray()) process(sbn, initial = true) } catch (_: Exception) {}
        if (liveVisible) scheduleRefresh()
    }

    fun unhide(key: String) {
        unhidden.add(key)
        runCatching { snoozeNotification(key, 1) }
    }

    companion object {
        const val SNOOZE_MS = 365L * 24 * 3600 * 1000
        const val MUTE_SNOOZE_MS = 250L
        const val MUTE_GRACE_MS = 5_000L
        const val HINT_EXTRA_MS = 1_000L
        const val CODE_TTL_MS = 3 * 60 * 1000L
        const val PAGER_SENDER = "342683"
        const val CHANNEL = "codes"

        @Volatile var instance: DeNotifyListener? = null
        /** Set by the Live tab; list building only happens while true. */
        @Volatile @JvmStatic var liveVisible = false
            private set
        private val _live = MutableStateFlow(LiveState())
        val live: StateFlow<LiveState> = _live

        fun setLiveVisible(v: Boolean) {
            liveVisible = v
            if (v) instance?.refreshLive()
        }

        fun extractText(n: Notification): NotifText {
            val e = n.extras
            val title = (e.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: e.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
            val sb = StringBuilder()
            fun add(cs: CharSequence?) {
                val s = cs?.toString()?.trim().orEmpty()
                if (s.isNotEmpty()) { if (sb.isNotEmpty()) sb.append('\n'); sb.append(s) }
            }
            add(e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))
            add(e.getCharSequence(Notification.EXTRA_SUB_TEXT))
            e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { add(it) }
            val msgs = e.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
            val last = msgs?.lastOrNull() as? android.os.Bundle
            add(last?.getCharSequence("text"))
            return NotifText(title, sb.toString())
        }

        fun appLabel(ctx: Context, pkg: String): String = try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { pkg }

        fun copyToClipboard(ctx: Context, code: String) {
            val cm = ctx.getSystemService(ClipboardManager::class.java)
            val clip = ClipData.newPlainText("Verification code", code)
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            cm.setPrimaryClip(clip)
        }

        fun postCodeNotification(ctx: Context, code: String, appLabel: String, pastedInto: String? = null) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Copied codes", NotificationManager.IMPORTANCE_LOW))
            val pi = PendingIntent.getBroadcast(
                ctx, 1, Intent(ctx, CopyAgainReceiver::class.java).putExtra("code", code),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(if (pastedInto != null) "Code $code pasted" else "Code $code copied")
                .setContentText(if (pastedInto != null) "from $appLabel into $pastedInto, still on the clipboard" else "from $appLabel")
                .setTimeoutAfter(CODE_TTL_MS)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "Copy again", pi).build())
                .build()
            nm.notify(1001, n)
        }
    }
}

class CopyAgainReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("code")?.let { DeNotifyListener.copyToClipboard(context, it) }
    }
}
