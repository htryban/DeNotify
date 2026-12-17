package com.trydent.denotify.core

import kotlinx.serialization.Serializable

enum class ReplySource { CHAT, SMS }
enum class ReplyMatch { ANY, CONTAINS, REGEX }
enum class ReplyNotify { OFF, QUIET }   // failures always post a loud notification

/**
 * An auto-reply rule. CHAT answers a messaging app's notification through its reply action; SMS answers an
 * incoming text with SmsManager. See docs/auto-reply-spec.md.
 */
@Serializable
data class ReplyRule(
    val id: String,
    val name: String = "Reply",
    val enabled: Boolean = true,
    val source: ReplySource = ReplySource.CHAT,
    val apps: List<String> = listOf(MESSAGES),      // CHAT only; empty = any app
    /** Empty = anyone. SMS: numbers, compared by digits. CHAT: names, case-insensitive contains. */
    val from: List<String> = emptyList(),
    val match: ReplyMatch = ReplyMatch.CONTAINS,
    /** CONTAINS: any of them, ignore case, word boundaries at the ends. REGEX: any of them (find()). */
    val patterns: List<String> = emptyList(),
    val reply: String = "",
    val delayMin: Int = 0,
    val oncePerSenderMin: Int = 24 * 60,            // 0 = answer every matching message
    val groups: Boolean = false,                    // CHAT: also answer in group conversations
    val rateCap: Boolean? = null,                   // at most 3 automatic replies per sender per hour; null = default (capRate)
    /** Delayed CHAT reply: drop it if the conversation's notification went away before the delay ran out. */
    val skipIfRead: Boolean = true,
    val notify: ReplyNotify = ReplyNotify.QUIET,
    val notifyTitle: String = "",                   // template; blank = "Replied to {sender}"
    val dedupeKey: String = "",                     // template; blank = sender + text
    val clearOn: String = "",                       // regex, see ReplyMatcher.allHandled
    val hits: Int = 0,
    val lastHitAt: Long = 0,
) {
    /** The loop guard, on unless turned off; rules saved before the switch existed keep it off for keyed SMS rules (PagerDuty). */
    val capRate: Boolean get() = rateCap ?: !(source == ReplySource.SMS && dedupeKey.isNotBlank())

    companion object { const val MESSAGES = "com.google.android.apps.messaging" }
}

/** Starting points for the "New reply" flow. */
object ReplyPresets {
    const val PAGERDUTY_ID = "pagerduty-ack"
    const val PAGERDUTY_SENDER = "342683"
    const val PAGERDUTY_PATTERN = """(?is)^(?:.*?#\s*(?<alert>\d+))?.*?(?:Reply\s+)?(?<code>\d{1,4})\s*:\s*Ack\b"""

    fun blank(id: String) = ReplyRule(id = id)

    fun birthday(id: String) = ReplyRule(
        id = id, name = "Birthday thanks", patterns = listOf("happy birthday", "hbd", "happy bday"),
        reply = "Thank you! 😊", delayMin = 10,
    )

    fun driving(id: String) = ReplyRule(
        id = id, name = "Driving / away", enabled = false, match = ReplyMatch.ANY,
        reply = "Driving right now, I'll get back to you soon.", oncePerSenderMin = 120,
    )

    fun pagerDuty(id: String = PAGERDUTY_ID, senders: List<String> = listOf(PAGERDUTY_SENDER), enabled: Boolean = true, clear: Boolean = true) = ReplyRule(
        id = id, name = "PagerDuty ack", enabled = enabled, source = ReplySource.SMS, apps = emptyList(),
        from = senders, match = ReplyMatch.REGEX, patterns = listOf(PAGERDUTY_PATTERN),
        reply = "\${code}", oncePerSenderMin = 0, rateCap = false, delayMin = 0, dedupeKey = "\${alert}:\${code}",
        notifyTitle = "Acknowledged #\${alert} (\${code})", clearOn = if (clear) """(?i)\backnowledged\b""" else "",
    )

    /** Label to builder, in the order the picker shows them. */
    val all: List<Pair<String, (String) -> ReplyRule>> = listOf(
        "Blank" to ::blank,
        "Birthday thanks" to ::birthday,
        "Driving / away" to ::driving,
        "PagerDuty ack" to { id -> pagerDuty(id) },
    )
}
