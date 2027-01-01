package com.ks.expense.backup

/**
 * Tiny zero-dependency RFC 8259 JSON parser & writer for `backup/`.
 * Works identically on Android, Desktop, and plain JVM unit tests (no `org.json` Android stub errors).
 * Enforces bounded nesting depth and strict whole-number parsing (never turns `1.5` into `1`).
 */
internal object MiniJson {
    private const val MAX_DEPTH = 64

    @JvmInline
    value class Num(val text: String)

    fun parse(text: String): Any? = try {
        val p = Parser(text)
        val v = p.value(0)
        p.ws()
        if (p.i == text.length) v else null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    fun parseObject(text: String): Map<String, Any?>? {
        @Suppress("UNCHECKED_CAST")
        return parse(text) as? Map<String, Any?>
    }

    fun stringify(value: Any?, indent: Int = 0): String = StringBuilder().also {
        writeValue(it, value, indent, 0)
    }.toString()

    fun obj(vararg pairs: Pair<String, Any?>): LinkedHashMap<String, Any?> = linkedMapOf(*pairs)

    fun Map<String, Any?>.requireString(key: String): String {
        if (!containsKey(key)) throw JsonFormatException("missing $key")
        return this[key] as? String ?: throw JsonFormatException("$key is not a string")
    }

    fun Map<String, Any?>.stringOrNull(key: String): String? =
        when (val v = this[key]) {
            null -> null
            is String -> v
            else -> throw JsonFormatException("$key is not a string or null")
        }

    fun Map<String, Any?>.optStringOrNull(key: String): String? =
        if (!containsKey(key)) null else stringOrNull(key)

    fun Map<String, Any?>.requireBoolean(key: String): Boolean {
        if (!containsKey(key)) throw JsonFormatException("missing $key")
        return this[key] as? Boolean ?: throw JsonFormatException("$key is not a boolean")
    }

    fun Map<String, Any?>.optBoolean(key: String, default: Boolean): Boolean =
        if (!containsKey(key) || this[key] == null) default else requireBoolean(key)

    fun Map<String, Any?>.requireLong(key: String): Long {
        if (!containsKey(key)) throw JsonFormatException("missing $key")
        return when (val v = this[key]) {
            is Num -> strictLong(v.text, key)
            is Long -> v
            is Int -> v.toLong()
            else -> throw JsonFormatException("$key is not a whole number")
        }
    }

    fun Map<String, Any?>.optLongOrNull(key: String): Long? =
        if (!containsKey(key) || this[key] == null) null else requireLong(key)

    fun Map<String, Any?>.requireInt(key: String): Int {
        val v = requireLong(key)
        if (v !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonFormatException("$key out of Int range")
        return v.toInt()
    }

    fun Map<String, Any?>.optInt(key: String, default: Int): Int =
        if (!containsKey(key) || this[key] == null) default else requireInt(key)

    @Suppress("UNCHECKED_CAST")
    fun Map<String, Any?>.requireObject(key: String): Map<String, Any?> {
        if (!containsKey(key)) throw JsonFormatException("missing $key")
        return this[key] as? Map<String, Any?> ?: throw JsonFormatException("$key is not an object")
    }

    @Suppress("UNCHECKED_CAST")
    fun Map<String, Any?>.optObject(key: String): Map<String, Any?>? =
        when (val v = this[key]) {
            null -> null
            is Map<*, *> -> v as Map<String, Any?>
            else -> null
        }

    @Suppress("UNCHECKED_CAST")
    fun Map<String, Any?>.requireArray(key: String): List<Any?> {
        if (!containsKey(key)) throw JsonFormatException("missing $key")
        return this[key] as? List<Any?> ?: throw JsonFormatException("$key is not an array")
    }

    fun Map<String, Any?>.optArray(key: String): List<Any?>? =
        if (!containsKey(key) || this[key] == null) null else requireArray(key)

    @Suppress("UNCHECKED_CAST")
    fun <T> Map<String, Any?>.list(key: String, read: Map<String, Any?>.() -> T): List<T> =
        requireArray(key).map { item ->
            (item as? Map<String, Any?> ?: throw JsonFormatException("$key item is not an object")).read()
        }

    fun <T> Map<String, Any?>.listIfPresent(key: String, read: Map<String, Any?>.() -> T): List<T> =
        if (containsKey(key)) list(key, read) else emptyList()

    private fun strictLong(text: String, key: String): Long {
        if ('.' in text || 'e' in text || 'E' in text) throw JsonFormatException("$key is not a whole number")
        return text.toLongOrNull() ?: throw JsonFormatException("$key is out of Long range")
    }

    class JsonFormatException(message: String) : RuntimeException(message)

    private fun writeValue(out: StringBuilder, value: Any?, indent: Int, depth: Int) {
        when (value) {
            null -> out.append("null")
            is Boolean -> out.append(value)
            is Number -> out.append(value.toString())
            is Num -> out.append(value.text)
            is String -> writeString(out, value)
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    out.append("{}")
                    return
                }
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    if (indent > 0) {
                        out.append('\n')
                        repeat((depth + 1) * indent) { out.append(' ') }
                    }
                    writeString(out, k.toString())
                    out.append(if (indent > 0) ": " else ":")
                    writeValue(out, v, indent, depth + 1)
                }
                if (indent > 0) {
                    out.append('\n')
                    repeat(depth * indent) { out.append(' ') }
                }
                out.append('}')
            }
            is List<*> -> {
                if (value.isEmpty()) {
                    out.append("[]")
                    return
                }
                out.append('[')
                value.forEachIndexed { idx, item ->
                    if (idx > 0) out.append(',')
                    if (indent > 0) {
                        out.append('\n')
                        repeat((depth + 1) * indent) { out.append(' ') }
                    }
                    writeValue(out, item, indent, depth + 1)
                }
                if (indent > 0) {
                    out.append('\n')
                    repeat(depth * indent) { out.append(' ') }
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("Unsupported JSON value: ${value::class}")
        }
    }

    private fun writeString(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c.code < 0x20) {
                    out.append("\\u%04x".format(java.util.Locale.ROOT, c.code))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
    }

    private class Parser(val s: String) {
        var i = 0

        fun ws() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        private fun eat(lit: String): Boolean = s.startsWith(lit, i).also { if (it) i += lit.length }

        private fun fail(): Nothing = throw IllegalArgumentException("Invalid JSON at $i")

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) fail()
            ws()
            if (i >= s.length) fail()
            return when (s[i]) {
                '{' -> {
                    i++
                    val map = LinkedHashMap<String, Any?>()
                    ws()
                    if (eat("}")) return map
                    while (true) {
                        ws()
                        val key = string()
                        ws()
                        if (!eat(":")) fail()
                        val v = value(depth + 1)
                        map.putIfAbsent(key, v)
                        ws()
                        if (eat("}")) return map
                        if (!eat(",")) fail()
                    }
                    @Suppress("UNCHECKED_CODE", "UNREACHABLE_CODE")
                    map
                }
                '[' -> {
                    i++
                    val list = ArrayList<Any?>()
                    ws()
                    if (eat("]")) return list
                    while (true) {
                        list.add(value(depth + 1))
                        ws()
                        if (eat("]")) return list
                        if (!eat(",")) fail()
                    }
                    @Suppress("UNREACHABLE_CODE")
                    list
                }
                '"' -> string()
                't' -> if (eat("true")) true else fail()
                'f' -> if (eat("false")) false else fail()
                'n' -> if (eat("null")) null else fail()
                else -> number()
            }
        }

        private fun digits(): Boolean {
            val start = i
            while (i < s.length && s[i] in '0'..'9') i++
            return i > start
        }

        private fun number(): Num {
            val start = i
            eat("-")
            if (!digits()) fail()
            if (eat(".") && !digits()) fail()
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (!eat("+")) eat("-")
                if (!digits()) fail()
            }
            return Num(s.substring(start, i))
        }

        private fun hex4(): Int {
            if (i + 4 > s.length) fail()
            val h = s.substring(i, i + 4)
            if (!h.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) fail()
            i += 4
            return h.toInt(16)
        }

        private fun string(): String {
            if (!eat("\"")) fail()
            val out = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        if (i >= s.length) fail()
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> out.append(e)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> out.append(hex4().toChar())
                            else -> fail()
                        }
                    }
                    c.code < 0x20 -> fail()
                    else -> out.append(c)
                }
            }
            fail()
        }
    }
}
