package com.ks.expense.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.TxType
import com.ks.expense.reports.Months
import com.ks.expense.transactions.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One phone contact read locally on-device (never leaves the phone — zero INTERNET permission). */
data class PhoneContact(val name: String, val phone: String? = null)

/**
 * Privacy-safe contacts helpers (Spec 94 §3.1):
 * - Permission check (`hasReadContactsPermission`) is split from requesting it (`android-ask-permission-on-demand`).
 * - Single-contact picking uses `ActivityResultContracts.PickContact` (0 permissions).
 * - Multi-select scanning queries `ContactsContract.CommonDataKinds.Phone` strictly on `Dispatchers.IO`.
 */
object ContactsReader {
    fun hasReadContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Reads all phone contacts with display name & phone number on `Dispatchers.IO`. Returns empty if denied. */
    suspend fun loadAllContacts(context: Context): List<PhoneContact> = withContext(Dispatchers.IO) {
        if (!hasReadContactsPermission(context)) return@withContext emptyList()
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<PhoneContact>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC",
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val numCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = if (nameCol >= 0) cursor.getString(nameCol)?.trim().orEmpty() else ""
                    if (name.isEmpty()) continue
                    val rawPhone = if (numCol >= 0) cursor.getString(numCol)?.trim() else null
                    val digits = rawPhone?.filter { it.isDigit() || it == '+' }.orEmpty()
                    val key = "${name.lowercase(Locale.ROOT)}|${digits.takeLast(10)}"
                    if (seen.add(key)) {
                        result += PhoneContact(name, rawPhone?.takeIf { it.isNotEmpty() })
                    }
                }
            }
        }
        result
    }

    /**
     * Resolves a single contact returned by `ActivityResultContracts.PickContact` (0 permissions required).
     * Reads `DISPLAY_NAME`, and reads phone only if `READ_CONTACTS` is already granted.
     */
    suspend fun resolvePickedContact(context: Context, uri: Uri): PhoneContact? = withContext(Dispatchers.IO) {
        var name: String? = null
        var contactId: String? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    contactId = cursor.getString(0)
                    name = cursor.getString(1)?.trim()
                }
            }
        }
        val cleanName = name?.takeIf { it.isNotEmpty() } ?: return@withContext null
        var phone: String? = null
        if (contactId != null && hasReadContactsPermission(context)) {
            runCatching {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(contactId),
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) phone = cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
                }
            }
        }
        PhoneContact(cleanName, phone)
    }

    /** Zero-permission system intent for optional `"Save to phone contacts too"` action. */
    fun insertContactIntent(name: String, phone: String?, note: String?): Intent =
        Intent(ContactsContract.Intents.Insert.ACTION).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
            putExtra(ContactsContract.Intents.Insert.NAME, name.trim())
            phone?.trim()?.takeIf { it.isNotEmpty() }?.let {
                putExtra(ContactsContract.Intents.Insert.PHONE, it)
            }
            note?.trim()?.takeIf { it.isNotEmpty() }?.let {
                putExtra(ContactsContract.Intents.Insert.NOTES, it)
            }
        }

    /** One- or two-letter initials for avatar circles. */
    fun initials(name: String): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> "?"
            parts.size == 1 -> parts[0].take(2).uppercase(Locale.getDefault())
            else -> "${parts.first().first()}${parts.last().first()}".uppercase(Locale.getDefault())
        }
    }
}

/** Zero-internet settlement intents (`upi://pay` & `ACTION_SEND` text summary, Spec 94 §3.1). */
object SettlementIntents {
    /**
     * Builds a `upi://pay` URI when [upiIdOrPhone] looks like a UPI VPA (`name@bank`).
     * Returns null when the contact has no UPI address so the UI can explain or fall back to Share.
     */
    fun upiPayUri(upiIdOrPhone: String?, name: String, amountMinor: Long, currency: String, note: String): Uri? {
        val clean = upiIdOrPhone?.trim()?.takeIf { it.contains('@') && !it.contains(' ') } ?: return null
        if (amountMinor <= 0L) return null
        val builder = Uri.Builder()
            .scheme("upi")
            .authority("pay")
            .appendQueryParameter("pa", clean)
            .appendQueryParameter("pn", name.trim())
            .appendQueryParameter("am", Money.toPlain(amountMinor, currency))
            .appendQueryParameter("cu", currency)
        if (note.isNotBlank()) builder.appendQueryParameter("tn", note.trim().take(80))
        return builder.build()
    }

