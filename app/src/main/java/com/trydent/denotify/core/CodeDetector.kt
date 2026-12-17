package com.trydent.denotify.core

/** 2FA / verification code detector. Cheap keyword gate first, regex only if it passes. */
object CodeDetector {
    /** Words that say "this is a code". A candidate must sit near one of these. */
    private val strong = listOf(
        "code", "verification", "verify", "otp", "one-time", "one time", "passcode", "2fa", "two-factor",
        "authentication", "pin", "security code", "token",
    )
    /** Words that only hint at it ("Use 4821 to sign in"); enough in a short text, never in a long email body. */
    private val weak = listOf("login", "log in", "sign-in", "sign in", "confirm")
    private val keywords = strong + weak
    /** "code" that is not a verification code. */
    private val notCode = Regex("""(?i)(promo|discount|coupon|gift|zip|postal|area|country|qr|bar|source|error|tracking|referral|redeem|redemption)\W{0,2}$""")

    // 4-8 digits, optionally split by one space or hyphen into groups (e.g. 123 456, 123-456).
    private val digitsRe = Regex("""(?<![\w$#.,/+-])(?<!\d[ -])(\d{3,4}[ -]\d{3,4}|\d{4,8})(?![\w]|[.,]\d|:\d|/\d|%|[ -]\d{3})""")
    // Prefixed alphanumerics, e.g. G-482913
    private val prefixedRe = Regex("""(?<![\w])[A-Z]-(\d{4,8})(?!\w)""")
    private val alnumRe = Regex("""(?<![\w-])(?=[A-Z0-9]*\d[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,8}(?![\w-])""")
    private val blockPrefix = Regex("""(order|tracking|track|account ending|ending in|ending|acct|invoice|confirmation number|ref|reference)\W{0,4}(no\.?|number|num)?\W{0,3}$""",
        RegexOption.IGNORE_CASE)
    private val moneyPrefix = Regex("""[$€£]\s*$""")
    private val markerRe = Regex("""(?i)(\bis\b|:|code|otp|pin|passcode)\W{0,3}$""")

    fun hasKeyword(text: String): Boolean = positions(text.lowercase(), keywords).isNotEmpty()

    private const val LONG = 300
    /** In a long text: characters between a candidate and a strong word. */
    private const val STRICT_NEAR = 40
    private const val NEAR = 120
    private const val WEAK_NEAR = 25

    private data class Cand(val value: String, val start: Int, val end: Int, val isYear: Boolean, var score: Int = 0)

    /**
     * Code from a notification: the title and short text first, then the expanded text (an email's whole body,
     * with dates, addresses and footers), where a number only counts right next to a code word.
     */
    fun extract(t: NotifText): String? {
        val short = t.title + "\n" + t.shortBody
        extract(short)?.let { return it }
        if (t.body.length <= t.shortBody.length + 2) return null
        return extract(t.any, strict = true)
    }

