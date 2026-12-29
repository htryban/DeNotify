package com.trydent.denotify

import com.trydent.denotify.core.RegexHelp
import org.junit.Assert.*
import org.junit.Test

class RegexHelpTest {
    @Test fun exampleMatchesItselfAndOtherNumbers() {
        val p = RegexHelp.fromExample("Return 5336334234: Seller received item")
        assertEquals("Return \\d+: Seller received item", p)
        val r = RegexHelp.compile(p).getOrThrow()
        assertTrue(r.containsMatchIn("return 12: seller received item"))
        assertFalse(r.containsMatchIn("Return: Seller received item"))
    }

    @Test fun exampleEscapesSpecialCharacters() {
        val s = "Done? (1.5) [a]{b} \$3 a|b ^ * + \\ end"
        assertTrue(RegexHelp.compile(RegexHelp.fromExample(s)).getOrThrow().matches(s))
        assertFalse(RegexHelp.compile(RegexHelp.fromExample("a.b")).getOrThrow().matches("axb"))
    }

    @Test fun problems() {
        assertNull(RegexHelp.problem("Dial \\+?[\\d\\s().-]{7,}"))
        assertNotNull(RegexHelp.problem("(open"))
        assertNotNull(RegexHelp.problem("?"))
    }

    @Test fun matchesEverything() {
        assertTrue(RegexHelp.matchesEverything(".*"))
        assertTrue(RegexHelp.matchesEverything("^"))
        assertFalse(RegexHelp.matchesEverything("\\d+"))
        assertFalse(RegexHelp.matchesEverything("(open"))
    }

    @Test fun highlightsSkipBadAndEmptyMatches() {
        assertEquals(listOf(3..4), RegexHelp.highlights(listOf("\\d+", "(open", "x*"), "ab 12"))
    }
}