    fun upiIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW, uri)

    fun shareSummaryIntent(text: String, chooserTitle: String): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        return Intent.createChooser(send, chooserTitle)
    }

    /** Formats a clean plain-text Khata summary for sharing via WhatsApp/SMS/email without INTERNET permission. */
    fun formatKhataSummary(
        person: AccountEntity,
        balanceMinor: Long,
        currency: String,
        entries: List<TransactionEntity>,
        zone: ZoneId,
        locale: Locale,
        headerLabel: String,
        statusLabel: String,
        maxRows: Int = 10,
    ): String = buildString {
        append(headerLabel).append(": ").append(person.name)
        person.contactNote?.takeIf { it.isNotBlank() }?.let { append(" (").append(it).append(')') }
        append('\n')
        append(statusLabel)
        if (balanceMinor != 0L) append(": ").append(Money.format(Math.abs(balanceMinor), currency, locale))
        val df = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        val recent = entries.filter { it.currency == currency }
            .sortedByDescending { it.occurredAtMs }
            .take(maxRows)
        if (recent.isNotEmpty()) {
            append("\n\n")
            for (e in recent) {
                val delta = PersonLedger.deltaFor(person.id, e)
                val sign = if (delta >= 0L) "+" else "−"
                val date = Months.localDate(e.occurredAtMs, zone).format(df)
                append("• ").append(date).append(": ").append(sign)
                    .append(Money.format(Math.abs(delta), e.currency, locale))
                e.note?.takeIf { it.isNotBlank() }?.let { append(" — ").append(it) }
                append('\n')
            }
        }
    }.trim()
}

/** Pure helper computing chronological running balances for a `PERSON_IOU` Khata ledger. */
object PersonLedger {
    /** Signed effect of [entry] on [personId]'s balance (+ = they owe you more, − = you owe them more). */
    fun deltaFor(personId: String, entry: TransactionEntity): Long {
        var delta = 0L
        if (entry.accountId == personId) delta += entry.txType.accountEffect * entry.amountMinor
        if (entry.targetAccountId == personId) delta += entry.amountMinor
        return delta
    }

    /**
     * Returns `Map<entryId, runningBalanceMinor>` in the person's primary currency, computed strictly
     * chronologically (oldest → newest) starting from [account.openingBalanceMinor].
     */
    fun runningBalances(account: AccountEntity, entries: List<TransactionEntity>): Map<String, Long> {
        val chronological = entries
            .filter { it.currency == account.currency }
            .sortedWith(compareBy({ it.occurredAtMs }, { it.createdAtEpochMs }, { it.id }))
        var running = account.openingBalanceMinor
        val map = LinkedHashMap<String, Long>(chronological.size)
        for (e in chronological) {
            running = Math.addExact(running, deltaFor(account.id, e))
            map[e.id] = running
        }
        return map
    }

    /** Earliest open promise date (`dueEpochDay`) per person account ID for badge display. */
    fun earliestDueDates(entries: Iterable<TransactionEntity>): Map<String, Long> {
        val out = mutableMapOf<String, Long>()
        for (e in entries) {
            val due = e.dueEpochDay ?: continue
            val personIds = listOfNotNull(
                e.accountId.takeIf {
                    e.txType in setOf(TxType.IOU_REPAID, TxType.IOU_BORROWED, TxType.IOU_WRITEOFF, TxType.EXPENSE_BY_PERSON)
                },
                e.targetAccountId.takeIf {
                    e.txType in setOf(TxType.IOU_LENT, TxType.IOU_REPAID_BY_ME)
                },
            )
            for (pid in personIds) {
                val prev = out[pid]
                if (prev == null || due < prev) out[pid] = due
            }
        }
        return out
    }
}
