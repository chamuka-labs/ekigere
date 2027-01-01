package io.github.chamukalabs.ekigere.export

import java.util.Locale

private const val LAST_CONTROL = ' '
private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\t', '\r')
private val CSV_SPECIALS = charArrayOf(',', '"', '\r', '\n')

internal object Xml {
    /** Escapes text for element or attribute use and drops the characters XML 1.0 cannot carry at all. */
    fun escape(text: String): String {
        val out = StringBuilder(text.length + 8)
        for (c in text) {
            when {
                c == '&' -> out.append("&amp;")
                c == '<' -> out.append("&lt;")
                c == '>' -> out.append("&gt;")
                c == '"' -> out.append("&quot;")
                c == '\'' -> out.append("&apos;")
                c < LAST_CONTROL && c != '\t' && c != '\n' && c != '\r' -> Unit
                c == '\uFFFE' || c == '\uFFFF' -> Unit
                else -> out.append(c)
            }
        }
        return out.toString()
    }
}

internal fun Appendable.jsonString(text: String): Appendable {
    append('"')
    for (c in text) {
        when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < LAST_CONTROL || c == '\u2028' || c == '\u2029' -> append(String.format(Locale.ROOT, "\\u%04x", c.code))
            else -> append(c)
        }
    }
    return append('"')
}

internal object Csv {
    const val EOL = "\r\n"

    fun cell(value: String): String {
        if (value.none { it in CSV_SPECIALS }) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    /** For text the user typed: a leading formula character gets a single quote so a spreadsheet shows it as text. */
    fun userCell(value: String): String = cell(if (value.firstOrNull() in FORMULA_STARTS) "'$value" else value)

    fun row(out: Appendable, cells: List<String>) {
        out.append(cells.joinToString(",")).append(EOL)
    }
}

internal class JsonFields(private val out: Appendable) {
    private var count = 0

    private fun key(name: String) {
        if (count++ > 0) out.append(',')
        out.jsonString(name).append(':')
    }

    fun text(name: String, value: String?) {
        key(name)
        if (value == null) out.append("null") else out.jsonString(value)
    }

    fun number(name: String, value: String?) {
        key(name)
        out.append(value ?: "null")
    }

    fun whole(name: String, value: Long?) = number(name, value?.toString())

    fun strings(name: String, values: Collection<String>) {
        key(name)
        out.append('[')
        values.forEachIndexed { i, v ->
            if (i > 0) out.append(',')
            out.jsonString(v)
        }
        out.append(']')
    }

    fun raw(name: String, write: Appendable.() -> Unit) {
        key(name)
        out.write()
    }
}

internal fun Appendable.jsonObject(block: JsonFields.() -> Unit): Appendable {
    append('{')
    JsonFields(this).block()
    return append('}')
}
