package com.trydent.denotify.core

/** Pure rate-limit and dedupe helpers for auto-replies. */
object ReplyLimits {
    const val MAX_PER_HOUR = 3
    const val HOUR_MS = 3_600_000L
    const val KEYS_PER_RULE = 100

    /** Hard cap: at most [MAX_PER_HOUR] automatic replies to one sender per hour, across all rules. */
    fun rateLimited(sentAt: List<Long>, now: Long) = sentAt.count { now - it < HOUR_MS } >= MAX_PER_HOUR

    /** True if the sender was answered by this rule less than [minutes] ago. 0 = never blocked. */
    fun tooSoon(lastAt: Long?, minutes: Int, now: Long) = minutes > 0 && lastAt != null && now - lastAt < minutes * 60_000L

    /** Append [key], dropping an older copy and the oldest keys past [max]. */
    fun remember(keys: List<String>, key: String, max: Int = KEYS_PER_RULE): List<String> = (keys.filter { it != key } + key).takeLast(max)

    /** Key for per-sender memory: numbers by digits, names lowercase. */
    fun senderId(s: String): String {
        val t = s.trim()
        return if (t.isNotEmpty() && t.none { it.isLetter() }) t.filter { it.isDigit() } else t.lowercase()
    }
}
