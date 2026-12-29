package com.trydent.denotify.core

/** Pure helpers behind the pattern editor (JVM-testable). */
object RegexHelp {
    /** A ready-made piece of a pattern: what it means in plain words and the code it inserts. */
    data class Block(val label: String, val code: String)

    val blocks = listOf(
        Block("any text", ".*"),
        Block("a number", "\\d+"),
        Block("one digit", "\\d"),
        Block("a word", "\\w+"),
        Block("a space", "\\s"),
        Block("this or that", "(this|that)"),
        Block("optional", "?"),
        Block("starts with", "^"),
        Block("ends with", "$"),
    )

    private const val SPECIAL = "\\.[]{}()*+?^$|"

    /** Regex.escape would give \Q...\E, which is hard to read and edit. Android's regex also needs } escaped. */
    fun escape(s: String): String = buildString { s.forEach { if (it in SPECIAL) append('\\'); append(it) } }

    /** A pattern that matches [line] and others like it: same words, any numbers. */
    fun fromExample(line: String): String =
        Regex("[0-9]+|[^0-9]+").findAll(line.trim()).joinToString("") { if (it.value[0] in '0'..'9') "\\d+" else escape(it.value) }

    fun patterns(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun compile(p: String): Result<Regex> = runCatching { Regex(p, RegexOption.IGNORE_CASE) }

    /** What is wrong with [p], or null. */
    fun problem(p: String): String? = compile(p).exceptionOrNull()?.let {
        (it as? java.util.regex.PatternSyntaxException)?.description?.takeIf { d -> d.isNotBlank() } ?: "not a valid pattern"
    }

    /** True if the pattern is satisfied by nothing at all, so it would catch every notification. */
    fun matchesEverything(p: String): Boolean = compile(p).getOrNull()?.containsMatchIn("") == true

    /** The parts of [sample] the patterns match. */
    fun highlights(patterns: List<String>, sample: String): List<IntRange> =
        patterns.mapNotNull { compile(it).getOrNull() }.flatMap { r -> r.findAll(sample).map { it.range }.filter { !it.isEmpty() } }
}
