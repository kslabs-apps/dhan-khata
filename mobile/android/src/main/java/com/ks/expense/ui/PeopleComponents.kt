package com.ks.expense.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.transactions.limited
import kotlinx.coroutines.launch
import java.util.Locale

/** Subtle subtitle pill rendering a person's `contactNote` (disambiguates duplicate names like two "Rahul"s). */
@Composable
fun SideNotePill(note: String?, modifier: Modifier = Modifier) {
    val clean = note?.trim()?.takeIf { it.isNotEmpty() } ?: return
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            clean,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Compact initials circle for People and Contact Picker rows. */
@Composable
fun InitialsAvatar(name: String, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            ContactsReader.initials(name),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/**
 * Zero-exit inline card for adding a new friend directly inside People search, Split sheet, or Voice sheet
 * without losing any typed bill amount (Spec 94 §3.1).
 *
 * Saves strictly inside Dhan Khata's encrypted SQLCipher DB unless the user explicitly checks
 * `"Save to phone contacts too"` (which opens Android's zero-permission system Contacts insert UI).
 */
@Composable
fun InlineAddPersonCard(
    initialName: String,
    modifier: Modifier = Modifier,
    onAdd: suspend (name: String, sideNote: String?) -> AccountEntity?,
    onCancel: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(initialName) { mutableStateOf(initialName.trim().limited(60)) }
    var sideNote by rememberSaveable(initialName) { mutableStateOf("") }
    var saveToPhone by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("inline-add-person"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.people_inline_add_title, name.ifBlank { stringResource(R.string.entry_person_short) }),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.limited(60) },
                label = { Text(stringResource(R.string.account_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("inline-person-name"),
            )
            OutlinedTextField(
                value = sideNote,
                onValueChange = { sideNote = it.limited(AccountEntity.MAX_CONTACT_NOTE) },
                label = { Text(stringResource(R.string.people_side_note_label)) },
                placeholder = { Text(stringResource(R.string.people_side_note_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("inline-person-note"),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { saveToPhone = !saveToPhone },
            ) {
                Checkbox(checked = saveToPhone, onCheckedChange = { saveToPhone = it })
                Text(
                    stringResource(R.string.people_save_to_phone_optional),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (failed) {
                Text(
                    stringResource(R.string.save_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (onCancel != null) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
                }
                Button(
                    enabled = name.isNotBlank() && !saving,
                    onClick = {
                        saving = true
                        failed = false
                        val cleanName = name.trim()
                        val cleanNote = AccountEntity.sanitizeContactNote(sideNote)
                        scope.launch {
                            val created = onAdd(cleanName, cleanNote)
                            if (created != null) {
                                if (saveToPhone) {
                                    runCatching {
                                        context.startActivity(ContactsReader.insertContactIntent(cleanName, created.phone, cleanNote))
                                    }.onFailure { if (it !is ActivityNotFoundException) throw it }
                                }
                            } else {
                                failed = true
                            }
                            saving = false
                        }
                    },
                    modifier = Modifier.testTag("inline-person-submit"),
                ) {
                    Text(stringResource(R.string.people_add_and_continue))
                }
            }
        }
    }
}

/** Selected phone contact queued for import with an optional user-typed Side Note. */
data class ContactImportChoice(val name: String, val phone: String?, val note: String?)

/**
 * Searchable multi-select sheet shown after on-demand `READ_CONTACTS` scan (Spec 94 §3.1).
 * Includes the offline privacy badge, optional Side Note input, and inline manual add fallback.
 */
@Composable
fun ScanContactsSheet(
    contacts: List<PhoneContact>,
    existingNamesLower: Set<String>,
    onImport: suspend (List<ContactImportChoice>) -> Unit,
    onManualAdd: suspend (name: String, sideNote: String?) -> AccountEntity?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    val selectedKeys = remember { mutableStateMapOf<String, PhoneContact>() }
    val notesByKey = remember { mutableStateMapOf<String, String>() }
    var saving by remember { mutableStateOf(false) }

    val filtered = remember(contacts, query) {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) contacts
        else contacts.filter {
            it.name.lowercase(Locale.ROOT).contains(q) || it.phone.orEmpty().contains(q)
        }
    }
    val hasExactMatch = query.trim().isNotEmpty() && filtered.any { it.name.equals(query.trim(), ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.people_scan_contacts)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(R.string.people_offline_privacy_badge),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.limited(60) },
                    label = { Text(stringResource(R.string.people_search_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("scan-contacts-search"),
                )
                if (query.trim().isNotEmpty() && !hasExactMatch) {
                    InlineAddPersonCard(
                        initialName = query.trim(),
                        onAdd = { name, note ->
                            onManualAdd(name, note)?.also {
                                query = ""
                            }
                        },
                    )
                }
                if (filtered.isEmpty()) {
                    Quiet(stringResource(R.string.people_scan_empty))
                } else {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        items(filtered, key = { "${it.name}|${it.phone.orEmpty()}" }) { contact ->
                            val key = "${contact.name}|${contact.phone.orEmpty()}"
                            val alreadySaved = contact.name.lowercase(Locale.ROOT) in existingNamesLower
                            val checked = key in selectedKeys
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !alreadySaved) {
                                        if (checked) selectedKeys.remove(key) else selectedKeys[key] = contact
                                    }
                                    .padding(vertical = 6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Checkbox(
                                        checked = checked || alreadySaved,
                                        enabled = !alreadySaved,
                                        onCheckedChange = {
                                            if (it) selectedKeys[key] = contact else selectedKeys.remove(key)
                                        },
                                    )
                                    InitialsAvatar(contact.name, size = 32.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            contact.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        contact.phone?.let {
                                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    if (alreadySaved) {
                                        Text(
                                            stringResource(R.string.people_already_added),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (checked && !alreadySaved) {
                                    OutlinedTextField(
                                        value = notesByKey[key].orEmpty(),
                                        onValueChange = { notesByKey[key] = it.limited(AccountEntity.MAX_CONTACT_NOTE) },
                                        placeholder = { Text(stringResource(R.string.people_side_note_hint)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().padding(start = 48.dp, top = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedKeys.isNotEmpty() && !saving,
                onClick = {
                    saving = true
                    val choices = selectedKeys.entries.map { (k, c) ->
                        ContactImportChoice(c.name, c.phone, AccountEntity.sanitizeContactNote(notesByKey[k]))
                    }
                    scope.launch {
                        onImport(choices)
                        saving = false
                        onDismiss()
                    }
                },
            ) {
                Text(stringResource(R.string.people_import_selected, selectedKeys.size.toString()))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** Icons offered for Friend Groups (`Flatmates`, `Trip`, `Office`, etc.). */
private val GROUP_ICONS = listOf("🏠", "✈️", "💼", "🍽️", "🎉", "🎓", "🚗", "👥")

/** Create, edit, or delete a reusable Friend Group (Spec 94 §3.1). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FriendGroupDialog(
    existing: FriendGroupEntity?,
    initialMembers: Set<String>,
    people: List<AccountEntity>,
    onSave: suspend (name: String, icon: String, memberIds: List<String>) -> Boolean,
    onDelete: (suspend () -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var icon by rememberSaveable(existing?.id) { mutableStateOf(existing?.icon ?: GROUP_ICONS.first()) }
    val selected = remember(existing?.id) {
        mutableStateMapOf<String, Boolean>().apply {
            initialMembers.forEach { put(it, true) }
        }
    }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.group_create else R.string.group_edit)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.limited(40) },
                    label = { Text(stringResource(R.string.group_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("friend-group-name"),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GROUP_ICONS.forEach { emoji ->
                        FilterChip(selected = icon == emoji, onClick = { icon = emoji }, label = { Text(emoji) })
                    }
                }
                Text(stringResource(R.string.group_members), style = MaterialTheme.typography.labelLarge)
                if (people.isEmpty()) {
                    Quiet(stringResource(R.string.people_empty))
                } else {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        items(people.filter { !it.isArchived }, key = { it.id }) { person ->
                            val isMember = selected[person.id] == true
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { selected[person.id] = !isMember }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(checked = isMember, onCheckedChange = { selected[person.id] = it })
                                Column(Modifier.weight(1f)) {
                                    Text(person.name, style = MaterialTheme.typography.bodyMedium)
                                    SideNotePill(person.contactNote)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && selected.values.any { it } && !saving,
                onClick = {
                    saving = true
                    val ids = selected.filterValues { it }.keys.toList()
                    scope.launch {
                        if (onSave(name.trim(), icon, ids)) onDismiss()
                        saving = false
                    }
                },
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (existing != null && onDelete != null) {
                    TextButton(onClick = {
                        scope.launch {
                            onDelete()
                            onDismiss()
                        }
                    }) { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        },
    )
}
