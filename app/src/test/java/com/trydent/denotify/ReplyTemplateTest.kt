package com.trydent.denotify

import com.trydent.denotify.core.ReplyTemplate
import org.junit.Assert.*
import org.junit.Test

class ReplyTemplateTest {
    private val groups = mapOf("1" to "4", "2" to "", "code" to "4", "alert" to "57009")
    private val vars = mapOf("sender" to "Ann Lee", "first" to "Ann", "message" to "hi", "reply" to "ok")
    private fun r(t: String) = ReplyTemplate.render(t, groups, vars)

    @Test fun numberedGroup() = assertEquals("4", r("$1"))
    @Test fun namedGroup() = assertEquals("#57009:4", r("#\${alert}:\${code}"))
    @Test fun absentGroupIsEmpty() = assertEquals("x", r("x\${nope}$2$9"))
    @Test fun senderVars() = assertEquals("Hi Ann (Ann Lee): hi", r("Hi {first} ({sender}): {message}"))
    @Test fun replyVar() = assertEquals("Sent ok", r("Sent {reply}"))
    @Test fun unknownBraceStays() = assertEquals("{what} 4", r("{what} $1"))
    @Test fun lonelyDollarStays() = assertEquals("costs $ 5 \$0", r("costs $ 5 \$0"))
    @Test fun collapsesAndTrims() = assertEquals("a b", r("  a   \${nope} b  "))
    @Test fun blankStaysBlank() = assertEquals("", r(" \${nope} "))
    @Test fun noRescan() = assertEquals("{sender}", ReplyTemplate.render("\${x}", mapOf("x" to "{sender}"), vars))
    @Test fun firstName() = assertEquals("Ann", ReplyTemplate.firstName(" Ann Lee"))
}
