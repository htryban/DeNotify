package com.trydent.denotify.core

/** Pure matching logic (JVM-testable). */
object RuleMatcher {
    private val regexCache = HashMap<String, Regex?>()

    private fun regex(p: String): Regex? = synchronized(regexCache) {
        if (regexCache.size > 200) regexCache.clear() // the pattern editor tries one per keystroke
        regexCache.getOrPut(p) { try { Regex(p, RegexOption.IGNORE_CASE) } catch (e: Exception) { null } }
    }

    fun matchesText(rule: Rule, t: NotifText): Boolean {
        // COPY_CODE / COOLDOWN with no patterns: every notification from the rule's apps.
        if (rule.patterns.isEmpty()) return rule.action == Action.COPY_CODE || rule.action == Action.COOLDOWN
        val hay = when (rule.field) { Field.TITLE -> t.title; Field.BODY -> t.body; Field.ANY -> t.any }
        return rule.patterns.any { p ->
            if (p.isEmpty()) false
            else when (rule.mode) {
                Mode.CONTAINS -> hay.contains(p, ignoreCase = true)
                Mode.REGEX -> regex(p)?.containsMatchIn(hay) == true
            }
        }
    }

    fun matches(rule: Rule, pkg: String, t: NotifText): Boolean =
        rule.enabled && (rule.packages.isEmpty() || pkg in rule.packages) && matchesText(rule, t)

    /** True if the rule would actually act on this notification (COPY_CODE needs a detectable code). */
    fun wouldFire(rule: Rule, pkg: String, t: NotifText): Boolean {
        if (!matches(rule, pkg, t)) return false
        if (rule.action != Action.COPY_CODE) return true
        // Text an SMS reply rule answers (a PagerDuty page) carries numbers that aren't codes.
        if (RuleStore.replies.value.any { it.enabled && it.source == ReplySource.SMS && it.match != ReplyMatch.ANY &&
                ReplyMatcher.match(it, t.body, null) != null }) return false
        return CodeDetector.extract(t) != null
    }
}
