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
