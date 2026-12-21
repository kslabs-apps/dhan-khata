package com.ks.expense.core

/** Reads RFC 4180 CSV: quoted fields, doubled quotes, line breaks inside quotes, a byte-order mark. */
object CsvReader {
    /** Null when a quote is never closed. Empty lines are left out. */
    fun read(text: String): List<List<String>>? {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = if (text.startsWith('\uFEFF')) 1 else 0
        fun endField() {
            row += field.toString()
            field.clear()
        }
        fun endRow() {
            endField()
            if (row.size > 1 || row[0].isNotEmpty()) rows += row
            row = mutableListOf()
        }
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c != '"') {
                    field.append(c)
                } else if (text.getOrNull(i + 1) == '"') {
                    field.append('"')
                    i++
                } else {
                    quoted = false
                }
            } else {
                when (c) {
                    '"' -> if (field.isEmpty()) quoted = true else field.append(c)
                    ',' -> endField()
                    '\r', '\n' -> {
                        endRow()
                        if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (quoted) return null
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    /** Takes back the apostrophe that the export puts in front of what a spreadsheet would run as a formula. */
    fun unguard(field: String): String =
        if (field.length > 1 && field[0] == '\'' && field[1] in "=+-@\t\r") field.substring(1) else field
}
