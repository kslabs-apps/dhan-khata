package com.ks.expense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.SplitAllocation
import com.ks.expense.ledger.SplitEngine
import com.ks.expense.ledger.SplitMode
import com.ks.expense.ledger.SplitParticipant
import com.ks.expense.ledger.SplitReceipt
import com.ks.expense.transactions.Money
import com.ks.expense.transactions.limited
import java.io.Serializable
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Serializable split configuration attached to an `EntryForm` (Spec 94 §3.2).
 * - [paidByPersonId] == `null` means **You Paid** (`EXPENSE` + `IOU_LENT` rows).
 * - [paidByPersonId] != `null` means **Friend Paid** (`EXPENSE_BY_PERSON` row).
 */
data class SplitDraft(
    val paidByPersonId: String? = null,
    val mode: SplitMode = SplitMode.EQUAL,
    val includeMe: Boolean = true,
    val participantIds: ArrayList<String> = ArrayList(),
    /** Raw input weights: minor units for `EXACT`, basis points (`10_000 = 100%`) for `PERCENT`, units for `SHARES`. */
    val weights: HashMap<String, Long> = HashMap(),
    val dueEpochDay: Long? = null,
) : Serializable {
    val participantCount: Int get() = (if (includeMe) 1 else 0) + participantIds.size

    fun keyOf(personAccountId: String?): String = personAccountId ?: ME_KEY

    fun buildParticipants(): List<SplitParticipant> {
        val list = mutableListOf<SplitParticipant>()
        if (includeMe) {
            list += SplitParticipant(null, weights[ME_KEY] ?: defaultWeight())
        }
        for (pid in participantIds) {
            list += SplitParticipant(pid, weights[pid] ?: defaultWeight())
        }
        return list
    }

    private fun defaultWeight(): Long = when (mode) {
        SplitMode.EQUAL -> 1L
        SplitMode.EXACT -> 0L
        SplitMode.PERCENT -> 0L
        SplitMode.SHARES -> 1L
    }

    /** Computes exact allocations via [SplitEngine], or null if current inputs are incomplete/invalid. */
    fun tryAllocate(totalMinor: Long): List<SplitAllocation>? {
        if (totalMinor <= 0L) return null
        val participants = buildParticipants()
        if (participants.isEmpty()) return null
        val payerIndex = participants.indexOfFirst { it.personAccountId == paidByPersonId }.let { if (it >= 0) it else 0 }
        return runCatching { SplitEngine.allocate(totalMinor, mode, participants, payerIndex) }.getOrNull()
    }

    /** Builds the atomic Room rows for saving inside one `@Transaction`. */
    fun buildReceipt(
        totalMinor: Long,
        currency: String,
        paidByAccountId: String,
        paidByAccountType: AccountType,
        categoryId: Long,
        occurredAtMs: Long,
        zone: ZoneId,
        note: String?,
        createdAtEpochMs: Long = System.currentTimeMillis(),
    ): SplitReceipt {
        val participants = buildParticipants()
        return if (paidByPersonId == null) {
            SplitEngine.buildYouPaid(
                totalMinor = totalMinor,
                currency = currency,
                paidByAccountId = paidByAccountId,
                paidByAccountType = paidByAccountType,
                categoryId = categoryId,
                mode = mode,
                participants = participants,
                occurredAtMs = occurredAtMs,
                zone = zone,
                note = note,
                dueEpochDay = dueEpochDay,
                createdAtEpochMs = createdAtEpochMs,
            )
        } else {
            SplitEngine.buildFriendPaid(
                totalMinor = totalMinor,
                currency = currency,
                payerPersonId = paidByPersonId,
                categoryId = categoryId,
                mode = mode,
                participants = participants,
                occurredAtMs = occurredAtMs,
                zone = zone,
                note = note,
                dueEpochDay = dueEpochDay,
                createdAtEpochMs = createdAtEpochMs,
            )
        }
    }

    companion object {
        const val ME_KEY = "__me__"
    }
}

