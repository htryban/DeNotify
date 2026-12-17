package com.trydent.denotify.update

import org.junit.Assert.*
import org.junit.Test

class UpdateCheckerTest {
    private fun rel(tag: String, pre: Boolean = false, draft: Boolean = false, apk: Boolean = true) =
        GhRelease(tag = tag, prerelease = pre, draft = draft,
            assets = if (apk) listOf(GhAsset("DeNotify-$tag.apk", 100, "sha256:ab", "https://x/$tag.apk")) else emptyList())

    @Test fun versionOrder() {
        assertTrue(Version.parse("v0.4") > Version.parse("0.3.0"))
        assertEquals(0, Version.parse("v0.3").compareTo(Version.parse("0.3.0")))
        assertTrue(Version.parse("0.4.0-beta") < Version.parse("0.4.0"))
        assertTrue(Version.parse("0.4.0-beta.10") > Version.parse("0.4.0-beta.9"))
    }

    @Test fun sameVersionIsUpToDate() = assertNull(UpdateChecker.pick(listOf(rel("v0.3")), false, "0.3.0"))

    @Test fun picksNewest() {
        val o = UpdateChecker.pick(listOf(rel("v0.3"), rel("v0.5"), rel("v0.4")), false, "0.3.0")!!
        assertEquals("0.5", o.version)
        assertEquals("https://x/v0.5.apk", o.assetUrl)
    }

    @Test fun skipsPrereleaseDraftAndApkless() {
        val list = listOf(rel("v0.6", pre = true), rel("v0.7", draft = true), rel("v0.8", apk = false), rel("v0.4"))
        assertEquals("0.4", UpdateChecker.pick(list, false, "0.3.0")!!.version)
        assertEquals("0.6", UpdateChecker.pick(list, true, "0.3.0")!!.version)
    }
}
