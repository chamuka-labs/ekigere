package io.github.chamukalabs.ekigere.export

import java.security.MessageDigest

/** A number already in its shortest plain form. Values under a millionth would need an exponent, so none may be passed. */
internal class Plain(val text: String)

/** JSON with sorted keys and one spelling for each value (RFC 8785), which Ekifo hashes to check a record. */
internal object Canonical {
    private const val FIRST_PRINTABLE = ' '
    private val SHORT = mapOf('"' to "\\\"", '\\' to "\\\\", '\b' to "\\b", '\u000C' to "\\f", '\n' to "\\n", '\r' to "\\r", '\t' to "\\t")

    fun text(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    fun hash(value: Any?): String = "sha256:" + sha256(text(value))

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun write(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is Boolean, is Int, is Long -> out.append(value)
            is Plain -> out.append(value.text)
            is String -> string(out, value)
            is List<*> -> value.joinTo(out, ",", "[", "]") { text(it) }
            is Map<*, *> -> value.entries.sortedBy { it.key as String }.joinTo(out, ",", "{", "}") { text(it.key) + ":" + text(it.value) }
            else -> error("No JSON form for ${value::class}")
        }
    }

    private fun string(out: StringBuilder, value: String) {
        out.append('"')
        for (c in value) {
            val short = SHORT[c]
            when {
                short != null -> out.append(short)
                c < FIRST_PRINTABLE -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}
