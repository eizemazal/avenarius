package com.avenarius.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.avenarius.app.model.Chat
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppState
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.components.CenteredSpinner
import com.avenarius.app.ui.components.ConfirmAlertDialog
import com.avenarius.app.ui.formatDate
import com.avenarius.app.ui.lastSeenText
import com.avenarius.app.ui.nowMillis
import com.avenarius.app.ui.theme.Spacing

/** A user's info page; for our own profile its tabs show «Избранное» (chat 0). */
@Composable
internal fun UserScreen(
    state: AppState,
    vm: AppViewModel,
) {
    val user = state.viewingUser
    if (user == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            CenteredSpinner()
            SubPageBar("", vm::closeUser)
        }
        return
    }
    val myId = state.account?.userId ?: -1L
    val isMe = user.id == myId
    // Renaming or removing only makes sense for someone on our contact list.
    val isContact = !isMe && user.id in state.contacts
    // The dialog with them (myId xor theirs); for ourselves that is 0, the saved messages.
    val dialogId = myId xor user.id
    val dialog =
        remember(state.chats, dialogId, user.name) {
            state.chats.firstOrNull { it.id == dialogId } ?: Chat(dialogId, user.name, null, 0, isDialog = true)
        }
    val online = !isMe && user.id in state.onlineUsers
    val clipboard = LocalClipboardManager.current
    val fullLink =
        user.link
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
    var confirmBlock by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    if (adding) {
        ContactNameDialog(
            user = user,
            title = "Добавить контакт",
            confirmLabel = "Добавить",
            onConfirm = { first, last -> vm.addUserToContacts(user, first, last) },
            onDismiss = { adding = false },
        )
    }
    if (renaming) {
        ContactNameDialog(
            user = user,
            title = "Изменить контакт",
            confirmLabel = "Сохранить",
            onConfirm = { first, last -> vm.renameContact(user, first, last) },
            onDismiss = { renaming = false },
        )
    }
    if (confirmRemove) {
        ConfirmAlertDialog(
            onDismiss = { confirmRemove = false },
            title = "Удалить контакт?",
            text = "${user.name} пропадёт из ваших контактов. Переписка останется.",
            confirmLabel = "Удалить",
            onConfirm = { vm.removeContact(user) },
            danger = true,
        )
    }
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) ClearHistoryDialog({ vm.clearHistory(dialog) }) { confirmClear = false }
    if (confirmBlock) {
        ConfirmAlertDialog(
            onDismiss = { confirmBlock = false },
            title = if (user.blocked) "Разблокировать пользователя?" else "Заблокировать пользователя?",
            text =
                if (user.blocked) {
                    "${user.name} снова сможет писать вам, звонить и добавлять в чаты."
                } else {
                    "${user.name} не сможет писать вам, звонить и добавлять в чаты."
                },
            confirmLabel = if (user.blocked) "Разблокировать" else "Заблокировать",
            onConfirm = { vm.setBlocked(user, !user.blocked) },
            danger = !user.blocked,
        )
    }
    val actions =
        if (isMe) {
            listOf(
                InfoAction(AppIcons.Edit, "Изменить", onClick = vm::openEditProfile),
                InfoAction(AppIcons.Bookmark, "Избранное", onClick = vm::openSavedMessages),
            )
        } else {
            listOfNotNull(
                InfoAction(AppIcons.ChatsSelected, "Написать") { vm.openDialogWith(user) },
                InfoAction(AppIcons.PersonAdd, "В контакты") { adding = true }.takeIf { !isContact },
                InfoAction(if (dialog.muted) AppIcons.Muted else AppIcons.Unmuted, if (dialog.muted) "Без звука" else "Звук") {
                    vm.toggleMute(dialog)
                },
                InfoAction(AppIcons.Call, "Позвонить") { vm.startCall(user.id, false) }.takeIf { !state.demoMode },
                InfoAction(AppIcons.Video, "Видео") { vm.startCall(user.id, true) }.takeIf { !state.demoMode },
            )
        }
    val district =
        remember(state.spreadsheet, user, isMe) {
            if (isMe) null else state.spreadsheet?.resolveUserDistrict(user)
        }
    val rawStatus =
        when {
            isMe -> "это вы"
            online -> "в сети"
            else -> state.presence[user.id]?.let { lastSeenText(it, nowMillis()) }
        }
    val headerStatus =
        when {
            district != null && rawStatus != null -> "$district · $rawStatus"
            district != null -> district
            else -> rawStatus
        }
    InfoPage(
        state = state,
        vm = vm,
        chatId = dialogId,
        title = user.name,
        avatarUrl = user.avatarUrl,
        status = headerStatus,
        online = online,
        onBack = vm::closeUser,
        actions = actions,
        menu =
            listOfNotNull(
                InfoAction(AppIcons.PersonAdd, "Добавить в контакты") { adding = true }.takeIf { !isMe && !isContact },
                InfoAction(AppIcons.Edit, "Изменить контакт") { renaming = true }.takeIf { isContact },
                InfoAction(
                    AppIcons.Delete,
                    "Удалить контакт",
                    danger = true,
                ) { confirmRemove = true }.takeIf { isContact },
                *linkInfoActions(
                    link = fullLink,
                    onCopy = {
                        clipboard.setText(AnnotatedString(it))
                        vm.showNotice("Ссылка скопирована")
                    },
                ).toTypedArray(),
                // Only for a dialog we know: clearing needs its last event time.
                InfoAction(AppIcons.Clean, "Стереть переписку", danger = true) { confirmClear = true }
                    .takeIf { !isMe && state.chats.any { it.id == dialogId && it.lastEventTime > 0 } },
                InfoAction(AppIcons.Block, if (user.blocked) "Разблокировать" else "Заблокировать", danger = !user.blocked) {
                    confirmBlock = true
                }.takeIf { !isMe },
            ),
        facts =
            listOfNotNull(
                district?.let { InfoFact(it, "Район") },
                user.phone?.let { InfoFact("+$it", "Телефон") },
                user.link?.let { InfoFact(it, "Ссылка") },
                user.description?.takeIf { it.isNotBlank() }?.let { InfoFact(it, "О себе", rich = true) },
                user.registrationTime?.takeIf { it > 0 }?.let { InfoFact(formatDate(it), "В MAX с") },
                InfoFact(user.id.toString(), "ID"),
            ),
    )
}

@Composable
internal fun ContactNameDialog(
    user: com.avenarius.app.model.UserInfo,
    title: String,
    confirmLabel: String,
    onConfirm: (first: String, last: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var first by remember(user.id, user.firstName, user.name) {
        mutableStateOf(user.firstName ?: user.name.substringBefore(' '))
    }
    // A known first name with no last name means none: the full name must not be split again.
    var last by remember(user.id, user.firstName, user.lastName, user.name) {
        mutableStateOf(user.lastName ?: if (user.firstName != null) "" else user.name.substringAfter(' ', ""))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(first, { first = it }, label = { Text("Имя") }, singleLine = true)
                OutlinedTextField(last, { last = it }, label = { Text("Фамилия") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm(first, last)
                },
                enabled = first.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
