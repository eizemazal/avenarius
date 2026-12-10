package com.avenarius.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.DeviceContact
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.Presence
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppLinks
import com.avenarius.app.ui.components.AppSheet
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.DistrictBadge
import com.avenarius.app.ui.components.PillTextField
import com.avenarius.app.ui.components.SelectionCircle
import com.avenarius.app.ui.components.SheetAction
import com.avenarius.app.ui.components.clickableRow
import com.avenarius.app.ui.lastSeenText
import com.avenarius.app.ui.nowMillis
import com.avenarius.app.ui.rememberDeviceContacts
import com.avenarius.app.ui.rememberSingleImagePickLauncher
import com.avenarius.app.ui.shareText
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.util.containsOnlyPhoneChars
import kotlinx.coroutines.delay

private sealed interface ContactListEntry {
    val key: Any
    val contentType: String

    data class Header(
        val letter: Char,
    ) : ContactListEntry {
        override val key: Any = "h$letter"
        override val contentType: String = "header"
    }

    data class Person(
        val user: UserInfo,
    ) : ContactListEntry {
        override val key: Any = user.id
        override val contentType: String = "contact"
    }
}

@Composable
internal fun ContactsTab(
    contacts: List<UserInfo>,
    online: Set<Long>,
    presence: Map<Long, Presence>,
    onOpenUser: (Long) -> Unit,
    userDistricts: Map<Long, String> = emptyMap(),
) {
    if (contacts.isEmpty()) {
        EmptyState(AppIcons.Contacts, "Контактов нет", "Нажмите +, чтобы добавить контакт по номеру телефона")
        return
    }
    var query by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    // Alphabetical by header bucket so each initial letter forms one contiguous section.
    val entries =
        remember(contacts, query, userDistricts) {
            class KeyedContact(
                val user: UserInfo,
                val bucket: Int,
                val letter: Char,
                val lowerName: String,
            )
            val q = query.trim()
            val qDigits = q.filter(Char::isDigit).takeIf { it.length >= 3 }
            val sorted =
                contacts
                    .asSequence()
                    .filter {
                        q.isEmpty() ||
                            it.name.contains(q, ignoreCase = true) ||
                            userDistricts[it.id]?.contains(q, ignoreCase = true) == true ||
                            (qDigits != null && it.phone?.filter(Char::isDigit)?.contains(qDigits) == true)
                    }.map { c ->
                        val initial = c.name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
                        KeyedContact(
                            user = c,
                            bucket = if (initial == null) 1 else 0,
                            letter = initial ?: '#',
                            lowerName = c.name.lowercase(),
                        )
                    }.sortedWith(
                        compareBy<KeyedContact> { it.bucket }
                            .thenBy { it.letter }
                            .thenBy { it.lowerName },
                    ).toList()
            buildList(sorted.size + 32) {
                var prevLetter: Char? = null
                for (kc in sorted) {
                    if (prevLetter != kc.letter) {
                        add(ContactListEntry.Header(kc.letter))
                        prevLetter = kc.letter
                    }
                    add(ContactListEntry.Person(kc.user))
                }
            }
        }
    val now = remember(contacts, presence) { nowMillis() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = navClearance(fab = true)) {
        item(key = "search", contentType = "search") {
            PillTextField(
                query,
                { query = it },
                "Поиск контактов",
                Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
            )
        }
        items(entries, key = { it.key }, contentType = { it.contentType }) { entry ->
            when (entry) {
                is ContactListEntry.Header -> ListSectionHeader(entry.letter.toString())
                is ContactListEntry.Person -> {
                    val c = entry.user
                    val isOnline = c.id in online
                    val district = userDistricts[c.id]
                    val status =
                        if (isOnline) {
                            "в сети"
                        } else {
                            presence[c.id]?.let { lastSeenText(it, now) }
                                ?: c.description?.takeIf { it.isNotBlank() }
                        }
                    Row(
                        Modifier.fillMaxWidth().clickableRow { onOpenUser(c.id) }.padding(horizontal = Spacing.l, vertical = Spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(c.name, c.avatarUrl, CHAT_AVATAR, online = isOnline)
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (district != null || status != null) {
                                Spacer(Modifier.height(Spacing.xs))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (district != null) {
                                        DistrictBadge(district)
                                        if (status != null) Spacer(Modifier.width(Spacing.s))
                                    }
                                    if (status != null) {
                                        Text(
                                            status,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (isOnline) cs.primary else cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (entries.isEmpty()) {
            item(key = "none", contentType = "empty") {
                Text(
                    "Никого не нашлось",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(Spacing.xxl),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Contacts-tab "+" menu matching the web client's Contacts action menu. */
@Composable
internal fun ContactsActionsSheet(
    onAddContact: () -> Unit,
    onCreateGroup: () -> Unit,
    onCreateChannel: () -> Unit,
    onCreateGroupCall: () -> Unit,
    onSearchByPhone: () -> Unit,
    onInviteViaLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppSheet(onDismiss) {
        Column(Modifier.padding(bottom = Spacing.m)) {
            SheetAction(AppIcons.PersonAdd, "Добавить контакт", onClick = onAddContact)
            SheetAction(AppIcons.GroupAdd, "Создать группу", onClick = onCreateGroup)
            SheetAction(AppIcons.Channel, "Создать канал", onClick = onCreateChannel)
            SheetAction(AppIcons.Call, "Создать групповой звонок", onClick = onCreateGroupCall)
            SheetAction(AppIcons.Search, "Найти по номеру", onClick = onSearchByPhone)
            SheetAction(AppIcons.Link, "Пригласить по ссылке", onClick = onInviteViaLink)
        }
    }
}

@Composable
internal fun AddContactDialog(
    onAdd: (phone: String, firstName: String, lastName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var phone by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить контакт") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Номер телефона") },
                    placeholder = { Text("+7 999 123-45-67") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = firstName,
                    onValueChange = { firstName = it },
                    label = { Text("Имя") },
                    placeholder = { Text("Из профиля MAX") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = lastName,
                    onValueChange = { lastName = it },
                    label = { Text("Фамилия") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(phone, firstName, lastName) },
                enabled = phone.any { it.isDigit() },
            ) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun SearchByPhoneDialog(
    onSearch: (phone: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var phone by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Найти по номеру") },
        text = {
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("Номер телефона") },
                placeholder = { Text("+7 999 123-45-67") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSearch(phone) },
                enabled = phone.any { it.isDigit() },
            ) { Text("Найти") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun InviteViaLinkSheet(
    accountLink: String?,
    onCopyNotice: () -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val cs = MaterialTheme.colorScheme
    val fullLink =
        accountLink
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
    val shareTarget = fullLink ?: "Я на связи в MAX через Авенариус — открытый клиент без слежки: ${AppLinks.GITHUB}"
    AppSheet(onDismiss) {
        Column(Modifier.padding(bottom = Spacing.m)) {
            Text(
                "Пригласить по ссылке",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.xs),
            )
            Text(
                if (fullLink != null) {
                    "Отправьте ссылку собеседнику, чтобы он сразу открыл ваш профиль и написал вам в MAX."
                } else {
                    "Отправьте приглашение собеседнику, чтобы связаться в MAX."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.xs),
            )
            if (fullLink != null) {
                Surface(
                    shape = RoundedCornerShape(Radius.medium),
                    color = cs.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.s),
                ) {
                    Text(
                        fullLink,
                        style = MaterialTheme.typography.bodyLarge,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
                    )
                }
            }
            SheetAction(AppIcons.Copy, if (fullLink != null) "Скопировать ссылку" else "Скопировать приглашение") {
                clipboard.setText(AnnotatedString(shareTarget))
                onCopyNotice()
                onDismiss()
            }
            SheetAction(AppIcons.Share, if (fullLink != null) "Поделиться ссылкой" else "Поделиться приглашением") {
                shareText(shareTarget)
                onDismiss()
            }
        }
    }
}

/** "New chat / new group", as a sheet rising from the compose button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewChatSheet(
    initialTab: Int = 0,
    searchResults: List<SearchResult>,
    searching: Boolean,
    contacts: List<UserInfo>,
    myId: Long,
    onSearch: (String) -> Unit,
    onPickResult: (SearchResult) -> Unit,
    onPhone: (String) -> Unit,
    onCreateGroup: (name: String, memberIds: List<Long>, phones: List<String>, avatar: PickedMedia?) -> Unit,
    onCreateChannel: (name: String, description: String, avatar: PickedMedia?) -> Unit,
    onLoadDeviceContacts: (List<DeviceContact>) -> Unit,
    onDismiss: () -> Unit,
    userDistricts: Map<Long, String> = emptyMap(),
) {
    // Load the device address book (requests READ_CONTACTS) and feed it to the VM
    // so it can rank book contacts into the search results.
    val deviceContacts = rememberDeviceContacts()
    DisposableEffect(deviceContacts) {
        onLoadDeviceContacts(deviceContacts)
        onDispose {}
    }
    var tab by remember(initialTab) { mutableStateOf(initialTab) } // 0 = new chat, 1 = new group, 2 = new channel
    // --- New chat state ---
    var query by remember { mutableStateOf("") }
    val looksLikePhone = containsOnlyPhoneChars(query)
    LaunchedEffect(query, tab) {
        if (tab == 0 && !looksLikePhone && query.trim().length >= 2) {
            delay(350) // let typing settle before hitting the network
            onSearch(query)
        } else {
            onSearch("")
        }
    }
    // --- New group state ---
    var groupName by remember { mutableStateOf("") }
    var avatar by remember { mutableStateOf<PickedMedia?>(null) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var selectedPhones by remember { mutableStateOf(setOf<String>()) }
    val pickAvatar = rememberSingleImagePickLauncher { avatar = it }
    // --- New channel state (the photo is shared with the group tab) ---
    var channelName by remember { mutableStateOf("") }
    var channelAbout by remember { mutableStateOf("") }

    AppSheet(onDismiss) {
        Column(
            Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Text(
                when (tab) {
                    0 -> "Новый чат"
                    1 -> "Новая группа"
                    else -> "Каким будет новый канал?"
                },
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Spacing.s),
            )
            Segmented(listOf("Чат", "Группа", "Канал"), tab) { tab = it }
            if (tab == 0) {
                NewChatTab(query, searching, searchResults, looksLikePhone, { query = it }, onPickResult)
                if (looksLikePhone) {
                    Button(
                        onClick = { onPhone(query) },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text("Открыть по номеру", maxLines = 1) }
                }
            } else if (tab == 2) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    PhotoPicker(avatar, null, channelName, 64.dp, pickAvatar)
                    Text(
                        "Добавьте фото, чтобы канал узнавали с первого взгляда",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PillTextField(
                    channelName,
                    { channelName = it },
                    "Название канала",
                    Modifier.fillMaxWidth(),
                    leading = null,
                    capitalize = true,
                )
                OutlinedTextField(
                    value = channelAbout,
                    onValueChange = { channelAbout = it.take(CHAT_DESCRIPTION_MAX) },
                    label = { Text("Описание") },
                    supportingText = { Text("${channelAbout.length} / $CHAT_DESCRIPTION_MAX") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onCreateChannel(channelName, channelAbout, avatar) },
                    enabled = channelName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Создать канал", maxLines = 1) }
            } else {
                NewGroupTab(
                    groupName = groupName,
                    onName = { groupName = it },
                    avatar = avatar,
                    onPickAvatar = pickAvatar,
                    contacts = contacts.filter { it.id != myId },
                    deviceContacts = deviceContacts,
                    selectedIds = selected,
                    selectedPhones = selectedPhones,
                    onToggleId = { id, on -> selected = if (on) selected + id else selected - id },
                    onTogglePhone = { p, on -> selectedPhones = if (on) selectedPhones + p else selectedPhones - p },
                    userDistricts = userDistricts,
                )
                Button(
                    onClick = { onCreateGroup(groupName, selected.toList(), selectedPhones.toList(), avatar) },
                    enabled = groupName.isNotBlank() && (selected.isNotEmpty() || selectedPhones.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Создать группу", maxLines = 1) }
            }
        }
    }
}

@Composable
private fun NewChatTab(
    query: String,
    searching: Boolean,
    searchResults: List<SearchResult>,
    looksLikePhone: Boolean,
    onQuery: (String) -> Unit,
    onPickResult: (SearchResult) -> Unit,
) {
    Column {
        PillTextField(query, onQuery, "Имя или номер телефона", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        if (!looksLikePhone) {
            if (searching) {
                Box(Modifier.fillMaxWidth().padding(Spacing.s), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
            if (searchResults.isEmpty() && !searching) {
                Text(
                    if (query.trim().length <
                        2
                    ) {
                        "Введите имя, чтобы найти человека или канал, либо номер телефона"
                    } else {
                        "Никого не нашлось"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.m),
                )
            }
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(searchResults, key = { it.chatId }, contentType = { "search" }) { result ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.medium))
                            .clickableRow { onPickResult(result) }
                            .padding(vertical = Spacing.s, horizontal = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(result.title, result.avatarUrl, 44.dp)
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(result.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            result.subtitle?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewGroupTab(
    groupName: String,
    onName: (String) -> Unit,
    avatar: PickedMedia?,
    onPickAvatar: () -> Unit,
    contacts: List<UserInfo>,
    deviceContacts: List<DeviceContact>,
    selectedIds: Set<Long>,
    selectedPhones: Set<String>,
    onToggleId: (Long, Boolean) -> Unit,
    onTogglePhone: (String, Boolean) -> Unit,
    userDistricts: Map<Long, String> = emptyMap(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PhotoPicker(
                picked = avatar,
                currentUrl = null,
                name = groupName,
                size = 48.dp,
                onPick = onPickAvatar,
            )
            Spacer(Modifier.width(Spacing.m))
            PillTextField(groupName, onName, "Название группы", Modifier.weight(1f), leading = null, capitalize = true)
        }
        MemberPickerList(
            contacts = contacts,
            deviceContacts = deviceContacts,
            selectedIds = selectedIds,
            selectedPhones = selectedPhones,
            searchPlaceholder = "Участники: ${selectedIds.size + selectedPhones.size} · поиск",
            maxListHeight = 260.dp,
            onToggleId = onToggleId,
            onTogglePhone = onTogglePhone,
            userDistricts = userDistricts,
        )
    }
}

internal data class FilteredPickableContacts(
    val serverContacts: List<UserInfo>,
    val bookContacts: List<DeviceContact>,
) {
    val isEmpty: Boolean get() = serverContacts.isEmpty() && bookContacts.isEmpty()
}

/**
 * Filters [contacts] and [deviceContacts] by [query], excluding device address-book
 * entries whose case-insensitive name already exists in [contacts] and deduplicating
 * remaining address-book entries by phone number.
 */
internal fun filterPickableContacts(
    contacts: List<UserInfo>,
    deviceContacts: List<DeviceContact>,
    query: String,
    userDistricts: Map<Long, String> = emptyMap(),
): FilteredPickableContacts {
    val serverNames = contacts.map { it.name.lowercase() }.toSet()
    val book = deviceContacts.filter { it.name.lowercase() !in serverNames }.distinctBy { it.phone }
    val q = query.trim()
    val shownServer =
        if (q.isEmpty()) {
            contacts
        } else {
            contacts.filter {
                it.name.contains(q, ignoreCase = true) ||
                    userDistricts[it.id]?.contains(q, ignoreCase = true) == true
            }
        }
    val shownBook = if (q.isEmpty()) book else book.filter { it.name.contains(q, ignoreCase = true) }
    return FilteredPickableContacts(shownServer, shownBook)
}

/** Shared searchable contact + device address-book member picker list. */
@Composable
internal fun MemberPickerList(
    contacts: List<UserInfo>,
    deviceContacts: List<DeviceContact>,
    selectedIds: Set<Long>,
    selectedPhones: Set<String>,
    searchPlaceholder: String,
    maxListHeight: Dp,
    onToggleId: (Long, Boolean) -> Unit,
    onTogglePhone: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    showEmptyText: Boolean = false,
    userDistricts: Map<Long, String> = emptyMap(),
) {
    var filter by remember { mutableStateOf("") }
    val filtered =
        remember(contacts, deviceContacts, filter, userDistricts) {
            filterPickableContacts(contacts, deviceContacts, filter, userDistricts)
        }
    val currentSelectedIds = rememberUpdatedState(selectedIds)
    val currentSelectedPhones = rememberUpdatedState(selectedPhones)
    PillTextField(filter, { filter = it }, searchPlaceholder, Modifier.fillMaxWidth())
    if (showEmptyText && filtered.isEmpty) {
        Text("Ничего не найдено", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(Spacing.s))
    } else {
        LazyColumn(modifier.heightIn(max = maxListHeight)) {
            items(filtered.serverContacts, key = { "u${it.id}" }, contentType = { "person" }) { c ->
                PickPersonRow(
                    name = c.name,
                    avatarUrl = c.avatarUrl,
                    subtitle = userDistricts[c.id],
                    checkedProvider = { c.id in currentSelectedIds.value },
                ) { on -> onToggleId(c.id, on) }
            }
            items(filtered.bookContacts, key = { "p${it.phone}" }, contentType = { "person" }) { c ->
                PickPersonRow(
                    name = c.name,
                    avatarUrl = null,
                    subtitle = c.phone,
                    checkedProvider = { c.phone in currentSelectedPhones.value },
                ) { on -> onTogglePhone(c.phone, on) }
            }
        }
    }
}

/** A checkable person row (server contact or address-book entry with a phone subtitle). */
@Composable
internal fun PickPersonRow(
    name: String,
    avatarUrl: String?,
    subtitle: String?,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.medium))
            .toggleable(value = checked, onValueChange = onToggle)
            .padding(vertical = Spacing.s, horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, avatarUrl, 44.dp)
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.width(Spacing.m))
        SelectionCircle(checked = checked)
    }
}

/** Overload of [PickPersonRow] that defers selection state reads inside the row scope. */
@Composable
internal fun PickPersonRow(
    name: String,
    avatarUrl: String?,
    subtitle: String?,
    checkedProvider: () -> Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val checked by remember(checkedProvider) { derivedStateOf(checkedProvider) }
    PickPersonRow(
        name = name,
        avatarUrl = avatarUrl,
        subtitle = subtitle,
        checked = checked,
        onToggle = onToggle,
    )
}
