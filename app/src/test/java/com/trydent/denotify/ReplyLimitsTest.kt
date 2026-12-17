package com.trydent.denotify

import com.trydent.denotify.core.*
import org.junit.Assert.*
import org.junit.Test

class ReplyLimitsTest {
    private val now = 10_000_000L
    @Test fun underCap() = assertFalse(ReplyLimits.rateLimited(listOf(now - 1000, now - 2000), now))
    @Test fun atCap() = assertTrue(ReplyLimits.rateLimited(listOf(now - 1000, now - 2000, now - 3000), now))
    @Test fun oldOnesDontCount() = assertFalse(ReplyLimits.rateLimited(listOf(now - 3_700_000, now - 4_000_000, now - 5_000_000, now - 10), now))

    @Test fun tooSoon() {
        assertTrue(ReplyLimits.tooSoon(now - 59 * 60_000, 60, now))
        assertFalse(ReplyLimits.tooSoon(now - 61 * 60_000, 60, now))
        assertFalse(ReplyLimits.tooSoon(null, 60, now))
        assertFalse(ReplyLimits.tooSoon(now - 1, 0, now))
    }
    @Test fun rememberKeepsLast() {
        var l = emptyList<String>()
        for (i in 1..150) l = ReplyLimits.remember(l, "k$i")
        assertEquals(100, l.size)
        assertEquals("k150", l.last()); assertEquals("k51", l.first())
    }
    @Test fun rememberMovesDuplicate() = assertEquals(listOf("b", "a"), ReplyLimits.remember(listOf("a", "b"), "a"))
    @Test fun senderIds() {
        assertEquals("342683", ReplyLimits.senderId("+342683"))
        assertEquals("ann lee", ReplyLimits.senderId(" Ann Lee "))
    }

    @Test fun capOnByDefault() = assertTrue(ReplyRule(id = "b").capRate)
    @Test fun pagerDutyPresetUncapped() = assertFalse(ReplyPresets.pagerDuty().capRate)
    @Test fun savedPagerDutyRuleWithoutFieldStaysUncapped() = assertFalse(ReplyPresets.pagerDuty().copy(rateCap = null).capRate)
    @Test fun capCanBeTurnedOff() = assertFalse(ReplyRule(id = "b", rateCap = false).capRate)
}
