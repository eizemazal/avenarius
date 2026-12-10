package com.avenarius.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.SpreadsheetMatch
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Chat
import com.avenarius.app.model.Message
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.canPinMessages
import com.avenarius.app.model.previewLabel
import com.avenarius.app.model.toggled
import com.avenarius.app.net.Presence
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.VoiceRecording
import com.avenarius.app.ui.components.AppSheet
import com.avenarius.app.ui.components.ConfirmAlertDialog
import com.avenarius.app.ui.components.EmojiPickerPanel
import com.avenarius.app.ui.components.LinkedText
import com.avenarius.app.ui.components.SheetAction
import com.avenarius.app.ui.components.deletePreviousEmojiOrChar
import com.avenarius.app.ui.components.insertEmojiAtSelection
import com.avenarius.app.ui.lastSeenText
import com.avenarius.app.ui.nowMillis
import com.avenarius.app.ui.plural
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.ui.voiceRecordingSupported

@Composable
internal fun ChatTopBarSection(
    chat: Chat?,
    messages: List<Message>,
    isDialog: Boolean,
    isSaved: Boolean,
    isService: Boolean,
    otherUserId: Long?,
    headingAvatar: String?,
    onlineUsers: Set<Long>,
    presence: Map<Long, Presence>,
    peerDistrict: String? = null,
    connecting: String?,
    typingText: String?,
    contacts: Map<Long, String>,
    contactIds: Set<Long>,
    selecting: Boolean,
    selected: Set<String>,
    onClearSelection: () -> Unit,
    onSetDeleteTargets: (List<Message>) -> Unit,
    onForwardMany: (List<Message>) -> Unit,
    clipboard: ClipboardManager,
    searchOpen: Boolean,
    searchQuery: String,
    matchesCount: Int,
    matchesLastIndex: Int,
    searchPos: Int,
    loadingOlder: Boolean,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onStepOlder: () -> Unit,
    onStepNewer: () -> Unit,
    onBack: () -> Unit,
    onOpenGroup: () -> Unit,
    onOpenUser: (Long) -> Unit,
    onStartCall: (Long, Boolean) -> Unit,
    onToggleMute: () -> Unit,
    onAddContactPrompt: (AddContactPrompt) -> Unit,
    spreadsheet: SpreadsheetSnapshot?,
    spreadsheetUrl: String,
    spreadsheetMatches: List<SpreadsheetMatch>,
    hideSpreadsheetBar: Boolean,
    onShowSpreadsheet: () -> Unit,
    onHideSpreadsheetBar: () -> Unit,
    onConfirmClear: () -> Unit,
    onConfirmAction: () -> Unit,
    jumpTo: (String) -> Boolean,
    onShowPinned: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    val onHeaderClick: (() -> Unit)? =
        when {
            isSaved -> null
            !isDialog -> onOpenGroup
            otherUserId != null -> {
                { onOpenUser(otherUserId) }
            }
            else -> null
        }
    Surface(color = cs.surfaceContainer) {
        Column {
            if (selecting) {
                val picked = remember(messages, selected) { messages.filter { it.id in selected } }
                val hasCopyableText = remember(picked) { picked.any { it.text.isNotBlank() } }
                SelectionBar(
                    count = selected.size,
                    onClose = onClearSelection,
                    onCopy =
                        {
                            clipboard.setText(AnnotatedString(picked.joinToString("\n\n") { it.text }.trim()))
                            onClearSelection()
                        }.takeIf { hasCopyableText },
                    onForward = {
                        onForwardMany(picked)
                        onClearSelection()
                    },
                    onDelete = { onSetDeleteTargets(picked) },
                )
            } else if (searchOpen) {
                ChatSearchBar(
                    query = searchQuery,
                    onQuery = onSearchQueryChange,
                    position = if (matchesCount == 0) null else "${searchPos + 1} из $matchesCount",
                    nothingFound = matchesCount == 0 && searchQuery.trim().length >= 2,
                    loading = loadingOlder,
                    onOlder = onStepOlder,
                    onNewer = onStepNewer,
                    onClose = onCloseSearch,
                )
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(64.dp)
                        .padding(horizontal = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(AppIcons.Back, contentDescription = "Назад") }
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(Radius.medium))
                            .then(if (onHeaderClick != null) Modifier.clickable(onClick = onHeaderClick) else Modifier)
                            .padding(Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ChatAvatar(
                            isSavedMessages = isSaved,
                            title = chat?.title ?: "Чат",
                            avatarUrl = headingAvatar,
                            size = 40.dp,
                            online = otherUserId != null && otherUserId in onlineUsers,
                        )
                        Spacer(Modifier.width(Spacing.m))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    chat?.title ?: "Чат",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (chat?.official == true) {
                                    Spacer(Modifier.width(Spacing.xs))
                                    Icon(
                                        AppIcons.Verified,
                                        contentDescription = "Официальный",
                                        tint = cs.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            val partnerOnline = !isSaved && otherUserId != null && otherUserId in onlineUsers
                            val active = connecting == null && (typingText != null || partnerOnline)
                            val lastSeen =
                                otherUserId?.takeIf { !isSaved && !isService }?.let { presence[it] }?.let {
                                    lastSeenText(it, nowMillis())
                                }
                            val members =
                                chat?.takeIf { !isDialog && it.participantsCount > 0 }?.let {
                                    participantsLabel(it.participantsCount, it.isChannel)
                                }
                            val status =
                                connecting?.lowercase()
                                    ?: typingText
                                    ?: when {
                                        isSaved -> "заметки для себя"
                                        partnerOnline -> "в сети"
                                        else -> lastSeen ?: members
                                    }
                            val subtitle =
                                when {
                                    connecting != null || isSaved || !isDialog || peerDistrict == null -> status
                                    status != null -> "$peerDistrict · $status"
                                    else -> peerDistrict
                                }
                            if (subtitle != null) {
                                Text(
                                    subtitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) cs.primary else cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (isDialog && !isSaved && !isService && otherUserId != null && otherUserId >= 0) {
                        IconButton(onClick = { onStartCall(otherUserId, false) }) {
                            Icon(AppIcons.Call, contentDescription = "Аудиозвонок")
                        }
                        IconButton(onClick = { onStartCall(otherUserId, true) }) {
                            Icon(AppIcons.Video, contentDescription = "Видеозвонок")
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(AppIcons.More, contentDescription = "Меню")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (
                                isDialog &&
                                !isSaved &&
                                !isService &&
                                otherUserId != null &&
                                otherUserId >= 0 &&
                                otherUserId !in contactIds
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Добавить в контакты") },
                                    leadingIcon = { Icon(AppIcons.PersonAdd, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        val initialName = contacts[otherUserId] ?: chat?.title.orEmpty()
                                        onAddContactPrompt(
                                            AddContactPrompt(
                                                userId = otherUserId,
                                                initialName = initialName,
                                            ),
                                        )
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Поиск") },
                                leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onOpenSearch()
                                },
                            )
                            if (spreadsheet != null || spreadsheetUrl.isNotBlank()) {
                                val label =
                                    if (spreadsheetMatches.isNotEmpty()) {
                                        "Таблица данных (${spreadsheetMatches.size})"
                                    } else {
                                        "Таблица данных"
                                    }
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    leadingIcon = { Icon(AppIcons.Document, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        onShowSpreadsheet()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (chat?.muted == true) "Включить уведомления" else "Отключить уведомления") },
                                leadingIcon = {
                                    Icon(
                                        if (chat?.muted == true) AppIcons.Unmuted else AppIcons.Muted,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    onToggleMute()
                                },
                            )
                            if (chat?.isChannel != true) {
                                DropdownMenuItem(
                                    text = { Text("Стереть переписку", color = cs.error) },
                                    leadingIcon = { Icon(AppIcons.Clean, contentDescription = null, tint = cs.error) },
                                    onClick = {
                                        menuOpen = false
                                        onConfirmClear()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (isDialog) "Удалить чат" else "Выйти из группы", color = cs.error) },
                                leadingIcon = {
                                    Icon(
                                        if (isDialog) AppIcons.Delete else AppIcons.Logout,
                                        contentDescription = null,
                                        tint = cs.error,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    onConfirmAction()
                                },
                            )
                        }
                    }
                }
            }
            chat?.pinnedMessage?.takeIf { !selecting && !searchOpen }?.let { pinned ->
                PinnedBar(pinned) { if (pinned.id?.let(jumpTo) != true) onShowPinned() }
            }
            if (spreadsheetMatches.isNotEmpty() && !hideSpreadsheetBar && !selecting && !searchOpen) {
                SpreadsheetContextBar(
                    matches = spreadsheetMatches,
                    onClick = onShowSpreadsheet,
                    onDismiss = onHideSpreadsheetBar,
                )
            }
        }
    }
}

@Composable
internal fun ChatComposerSection(
    chat: Chat?,
    myId: Long,
    contacts: Map<Long, String>,
    fieldState: MutableState<TextFieldValue>,
    draftSpansState: MutableState<List<TextSpan>>,
    editing: Message?,
    replyingTo: Message?,
    pending: List<PickedMedia>,
    sendingAttachment: Boolean,
    sendOnEnter: Boolean,
    emojiOpen: Boolean,
    recording: Boolean,
    recentEmojis: List<String>,
    composerFocus: FocusRequester,
    composerInteractions: MutableInteractionSource,
    recorder: VoiceRecording,
    recordVideoNote: () -> Unit,
    onToggleMute: () -> Unit,
    onUpdateDraft: (TextFieldValue) -> Unit,
    onCancelEdit: () -> Unit,
    onCancelReply: () -> Unit,
    onRemovePending: (PickedMedia) -> Unit,
    onOpenAttachMenu: () -> Unit,
    onSetEmojiOpen: (Boolean) -> Unit,
    onSetRecording: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onOpenStickerPanel: () -> Unit,
    onEmojiUsed: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val field = fieldState.value
    val draftSpans = draftSpansState.value

    Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()) {
        if (chat != null && !chat.canWrite && chat.isDialog) return@Column
        if (chat != null && !chat.canWrite) {
            Text(
                when {
                    !chat.isChannel -> "Писать в этот чат могут только администраторы"
                    chat.muted -> "Включить уведомления"
                    else -> "Отключить уведомления"
                },
                style = MaterialTheme.typography.titleSmall,
                color = if (chat.isChannel) cs.primary else cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(Spacing.s)
                        .clip(CircleShape)
                        .background(incomingBubbleColor())
                        .then(if (chat.isChannel) Modifier.clickable(onClick = onToggleMute) else Modifier)
                        .padding(horizontal = Spacing.l, vertical = Spacing.l),
            )
            return@Column
        }

        val canSend = recording || ((field.text.isNotBlank() || pending.isNotEmpty()) && !sendingAttachment)
        val micMode = voiceRecordingSupported && !recording && !canSend && !sendingAttachment
        Row(
            Modifier.fillMaxWidth().padding(start = Spacing.s, end = Spacing.s, top = Spacing.xs, bottom = Spacing.s),
            verticalAlignment = Alignment.Bottom,
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = incomingBubbleColor(),
                modifier = Modifier.weight(1f),
            ) {
                Column {
                    if (editing != null) {
                        EditBanner(editing.text, onCancelEdit)
                    } else if (replyingTo != null) {
                        ReplyBanner(replyingTo, contacts, myId, onCancelReply)
                    }
                    if (pending.isNotEmpty()) {
                        StagedAttachments(pending, onRemove = onRemovePending)
                    }
                    Row(
                        Modifier.padding(Spacing.xs).heightIn(min = 44.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        if (recording) {
                            IconButton(
                                onClick = {
                                    onSetRecording(false)
                                    recorder.cancel()
                                },
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(
                                    AppIcons.Delete,
                                    contentDescription = "Отменить запись",
                                    tint = cs.error,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Row(
                                Modifier.weight(1f).height(44.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                            ) {
                                RecordingDot()
                                RecordingTimerText(color = cs.onSurface)
                                Text(
                                    "Идёт запись…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        } else {
                            val composerVisualTransformation = remember(draftSpans) { spansShown(draftSpans) }
                            IconButton(
                                onClick = {
                                    if (emojiOpen) {
                                        onSetEmojiOpen(false)
                                        composerFocus.requestFocus()
                                        keyboard?.show()
                                    } else {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onSetEmojiOpen(true)
                                    }
                                },
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(
                                    if (emojiOpen) AppIcons.Keyboard else AppIcons.Emoji,
                                    contentDescription = if (emojiOpen) "Клавиатура" else "Эмодзи",
                                    tint = if (emojiOpen) cs.primary else cs.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            IconButton(onClick = onOpenAttachMenu, modifier = Modifier.size(44.dp)) {
                                Icon(
                                    AppIcons.Attach,
                                    contentDescription = "Прикрепить",
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            BasicTextField(
                                value = field,
                                onValueChange = { v ->
                                    val old = field.text
                                    if (sendOnEnter &&
                                        v.text.length == old.length + 1 &&
                                        v.text.endsWith('\n') &&
                                        old.isNotBlank()
                                    ) {
                                        onSubmit()
                                        return@BasicTextField
                                    }
                                    onUpdateDraft(v)
                                },
                                interactionSource = composerInteractions,
                                visualTransformation = composerVisualTransformation,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .padding(horizontal = 2.dp)
                                        .focusRequester(composerFocus),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                                cursorBrush = SolidColor(cs.primary),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                maxLines = 6,
                                decorationBox = { inner ->
                                    Box(
                                        Modifier.heightIn(min = 44.dp).padding(vertical = Spacing.s),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        if (field.text.isEmpty()) {
                                            Text(
                                                if (pending.isNotEmpty()) "Подпись…" else "Сообщение",
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                            if (micMode) {
                                IconButton(onClick = { recordVideoNote() }, modifier = Modifier.size(44.dp)) {
                                    Icon(
                                        AppIcons.VideoNote,
                                        contentDescription = "Записать видеосообщение",
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.width(Spacing.m))
                            }
                        }
                    }
                    if (!field.selection.collapsed && editing == null && pending.isEmpty() && !recording) {
                        FormatBar { type ->
                            draftSpansState.value = draftSpans.toggled(type, field.selection.min, field.selection.length)
                        }
                    }
                }
            }
            Spacer(Modifier.width(Spacing.s))
            val enabled = micMode || canSend
            Box(
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(if (enabled) cs.primary else incomingBubbleColor())
                    .clickable(enabled = enabled) {
                        if (micMode) {
                            onSetEmojiOpen(false)
                            onSetRecording(true)
                            recorder.start()
                            return@clickable
                        }
                        if (recording) {
                            recorder.stop()
                            return@clickable
                        }
                        onSubmit()
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (sendingAttachment) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = cs.onSurfaceVariant)
                } else {
                    AnimatedContent(
                        targetState =
                            if (micMode) {
                                0
                            } else if (editing != null) {
                                2
                            } else {
                                1
                            },
                        transitionSpec = {
                            (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut())
                        },
                        label = "action",
                    ) { mode ->
                        Icon(
                            when (mode) {
                                0 -> AppIcons.Mic
                                2 -> AppIcons.Delivered
                                else -> AppIcons.Send
                            },
                            contentDescription =
                                when (mode) {
                                    0 -> "Записать голосовое сообщение"
                                    2 -> "Сохранить"
                                    else -> "Отправить"
                                },
                            tint = if (enabled) cs.onPrimary else cs.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
        if (emojiOpen && !recording) {
            if (editing == null) {
                TextButton(
                    onClick = onOpenStickerPanel,
                    modifier = Modifier.align(Alignment.End),
                ) { Text("Стикеры") }
            }
            EmojiPickerPanel(
                recentEmojis = recentEmojis,
                onSelectEmoji = { emoji ->
                    onUpdateDraft(insertEmojiAtSelection(fieldState.value, emoji))
                    onEmojiUsed(emoji)
                },
                onBackspace = { onUpdateDraft(deletePreviousEmojiOrChar(fieldState.value)) },
            )
        }
    }
}

@Composable
internal fun ChatOverlaysAndDialogs(
    chat: Chat?,
    messages: List<Message>,
    myId: Long,
    isDialog: Boolean,
    menuTarget: Message?,
    onDismissMenu: () -> Unit,
    onPinFromMenu: (Message, Boolean) -> Unit,
    readMarks: Map<Long, Long>,
    reactionsMenu: List<String>,
    onSelectMessage: (String) -> Unit,
    onReactFromMenu: (Message, String) -> Unit,
    onReplyFromMenu: (Message) -> Unit,
    onForwardFromMenu: (Message) -> Unit,
    onEditFromMenu: (Message) -> Unit,
    onDeleteFromMenu: (Message) -> Unit,
    onShowReadByFromMenu: (Message) -> Unit,
    onShowReactionsFromMenu: (Message) -> Unit,
    reactionsMessageId: String?,
    reactedBy: Map<String, List<Long>>?,
    readerInfo: (Long) -> UserInfo,
    onCloseReactions: () -> Unit,
    onOpenUser: (Long) -> Unit,
    readingMessageId: String?,
    readMarksLoading: Boolean,
    onCloseReadBy: () -> Unit,
    showPinned: Boolean,
    onDismissPinned: () -> Unit,
    onLinkClick: (String) -> Boolean,
    deleteTargets: List<Message>,
    onDismissDelete: () -> Unit,
    onConfirmDeleteMany: (List<Message>, Boolean) -> Unit,
    confirmAction: Boolean,
    onDismissConfirmAction: () -> Unit,
    onLeaveGroup: () -> Unit,
    onDeleteChat: () -> Unit,
) {
    menuTarget?.let { target ->
        MessageContextMenu(
            message = target,
            canEdit =
                target.senderId == myId &&
                    target.service == null &&
                    target.media.isEmpty() &&
                    target.files.isEmpty() &&
                    target.poll == null &&
                    target.voice == null &&
                    target.stickerUrl == null &&
                    target.location == null &&
                    target.contact == null &&
                    target.buttons.isEmpty() &&
                    target.pending.isEmpty(),
            isMine = target.senderId == myId,
            canShowReadBy = target.senderId == myId && !isDialog,
            pinned = target.id != null && target.id == chat?.pinnedMessage?.id,
            onPin =
                { pin: Boolean -> onPinFromMenu(target, pin) }
                    .takeIf { target.id != null && target.service == null && chat?.canPinMessages(myId) == true },
            readByCount = if (readMarks.isEmpty()) null else readMarks.count { it.value >= target.time },
            quick = reactionsMenu.ifEmpty { QuickReactions },
            onSelect = target.id?.let { id -> { onSelectMessage(id) } },
            onDismiss = onDismissMenu,
            onReact = { emoji -> onReactFromMenu(target, emoji) },
            onReply = { onReplyFromMenu(target) },
            onForward = { onForwardFromMenu(target) },
            onEdit = { onEditFromMenu(target) },
            onDelete = { onDeleteFromMenu(target) },
            onShowReadBy = { onShowReadByFromMenu(target) },
            onShowReactions =
                { onShowReactionsFromMenu(target) }
                    .takeIf { target.id != null && target.reactions.isNotEmpty() },
        )
    }

    if (reactionsMessageId != null) {
        ReactionsSheet(reactedBy, myId, readerInfo, onDismiss = onCloseReactions) {
            onCloseReactions()
            onOpenUser(it)
        }
    }

    val readingMessage =
        readingMessageId?.let { targetId ->
            remember(messages, targetId) { messages.firstOrNull { it.id == targetId } }
        }
    if (readingMessage != null) {
        val readers =
            remember(readMarks, readingMessage.time, readerInfo) {
                readMarks
                    .filterValues { it >= readingMessage.time }
                    .entries
                    .sortedByDescending { it.value }
                    .map { readerInfo(it.key) }
            }
        ReadBySheet(
            readers = readers,
            totalMembers = chat?.participantsCount ?: 0,
            loading = readMarksLoading,
            onDismiss = onCloseReadBy,
            onOpenUser = {
                onCloseReadBy()
                onOpenUser(it)
            },
        )
    }

    chat?.pinnedMessage?.takeIf { showPinned }?.let { pinned ->
        ConfirmAlertDialog(
            onDismiss = onDismissPinned,
            title = "Закреплённое сообщение",
            confirmLabel = "Закрыть",
            onConfirm = onDismissPinned,
            confirmColor = MaterialTheme.colorScheme.primary,
            content = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    LinkedText(
                        pinned.text.ifBlank { pinned.previewLabel() },
                        MaterialTheme.typography.bodyLarge,
                        MaterialTheme.colorScheme.onSurface,
                        onLinkClick,
                        spans = pinned.spans,
                    )
                }
            },
        )
    }

    if (deleteTargets.isNotEmpty()) {
        val targets = deleteTargets
        AppSheet(onDismiss = onDismissDelete) {
            Text(
                if (targets.size == 1) {
                    "Удалить сообщение?"
                } else {
                    "Удалить ${targets.size} ${plural(targets.size, "сообщение", "сообщения", "сообщений")}?"
                },
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = Spacing.xl, end = Spacing.xl, bottom = Spacing.s),
            )
            if (targets.all { it.senderId == myId }) {
                SheetAction(AppIcons.Delete, "Удалить у всех", danger = true) { onConfirmDeleteMany(targets, true) }
            }
            SheetAction(AppIcons.Delete, "Удалить у меня", danger = true) { onConfirmDeleteMany(targets, false) }
            SheetAction(AppIcons.Close, "Отмена", onClick = onDismissDelete)
            Spacer(Modifier.height(Spacing.m))
        }
    }

    if (confirmAction) {
        val isGroup = !isDialog
        ConfirmAlertDialog(
            onDismiss = onDismissConfirmAction,
            title = if (isGroup) "Выйти из группы?" else "Удалить чат?",
            text = if (isGroup) "Вы покинете группу «${chat?.title ?: ""}»." else "Чат будет удалён без возможности отмены.",
            confirmLabel = if (isGroup) "Выйти" else "Удалить",
            onConfirm = { if (isGroup) onLeaveGroup() else onDeleteChat() },
            danger = true,
        )
    }
}
