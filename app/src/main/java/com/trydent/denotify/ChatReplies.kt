package com.trydent.denotify

import android.app.Notification
import android.app.Person
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import com.trydent.denotify.core.*

/**
 * CHAT replies: spots a new incoming message in a messaging notification and answers it through the
 * notification's reply action. Nothing here is stored; baselines are rebuilt from the notifications present
 * when the listener connects (`initial`).
 */
object ChatReplies {
    private const val MAX_AGE_MS = 10 * 60_000L
    private const val OWN_MS = 2 * 60_000L

    /** Notification key -> timestamp of the newest message already looked at. */
    private val lastTs = HashMap<String, Long>()
    /** Notification key -> hash of title+text, for notifications without MessagingStyle messages. */
    private val lastHash = HashMap<String, Int>()
    /** Notification key -> our own last reply and when, so its echo in the notification is not answered. */
    private val own = HashMap<String, Pair<String, Long>>()

    @Synchronized
    fun noteOwn(key: String, text: String) { if (key.isNotEmpty()) own[key] = text to System.currentTimeMillis() }

    fun conversation(n: Notification): String {
        val e = n.extras
        return (e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: e.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
    }

    /** The action with a free-form RemoteInput, preferring the one marked as the reply. */
    fun replyAction(n: Notification): Notification.Action? {
        val fits = n.actions.orEmpty().filter { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        return fits.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY } ?: fits.firstOrNull()
    }

    private fun samePerson(a: Person, b: Person) =
        (a.key != null && a.key == b.key) || (a.uri != null && a.uri == b.uri) || (a.name != null && a.name.toString() == b.name?.toString())

    @Synchronized
    fun onPosted(l: DeNotifyListener, sbn: StatusBarNotification, initial: Boolean) {
        val rules = RuleStore.replies.value.filter {
            it.enabled && it.source == ReplySource.CHAT && (it.apps.isEmpty() || sbn.packageName in it.apps)
        }
        if (rules.isEmpty() || sbn.packageName == l.packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val e = n.extras
        val title = conversation(n)
        val now = System.currentTimeMillis()
        val msgs = e.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
            ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }.orEmpty()

        val text: String
        var sender = title
        if (msgs.isNotEmpty()) {
            val m = msgs.last()
            text = m.text?.toString().orEmpty()
            val ts = if (m.timestamp > 0) m.timestamp else sbn.postTime
            val prev = lastTs[sbn.key]
            lastTs[sbn.key] = maxOf(prev ?: 0, ts)
            if (lastTs.size > 300) { lastTs.clear(); lastTs[sbn.key] = ts }
            if (initial || (prev != null && ts <= prev) || now - ts > MAX_AGE_MS) return
            // A null sender is the user; so is the notification's own Person.
            val who = m.senderPerson ?: return
            val me = e.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
            if (me != null && samePerson(who, me)) return
            who.name?.toString()?.takeIf { it.isNotBlank() }?.let { sender = it }
        } else {
            text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            val h = (title + "\n" + text).hashCode()
            val prev = lastHash.put(sbn.key, h)
            if (lastHash.size > 300) { lastHash.clear(); lastHash[sbn.key] = h }
            if (initial || prev == h || title.isBlank()) return
        }
        if (text.isBlank() || RuleStore.paused) return
        own[sbn.key]?.let { (t, at) -> if (now - at < OWN_MS && text.trim() == t.trim()) return }
        val isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val action = replyAction(n)

        var opened = false
        for (rule in rules) {
            if (isGroup && !rule.groups) continue
            if (!ReplyMatcher.fromMatches(rule, sender, title)) continue
            val hit = ReplyMatcher.match(rule, text, sender)
            if (hit == null) {
                if (ReplyMatcher.clearMatches(rule, text) && ReplyState.lastAnswered(rule.id, ReplyLimits.senderId(sender)) != null) {
                    ReplyClear.open(rule.id); opened = true
                }
                continue
            }
            if (action == null) continue
            val inc = Incoming(sender, sender, text, key = sbn.key, pkg = sbn.packageName, conv = title, action = action, open = n.contentIntent)
            if (ReplyEngine.fire(l, rule, hit, inc)) break
        }
        if (opened) l.clearIfHandled(sbn)
    }
}
