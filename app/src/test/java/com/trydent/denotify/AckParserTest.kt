package com.trydent.denotify

import com.trydent.denotify.core.AckParser
import org.junit.Assert.*
import org.junit.Test

class AckParserTest {
    private val page = "ALRT #57009 on Service: [prod] [api] Exceeded Error Log Threshold: 49.0 Reply 4: Ack, 6: Resolv, 8: Escal8 (A Person)"

    @Test fun ackCode() = assertEquals("4", AckParser.ackCode(page))
    @Test fun alertId() = assertEquals("57009", AckParser.alertId(page))
    @Test fun otherCode() = assertEquals("64", AckParser.ackCode("#1 ... Reply 64: Ack, 66: Resolv"))
    @Test fun confirmationHasNoCode() = assertNull(AckParser.ackCode("Incident #57009 acknowledged by you."))
    @Test fun senderDigitsOnly() {
        assertTrue(AckParser.senderMatches("342683", "+342683"))
        assertTrue(AckParser.senderMatches("111, 342683", "342683"))
        assertFalse(AckParser.senderMatches("342683", "3426830"))
        assertFalse(AckParser.senderMatches("", "342683"))
    }

    private val reply = "1 (of 1) acknowledged. You are now assigned 0 triggered incidents."
    @Test fun confirmation() { assertTrue(AckParser.isConfirmation(reply)); assertFalse(AckParser.isConfirmation(page)) }
    @Test fun handledAfterAck() = assertTrue(AckParser.allHandled(setOf("57009:4"), listOf(page, reply)))
    @Test fun notHandledBeforeAck() = assertFalse(AckParser.allHandled(emptySet(), listOf(page)))
    @Test fun newPageKeepsThread() = assertFalse(AckParser.allHandled(setOf("57009:4"),
        listOf(page, reply, "ALRT #57010 on Service: [prod] down Reply 14: Ack, 16: Resolv")))
    @Test fun otherTextsAreNotPagerDuty() = assertFalse(AckParser.allHandled(emptySet(), listOf("hey are you around?")))
}
