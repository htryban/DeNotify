package com.trydent.denotify

import com.trydent.denotify.core.*
import org.junit.Assert.*
import org.junit.Test

class ReplyMatcherTest {
    private fun rule(m: ReplyMatch, vararg p: String, reply: String = "ok", key: String = "") =
        ReplyRule(id = "t", match = m, patterns = p.toList(), reply = reply, dedupeKey = key)

    @Test fun containsIgnoresCase() = assertNotNull(ReplyMatcher.match(rule(ReplyMatch.CONTAINS, "happy birthday"), "HAPPY BIRTHDAY Henry!", "A"))
    @Test fun containsAnyOfThem() = assertNotNull(ReplyMatcher.match(rule(ReplyMatch.CONTAINS, "nope", "hbd"), "hbd!!", "A"))
    @Test fun containsWordBoundaries() {
        val r = rule(ReplyMatch.CONTAINS, "hbd")
        assertNull(ReplyMatcher.match(r, "hbdx", "A"))
        assertNull(ReplyMatcher.match(r, "xhbd", "A"))
        assertNotNull(ReplyMatcher.match(r, "hbd, mate", "A"))
        assertNotNull(ReplyMatcher.match(r, "(hbd)", "A"))
    }
    @Test fun containsNonWordEnds() = assertNotNull(ReplyMatcher.match(rule(ReplyMatch.CONTAINS, "hi!"), "oh hi!!", "A"))
    @Test fun containsEscapesRegex() {
        val r = rule(ReplyMatch.CONTAINS, "a.b")
        assertNotNull(ReplyMatcher.match(r, "see a.b now", "A"))
        assertNull(ReplyMatcher.match(r, "see axb now", "A"))
    }
    @Test fun containsNoPatterns() = assertNull(ReplyMatcher.match(rule(ReplyMatch.CONTAINS), "anything", "A"))

    @Test fun regexNumberedGroups() {
        val h = ReplyMatcher.match(rule(ReplyMatch.REGEX, "code (\\d+)-(\\d+)", reply = "$2/$1"), "your code 12-34 ok", "A")!!
        assertEquals("34/12", h.reply)
        assertEquals("12", h.groups["1"])
    }
    @Test fun regexNamedGroups() {
        val h = ReplyMatcher.match(rule(ReplyMatch.REGEX, "(?<who>\\w+) is here", reply = "Hi \${who}", key = "k:\${who}"), "Bob is here", "A")!!
        assertEquals("Hi Bob", h.reply)
        assertEquals("k:Bob", h.dedupeKey)
    }
    @Test fun regexUsesSecondPattern() = assertNotNull(ReplyMatcher.match(rule(ReplyMatch.REGEX, "zzz", "b+"), "abbc", "A"))
    @Test fun regexNoMatch() = assertNull(ReplyMatcher.match(rule(ReplyMatch.REGEX, "^\\d+$"), "abc", "A"))
    @Test fun badRegexNeverMatches() {
        val r = rule(ReplyMatch.REGEX, "(unclosed")
        assertNull(ReplyMatcher.match(r, "(unclosed", "A"))
        assertNotNull(ReplyMatcher.regexError("(unclosed"))
        assertNull(ReplyMatcher.regexError("ok(\\d+)"))
    }
    @Test fun anyMatchesNonBlank() {
        val r = rule(ReplyMatch.ANY)
        assertNotNull(ReplyMatcher.match(r, "x", null))
        assertNull(ReplyMatcher.match(r, "   ", null))
    }
    @Test fun senderInReply() = assertEquals("Hi Ann!", ReplyMatcher.match(rule(ReplyMatch.ANY, reply = "Hi {first}!"), "yo", "Ann Lee")!!.reply)
    @Test fun dedupeDefaultsToSenderAndText() = assertEquals("a|yo", ReplyMatcher.match(rule(ReplyMatch.ANY), "yo", "A")!!.dedupeKey)

    @Test fun sameTextFromTwoPeopleIsTwoMessages() {
        val r = rule(ReplyMatch.CONTAINS, "happy birthday")
        assertNotEquals(ReplyMatcher.match(r, "Happy birthday!", "Ann")!!.dedupeKey, ReplyMatcher.match(r, "Happy birthday!", "Bob")!!.dedupeKey)
    }
    @Test fun titleDefault() {
        val r = rule(ReplyMatch.ANY); val h = ReplyMatcher.match(r, "yo", "Ann")!!
        assertEquals("Replied to Ann", ReplyMatcher.title(r, h, "Ann"))
    }

    @Test fun fromEmptyIsAnyone() = assertTrue(ReplyMatcher.fromMatches(rule(ReplyMatch.ANY), "whoever"))
    @Test fun fromChatContains() {
        val r = rule(ReplyMatch.ANY).copy(from = listOf("ann"))
        assertTrue(ReplyMatcher.fromMatches(r, "Hannah Smith"))
        assertTrue(ReplyMatcher.fromMatches(r, null, "Ann Lee"))
        assertFalse(ReplyMatcher.fromMatches(r, "Bob"))
    }
    @Test fun fromSmsDigits() {
        val r = rule(ReplyMatch.ANY).copy(source = ReplySource.SMS, from = listOf("111", "342683"))
        assertTrue(ReplyMatcher.fromMatches(r, "+342683"))
        assertTrue(ReplyMatcher.fromMatches(r, "342683"))
        assertFalse(ReplyMatcher.fromMatches(r, "3426830"))
    }

    @Test fun testBox() {
        val r = rule(ReplyMatch.CONTAINS, "hbd", reply = "Thanks {first}").copy(from = listOf("ann"))
        assertEquals(true to "Would reply: Thanks Ann", ReplyMatcher.test(r, "hbd!", "Ann Lee"))
        assertFalse(ReplyMatcher.test(r, "hbd!", "Bob").first)
        assertFalse(ReplyMatcher.test(r, "hello", "Ann").first)
        assertFalse(ReplyMatcher.test(r.copy(reply = ""), "hbd", "Ann").first)
    }
}
