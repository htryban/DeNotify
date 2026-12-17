package com.trydent.denotify.core

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Immutable precomputed index used by the listener hot path. */
class RuleIndex(val packages: Set<String>, val anyApp: Boolean, val rules: List<Rule>)

/**
 * In-memory source of truth for rules and the action log. Disk writes are debounced (<= once/minute),
 * never done per notification.
 */
object RuleStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private const val FLUSH_MS = 60_000L

    private lateinit var rulesFile: File
    private lateinit var logFile: File
    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())
    private var inited = false

    private val _rules = MutableStateFlow<List<Rule>>(emptyList())
    val rules: StateFlow<List<Rule>> = _rules

    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log

    @Volatile var index: RuleIndex = RuleIndex(emptySet(), false, emptyList()); private set
    @Volatile var paused: Boolean = false; private set
    @Volatile var autoPaste: Boolean = true; private set

    private var rulesDirty = false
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
        if (logFile.exists()) {
            _log.value = runCatching { json.decodeFromString(ListSerializer(LogEntry.serializer()), logFile.readText()) }
                .getOrDefault(emptyList())
        }
        rebuildIndex()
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
        if (logDirty) {
            runCatching { logFile.writeText(json.encodeToString(ListSerializer(LogEntry.serializer()), _log.value)) }
            logDirty = false
        }
    }

    private fun writeRules() {
        runCatching { rulesFile.writeText(json.encodeToString(ListSerializer(Rule.serializer()), _rules.value)) }
        rulesDirty = false
    }

    fun exportJson(): String = json.encodeToString(ListSerializer(Rule.serializer()), _rules.value)

    fun importJson(text: String): Boolean {
        val list = runCatching { json.decodeFromString(ListSerializer(Rule.serializer()), text) }.getOrNull() ?: return false
        updateRules { list }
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