/**
 * Interactive Bill Split Sheet (Spec 94 §3.2):
 * - Flip `Paid by: Me` / `<Friend>`
 * - Pick saved Friend Groups (`Flatmates`, `Trip`, `Office`) in 1 tap
 * - Search friends & **inline `➕ Add "<Name>" + Side Note`** without losing typed bill amount!
 * - 4 exact integer-paise modes: `= Equal`, `₹ Exact`, `% Percent`, `× Shares`
 * - Optional Promise Date (`dueEpochDay`) for created IOUs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SplitSheet(
    totalMinor: Long,
    currency: String,
    initial: SplitDraft?,
    people: List<AccountEntity>,
    friendGroups: List<FriendGroupEntity>,
    friendGroupMembers: List<FriendGroupMemberEntity>,
    onInlineAddPerson: suspend (name: String, sideNote: String?) -> AccountEntity?,
    onApply: (SplitDraft) -> Unit,
    onClear: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val openPeople = remember(people) { people.filter { !it.isArchived && it.type == AccountType.PERSON_IOU } }
    val peopleById = remember(openPeople) { openPeople.associateBy { it.id } }
    // Track newly created inline friends immediately so chips update before Room flow emits.
    val localAdded = remember { mutableStateMapOf<String, AccountEntity>() }
    val allKnownPeople = remember(openPeople, localAdded.size) {
        (openPeople + localAdded.values.filter { added -> openPeople.none { it.id == added.id } })
    }
    val allKnownById = remember(allKnownPeople) { allKnownPeople.associateBy { it.id } }

    var paidByPersonId by rememberSaveable { mutableStateOf(initial?.paidByPersonId) }
    var modeName by rememberSaveable { mutableStateOf((initial?.mode ?: SplitMode.EQUAL).name) }
    val mode = SplitMode.valueOf(modeName)
    var includeMe by rememberSaveable { mutableStateOf(initial?.includeMe ?: true) }
    var selectedIds by rememberSaveable { mutableStateOf(ArrayList(initial?.participantIds.orEmpty())) }
    var dueEpochDay by rememberSaveable { mutableStateOf(initial?.dueEpochDay) }
    var search by rememberSaveable { mutableStateOf("") }
    var showInlineAdd by rememberSaveable { mutableStateOf(false) }

    // Per-participant raw text fields (keyed by ME_KEY or person accountId).
    val exactTexts = remember {
        mutableStateMapOf<String, String>().apply {
            if (initial?.mode == SplitMode.EXACT) {
                initial.weights.forEach { (k, v) -> if (v > 0L) put(k, Money.toInput(v, currency)) }
            }
        }
    }
    val percentTexts = remember {
        mutableStateMapOf<String, String>().apply {
            if (initial?.mode == SplitMode.PERCENT) {
                initial.weights.forEach { (k, bps) ->
                    if (bps > 0L) {
                        val whole = bps / 100L
                        val frac = bps % 100L
                        put(k, if (frac == 0L) whole.toString() else "$whole.${frac.toString().padStart(2, '0').trimEnd('0')}")
                    }
                }
            }
        }
    }
    val sharesTexts = remember {
        mutableStateMapOf<String, String>().apply {
            if (initial?.mode == SplitMode.SHARES) {
                initial.weights.forEach { (k, v) -> if (v > 0L) put(k, v.toString()) }
            }
        }
    }

    // Build live SplitDraft to evaluate SplitEngine allocations & validation.
    val participantKeys: List<String> = buildList {
        if (includeMe) add(SplitDraft.ME_KEY)
        addAll(selectedIds)
    }
    val parsedWeights = HashMap<String, Long>()
    for (k in participantKeys) {
        parsedWeights[k] = when (mode) {
            SplitMode.EQUAL -> 1L
            SplitMode.EXACT -> exactTexts[k]?.takeIf { it.isNotBlank() }?.let { Money.parse(it, currency) } ?: 0L
            SplitMode.PERCENT -> parsePercentBps(percentTexts[k].orEmpty()) ?: 0L
            SplitMode.SHARES -> sharesTexts[k]?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: 1L
        }
    }
    val draft = SplitDraft(
        paidByPersonId = paidByPersonId,
        mode = mode,
        includeMe = includeMe,
        participantIds = ArrayList(selectedIds),
        weights = parsedWeights,
        dueEpochDay = dueEpochDay,
    )
    val allocations = draft.tryAllocate(totalMinor)
    val allocByKey = allocations?.associate { draft.keyOf(it.personAccountId) to it.amountMinor }.orEmpty()
    val myShare = allocByKey[SplitDraft.ME_KEY] ?: 0L
    val validFriendPaid = paidByPersonId == null || (includeMe && myShare > 0L)
    val canApply = selectedIds.isNotEmpty() && allocations != null && validFriendPaid

    val filteredPeople = remember(allKnownPeople, search) {
        val q = search.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) allKnownPeople
        else allKnownPeople.filter {
            it.name.lowercase(Locale.ROOT).contains(q) || it.contactNote.orEmpty().lowercase(Locale.ROOT).contains(q)
        }
    }
    val exactNameMatch = search.trim().isNotEmpty() && allKnownPeople.any { it.name.equals(search.trim(), ignoreCase = true) }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.split_title), style = MaterialTheme.typography.titleLarge)
                Quiet(money(totalMinor, currency))
            }
            Button(
                enabled = canApply,
                onClick = { onApply(draft) },
                modifier = Modifier.testTag("split-apply"),
            ) {
                Text(stringResource(R.string.split_apply))
            }
        }

        // Paid by toggle: Me / Friend
        Text(stringResource(R.string.split_paid_by), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = paidByPersonId == null,
                onClick = { paidByPersonId = null },
                label = { Text(stringResource(R.string.split_you)) },
                modifier = Modifier.testTag("split-paid-by-me"),
            )
            allKnownPeople.filter { it.id in selectedIds || it.id == paidByPersonId }.forEach { person ->
                FilterChip(
                    selected = paidByPersonId == person.id,
                    onClick = {
                        paidByPersonId = person.id
                        if (person.id !in selectedIds) selectedIds = ArrayList(selectedIds + person.id)
                        includeMe = true
                    },
                    label = { Text(person.name) },
                )
            }
        }

        // Saved Friend Groups 1-tap selection
        if (friendGroups.isNotEmpty()) {
            val membersByGroup = remember(friendGroupMembers) {
                friendGroupMembers.groupBy({ it.groupId }, { it.personAccountId })
            }
            Text(stringResource(R.string.group_title), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                friendGroups.forEach { group ->
                    val memberIds = membersByGroup[group.id].orEmpty().filter { it in allKnownById }
                    AssistChip(
                        onClick = {
                            if (memberIds.isNotEmpty()) {
                                selectedIds = ArrayList((selectedIds + memberIds).distinct())
                            }
                        },
                        label = { Text("${group.icon} ${group.name} (${memberIds.size})") },
                    )
                }
            }
        }

        // Friend search + zero-exit inline add card
        OutlinedTextField(
            value = search,
            onValueChange = { search = it.limited(60) },
            label = { Text(stringResource(R.string.people_search_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("split-search"),
        )
        if (showInlineAdd || (search.trim().isNotEmpty() && !exactNameMatch)) {
            InlineAddPersonCard(
                initialName = search.trim(),
                onAdd = { name, note ->
                    onInlineAddPerson(name, note)?.also { created ->
                        localAdded[created.id] = created
                        if (created.id !in selectedIds) selectedIds = ArrayList(selectedIds + created.id)
                        search = ""
                        showInlineAdd = false
                    }
                },
                onCancel = if (showInlineAdd) ({ showInlineAdd = false }) else null,
            )
        } else {
            TextButton(onClick = { showInlineAdd = true }) {
                Text(stringResource(R.string.people_add_inline_button))
            }
        }

        // Multi-select participant chips (with SideNotePill!)
        Text(stringResource(R.string.split_with), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = includeMe,
                onClick = { if (paidByPersonId == null) includeMe = !includeMe },
                label = { Text(stringResource(R.string.split_you)) },
                modifier = Modifier.testTag("split-participant-me"),
            )
            filteredPeople.forEach { person ->
                val isSelected = person.id in selectedIds
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        selectedIds = if (isSelected) {
                            if (paidByPersonId == person.id) paidByPersonId = null
                            ArrayList(selectedIds - person.id)
                        } else {
                            ArrayList(selectedIds + person.id)
                        }
                    },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(person.name)
                            if (!person.contactNote.isNullOrBlank()) {
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "(${person.contactNote})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                )
            }
        }

        // 4 Split Modes
        Text(stringResource(R.string.split_mode), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                SplitMode.EQUAL to R.string.split_mode_equal,
                SplitMode.EXACT to R.string.split_mode_exact,
                SplitMode.PERCENT to R.string.split_mode_percent,
                SplitMode.SHARES to R.string.split_mode_shares,
            ).forEach { (m, label) ->
                FilterChip(
                    selected = mode == m,
                    onClick = { modeName = m.name },
                    label = { Text(stringResource(label)) },
                    modifier = Modifier.testTag("split-mode-${m.name}"),
                )
            }
        }

        // Live per-participant breakdown & mode-specific inputs
        if (participantKeys.isNotEmpty()) {
            Column(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (key in participantKeys) {
                    val isMe = key == SplitDraft.ME_KEY
                    val label = if (isMe) stringResource(R.string.split_you) else allKnownById[key]?.name.orEmpty()
                    val note = if (isMe) null else allKnownById[key]?.contactNote
                    val allocated = allocByKey[key]
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            SideNotePill(note)
                        }
                        when (mode) {
                            SplitMode.EQUAL -> Unit
                            SplitMode.EXACT -> OutlinedTextField(
                                value = exactTexts[key].orEmpty(),
                                onValueChange = { exactTexts[key] = it.limited(14) },
                                prefix = { Text(Money.symbol(currency, appLocale())) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.width(120.dp),
                            )
                            SplitMode.PERCENT -> OutlinedTextField(
                                value = percentTexts[key].orEmpty(),
                                onValueChange = { percentTexts[key] = it.limited(8) },
                                suffix = { Text("%") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.width(104.dp),
                            )
                            SplitMode.SHARES -> OutlinedTextField(
                                value = sharesTexts[key] ?: "1",
                                onValueChange = { sharesTexts[key] = it.filter(Char::isDigit).limited(4) },
                                suffix = { Text("×") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(96.dp),
                            )
                        }
                        Text(
                            allocated?.let { money(it, currency) } ?: "—",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (allocated != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Live remaining / validation banner
            when (mode) {
                SplitMode.EXACT -> {
                    val sum = parsedWeights.values.fold(0L, Math::addExact)
                    val diff = totalMinor - sum
                    if (diff != 0L) {
                        Text(
                            stringResource(if (diff > 0L) R.string.split_exact_remaining else R.string.split_exact_over, money(Math.abs(diff), currency)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                SplitMode.PERCENT -> {
                    val bpsSum = parsedWeights.values.fold(0L, Math::addExact)
                    if (bpsSum != SplitParticipant.FULL_PERCENT_BPS) {
                        val rem = (SplitParticipant.FULL_PERCENT_BPS - bpsSum) / 100.0
                        Text(
                            stringResource(R.string.split_percent_hint, String.format(Locale.US, "%.2f", rem).trimEnd('0').trimEnd('.')),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                else -> Unit
            }
            if (!validFriendPaid) {
                Text(
                    stringResource(R.string.split_friend_paid_need_me),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        // Optional promise date (dueEpochDay) for the generated IOUs
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val currentDue = dueEpochDay?.let(LocalDate::ofEpochDay)
            DateChip(currentDue ?: LocalDate.now().plusDays(7)) { dueEpochDay = it.toEpochDay() }
            if (currentDue != null) {
                TextButton(onClick = { dueEpochDay = null }) { Text(stringResource(R.string.split_clear_due)) }
            } else {
                Quiet(stringResource(R.string.people_promise_optional))
            }
        }

        if (initial != null && onClear != null) {
            TextButton(onClick = onClear) {
                Text(stringResource(R.string.split_remove), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Parses percentage text like `"33.33"` into integer basis points (`3333`), avoiding float rounding drift. */
internal fun parsePercentBps(raw: String): Long? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    val parts = clean.split('.')
    if (parts.size > 2) return null
    val whole = parts[0].ifEmpty { "0" }.toLongOrNull() ?: return null
    if (whole < 0L || whole > 100L) return null
    val fracStr = parts.getOrNull(1).orEmpty().take(2).padEnd(2, '0')
    val frac = if (parts.size == 2) fracStr.toLongOrNull() ?: return null else 0L
    val total = whole * 100L + frac
    return total.takeIf { it in 0L..SplitParticipant.FULL_PERCENT_BPS }
}
