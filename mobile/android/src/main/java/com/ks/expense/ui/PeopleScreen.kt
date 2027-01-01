package com.ks.expense.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.AccountView
import com.ks.expense.accounts.Overview
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.reports.Total
import com.ks.expense.transactions.limited
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

/**
 * People Khata screen (Spec 94 §3.1):
 * - 3-path friend adding: Manual (`+ Add a person`), zero-permission `Pick 1 Contact`, and on-demand `READ_CONTACTS` scan.
 * - Live search with **zero-exit inline `➕ Add "<Typed Name>" + Side Note`** card.
 * - Saved Friend Groups (`Flatmates`, `Trip`, `Office`).
 * - `SideNotePill` subtitle chips & optional Promise Date (`dueEpochDay`) badge on every person row.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeopleScreen(
    overview: Overview,
    defaultCurrency: String,
    padding: PaddingValues,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    friendGroups: List<FriendGroupEntity> = emptyList(),
    friendGroupMembers: List<FriendGroupMemberEntity> = emptyList(),
    dueDates: Map<String, Long> = emptyMap(),
    onInlineAddPerson: (suspend (name: String, phone: String?, sideNote: String?) -> AccountEntity?)? = null,
    onImportContacts: (suspend (List<ContactImportChoice>) -> Unit)? = null,
    onSaveFriendGroup: (suspend (id: String?, name: String, icon: String, memberIds: List<String>) -> Boolean)? = null,
    onDeleteFriendGroup: (suspend (id: String) -> Unit)? = null,
    onBeforeSystemPicker: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var search by rememberSaveable { mutableStateOf("") }
    var contactsDenied by rememberSaveable { mutableStateOf(false) }
    var scannedContacts by remember { mutableStateOf<List<PhoneContact>?>(null) }
    var editingGroup by remember { mutableStateOf<Pair<FriendGroupEntity?, Set<String>>?>(null) }
    var showGroupDialog by remember { mutableStateOf(false) }

    val allPeopleEntities = remember(overview.people) { overview.people.map { it.account } }
    val existingNamesLower = remember(allPeopleEntities) { allPeopleEntities.map { it.name.lowercase(Locale.ROOT) }.toSet() }
    val membersByGroup = remember(friendGroupMembers) {
        friendGroupMembers.groupBy({ it.groupId }, { it.personAccountId })
    }

    // Path 2: zero-permission single contact picker.
    val pickContactLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val addFn = onInlineAddPerson ?: return@rememberLauncherForActivityResult
        scope.launch {
            val picked = ContactsReader.resolvePickedContact(context, uri) ?: return@launch
            val created = addFn(picked.name, picked.phone, null)
            if (created != null) onOpen(created.id)
        }
    }

    // Path 3: strictly on-demand READ_CONTACTS scan (NEVER prompted at launch).
    fun runScan() {
        scope.launch {
            val contacts = ContactsReader.loadAllContacts(context)
            scannedContacts = contacts
        }
    }
    val contactsPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            contactsDenied = false
            runScan()
        } else {
            contactsDenied = true
        }
    }

    val (hidden, shown) = overview.people.partition { it.account.isArchived }
    val q = search.trim().lowercase(Locale.ROOT)
    val people = shown
        .filter { q.isEmpty() || it.account.name.lowercase(Locale.ROOT).contains(q) || it.account.contactNote.orEmpty().lowercase(Locale.ROOT).contains(q) }
        .sortedWith(
            compareBy<AccountView> { p -> p.balances.all { it.amountMinor == 0L } }
                .thenByDescending { Math.abs(it.balanceMinor) }
                .thenBy { it.account.name },
        )
    val hasExactMatch = q.isNotEmpty() && allPeopleEntities.any { it.name.equals(search.trim(), ignoreCase = true) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        // Summary panel when there is at least one person
        if (overview.people.isNotEmpty()) {
            item {
                Panel {
                    val none = listOf(Total(defaultCurrency, 0))
                    overview.toCollect.ifEmpty { none }.forEach { Line(stringResource(R.string.people_to_collect), money(it.amountMinor, it.currency), strong = true) }
                    overview.youOwe.ifEmpty { none }.forEach { Line(stringResource(R.string.people_you_owe), money(it.amountMinor, it.currency), strong = true) }
                }
            }
        }

        // 3-Path Friend Adder strip (Manual · Pick 1 Contact · Scan All Contacts)
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = onAdd, modifier = Modifier.testTag("people-add-manual")) {
                        Text(stringResource(R.string.people_add))
                    }
                    if (onInlineAddPerson != null) {
                        OutlinedButton(
                            onClick = {
                                onBeforeSystemPicker()
                                pickContactLauncher.launch(null)
                            },
                            modifier = Modifier.testTag("people-pick-contact"),
                        ) {
                            Text(stringResource(R.string.people_pick_contact))
                        }
                    }
                    if (onImportContacts != null) {
                        OutlinedButton(
                            onClick = {
                                if (ContactsReader.hasReadContactsPermission(context)) {
                                    contactsDenied = false
                                    runScan()
                                } else {
                                    onBeforeSystemPicker()
                                    contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                                }
                            },
                            modifier = Modifier.testTag("people-scan-contacts"),
                        ) {
                            Text(stringResource(R.string.people_scan_contacts))
                        }
                    }
                }
                if (contactsDenied) {
                    Text(
                        stringResource(R.string.people_contacts_denied),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Friend Groups row (Flatmates, Trip, Office)
        if (onSaveFriendGroup != null && shown.isNotEmpty()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.group_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        friendGroups.forEach { group ->
                            val memberIds = membersByGroup[group.id].orEmpty().toSet()
                            AssistChip(
                                onClick = {
                                    editingGroup = group to memberIds
                                    showGroupDialog = true
                                },
                                label = { Text("${group.icon} ${group.name} (${memberIds.size})") },
                            )
                        }
                        AssistChip(
                            onClick = {
                                editingGroup = null to emptySet()
                                showGroupDialog = true
                            },
                            label = { Text(stringResource(R.string.group_add_chip)) },
                        )
                    }
                }
            }
        }

        // Search box + Inline "+ Add <Typed Name> + Side Note" card
        if (overview.people.isNotEmpty() || onInlineAddPerson != null) {
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it.limited(60) },
                    label = { Text(stringResource(R.string.people_search_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("people-search"),
                )
            }
        }
        if (onInlineAddPerson != null && q.isNotEmpty() && !hasExactMatch) {
            item {
                InlineAddPersonCard(
                    initialName = search.trim(),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    onAdd = { name, note ->
                        onInlineAddPerson(name, null, note)?.also { search = "" }
                    },
                )
            }
        }

        if (overview.people.isEmpty()) {
            item { Empty(stringResource(R.string.people_empty), stringResource(R.string.people_add), onAdd) }
            return@LazyColumn
        }

        if (people.isEmpty() && q.isNotEmpty()) {
            item { Quiet(stringResource(R.string.search_no_results), Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
        }
        items(people, key = { it.account.id }) { PersonPanel(it, dueDates[it.account.id]) { onOpen(it.account.id) } }

        if (hidden.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.accounts_closed)) }
            items(hidden, key = { it.account.id }) { PersonPanel(it, dueDates[it.account.id]) { onOpen(it.account.id) } }
        }
    }

    scannedContacts?.let { contacts ->
        if (onImportContacts != null && onInlineAddPerson != null) {
            ScanContactsSheet(
                contacts = contacts,
                existingNamesLower = existingNamesLower,
                onImport = onImportContacts,
                onManualAdd = { name, note -> onInlineAddPerson(name, null, note) },
                onDismiss = { scannedContacts = null },
            )
        }
    }

    if (showGroupDialog && onSaveFriendGroup != null) {
        val (existing, members) = editingGroup ?: (null to emptySet())
        FriendGroupDialog(
            existing = existing,
            initialMembers = members,
            people = allPeopleEntities,
            onSave = { name, icon, ids -> onSaveFriendGroup(existing?.id, name, icon, ids) },
            onDelete = if (existing != null && onDeleteFriendGroup != null) ({ onDeleteFriendGroup(existing.id) }) else null,
            onDismiss = { showGroupDialog = false },
        )
    }
}

@Composable
private fun PersonPanel(view: AccountView, dueEpochDay: Long?, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            InitialsAvatar(view.account.name)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    view.account.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SideNotePill(view.account.contactNote)
                    if (dueEpochDay != null) {
                        PromiseDateBadge(LocalDate.ofEpochDay(dueEpochDay))
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                view.balances.filter { it.amountMinor != 0L || view.balances.size == 1 }.forEach {
                    Quiet(personStatus(it.amountMinor))
                    if (it.amountMinor != 0L) Text(money(Math.abs(it.amountMinor), it.currency), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** Compact Promise/Due date pill on People cards and Khata ledger entries. */
@Composable
internal fun PromiseDateBadge(date: LocalDate) {
    val overdue = date.isBefore(LocalDate.now())
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (overdue) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Text(
            stringResource(if (overdue) R.string.due_overdue else R.string.due_on, shortDate(date)),
            style = MaterialTheme.typography.labelSmall,
            color = if (overdue) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
