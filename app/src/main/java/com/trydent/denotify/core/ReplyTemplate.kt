package com.trydent.denotify.core

/**
 * Reply templates: `$1`..`$9` and `${name}` are regex groups (empty if absent); `{sender}`, `{first}`,
 * `{message}` and `{reply}` come from [vars]. Unknown `{x}` stays as typed.
 */
object ReplyTemplate {
    private val SPACES = Regex(" {2,}")

    fun render(t: String, groups: Map<String, String>, vars: Map<String, String>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '$' && i + 1 < t.length && t[i + 1].isDigit() && t[i + 1] != '0') {
                sb.append(groups[t[i + 1].toString()].orEmpty()); i += 2; continue
            }
            if (c == '$' && i + 1 < t.length && t[i + 1] == '{') {
                val end = t.indexOf('}', i + 2)
                if (end > 0) { sb.append(groups[t.substring(i + 2, end)].orEmpty()); i = end + 1; continue }
            }
            if (c == '{') {
                val end = t.indexOf('}', i + 1)
                if (end > 0) {
                    val v = vars[t.substring(i + 1, end)]
                    if (v != null) { sb.append(v); i = end + 1; continue }
                }
            }
            sb.append(c); i++
        }
        return tidy(sb.toString())
    }

    /** Trim and collapse doubled spaces. */
    fun tidy(s: String) = s.trim().replace(SPACES, " ")

    fun firstName(sender: String) = sender.trim().substringBefore(' ')
}