    /** Returns the code (separators removed) or null. [strict]: long text, only candidates close to a strong word. */
    fun extract(text: String, strict: Boolean = text.length > LONG): String? {
        if (text.length < 4 || !hasKeyword(text)) return null
        val cands = ArrayList<Cand>()
        for (m in digitsRe.findAll(text)) {
            val raw = m.value
            val digits = raw.filter { it.isDigit() }
            if (digits.length !in 4..8) continue
            if (reject(text, m.range.first, m.range.last + 1)) continue
            // "2011-2026" is a span of years, not a split code.
            val groups = raw.split(' ', '-')
            if (groups.size == 2 && groups.all { it.length == 4 && it.toInt() in 1900..2099 }) continue
            val year = digits.length == 4 && raw.length == 4 && digits.toInt() in 1900..2099
            cands += Cand(digits, m.range.first, m.range.last + 1, year)
        }
        for (m in prefixedRe.findAll(text)) {
            val g = m.groups[1]!!
            cands += Cand(g.value, m.range.first, m.range.last + 1, false)
        }
        for (m in alnumRe.findAll(text)) {
            if (reject(text, m.range.first, m.range.last + 1)) continue
            // skip words that are common (all letters excluded by lookahead); skip if overlaps a digit cand
            if (cands.any { it.start < m.range.last + 1 && m.range.first < it.end }) continue
            cands += Cand(m.value, m.range.first, m.range.last + 1, false)
        }
        if (cands.isEmpty()) return null
        val lower = text.lowercase()
        val strongAt = positions(lower, strong)
        val weakAt = positions(lower, weak)
        fun dist(at: List<IntRange>, c: Cand) = at.minOfOrNull { r ->
            when {
                r.last < c.start -> c.start - r.last - 1
                r.first >= c.end -> r.first - c.end
                else -> 0
            }
        } ?: Int.MAX_VALUE
        val pool = ArrayList<Cand>()
        for (c in cands) {
            val dS = dist(strongAt, c)
            val dW = dist(weakAt, c)
            val marked = markerRe.containsMatchIn(text.substring(maxOf(0, c.start - 12), c.start))
            val near = if (strict) dS <= (if (marked) STRICT_NEAR * 2 else STRICT_NEAR) else dS <= NEAR || dW <= WEAK_NEAR
            if (!near) continue
            // A year ("© 2026", "2026 Hall of Fame") is only a code when it is introduced as one.
            if (c.isYear && !(marked && dS <= WEAK_NEAR)) continue
            var s = 0
            if (marked) s += 50
            s += maxOf(0, 40 - minOf(dS, dW + 10) / 3)
            if (c.value.length == 6) s += 5
            if (c.isYear) s -= 30
            c.score = s
            pool += c
        }
        return pool.maxByOrNull { it.score }?.value
    }

    /** Where each keyword occurs, leaving out "promo code", "zip code" and the like. */
    private fun positions(lower: String, words: List<String>): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (k in words) {
            var i = lower.indexOf(k)
            while (i >= 0) {
                val before = if (i == 0) ' ' else lower[i - 1]
                val after = if (i + k.length >= lower.length) ' ' else lower[i + k.length]
                // Short words must stand alone ("pin" not "shopping"); "code" may not end a word ("barcode").
                val wordOk = when {
                    k.length <= 3 -> !before.isLetterOrDigit() && !after.isLetter()
                    k == "code" || k == "token" -> !before.isLetter()
                    else -> true
                }
                if (wordOk && !(k == "code" && notCode.containsMatchIn(lower.substring(maxOf(0, i - 14), i))))
                    out += i until i + k.length
                i = lower.indexOf(k, i + 1)
            }
        }
        return out
    }

    /** The words around [code] in the notification, for the activity log ("…code is: 461339. It expires…"). */
    fun context(t: NotifText, code: String): String? {
        val hay = t.any.replace('\n', ' ')
        val m = Regex(code.toCharArray().joinToString("""[ -]?""") { Regex.escape(it.toString()) }).find(hay) ?: return null
        val a = maxOf(0, m.range.first - 40)
        val b = minOf(hay.length, m.range.last + 1 + 20)
        return (if (a > 0) "…" else "") + hay.substring(a, b).trim() + (if (b < hay.length) "…" else "")
    }

    private fun reject(text: String, start: Int, end: Int): Boolean {
        val before = text.substring(maxOf(0, start - 28), start)
        if (blockPrefix.containsMatchIn(before)) return true
        if (moneyPrefix.containsMatchIn(before)) return true
        if (before.endsWith("#")) return true
        // phone-ish: preceded by + or surrounded by digit separators
        if (start > 0 && text[start - 1] == '+') return true
        if (end < text.length && (text[end] == '-' || text[end] == ' ') && end + 1 < text.length && text[end + 1].isDigit()
            && text.substring(start, end).none { it == ' ' || it == '-' }) {
            // e.g. "555-010" style continuation or "1234 5678 9012"
            return true
        }
        if (start >= 2 && text[start - 1] == '-' && text[start - 2].isDigit()) return true
        // time / date: 12:30, 12/25, 2026-12-16
        if (end < text.length && (text[end] == ':' || text[end] == '/') && end + 1 < text.length && text[end + 1].isDigit()) return true
        if (start > 0 && (text[start - 1] == ':' || text[start - 1] == '/') && start > 1 && text[start - 2].isDigit()) return true
        return false
    }
}
