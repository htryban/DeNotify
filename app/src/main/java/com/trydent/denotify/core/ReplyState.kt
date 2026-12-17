package com.trydent.denotify.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * What auto-replies remember between runs (reply-state.json): per-rule dedupe keys ("seen" = attempted,
 * "replied" = confirmed sent), when each rule last answered a sender, and recent replies per sender.
 * Small and rarely written, so every change goes straight to disk.
 */
object ReplyState {
    @Serializable
    private data class Data(
        val seen: Map<String, List<String>> = emptyMap(),
        val replied: Map<String, List<String>> = emptyMap(),
        val answered: Map<String, Long> = emptyMap(),   // "ruleId|senderId" -> time
        val sent: Map<String, List<Long>> = emptyMap(), // senderId -> reply times
    )

    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    private var d = Data()

    @Synchronized
    fun init(dir: File) {
        file = File(dir, "reply-state.json")
        d = file!!.takeIf { it.exists() }?.let { f ->
            runCatching { json.decodeFromString(Data.serializer(), f.readText()) }.getOrNull()
        } ?: Data()
    }

    private fun save() { runCatching { file?.writeText(json.encodeToString(Data.serializer(), d)) } }

    /** True the first time a key is seen for a rule (and remembers it). */
    @Synchronized
    fun firstTime(ruleId: String, key: String): Boolean {
        val l = d.seen[ruleId].orEmpty()
        if (key in l) return false
        d = d.copy(seen = d.seen + (ruleId to ReplyLimits.remember(l, key)))
        save()
        return true
    }

    @Synchronized
    fun markReplied(ruleId: String, key: String) {
        d = d.copy(replied = d.replied + (ruleId to ReplyLimits.remember(d.replied[ruleId].orEmpty(), key)))
        save()
    }

    @Synchronized fun replied(ruleId: String): Set<String> = d.replied[ruleId].orEmpty().toSet()

    @Synchronized fun lastAnswered(ruleId: String, senderId: String): Long? = d.answered["$ruleId|$senderId"]

    @Synchronized fun sentTimes(senderId: String): List<Long> = d.sent[senderId].orEmpty()

    /** A reply was decided on (sent or scheduled): remember it for once-per-sender and the hourly cap. */
    @Synchronized
    fun noteAnswered(ruleId: String, senderId: String, now: Long) {
        val recent = d.sent[senderId].orEmpty().filter { now - it < ReplyLimits.HOUR_MS } + now
        val answered = d.answered.let { a -> if (a.size > 500) a.filterValues { now - it < 7 * 86_400_000L } else a }
        d = d.copy(answered = answered + ("$ruleId|$senderId" to now), sent = d.sent + (senderId to recent))
        save()
    }

    /** A pending reply was cancelled or dropped: let the same message be answered again. */
    @Synchronized
    fun forget(ruleId: String, senderId: String, key: String) {
        d = d.copy(
            seen = d.seen + (ruleId to d.seen[ruleId].orEmpty().filter { it != key }),
            answered = d.answered - "$ruleId|$senderId",
            sent = d.sent + (senderId to d.sent[senderId].orEmpty().dropLast(1)),
        )
        save()
    }

    /** Page Ack migration. */
    @Synchronized
    fun importLegacy(ruleId: String, acked: List<String>, seen: List<String>) {
        d = d.copy(
            seen = d.seen + (ruleId to (seen + acked).distinct().takeLast(ReplyLimits.KEYS_PER_RULE)),
            replied = d.replied + (ruleId to acked.takeLast(ReplyLimits.KEYS_PER_RULE)),
        )
        save()
    }
}
