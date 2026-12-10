package com.avenarius.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.Chat
import com.avenarius.app.model.UserInfo
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppState
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.CenteredSpinner
import com.avenarius.app.ui.components.ConfirmAlertDialog
import com.avenarius.app.ui.components.DistrictBadge
import com.avenarius.app.ui.components.clickableRow
import com.avenarius.app.ui.plural
import com.avenarius.app.ui.rememberDeviceContacts
import com.avenarius.app.ui.resolveKnownUserDistricts
import com.avenarius.app.ui.shareText
import com.avenarius.app.ui.theme.Spacing

/** A group's or channel's info page: the shared [InfoPage] with the members as a first tab. */
@Composable
internal fun GroupScreen(
    state: AppState,
    vm: AppViewModel,
) {
    val group = state.viewingGroup
    if (group == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { CenteredSpinner() }
        return
    }
    val myId = state.account?.userId ?: -1L
    val clipboard = LocalClipboardManager.current
    var showAddDialog by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) ClearHistoryDialog({ vm.clearHistory(group) }) { confirmClear = false }
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        EditChatSheet(
            chat = group,
            onSave = { opened, title, description, avatar, options ->
                editing = false
                vm.editChat(group, title, description, avatar, options, opened)
            },
            onRevokeLink = { vm.revokeChatLink(group) },
        ) { editing = false }
    }
    val adminIdSet = remember(group.adminIds) { group.adminIds.toSet() }
    val amManager = myId == group.ownerId || myId in adminIdSet
    val userDistricts =
        remember(state.spreadsheet, state.contactsList, state.groupMembers, state.groupMemberList, myId) {
            state.resolveKnownUserDistricts()
        }
    if (showAddDialog) {
        val addableContacts =
            remember(state.contactsList, group.memberIds, myId) {
                val existingMembers = group.memberIds.toSet()
                state.contactsList.filter { it.id !in existingMembers && it.id != myId }
            }
        AddMembersDialog(
            contacts = addableContacts,
            userDistricts = userDistricts,
            onDismiss = { showAddDialog = false },
            onConfirm = { ids, phones ->
                showAddDialog = false
                vm.addMembersToGroup(ids, phones)
            },
        )
    }
    if (confirmLeave) {
        ConfirmAlertDialog(
            onDismiss = { confirmLeave = false },
            title = if (group.isChannel) "Отписаться от канала?" else "Выйти из группы?",
            text = "«${group.title}» пропадёт из списка чатов.",
            confirmLabel = if (group.isChannel) "Отписаться" else "Выйти",
            onConfirm = { vm.leaveGroup(group) },
            danger = true,
        )
    }
    val link = group.link
    val menu =
        listOfNotNull(
            InfoAction(AppIcons.Edit, "Изменить") { editing = true }.takeIf { amManager },
            *linkInfoActions(
                link = link,
                onCopy = {
                    clipboard.setText(AnnotatedString(it))
                    vm.showNotice("Ссылка скопирована")
                },
            ).toTypedArray(),
            InfoAction(AppIcons.Clean, "Стереть переписку", danger = true) { confirmClear = true }.takeIf { !group.isChannel },
            InfoAction(AppIcons.Logout, if (group.isChannel) "Отписаться" else "Выйти из группы", danger = true) { confirmLeave = true },
        )
    val mute =
        InfoAction(if (group.muted) AppIcons.Muted else AppIcons.Unmuted, if (group.muted) "Без звука" else "Звук") { vm.toggleMute(group) }
    val find = InfoAction(AppIcons.Search, "Найти") { vm.searchInChat(group) }
    val actions =
        if (group.isChannel) {
            listOfNotNull(mute, find, link?.let { InfoAction(AppIcons.Share, "Поделиться") { shareText(it) } })
        } else {
            listOfNotNull(mute, find, InfoAction(AppIcons.PersonAdd, "Добавить") { showAddDialog = true }.takeIf { group.canAddMembers })
        }
    InfoPage(
        state = state,
        vm = vm,
        chatId = group.id,
        title = group.title,
        avatarUrl = group.avatarUrl,
        official = group.official,
        status = participantsLabel(group.participantsCount, group.isChannel),
        onBack = vm::closeGroup,
        actions = actions,
        menu = menu,
        moreTile = true,
        facts =
            listOfNotNull(
                link?.let { InfoFact(it.removePrefix("https://"), "Ссылка") },
                group.description?.let { InfoFact(it, "Описание", rich = true) },
            ),
        // A channel's subscriber list only matters to whoever runs it.
        extraTab =
            InfoTab(if (group.isChannel) "Подписчики" else "Участники") {
                if (state.groupMembersLoading && state.groupMemberList.isEmpty()) {
                    item(
                        key = "members-loading",
                        contentType = "spinner",
                    ) { Box(Modifier.fillMaxWidth().padding(Spacing.xl), contentAlignment = Alignment.Center) { CenteredSpinner() } }
                }
                items(state.groupMemberList, key = { "u${it.id}" }, contentType = { "member" }) { member ->
                    // Managers can act on others (not the owner, not themselves).
                    MemberRow(
                        member = member,
                        district = userDistricts[member.id],
                        role = roleLabel(member.id, group),
                        isAdmin = member.id in group.adminIds,
                        online = member.id in state.onlineUsers,
                        manageable = amManager && member.id != myId && member.id != group.ownerId,
                        onOpenProfile = { vm.openUser(member.id) },
                        onRemove = { vm.removeGroupMember(member.id) },
                        onSetAdmin = { admin -> vm.setGroupAdmin(member.id, admin) },
                    )
                }
            }.takeIf { !group.isChannel || amManager },
    )
}

