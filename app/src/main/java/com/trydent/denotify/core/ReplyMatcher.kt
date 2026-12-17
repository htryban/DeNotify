package com.trydent.denotify.core

class ReplyHit(val groups: Map<String, String>, val reply: String, val dedupeKey: String)

/** Pure matching for reply rules (JVM-testable). */
object ReplyMatcher {
    private val cache = HashMap<String, Regex?>()
    private val NAMED = Regex("\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>")

    private fun regex(p: String, ignoreCase: Boolean = true): Regex? = synchronized(cache) {
        cache.getOrPut((if (ignoreCase) "i" else "c") + p) {
            try { Regex(p, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()) } catch (e: Exception) { null }
        }
    }

    /** Null if [p] compiles, else the message to show under the field. */
    fun regexError(p: String): String? = try { Regex(p); null } catch (e: Exception) {
        (e.message ?: "Invalid regular expression").lineSequence().first()
    }

    private fun wordChar(c: Char) = c.isLetterOrDigit() || c == '_'

    /** CONTAINS: the text with a word boundary at each end that is a word character ("hbd" is not in "hbdx"). */
    private fun containsRegex(p: String): Regex? {
        if (p.isBlank()) return null
        val t = p.trim()
        val pre = if (wordChar(t.first())) "(?<![\\p{L}\\p{N}_])" else ""
        val post = if (wordChar(t.last())) "(?![\\p{L}\\p{N}_])" else ""
        return regex(pre + Regex.escape(t) + post)
    }

    /** Does the rule's text condition match? Returns the hit with rendered reply and dedupe key. */
    fun match(rule: ReplyRule, text: String, sender: String?): ReplyHit? {
        if (text.isBlank()) return null
        val groups = HashMap<String, String>()
        when (rule.match) {
            ReplyMatch.ANY -> {}
            ReplyMatch.CONTAINS ->
                if (rule.patterns.none { containsRegex(it)?.containsMatchIn(text) == true }) return null
            ReplyMatch.REGEX -> {
                var found: MatchResult? = null
                var pattern = ""
                for (p in rule.patterns) {
                    if (p.isEmpty()) continue
                    val m = regex(p)?.find(text)
                    if (m != null) { found = m; pattern = p; break }
                }
                val m = found ?: return null
                for (i in 1..9) groups[i.toString()] = (if (i < m.groups.size) m.groups[i]?.value else null).orEmpty()
                for (n in NAMED.findAll(pattern).map { it.groupValues[1] }) {
                    groups[n] = runCatching { m.groups[n]?.value }.getOrNull().orEmpty()
                }
            }
        }
        val s = sender.orEmpty()
        val vars = mapOf("sender" to s, "first" to ReplyTemplate.firstName(s), "message" to text)
        val reply = ReplyTemplate.render(rule.reply, groups, vars)
        val key = if (rule.dedupeKey.isBlank()) defaultKey(s, text) else {
            // A group the key uses came out empty (a page without an alert number): add the text so such
            // messages don't all share one key.
            val k = ReplyTemplate.render(rule.dedupeKey, groups, vars)
            if (KEY_GROUPS.findAll(rule.dedupeKey).any { g -> groups[g.groupValues[1].ifEmpty { g.groupValues[2] }].isNullOrEmpty() })
                "$k#${text.trim().hashCode()}" else k
        }
        return ReplyHit(groups, reply, key)
    }

    private val KEY_GROUPS = Regex("""\$(?:(\d)|\{([A-Za-z][A-Za-z0-9]*)\})""")

    /** Without a key template, the same text from different people is a different message. */
    fun defaultKey(sender: String, text: String) = ReplyLimits.senderId(sender) + "|" + text.trim()

    /** The notification title for a reply that was sent. */
    fun title(rule: ReplyRule, hit: ReplyHit, sender: String): String {
        val vars = mapOf("sender" to sender, "first" to ReplyTemplate.firstName(sender), "reply" to hit.reply)
        val t = if (rule.notifyTitle.isBlank()) "Replied to {sender}" else rule.notifyTitle
        return ReplyTemplate.render(t, hit.groups, vars)
    }

    private fun digits(s: String) = s.filter { it.isDigit() }

    /** The rule's `from` filter. SMS compares numbers by digits; CHAT is a case-insensitive contains. */
    fun fromMatches(rule: ReplyRule, vararg senders: String?): Boolean {
        if (rule.from.none { it.isNotBlank() }) return true
        return senders.filterNotNull().any { s ->
            rule.from.filter { it.isNotBlank() }.any { f ->
                if (rule.source == ReplySource.SMS) {
                    val d = digits(f)
                    if (d.isNotEmpty()) d == digits(s) else s.equals(f.trim(), ignoreCase = true)
                } else s.contains(f.trim(), ignoreCase = true)
            }
        }
    }

    /** Bare-number texts are our own replies (an ack code) and are not looked at. */
    fun isBareNumber(t: String) = t.isBlank() || t.trim().all { it.isDigit() }

    fun clearMatches(rule: ReplyRule, text: String): Boolean =
        rule.clearOn.isNotBlank() && regex(rule.clearOn)?.containsMatchIn(text) == true

    /**
     * True if the conversation holding [texts] may be cleared: at least one text, and every text either matched
     * this rule and was replied to ([replied] holds dedupe keys), or matches the rule's clearOn.
     */
    fun allHandled(rule: ReplyRule, replied: Set<String>, texts: List<String>, sender: String?): Boolean {
        if (rule.clearOn.isBlank()) return false
        val relevant = texts.filter { !isBareNumber(it) }
        if (relevant.isEmpty()) return false
        for (t in relevant) {
            val hit = match(rule, t, sender)
            if (hit != null) {
                // Default keys carry the sender, which the conversation title may spell differently.
                val done = hit.dedupeKey in replied || (rule.dedupeKey.isBlank() && replied.any { it.endsWith("|" + t.trim()) })
                if (!done) return false
            }
            else if (!clearMatches(rule, t)) return false
        }
        return true
    }

    /** For the editor's test box: what would happen with this message. Returns (would reply, explanation). */
    fun test(rule: ReplyRule, text: String, sender: String): Pair<Boolean, String> {
        if (text.isBlank()) return false to "Type a message to test."
        if (!fromMatches(rule, sender.ifBlank { null }))
            return false to "No reply: the sender doesn't match the From list."
        // Without a sender, show {sender}/{first} with a sample name rather than blanks.
        val hit = match(rule, text, sender.ifBlank { "Sam Example" }) ?: return false to "No reply: the text doesn't match."
        if (hit.reply.isBlank()) return false to "No reply: the reply renders blank."
        return true to "Would reply: ${hit.reply}"
    }
}
