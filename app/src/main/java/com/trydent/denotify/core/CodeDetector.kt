package com.trydent.denotify.core

/** 2FA / verification code detector. Cheap keyword gate first, regex only if it passes. */
object CodeDetector {
    private val keywords = listOf(
        "code", "verification", "verify", "otp", "one-time", "passcode", "2fa", "two-factor", "security code",
        "login", "log in", "sign-in", "sign in", "authentication", "pin", "confirm",
    )

    // 4-8 digits, optionally split by one space or hyphen into groups (e.g. 123 456, 123-456).
    private val digitsRe = Regex("""(?<![\w$#.,/+-])(?<!\d[ -])(\d{3,4}[ -]\d{3,4}|\d{4,8})(?![\w]|[.,]\d|:\d|/\d|%|[ -]\d{3})""")
    // Prefixed alphanumerics, e.g. G-482913
    private val prefixedRe = Regex("""(?<![\w])[A-Z]-(\d{4,8})(?!\w)""")
    private val alnumRe = Regex("""(?<![\w-])(?=[A-Z0-9]*\d[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,8}(?![\w-])""")
    private val blockPrefix = Regex("""(order|tracking|track|account ending|ending in|ending|acct|invoice|confirmation number|ref|reference)\W{0,4}(no\.?|number|num)?\W{0,3}$""",
        RegexOption.IGNORE_CASE)
    private val moneyPrefix = Regex("""[$€£]\s*$""")
    private val markerRe = Regex("""(?i)(\bis\b|:|code|otp|pin|passcode)\W{0,3}$""")

    fun hasKeyword(text: String): Boolean {
        val l = text.lowercase()
        for (k in keywords) {
            val i = l.indexOf(k)
            if (i < 0) continue
            // "pin" and "code" are common substrings; require word start for short ones
            if (k == "pin" || k == "otp" || k == "2fa") {
                val before = if (i == 0) ' ' else l[i - 1]
                val after = if (i + k.length >= l.length) ' ' else l[i + k.length]
                if (before.isLetterOrDigit() || (after.isLetter())) continue
            }
            return true
        }
        return false
    }

    private data class Cand(val value: String, val start: Int, val end: Int, val isYear: Boolean, var score: Int = 0)

    /** Returns the code (separators removed) or null. */
    fun extract(text: String): String? {
        if (text.length < 4 || !hasKeyword(text)) return null
        val cands = ArrayList<Cand>()
        for (m in digitsRe.findAll(text)) {
            val raw = m.value
            val digits = raw.filter { it.isDigit() }
            if (digits.length !in 4..8) continue
            if (reject(text, m.range.first, m.range.last + 1)) continue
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
        val pool = cands.filter { !it.isYear }.ifEmpty { cands }
        val lower = text.lowercase()
        val kwPositions = keywords.flatMap { k -> Regex(Regex.escape(k)).findAll(lower).map { it.range.first }.toList() }
        for (c in pool) {
            var s = 0
            if (markerRe.containsMatchIn(text.substring(maxOf(0, c.start - 12), c.start))) s += 50
            val d = kwPositions.minOfOrNull { kotlin.math.abs(it - c.start) } ?: 200
            s += maxOf(0, 40 - d / 3)
            if (c.value.length == 6) s += 5
            c.score = s
        }
        return pool.maxByOrNull { it.score }?.value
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