@Composable
private fun MemberRow(
    member: UserInfo,
    district: String?,
    role: String?,
    isAdmin: Boolean,
    online: Boolean,
    manageable: Boolean,
    onOpenProfile: () -> Unit,
    onRemove: () -> Unit,
    onSetAdmin: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    if (confirmRemove) {
        ConfirmAlertDialog(
            onDismiss = { confirmRemove = false },
            title = "Исключить участника?",
            text = "${member.name} будет удалён(а) из группы.",
            confirmLabel = "Исключить",
            onConfirm = onRemove,
            danger = true,
        )
    }

    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clickableRow { if (manageable) menuOpen = true else onOpenProfile() }
                .padding(horizontal = Spacing.l, vertical = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(member.name, member.avatarUrl, 44.dp, online = online)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(
                    member.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (district != null) {
                    Spacer(Modifier.height(Spacing.xs))
                    DistrictBadge(district)
                }
            }
            if (role != null) {
                Spacer(Modifier.width(Spacing.s))
                Text(
                    role,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    maxLines = 1,
                )
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("Открыть профиль") },
                leadingIcon = { Icon(AppIcons.Person, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onOpenProfile()
                },
            )
            DropdownMenuItem(
                text = { Text(if (isAdmin) "Снять роль администратора" else "Назначить администратором") },
                leadingIcon = { Icon(AppIcons.Shield, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onSetAdmin(!isAdmin)
                },
            )
            DropdownMenuItem(
                text = { Text("Исключить из группы", color = cs.error) },
                leadingIcon = { Icon(AppIcons.Delete, contentDescription = null, tint = cs.error) },
                onClick = {
                    menuOpen = false
                    confirmRemove = true
                },
            )
        }
    }
}

@Composable
private fun AddMembersDialog(
    contacts: List<UserInfo>,
    userDistricts: Map<Long, String>,
    onDismiss: () -> Unit,
    onConfirm: (userIds: List<Long>, phones: List<String>) -> Unit,
) {
    // Address book, so we can add people not in our Max contacts (resolved by phone
    // on confirm — only the few selected, so no bulk lookup).
    val device = rememberDeviceContacts()
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var selectedPhones by remember { mutableStateOf(setOf<String>()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить участников") },
        text = {
            Column {
                MemberPickerList(
                    contacts = contacts,
                    deviceContacts = device,
                    selectedIds = selectedIds,
                    selectedPhones = selectedPhones,
                    searchPlaceholder = "Поиск по имени",
                    maxListHeight = 320.dp,
                    onToggleId = { id, on -> selectedIds = if (on) selectedIds + id else selectedIds - id },
                    onTogglePhone = { p, on -> selectedPhones = if (on) selectedPhones + p else selectedPhones - p },
                    modifier = Modifier.weight(1f, fill = false).padding(top = Spacing.s),
                    showEmptyText = true,
                    userDistricts = userDistricts,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(selectedIds.toList(), selectedPhones.toList()) },
                enabled = selectedIds.isNotEmpty() || selectedPhones.isNotEmpty(),
            ) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

private fun roleLabel(
    userId: Long,
    group: Chat,
): String? =
    when {
        userId == group.ownerId -> "Владелец"
        userId in group.adminIds -> "Админ"
        else -> null
    }

/** "243 783 участника" (or "подписчика" for a [channel]), digits grouped by thousands. */
internal fun participantsLabel(
    count: Int,
    channel: Boolean = false,
): String {
    val word =
        if (channel) {
            plural(
                count,
                "подписчик",
                "подписчика",
                "подписчиков",
            )
        } else {
            plural(count, "участник", "участника", "участников")
        }
    // Non-breaking spaces, so the number never wraps mid-way.
    val digits =
        count
            .toString()
            .reversed()
            .chunked(3)
            .joinToString(" ")
            .reversed()
    return "$digits $word"
}
