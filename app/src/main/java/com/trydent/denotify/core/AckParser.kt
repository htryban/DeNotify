package com.trydent.denotify.core

/**
 * Reads the acknowledge code from a PagerDuty SMS page such as
 * "ALRT #57009 on Service: [prod] ... Reply 4: Ack, 6: Resolv, 8: Escal8 (Name)".
 */
object AckParser {
    const val DEFAULT_SENDER = "342683"
    private val ACK = Regex("""(?:Reply\s+)?(\d{1,4})\s*:\s*Ack\b""", RegexOption.IGNORE_CASE)
    private val ALERT = Regex("""#\s*(\d+)""")

    /** The code to send back, or null if the message carries no "N: Ack" choice. */
    fun ackCode(body: String?): String? = body?.let { ACK.find(it)?.groupValues?.get(1) }

    /** The alert number ("57009"), or null. */
    fun alertId(body: String?): String? = body?.let { ALERT.find(it)?.groupValues?.get(1) }

    fun digits(s: String) = s.filter { it.isDigit() }

    /** [senders] is a comma-separated list; numbers are compared by digits only. */
    fun senderMatches(senders: String, from: String?): Boolean {
        if (from == null) return false
        val f = digits(from)
        return senders.split(',').map { digits(it) }.any { it.isNotEmpty() && it == f }
    }
}
