package com.ks.expense.backup

import com.ks.expense.transactions.Money
import java.time.LocalDate

/** The CSV export, for spreadsheets (RFC 4180, UTF-8 with a byte-order mark so Excel reads Hindi). */
object Csv {
    const val LEGACY_HEADER = "date,amount,currency,category,note,type,account,to_account"
    const val HEADER = "date,amount,currency,category,note,type,account,to_account,split_group_id,contact_note"

    /** [toAccount] is empty unless money went from one account to another. Amounts are always positive: [type] says what they did. */
    data class Row(
        val date: LocalDate,
        val amountMinor: Long,
        val currency: String,
        val category: String,
        val note: String,
        val type: String,
        val account: String,
        val toAccount: String = "",
        val splitGroupId: String = "",
        val contactNote: String = "",
    )

    fun write(rows: List<Row>, out: Appendable) {
        out.append('\uFEFF').append(HEADER).append("\r\n")
        for (row in rows) {
            out.append(row.date.toString()).append(',')
                .append(Money.toPlain(row.amountMinor, row.currency)).append(',')
                .append(row.currency).append(',')
                .append(field(row.category)).append(',')
                .append(field(row.note)).append(',')
                .append(field(row.type)).append(',')
                .append(field(row.account)).append(',')
                .append(field(row.toAccount)).append(',')
                .append(field(row.splitGroupId)).append(',')
                .append(field(row.contactNote)).append("\r\n")
        }
    }

    /**
     * Quotes a text field when needed. A field that a spreadsheet would read as a formula
     * (starting with =, +, -, @, tab or carriage return) gets a leading apostrophe.
     */
    fun field(value: String): String {
        val safe = if (value.isNotEmpty() && value[0] in "=+-@\t\r") "'$value" else value
        val quote = safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' } ||
            safe.startsWith(' ') || safe.endsWith(' ')
        return if (quote) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}
