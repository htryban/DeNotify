package com.trydent.denotify.core

import kotlinx.serialization.Serializable

enum class Field { TITLE, BODY, ANY }
enum class Mode { CONTAINS, REGEX }
enum class Action { DISMISS, HIDE, COPY_CODE, COOLDOWN }

@Serializable
data class Rule(
    val id: String,
    val name: String? = null,
    val enabled: Boolean = true,
    val packages: List<String> = emptyList(),
    val field: Field = Field.ANY,
    val mode: Mode = Mode.CONTAINS,
    val patterns: List<String> = emptyList(),
    val action: Action = Action.HIDE,
    /** COOLDOWN only: after a conversation alerts, keep it quiet this long. */
    val cooldownSec: Int = 120,
    val hits: Int = 0,
    val lastHitAt: Long = 0,
)

@Serializable
data class LogEntry(
    val time: Long,
    val rule: String,
    val pkg: String,
    val title: String,
    val action: String,
    val result: String,
)

/** The text parts of a notification, extracted once per post. */
data class NotifText(val title: String, val body: String, /** The short text alone (EXTRA_TEXT), without the expanded body. */ val shortBody: String = body) {
    val any: String get() = title + "\n" + body
}

object Seeds {
    private fun r(
        name: String, pkgs: List<String>, field: Field, patterns: List<String>, action: Action,
    ) = Rule(id = name.lowercase().replace(Regex("[^a-z0-9]+"), "-"), name = name, packages = pkgs,
        field = field, patterns = patterns, action = action)

    private val yt = listOf("app.morphe.android.youtube", "com.google.android.youtube")

    fun rules(): List<Rule> = listOf(
        r("Charging complete", listOf("com.android.systemui"), Field.TITLE, listOf("Charging Complete"), Action.DISMISS),
        r("Messages background", listOf("com.google.android.apps.messaging"), Field.ANY,
            listOf("Your messages are available on the device you've paired", "Messages is doing work in the background"), Action.DISMISS),
        r("Android Auto prompts", listOf("com.google.android.projection.gearhead"), Field.ANY,
            listOf("Help improve Android Auto", "Done driving?", "Enjoying Android Auto?", "Android Auto is connected"), Action.DISMISS),
        r("LSPosed loaded", listOf("android"), Field.TITLE, listOf("LSPosed loaded"), Action.HIDE),
        r("Noti Progress Bar overlay", listOf("android"), Field.TITLE, listOf("Noti Progress Bar is displaying over other apps"), Action.HIDE),
        r("Tailscale not connected", listOf("com.tailscale.ipn"), Field.TITLE, listOf("Not connected"), Action.HIDE),
        r("YouTube background play nag", yt, Field.BODY,
            listOf("With YouTube Premium, videos keep playing with the screen off"), Action.DISMISS),
        r("YouTube ASMR", yt, Field.ANY, listOf("asmr", "tingle"), Action.HIDE),
        r("Voicemail number", listOf("com.android.providers.telephony", "com.google.android.dialer"), Field.ANY,
            listOf("""Dial \+?[\d\s().-]{7,}"""), Action.DISMISS).copy(mode = Mode.REGEX),
        r("Copy 2FA codes", emptyList(), Field.ANY, emptyList(), Action.COPY_CODE),
        cooldown,
    )

    /** Added to existing installs once (see RuleStore.init). */
    val cooldown = r("Chat cooldown", listOf("com.google.android.apps.messaging", "com.groupme.android"), Field.ANY,
        emptyList(), Action.COOLDOWN)
}
