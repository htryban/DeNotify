package com.trydent.denotify

import com.trydent.denotify.core.*
import org.junit.Assert.*
import org.junit.Test

/** The old AckParserTest cases, through the PagerDuty preset rule. */
class PagerDutyPresetTest {
    private val rule = ReplyPresets.pagerDuty()
    private val page = "ALRT #57009 on Service: [prod] [api] Exceeded Error Log Threshold: 49.0 Reply 4: Ack, 6: Resolv, 8: Escal8 (A Person)"
    private val reply = "1 (of 1) acknowledged. You are now assigned 0 triggered incidents."
    private fun hit(t: String) = ReplyMatcher.match(rule, t, "342683")

    @Test fun ackCode() = assertEquals("4", hit(page)!!.reply)
    @Test fun alertId() = assertEquals("57009", hit(page)!!.groups["alert"])
    @Test fun pageKey() = assertEquals("57009:4", hit(page)!!.dedupeKey)
    @Test fun pagesWithoutAlertDontShareKey() = assertNotEquals(hit("Service down. Reply 4: Ack")!!.dedupeKey, hit("Disk full. Reply 4: Ack")!!.dedupeKey)
    @Test fun otherCode() = assertEquals("64", hit("#1 ... Reply 64: Ack, 66: Resolv")!!.reply)
    @Test fun confirmationHasNoCode() = assertNull(hit("Incident #57009 acknowledged by you."))
    @Test fun notificationTitle() = assertEquals("Acknowledged #57009 (4)", ReplyMatcher.title(rule, hit(page)!!, "342683"))
    @Test fun senderDigitsOnly() {
        assertTrue(ReplyMatcher.fromMatches(rule, "+342683"))
        assertTrue(ReplyMatcher.fromMatches(rule.copy(from = listOf("111", "342683")), "342683"))
        assertFalse(ReplyMatcher.fromMatches(rule, "3426830"))
    }
    @Test fun confirmation() {
        assertTrue(ReplyMatcher.clearMatches(rule, reply))
        assertFalse(ReplyMatcher.clearMatches(rule, page))
        assertNull(hit(reply))
    }
    @Test fun handledAfterAck() = assertTrue(ReplyMatcher.allHandled(rule, setOf("57009:4"), listOf(page, reply), "342683"))
    @Test fun notHandledBeforeAck() = assertFalse(ReplyMatcher.allHandled(rule, emptySet(), listOf(page), "342683"))
    @Test fun newPageKeepsThread() = assertFalse(ReplyMatcher.allHandled(rule, setOf("57009:4"),
        listOf(page, reply, "ALRT #57010 on Service: [prod] down Reply 14: Ack, 16: Resolv"), "342683"))
    @Test fun otherTextsAreNotHandled() {
        assertFalse(ReplyMatcher.allHandled(rule, emptySet(), listOf("hey are you around?"), "A"))
        assertFalse(ReplyMatcher.allHandled(rule, setOf("57009:4"), listOf(page, reply, "hey are you around?"), "A"))
    }
    @Test fun ourAckReplyIsIgnored() = assertTrue(ReplyMatcher.allHandled(rule, setOf("57009:4"), listOf(page, "4", reply), "342683"))
    @Test fun nothingToClearWithoutClearOn() = assertFalse(ReplyMatcher.allHandled(rule.copy(clearOn = ""), setOf("57009:4"), listOf(page), "A"))
}
