package com.trydent.denotify.core

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Immutable precomputed index used by the listener hot path. */
class RuleIndex(val packages: Set<String>, val anyApp: Boolean, val rules: List<Rule>)

/** Export/import format. Either list may be absent (the old format was a bare list of rules). */
@Serializable
private data class Backup(val rules: List<Rule>? = null, val replies: List<ReplyRule>? = null)

/**
 * In-memory source of truth for rules and the action log. Disk writes are debounced (<= once/minute),
 * never done per notification.
 */
object RuleStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private const val FLUSH_MS = 60_000L

    private lateinit var rulesFile: File
    private lateinit var logFile: File
    private lateinit var repliesFile: File
    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())
    private var inited = false

    private val _rules = MutableStateFlow<List<Rule>>(emptyList())
    val rules: StateFlow<List<Rule>> = _rules

    private val _replies = MutableStateFlow<List<ReplyRule>>(emptyList())
    val replies: StateFlow<List<ReplyRule>> = _replies

    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log

    @Volatile var index: RuleIndex = RuleIndex(emptySet(), false, emptyList()); private set
    @Volatile var paused: Boolean = false; private set
    @Volatile var autoPaste: Boolean = true; private set

    private var rulesDirty = false
    private var repliesDirty = false
    private var logDirty = false
    private var flushScheduled = false
    private val flushRunnable = Runnable { flushScheduled = false; flushNow() }

    @Synchronized
    fun init(ctx: Context) {
        if (inited) return
        inited = true
        val dir = ctx.filesDir
        rulesFile = File(dir, "rules.json")
        logFile = File(dir, "log.json")
        repliesFile = File(dir, "replies.json")
        ReplyState.init(dir)
        prefs = ctx.getSharedPreferences("denotify", Context.MODE_PRIVATE)
        paused = prefs.getBoolean("paused", false)
        autoPaste = prefs.getBoolean("autoPaste", true)
        val loaded = if (rulesFile.exists()) {
            runCatching { json.decodeFromString(ListSerializer(Rule.serializer()), rulesFile.readText()) }.getOrNull()
        } else null
        if (loaded == null) {
            _rules.value = Seeds.rules()
            rulesDirty = true
            flushNow()
        } else _rules.value = loaded
        if (!prefs.getBoolean("seed_cooldown", false)) {
            if (_rules.value.none { it.id == Seeds.cooldown.id }) { _rules.value = _rules.value + Seeds.cooldown; rulesDirty = true; flushNow() }
            prefs.edit().putBoolean("seed_cooldown", true).apply()
        }
        if (repliesFile.exists()) {
            _replies.value = runCatching { json.decodeFromString(ListSerializer(ReplyRule.serializer()), repliesFile.readText()) }
                .getOrDefault(emptyList())
        } else {
            _replies.value = listOf(migratePageAck(ctx))
            repliesDirty = true
            flushNow()
        }
        if (logFile.exists()) {
            _log.value = runCatching { json.decodeFromString(ListSerializer(LogEntry.serializer()), logFile.readText()) }
                .getOrDefault(emptyList())
        }
        rebuildIndex()
    }

    /** First start with replies: Page Ack's settings become the PagerDuty preset rule. */
    private fun migratePageAck(ctx: Context): ReplyRule {
        val old = ctx.getSharedPreferences("pageack", Context.MODE_PRIVATE)
        val senders = (old.getString("senders", null) ?: ReplyPresets.PAGERDUTY_SENDER)
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val rule = ReplyPresets.pagerDuty(
            senders = senders.ifEmpty { listOf(ReplyPresets.PAGERDUTY_SENDER) },
            enabled = old.getBoolean("enabled", true), clear = old.getBoolean("clear_thread", true),
        )
        fun keys(k: String) = old.getString(k, "").orEmpty().split('\n').filter { it.isNotEmpty() }
        ReplyState.importLegacy(rule.id, keys("acked"), keys("seen"))
        return rule
    }

    private fun rebuildIndex() {
        val enabled = _rules.value.filter { it.enabled }
        index = RuleIndex(
            enabled.filter { it.packages.isNotEmpty() }.flatMap { it.packages }.toHashSet(),
            enabled.any { it.packages.isEmpty() },
            enabled,
        )
    }

    fun setAutoPaste(on: Boolean) {
        autoPaste = on
        prefs.edit().putBoolean("autoPaste", on).apply()
    }

    fun setPaused(p: Boolean) {
        paused = p
        prefs.edit().putBoolean("paused", p).apply()
    }

    /** Structural edits from the UI (add/edit/delete/toggle/import). Persisted right away; these are rare. */
    @Synchronized
    fun updateRules(transform: (List<Rule>) -> List<Rule>) {
        _rules.value = transform(_rules.value)
        rebuildIndex()
        rulesDirty = true
        writeRules()
    }

    @Synchronized
    fun updateReplies(transform: (List<ReplyRule>) -> List<ReplyRule>) {
        _replies.value = transform(_replies.value)
        repliesDirty = true
        writeReplies()
    }

    @Synchronized
    fun recordReplyHit(id: String, now: Long) {
        _replies.value = _replies.value.map { if (it.id == id) it.copy(hits = it.hits + 1, lastHitAt = now) else it }
        repliesDirty = true
        scheduleFlush()
    }

    @Synchronized
    fun recordHit(ruleId: String, now: Long) {
        _rules.value = _rules.value.map { if (it.id == ruleId) it.copy(hits = it.hits + 1, lastHitAt = now) else it }
        rebuildIndex()
        rulesDirty = true
        scheduleFlush()
    }

    @Synchronized
    fun addLog(e: LogEntry) {
        val cur = _log.value
        _log.value = (listOf(e) + cur).take(200)
        logDirty = true
        scheduleFlush()
    }

    @Synchronized
    fun clearLog() {
        _log.value = emptyList()
        logDirty = true
        scheduleFlush()
    }

    private fun scheduleFlush() {
        if (flushScheduled) return
        flushScheduled = true
        handler.postDelayed(flushRunnable, FLUSH_MS)
    }

    @Synchronized
    fun flushNow() {
        if (!inited) return
        handler.removeCallbacks(flushRunnable)
        flushScheduled = false
        if (rulesDirty) writeRules()
        if (repliesDirty) writeReplies()
        if (logDirty) {
            runCatching { logFile.writeText(json.encodeToString(ListSerializer(LogEntry.serializer()), _log.value)) }
            logDirty = false
        }
    }

    private fun writeRules() {
        runCatching { rulesFile.writeText(json.encodeToString(ListSerializer(Rule.serializer()), _rules.value)) }
        rulesDirty = false
    }

    private fun writeReplies() {
        runCatching { repliesFile.writeText(json.encodeToString(ListSerializer(ReplyRule.serializer()), _replies.value)) }
        repliesDirty = false
    }

    fun exportJson(): String = json.encodeToString(Backup.serializer(), Backup(_rules.value, _replies.value))

    /** Accepts {"rules":[...],"replies":[...]} (either part optional) or the old bare list of rules. */
    fun importJson(text: String): Boolean {
        val b = runCatching { json.decodeFromString(Backup.serializer(), text) }.getOrNull()
            ?: runCatching { Backup(json.decodeFromString(ListSerializer(Rule.serializer()), text)) }.getOrNull()
            ?: return false
        if (b.rules == null && b.replies == null) return false
        b.rules?.let { r -> updateRules { r } }
        b.replies?.let { r -> updateReplies { r } }
        return true
    }
}

/** Last detected 2FA code, kept in memory for the later auto-paste phase. */
object LastCode {
    @Volatile var code: String? = null
    @Volatile var at: Long = 0
    @Volatile var pkg: String? = null
    @Volatile var key: String? = null
    @Volatile var postTime: Long = 0
}
