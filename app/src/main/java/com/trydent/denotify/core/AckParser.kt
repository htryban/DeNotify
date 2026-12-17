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

    /** PagerDuty's reply to an ack, e.g. "1 (of 1) acknowledged. You are now assigned 0 triggered incidents." */
    private val CONFIRM = Regex("""(?i)\backnowledged\b""")
    fun isConfirmation(body: String) = ackCode(body) == null && CONFIRM.containsMatchIn(body)

    /** Identifies a page: "57221:84". */
    fun pageKey(body: String, code: String) = "${alertId(body) ?: body.hashCode()}:$code"

    /**
     * True if every page in these texts is in [acked] and at least one text is from PagerDuty (a page or its
     * "acknowledged" reply). Decides whether the Messages notification for the thread can go.
     */
    fun allHandled(acked: Set<String>, texts: List<String>): Boolean {
        var pagerDuty = false
        for (t in texts) {
            val code = ackCode(t)
            if (code != null) {
                if (pageKey(t, code) !in acked) return false
                pagerDuty = true
            } else if (isConfirmation(t)) pagerDuty = true
        }
        return pagerDuty
    }
}
