package com.trydent.denotify

import com.trydent.denotify.core.*
import org.junit.Assert.*
import org.junit.Test

class CodeDetectorTest {
    private fun code(s: String) = CodeDetector.extract(s)

    @Test fun googleGCode() = assertEquals("482913", code("G-482913 is your Google verification code."))
    @Test fun bankSms() = assertEquals("739204", code("Chase: Your one-time code is 739204. Do not share it with anyone. Call 1-800-935-9935 if you didn't request this."))
    @Test fun microsoft() = assertEquals("4821", code("Use 4821 as Microsoft account security code"))
    @Test fun apple() = assertEquals("918273", code("Your Apple ID Code is: 918273. Don't share it with anyone."))
    @Test fun discordEmail() = assertEquals("123456", code("Your verification code is 123456"))
    @Test fun amazon() = assertEquals("558201", code("558201 is your Amazon OTP. Do not share it with anyone."))
    @Test fun spaced() = assertEquals("123456", code("Your login code: 123 456"))
    @Test fun hyphen() = assertEquals("654321", code("Your verification code is 654-321"))
    @Test fun alnum() = assertEquals("AB12CD", code("Your sign in code is AB12CD, expires in 10 minutes"))
    @Test fun eightDigits() = assertEquals("12345678", code("Security code: 12345678"))
    @Test fun yearIgnoredWhenOther() = assertEquals("302918", code("Confirm your 2026 login. Code 302918"))
    @Test fun codeBeforeYearTextOnly4() = assertEquals("7788", code("Your PIN is 7788"))
    @Test fun noColonSpace() = assertEquals("246810", code("Verification code:246810"))
    @Test fun uber() = assertEquals("3344", code("Your Uber code is 3344. Never share this code."))
    @Test fun shippingTracking() = assertNull(code("Your package has shipped. Tracking number 1234567890123 - confirm delivery on our site"))
    @Test fun orderNumber() = assertNull(code("Please confirm: order 48213977 is on its way"))
    @Test fun pagerDuty() = assertNull(code("PagerDuty: [TRIGGERED] High CPU on db-1. Reply with ack code to acknowledge. Call +1 888-555-0199"))
    @Test fun calendarTime() = assertNull(code("Reminder: confirm lunch meeting at 12:30 on 12/25"))
    @Test fun moneyOnly() = assertNull(code("Your verification payment of $1234 was received"))
    @Test fun noKeyword() = assertNull(code("Hey, see you at 5543 Main St"))
    @Test fun phoneNumberOnly() = assertNull(code("Please verify by calling +1 555 010 4477"))
    @Test fun accountEnding() = assertNull(code("Confirm: card account ending 4455 was used"))

    // Gmail: title = sender, short text = subject/preview, big text = the whole email with dates and footers.
    private val footer = "\nNeed help? Visit our FAQ's or contact us via our support page.\nThis email was sent to someone@example.com.\n" +
        "Terms of Use | Privacy Policy\n© 2011-2026 AXS. All rights reserved.\n110 East 9th Street, Suite B800, Los Angeles, 90079"
    private fun email(title: String, short: String, body: String) = NotifText(title, "$short\n$body$footer", short)

    @Test fun emailCodeInPreview() = assertEquals("461339", CodeDetector.extract(email("AXS Tickets",
        "Your AXS verification code is: 461339", "Your AXS verification code is: 461339\nUse it to sign in to the 2026 season. It expires in 10 minutes.")))
    @Test fun emailCodeOnlyInBody() = assertEquals("461339", CodeDetector.extract(email("AXS Tickets",
        "Your verification code", "Hi,\nPlease enter this code to sign in to your account for the 2026 season:\n\n461339\n\nIt expires in 10 minutes.")))
    @Test fun emailCodeLaterInBody() = assertEquals("518204", CodeDetector.extract(email("service@paypal.com",
        "Your security code", "Hello,\nWe received a request to log in on Dec 17, 2026 from a new device in Kansas City, MO 64105.\n" +
            "Your PayPal security code is 518204. It expires in 10 minutes.")))
    @Test fun emailNoCode() = assertNull(CodeDetector.extract(email("AXS Guest Services", "You Successfully Transferred Tickets",
        "You successfully transferred the following tickets:\n2 tickets for 2026 Hall of Fame Classic - Premium at T-Mobile Center, " +
            "Kansas City, MO on Friday 12-18-26 at 06:00 PM\nGet In With The AXS App\nIt's easy: get the app, sign in to see your tickets, and show your phone at the gate.")))
    @Test fun emailYearNotCode() = assertNull(CodeDetector.extract(email("Store", "Confirm your order",
        "Thanks for shopping in 2026. Use promo code 4471 at checkout. Confirm your email to keep your account.")))
    @Test fun yearRange() = assertNull(code("Sign in to see your tickets. © 2011-2026 AXS. All rights reserved."))
    @Test fun transferEmailShortMode() = assertNull(CodeDetector.extract(NotifText("AXS Guest Services",
        "You Successfully Transferred Tickets\nIt's easy: get the app, sign in to see your tickets.\n© 2011-2026 AXS. All rights reserved.\nLos Angeles, 90079")))
    @Test fun yearMarked() = assertEquals("2026", code("Your code is 2026"))
    @Test fun promoCode() = assertNull(code("Use promo code 7781 for 20% off"))
    @Test fun context() = assertEquals("…this is your AXS verification code is: 461339", CodeDetector.context(NotifText("AXS Tickets", "Hello there, this is your AXS verification code is: 461339"), "461339"))

    @Test fun ruleMatching() {
        val r = Rule("a", packages = listOf("p"), field = Field.TITLE, patterns = listOf("Hello"))
        assertTrue(RuleMatcher.matches(r, "p", NotifText("say hello", "")))
        assertFalse(RuleMatcher.matches(r, "q", NotifText("say hello", "")))
        assertFalse(RuleMatcher.matches(r, "p", NotifText("x", "hello")))
        val rx = r.copy(mode = Mode.REGEX, patterns = listOf("h.llo\\d"), field = Field.ANY)
        assertTrue(RuleMatcher.matches(rx, "p", NotifText("x", "HELLO5")))
        assertFalse(RuleMatcher.matches(r.copy(enabled = false), "p", NotifText("hello", "")))
    }
}
