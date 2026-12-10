package com.avenarius.app.ui.screens

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.SpreadsheetContactEntry
import com.avenarius.app.data.SpreadsheetMatch
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.Chat
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.Message
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.RecordedVoice
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.dialogPeerId
import com.avenarius.app.model.isSavedMessages
import com.avenarius.app.model.remapSpans
import com.avenarius.app.net.Presence
import com.avenarius.app.ui.PlatformBackHandler
import com.avenarius.app.ui.PlayingVideoNote
import com.avenarius.app.ui.PlayingVoice
import com.avenarius.app.ui.SpreadsheetContactImportProgress
import com.avenarius.app.ui.cameraCaptureSupported
import com.avenarius.app.ui.components.CenteredSpinner
import com.avenarius.app.ui.formatDay
import com.avenarius.app.ui.rememberCameraPhotoLauncher
import com.avenarius.app.ui.rememberCameraVideoLauncher
import com.avenarius.app.ui.rememberFilePickLauncher
import com.avenarius.app.ui.rememberPhotoPickLauncher
import com.avenarius.app.ui.rememberVoiceRecorder
import com.avenarius.app.ui.sameDay
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import com.avenarius.app.ui.theme.chatWallpaper
import com.avenarius.app.ui.theme.outgoingBubbleColor
import com.avenarius.app.ui.voiceRecordingSupported
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
private class ChatScreenChatState {
    // What was typed (and its formatting) before an edit took over the input, so ending the
    // edit puts the draft back instead of clearing it.
    var draftBeforeEdit by mutableStateOf("")
    var spansBeforeEdit by mutableStateOf(emptyList<TextSpan>())

    // The message currently being edited (input shows its text + an "editing" banner).
    var editing by mutableStateOf<Message?>(null)

    // The messages pending a delete confirmation (one from its menu, or the multi-select).
    var deleteTargets by mutableStateOf(emptyList<Message>())

    // Photos/videos/files staged for sending, with an optional caption (the draft).
    var pending by mutableStateOf<List<PickedMedia>>(emptyList())
    var emojiOpen by mutableStateOf(false)
    var pollForm by mutableStateOf(false)
    var recording by mutableStateOf(false)

    // Multi-select: ids of the picked messages; a long press on a bubble starts it.
    var selected by mutableStateOf(setOf<String>())

    // The message briefly tinted after jumping to it (from a reply quote or the pinned bar).
    var flashId by mutableStateOf<String?>(null)
    var showPinned by mutableStateOf(false)

    // The message whose context menu is open (overlay shown above the conversation).
    var menuTarget by mutableStateOf<Message?>(null)

    // The message waiting for the pin confirmation.
    var pinTarget by mutableStateOf<Message?>(null)
    var prevLastKey by mutableStateOf<Any?>(null)

    // When loading older messages we remember the top item so we can stay on it
    // after the prepend (otherwise the list visibly jumps).
    var restoreAnchor by mutableStateOf<Pair<Any, Int>?>(null)

    // In-chat search: the loaded messages at once, the server's hits (older history too) a moment later.
    var searchOpen by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var addContactTarget by mutableStateOf<AddContactPrompt?>(null)
    var showSpreadsheetSheet by mutableStateOf(false)
    var hideSpreadsheetBar by mutableStateOf(false)
}

@Stable
private class ChatScreenMenuState {
    var attachMenu by mutableStateOf(false)
    var attachLaunchersActive by mutableStateOf(false)
    var stickerPanel by mutableStateOf(false)
    var confirmAction by mutableStateOf(false)
    var confirmClear by mutableStateOf(false)
}

@Stable
private class ChatSearchStepState {
    // Position within [matches], counted from the newest hit.
    var searchPos by mutableIntStateOf(0)

    // History is paged back to a hit only once the user has stepped (↑/↓), never as results land.
    var stepped by mutableStateOf(false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatScreen(
    chat: Chat?,
    messages: List<Message>,
    myId: Long,
    contacts: Map<Long, String>,
    senderAvatars: Map<Long, String?>,
    unreadAtOpen: Int,
    busy: Boolean,
    error: String?,
    onDismissError: () -> Unit = {},
    loadingOlder: Boolean,
    replyingTo: Message?,
    sendingAttachment: Boolean,
    stagedMedia: List<PickedMedia>,
    /** The saved unsent text for this chat, restored into the input. */
    initialDraft: String,
    /** "печатает…" line for the header, or null when nobody is typing. */
    typingText: String? = null,
    /** Who is online now; a dialog's header says "в сети" when the partner is. */
    onlineUsers: Set<Long> = emptySet(),
    /** Last-seen info, for "был(а) в сети …" when the partner is offline. */
    presence: Map<Long, Presence> = emptyMap(),
    /** "Подключение…" while the connection is being (re)established; shown in place of the status line. */
    connecting: String? = null,
    onLoadOlder: () -> Unit,
    onBack: () -> Unit,
    /** Starts a call with the dialog partner ([userId], [isVideo]). */
    onStartCall: (userId: Long, isVideo: Boolean) -> Unit,
    /** Toggles muting notifications for this chat. */
    onToggleMute: () -> Unit,
    onDraftChange: (String) -> Unit,
    /** Sends the text with its formatting runs. */
    onSend: (String, List<TextSpan>) -> Unit,
    onSendMedia: (List<PickedMedia>, String) -> Unit,
    onStagedConsumed: () -> Unit,
    onMediaClick: (MediaAttach, String?) -> Unit,
    onOpenUser: (Long) -> Unit,
    onReact: (Message, String) -> Unit,
    onReply: (Message) -> Unit,
    onForward: (Message) -> Unit,
    onEditMessage: (Message, String) -> Unit,
    onRetrySend: (Message) -> Unit,
    onDiscardSend: (Message) -> Unit,
    /** Handles a tapped link in-app (Max links); false means "open externally". */
    onLinkClick: (String) -> Boolean,
    /** Sends a finished recording. */
    onSendVoice: (RecordedVoice) -> Unit,
    /** Sends a captured clip as a round video message. */
    onSendVideoNote: (PickedMedia) -> Unit,
    /** Starts/stops the voice message in a bubble. */
    onVoiceClick: (Message) -> Unit,
    /** Scrubs the playing voice message to a 0..1 position. */
    onVoiceSeek: (Float) -> Unit,
    /** The voice message currently loaded, if any. */
    playingVoice: PlayingVoice? = null,
    playingVoiceState: State<PlayingVoice?>? = null,
    /** Starts/stops the round video message in a bubble. */
    onVideoNoteClick: (Message) -> Unit,
    /** The round video message playing right now, if any. */
    playingVideoNote: PlayingVideoNote? = null,
    playingVideoNoteState: State<PlayingVideoNote?>? = null,
    onFileClick: (Message, FileAttach) -> Unit,
    /** fileIds already saved to the device (shown as "open" rather than "download"). */
    downloadedFiles: Set<Long> = emptySet(),
    downloadedFilesState: State<Set<Long>>? = null,
    /** fileIds being fetched right now, with how far along each is (0..1). */
    downloadingFiles: Map<Long, Float> = emptyMap(),
    downloadingFilesState: State<Map<Long, Float>>? = null,
    onCancelReply: () -> Unit,
    onDeleteChat: () -> Unit,
    onLeaveGroup: () -> Unit,
    onOpenGroup: () -> Unit,
    /** Read marks of this chat's members (userId → ms), for the "who read" list. */
    readMarks: Map<Long, Long> = emptyMap(),
    /** The message whose read-by sheet is open, if any. */
    readingMessageId: String? = null,
    /** True while the read-by sheet is refreshing its data. */
    readMarksLoading: Boolean = false,
    /** Opens the read-by sheet for a message. */
    onShowReadBy: (Message) -> Unit = {},
    /** Closes the read-by sheet. */
    onCloseReadBy: () -> Unit = {},
    /** Resolves a reader's name + avatar for the sheet. */
    readerInfo: (Long) -> UserInfo = { UserInfo(it, "Пользователь $it") },
    /** The emoji a double tap reacts with; null leaves the gesture off. */
    quickReaction: String? = null,
    /** Enter sends the message instead of breaking the line. */
    sendOnEnter: Boolean = false,
    /** The server's reaction picker; the built-in set is used while it is empty. */
    reactionsMenu: List<String> = emptyList(),
    /** Multi-select actions. */
    onForwardMany: (List<Message>) -> Unit = {},
    /** Deletes these messages, for everyone or just for us. */
    onDeleteMany: (List<Message>, Boolean) -> Unit = { _, _ -> },
    /** Pins (true, notifying the members or not) or unpins (false) a message. */
    onPin: (Message, Boolean, Boolean) -> Unit = { _, _, _ -> },
    /** Open with the in-chat search showing (the info page's «Найти»); [onSearchStarted] acknowledges it. */
    startSearch: Boolean = false,
    onSearchStarted: () -> Unit = {},
    /** Asks the server for in-chat [query] hits ("" clears them); they come back as [serverHits]. */
    onSearch: (String) -> Unit = {},
    serverHits: List<Message> = emptyList(),
    /** Loads history back to a hit that isn't loaded yet. */
    onLoadUntil: (Message) -> Unit = {},
    /** A message to scroll to once loaded; [onJumped] acknowledges it. */
    jumpTo: String? = null,
    onJumped: () -> Unit = {},
    /** «Стереть переписку» (asked to confirm first). */
    onClearHistory: () -> Unit = {},
    /** Bot callback buttons in flight, and pressing one. */
    pressingButtons: Set<BotButton> = emptySet(),
    pressingButtonsState: State<Set<BotButton>>? = null,
    onBotButton: (BotButton) -> Unit = {},
    /** The «Реакции» sheet: which message, who reacted with what (null while loading), open/close. */
    reactionsMessageId: String? = null,
    reactedBy: Map<String, List<Long>>? = null,
    onShowReactions: (Message) -> Unit = {},
    onCloseReactions: () -> Unit = {},
    /** Our answers in a poll set to these (empty retracts). */
    onVote: (Message, Set<Int>) -> Unit = { _, _ -> },
    /** «Написать» on a shared contact. */
    onWriteTo: (UserInfo) -> Unit = {},
    /** IDs of users currently in our contact list (hides «Добавить в контакты» when already added). */
    contactIds: Set<Long> = emptySet(),
    /** Adds a MAX user to our contacts with custom first and last name. */
    onAddContact: (UserInfo, String, String) -> Unit = { _, _, _ -> },
    /** Resolves a phone number and adds the user to our contacts. */
    onAddContactByPhone: (String, String, String) -> Unit = { _, _, _ -> },
    /** The sticker panel: its sets (null while loading), the stickers fetched so far, and the calls behind it. */
    stickerShelf: StickerShelf? = null,
    stickers: Map<Long, Sticker> = emptyMap(),
    onOpenStickers: () -> Unit = {},
    onLoadStickers: (List<Long>) -> Unit = {},
    onSendSticker: (Sticker) -> Unit = {},
    /** Polls may be sent in 1:1 dialogs (server config). */
    pollsInDialogs: Boolean = false,
    /** Sends a new poll: question, answers, settings bits. */
    onSendPoll: (String, List<String>, Int) -> Unit = { _, _, _ -> },
    /** The chat background (Настройки → Оформление → Фон чата). */
    wallpaper: Int = 0,
    /** The chat was opened by an info page's «Найти»: back goes to that page even while the search shows. */
    searchLeavesChat: Boolean = false,
    /** Recently used emoji shown in the first tab of the picker. */
    recentEmojis: List<String> = emptyList(),
    onEmojiUsed: (String) -> Unit = {},
    /** Connected Google Spreadsheet for automatic row lookup in chats. */
    spreadsheetUrl: String = "",
    spreadsheet: SpreadsheetSnapshot? = null,
    spreadsheetLoading: Boolean = false,
    spreadsheetError: String? = null,
    spreadsheetNeedsAuth: Boolean = false,
    onSaveSpreadsheetUrl: (String) -> Unit = {},
    onRefreshSpreadsheet: () -> Unit = {},
    onImportSpreadsheetFile: (String, ByteArray, String?) -> Unit = { _, _, _ -> },
    existingContactPhones: Set<String> = emptySet(),
    spreadsheetContactImport: SpreadsheetContactImportProgress? = null,
    onImportSheetContacts: ((List<SpreadsheetContactEntry>, String) -> Unit)? = null,
    onCancelSpreadsheetContactImport: (() -> Unit)? = null,
    userDistricts: Map<Long, String> = emptyMap(),
    firstUnreadMessageId: String? = null,
    openHistoryLoaded: Boolean = true,
    onReachedEnd: (chatId: Long, messageId: String) -> Unit = { _, _ -> },
) {
    // The whole field value (selection and IME composition included), not just its text: rebuilding
    // it from the text on every change would break the keyboard's composing state.
    val fieldState = remember(chat?.id) { mutableStateOf(TextFieldValue(initialDraft, TextRange(initialDraft.length))) }
    // Formatting picked in the composer, kept in step with later typing by remapSpans.
    val draftSpansState = remember(chat?.id) { mutableStateOf(emptyList<TextSpan>()) }
    val ui = remember(chat?.id) { ChatScreenChatState() }
    val menus = remember { ChatScreenMenuState() }

    fun setDraftText(
        text: String,
        spans: List<TextSpan> = emptyList(),
    ) {
        fieldState.value = TextFieldValue(text, TextRange(text.length))
        draftSpansState.value = spans
    }

    val composerInteractions = remember { MutableInteractionSource() }
    LaunchedEffect(composerInteractions, ui) {
        composerInteractions.interactions.collect { interaction ->
            if (interaction is PressInteraction.Release) ui.emojiOpen = false
        }
    }

    fun updateDraft(next: TextFieldValue) {
        val old = fieldState.value.text
        if (next.text != old) draftSpansState.value = remapSpans(old, next.text, draftSpansState.value)
        fieldState.value = next
        // The text of a message being edited must not replace the chat's draft.
        if (ui.editing == null && next.text != old) onDraftChange(next.text)
    }

    val canWriteToChat = chat?.canWrite != false
    val recordVideoNote =
        if (canWriteToChat && voiceRecordingSupported) {
            rememberCameraVideoLauncher { onSendVideoNote(it) }
        } else {
            { }
        }
    if (menus.attachMenu && !menus.attachLaunchersActive) menus.attachLaunchersActive = true
    if (ui.pollForm) {
        PollFormSheet(onCreate = { q, a, settings ->
            ui.pollForm = false
            onSendPoll(q, a, settings)
        }) { ui.pollForm = false }
    }
    if (menus.stickerPanel) {
        StickerSheet(stickerShelf, stickers, onLoadStickers, onSend = {
            menus.stickerPanel = false
            onSendSticker(it)
        }) { menus.stickerPanel = false }
    }
    // Voice recording: tap the mic to start, then send or discard. Deliberately not
    // hold-to-record — a press-and-hold inside a scrolling list is the same gesture
    // fight that the voice bubble's scrubbing lost.
    val recorder =
        rememberVoiceRecorder { recorded ->
            ui.recording = false
            onSendVoice(recorded)
        }
    // Media shared in from another app (Screen.SHARE_PICK) lands here once the chat opens.
    LaunchedEffect(stagedMedia, ui) {
        if (stagedMedia.isNotEmpty()) {
            ui.pending = ui.pending + stagedMedia
            onStagedConsumed()
        }
    }
    val listState = rememberLazyListState()
    val currentVoice = playingVoiceState ?: rememberUpdatedState(playingVoice)
    val currentVideoNote = playingVideoNoteState ?: rememberUpdatedState(playingVideoNote)
    val currentDownloadedFiles = downloadedFilesState ?: rememberUpdatedState(downloadedFiles)
    val currentDownloadingFiles = downloadingFilesState ?: rememberUpdatedState(downloadingFiles)
    val currentPressingButtons = pressingButtonsState ?: rememberUpdatedState(pressingButtons)
    val currentContactIds = rememberUpdatedState(contactIds)
    val jumpScope = rememberCoroutineScope()
    // Replying or editing means typing next: focus the composer and raise the keyboard.
    val composerFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(replyingTo?.id, ui.editing?.id) {
        if (replyingTo != null || ui.editing != null) {
            ui.emojiOpen = false
            runCatching { composerFocus.requestFocus() }
            keyboard?.show()
        }
    }
    val clipboard = LocalClipboardManager.current
    val currentSelected = rememberUpdatedState(ui.selected)
    val selecting = ui.selected.isNotEmpty()
    PlatformBackHandler(enabled = selecting) { ui.selected = emptySet() }
    LaunchedEffect(ui.flashId) {
        if (ui.flashId != null) {
            delay(1600)
            ui.flashId = null
        }
    }
    val isDialog = chat?.isDialog ?: true
    // Service notices and bots: nobody to call, and their "last seen" means nothing.
    val isService = chat?.isServiceChat == true
    // For a 1:1 dialog the other user's id is chatId XOR myId.
    val otherUserId = chat?.dialogPeerId(myId)
    ui.pinTarget?.let { target ->
        PinConfirmDialog(
            target = target,
            isChannel = chat?.isChannel == true,
            onConfirm = { notify ->
                onPin(target, true, notify)
                ui.pinTarget = null
            },
            onDismiss = { ui.pinTarget = null },
        )
    }

    // Index of the first unread message (the divider sits just before it).
    // More unread than loaded: the oldest loaded one (reaching the top then pages back the rest).
    val firstUnread =
        remember(messages, unreadAtOpen, firstUnreadMessageId) {
            when {
                firstUnreadMessageId != null -> messages.indexOfFirst { it.id == firstUnreadMessageId }
                unreadAtOpen > 0 && messages.isNotEmpty() -> (messages.size - unreadAtOpen).coerceAtLeast(0)
                else -> -1
            }
        }

    // Saved (with the list state), so coming back from the info page keeps the place instead of re-running the open jump.
    val positionedState = rememberSaveable(chat?.id) { mutableStateOf(false) }
    val prevSizeState = rememberSaveable(chat?.id) { mutableStateOf(0) }

    LaunchedEffect(messages.size, chat?.id, openHistoryLoaded) {
        if (messages.isEmpty() || (unreadAtOpen > 0 && !openHistoryLoaded)) return@LaunchedEffect
        val prevSize = prevSizeState.value
        val anchor = ui.restoreAnchor
        when {
            !positionedState.value -> {
                // Jump INSTANTLY to the first unread (or the very end) on open.
                if (firstUnread >= 0) listState.scrollToItem(firstUnread) else listState.scrollToEnd(messages.lastIndex)
                positionedState.value = true
            }
            olderPrepended(messages.first().listKey(), anchor?.first) -> {
                // Older page prepended: scroll back to the previously-top message.
                val (key, offset) = anchor!!
                val idx = messages.indexOfFirst { (it.id ?: it.cid ?: it.time) == key }
                if (idx >= 0) listState.scrollToItem(idx, offset)
                ui.restoreAnchor = null
            }
            // New message appended (not history prepended): ours always, others only if already near the bottom.
            messages.size > prevSize && messages.last().listKey() != ui.prevLastKey -> {
                // An anchor still on the first message is stale (no older page came: the start of the
                // history); restoring it here would throw the list back to the top.
                ui.restoreAnchor = null
                val lastVisible =
                    listState.layoutInfo.visibleItemsInfo
                        .lastOrNull()
                        ?.index ?: 0
                if (followAppended(messages.last().senderId == myId, lastVisible, prevSize)) {
                    listState.animateScrollToItem(messages.lastIndex, END_OFFSET)
                }
            }
        }
        prevSizeState.value = messages.size
        ui.prevLastKey = messages.last().listKey()
    }

    // The keyboard shrinks the list from below: if we were at the end, stay pinned to it while it slides up.
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(listState, ime) {
        val prevBottom = intArrayOf(0)
        snapshotFlow { ime.getBottom(density) }.collect { bottom ->
            val lastVisible =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            if (bottom > prevBottom[0] && total > 0 && lastVisible >= total - 2) listState.scrollToEnd(total - 1)
            prevBottom[0] = bottom
        }
    }

    // Trigger loading older messages when the user reaches the very top.
    val latestMessages by rememberUpdatedState(messages)
    val historyLoaded by rememberUpdatedState(openHistoryLoaded)
    val latestOnReachedEnd by rememberUpdatedState(onReachedEnd)
    LaunchedEffect(listState, chat?.id) {
        val chatId = chat?.id ?: return@LaunchedEffect
        snapshotFlow {
            val last = latestMessages.lastOrNull()
            if (
                historyLoaded && positionedState.value && !listState.canScrollForward &&
                last != null && listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == last.listKey()
            ) {
                last.id
            } else {
                null
            }
        }.collect { id -> if (id != null) latestOnReachedEnd(chatId, id) }
    }
    val latestOnLoadOlder by rememberUpdatedState(onLoadOlder)
    LaunchedEffect(listState, ui) {
        snapshotFlow {
            listState.firstVisibleItemIndex == 0 &&
                positionedState.value &&
                ui.restoreAnchor == null &&
                latestMessages.isNotEmpty()
        }.collect { atTop ->
            if (atTop) {
                val first = latestMessages.first()
                ui.restoreAnchor = (first.id ?: first.cid ?: first.time) to listState.firstVisibleItemScrollOffset
                latestOnLoadOlder()
            }
        }
    }

    LaunchedEffect(startSearch, ui) {
        if (startSearch) {
            ui.searchOpen = true
            onSearchStarted()
        }
    }
    val query = ui.searchQuery.trim().takeIf { ui.searchOpen && it.length >= 2 }
    LaunchedEffect(query) {
        delay(400) // let typing settle before asking the server
        onSearch(query ?: "")
    }
    val matches =
        remember(messages, query, serverHits) {
            if (query == null) {
                emptyList()
            } else {
                (messages.filter { it.id != null && it.text.contains(query, ignoreCase = true) } + serverHits)
                    .distinctBy { it.id }
                    .sortedBy { it.time }
            }
        }
    val searchStep = remember(chat?.id, query) { ChatSearchStepState() }
    val messageIndexById =
        remember(messages) {
            buildMap<String, Int>(messages.size) {
                messages.forEachIndexed { idx, m ->
                    m.id?.let { put(it, idx) }
                }
            }
        }
    val currentMessageIndexById = rememberUpdatedState(messageIndexById)
    val hit = matches.getOrNull(matches.lastIndex - searchStep.searchPos)
    val matchIndex = hit?.id?.let(messageIndexById::get)
    LaunchedEffect(hit?.id, matchIndex, searchStep.stepped) {
        when {
            matchIndex != null -> listState.animateScrollToItem(matchIndex)
            // Older than what is loaded: load back to it; the list then scrolls here.
            hit != null && searchStep.stepped -> onLoadUntil(hit)
        }
    }
    // A search hit opened from the chat list: scroll to it once its history is in.
    LaunchedEffect(jumpTo, messages.size, positionedState.value) {
        val idx = jumpTo?.let(messageIndexById::get) ?: -1
        if (positionedState.value && idx >= 0) {
            listState.scrollToItem(idx)
            // A third of the way down rather than flush under the top bar, where the tint goes unseen.
            listState.scrollBy(-listState.layoutInfo.viewportSize.height / 3f)
            ui.flashId = jumpTo
            onJumped()
        }
    }
    // Opened by the info page's «Найти»: back leaves to that page straight away (App's handler).
    PlatformBackHandler(enabled = ui.searchOpen && !searchLeavesChat) {
        ui.searchOpen = false
        ui.searchQuery = ""
    }
    PlatformBackHandler(enabled = ui.emojiOpen) { ui.emojiOpen = false }

    /** Scrolls to a loaded message and flashes it; false when it isn't in the loaded history. */
    val jumpToMessage: (String) -> Boolean =
        remember(ui, listState, jumpScope) {
            { id ->
                val idx = currentMessageIndexById.value[id] ?: -1
                if (idx >= 0) {
                    ui.flashId = id
                    jumpScope.launch { listState.animateScrollToItem(idx) }
                }
                idx >= 0
            }
        }

    val peerPhone =
        remember(chat, myId, readerInfo) {
            val partnerId =
                chat
                    ?.takeIf { it.isDialog }
                    ?.let { c ->
                        c.memberIds.firstOrNull { id -> id != myId }
                            ?: c.dialogPeerId(myId, excludeSavedMessages = true)?.takeIf { it != 0L }
                    }
            partnerId?.let { id -> readerInfo(id).phone }
        }
    val recentMessageTexts = remember(messages) { messages.takeLast(15).map { it.text } }
    val spreadsheetMatches by produceState<List<SpreadsheetMatch>>(
        initialValue = emptyList(),
        keys = arrayOf(spreadsheet, chat?.title, peerPhone, recentMessageTexts),
    ) {
        if (spreadsheet == null) {
            value = emptyList()
        } else {
            if (value.isNotEmpty()) delay(200)
            value =
                withContext(Dispatchers.Default) {
                    spreadsheet.matchChatContext(
                        chatTitle = chat?.title,
                        messageTexts = recentMessageTexts,
                        peerPhone = peerPhone,
                    )
                }
        }
    }
    if (ui.showSpreadsheetSheet) {
        SpreadsheetSheet(
            spreadsheetUrl = spreadsheetUrl,
            spreadsheet = spreadsheet,
            loading = spreadsheetLoading,
            error = spreadsheetError,
            needsAuth = spreadsheetNeedsAuth,
            showUrlEditorByDefault = false,
            contextMatches = spreadsheetMatches,
            onSaveUrl = onSaveSpreadsheetUrl,
            onRefresh = onRefreshSpreadsheet,
            onImportFile = onImportSpreadsheetFile,
            onAddContactByPhone = onAddContactByPhone,
            existingContactPhones = existingContactPhones,
            contactImportProgress = spreadsheetContactImport,
            onImportSheetContacts = onImportSheetContacts,
            onCancelContactImport = onCancelSpreadsheetContactImport,
            onInsertToDraft =
                if (chat?.canWrite != false) {
                    { snippet ->
                        val currentText = fieldState.value.text
                        val nextText =
                            if (currentText.isBlank()) {
                                snippet
                            } else {
                                "${currentText.trimEnd()}\n$snippet"
                            }
                        updateDraft(TextFieldValue(nextText, TextRange(nextText.length)))
                    }
                } else {
                    null
                },
            onDismiss = { ui.showSpreadsheetSheet = false },
        )
    }
    if (menus.confirmClear) ClearHistoryDialog(onClearHistory) { menus.confirmClear = false }
    ui.addContactTarget?.let { prompt ->
        QuickAddContactDialog(
            initialName = prompt.initialName,
            onDismiss = { ui.addContactTarget = null },
            onConfirm = { first, last ->
                ui.addContactTarget = null
                if (prompt.userId != 0L) {
                    onAddContact(
                        UserInfo(
                            id = prompt.userId,
                            name = prompt.initialName,
                            avatarUrl = senderAvatars[prompt.userId],
                            phone = prompt.phone,
                        ),
                        first,
                        last,
                    )
                } else if (!prompt.phone.isNullOrBlank()) {
                    onAddContactByPhone(prompt.phone, first, last)
                }
            },
        )
    }
    // Heading avatar: a 1:1 dialog uses the contact's photo; a group uses its own.
    val headingAvatar = if (isDialog) otherUserId?.let { senderAvatars[it] } else chat?.avatarUrl
    val cs = MaterialTheme.colorScheme
    val isSaved = chat?.isSavedMessages == true
    if (menus.attachLaunchersActive) {
        val pickFromGallery = rememberPhotoPickLauncher { ui.pending = ui.pending + it }
        val takePhoto = rememberCameraPhotoLauncher { ui.pending = ui.pending + it }
        val takeVideo = rememberCameraVideoLauncher { ui.pending = ui.pending + it }
        val pickFile = rememberFilePickLauncher { ui.pending = ui.pending + it }
        if (menus.attachMenu) {
            AttachSheet(
                onDismiss = { menus.attachMenu = false },
                onGallery = pickFromGallery,
                onFile = pickFile,
                onPhoto = takePhoto.takeIf { cameraCaptureSupported },
                onVideo = takeVideo.takeIf { cameraCaptureSupported },
                // Where we can write; a 1:1 dialog only when the server allows polls there.
                onPoll = { ui.pollForm = true }.takeIf { chat?.canWrite == true && (!chat.isDialog || pollsInDialogs) },
            )
        }
    }
    CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
        ChatPaneLayout(
            modifier = Modifier.fillMaxSize().chatWallpaper(wallpaper),
            topBar = {
                ChatTopBarSection(
                    chat = chat,
                    messages = messages,
                    isDialog = isDialog,
                    isSaved = isSaved,
                    isService = isService,
                    otherUserId = otherUserId,
                    headingAvatar = headingAvatar,
                    onlineUsers = onlineUsers,
                    presence = presence,
                    peerDistrict = otherUserId?.let(userDistricts::get),
                    connecting = connecting,
                    typingText = typingText,
                    contacts = contacts,
                    contactIds = contactIds,
                    selecting = selecting,
                    selected = ui.selected,
                    onClearSelection = { ui.selected = emptySet() },
                    onSetDeleteTargets = { ui.deleteTargets = it },
                    onForwardMany = onForwardMany,
                    clipboard = clipboard,
                    searchOpen = ui.searchOpen,
                    searchQuery = ui.searchQuery,
                    matchesCount = matches.size,
                    matchesLastIndex = matches.lastIndex,
                    searchPos = searchStep.searchPos,
                    loadingOlder = loadingOlder,
                    onOpenSearch = { ui.searchOpen = true },
                    onCloseSearch = {
                        ui.searchOpen = false
                        ui.searchQuery = ""
                    },
                    onSearchQueryChange = { ui.searchQuery = it },
                    onStepOlder = {
                        if (searchStep.searchPos < matches.lastIndex) searchStep.searchPos++
                        searchStep.stepped = true
                    },
                    onStepNewer = {
                        if (searchStep.searchPos > 0) searchStep.searchPos--
                        searchStep.stepped = true
                    },
                    onBack = onBack,
                    onOpenGroup = onOpenGroup,
                    onOpenUser = onOpenUser,
                    onStartCall = onStartCall,
                    onToggleMute = onToggleMute,
                    onAddContactPrompt = { ui.addContactTarget = it },
                    spreadsheet = spreadsheet,
                    spreadsheetUrl = spreadsheetUrl,
                    spreadsheetMatches = spreadsheetMatches,
                    hideSpreadsheetBar = ui.hideSpreadsheetBar,
                    onShowSpreadsheet = { ui.showSpreadsheetSheet = true },
                    onHideSpreadsheetBar = { ui.hideSpreadsheetBar = true },
                    onConfirmClear = { menus.confirmClear = true },
                    onConfirmAction = { menus.confirmAction = true },
                    jumpTo = jumpToMessage,
                    onShowPinned = { ui.showPinned = true },
                )
            },
            bottomBar = {
                ChatComposerSection(
                    chat = chat,
                    myId = myId,
                    contacts = contacts,
                    fieldState = fieldState,
                    draftSpansState = draftSpansState,
                    editing = ui.editing,
                    replyingTo = replyingTo,
                    pending = ui.pending,
                    sendingAttachment = sendingAttachment,
                    sendOnEnter = sendOnEnter,
                    emojiOpen = ui.emojiOpen,
                    recording = ui.recording,
                    recentEmojis = recentEmojis,
                    composerFocus = composerFocus,
                    composerInteractions = composerInteractions,
                    recorder = recorder,
                    recordVideoNote = recordVideoNote,
                    onToggleMute = onToggleMute,
                    onUpdateDraft = ::updateDraft,
                    onCancelEdit = {
                        ui.editing = null
                        setDraftText(ui.draftBeforeEdit, ui.spansBeforeEdit)
                    },
                    onCancelReply = onCancelReply,
                    onRemovePending = { item -> ui.pending = ui.pending - item },
                    onOpenAttachMenu = { menus.attachMenu = true },
                    onSetEmojiOpen = { ui.emojiOpen = it },
                    onSetRecording = { ui.recording = it },
                    onSubmit = {
                        val currentField = fieldState.value
                        val currentSpans = draftSpansState.value
                        val target = ui.editing
                        when {
                            target != null -> {
                                onEditMessage(target, currentField.text)
                                ui.editing = null
                                setDraftText(ui.draftBeforeEdit, ui.spansBeforeEdit)
                            }
                            ui.pending.isNotEmpty() -> {
                                onSendMedia(ui.pending, currentField.text)
                                ui.pending = emptyList()
                                setDraftText("")
                                onDraftChange("")
                            }
                            else -> {
                                onSend(currentField.text, currentSpans)
                                setDraftText("")
                                onDraftChange("")
                            }
                        }
                    },
                    onOpenStickerPanel = {
                        ui.emojiOpen = false
                        onOpenStickers()
                        menus.stickerPanel = true
                    },
                    onEmojiUsed = onEmojiUsed,
                )
            },
        ) {
            val swipeScope = rememberCoroutineScope()
            val haptic = LocalHapticFeedback.current
            val innerDensity = LocalDensity.current
            val swipeTriggerPx = with(innerDensity) { 56.dp.toPx() }
            val swipeMaxPx = with(innerDensity) { 88.dp.toPx() }
            val incomingColor = incomingBubbleColor()
            val outgoingColor = outgoingBubbleColor()
            val messageTextStyle = MessageTextStyle()
            val uriHandler = LocalUriHandler.current
            val activeSearchQuery = ui.searchQuery.trim().takeIf { ui.searchOpen && it.length >= 2 }
            val onOpenMenu: (Message) -> Unit = remember(ui) { { ui.menuTarget = it } }
            val onToggleSelected: (String) -> Unit =
                remember(ui) {
                    { id ->
                        val cur = currentSelected.value
                        ui.selected = if (id in cur) cur - id else cur + id
                    }
                }
            val onJumpToId: (String) -> Unit = remember(jumpToMessage) { { id -> jumpToMessage(id) } }
            val onAddContactPrompt: (AddContactPrompt) -> Unit = remember(ui) { { ui.addContactTarget = it } }
            Column(Modifier.weight(1f).fillMaxWidth()) {
                ChatErrorBanner(error = error, onDismiss = onDismissError)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (busy && messages.isEmpty()) {
                        CenteredSpinner()
                    }
                    if (loadingOlder) {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.TopCenter).padding(Spacing.s).size(24.dp),
                        )
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(vertical = Spacing.xs),
                    ) {
                        itemsIndexed(
                            messages,
                            key = { _, m -> m.listKey() },
                            contentType = { _, m -> messageContentType(m) },
                        ) { index, msg ->
                            val prevAny = messages.getOrNull(index - 1)
                            val showDayChip = prevAny == null || !sameDay(prevAny.time, msg.time)
                            val showUnreadDivider = index == firstUnread
                            val startsRun = prevAny == null || prevAny.senderId != msg.senderId
                            val highlighted = index == matchIndex || (msg.id != null && msg.id == ui.flashId)
                            // New bubbles fade in; placement stays instant so prepending history never slides the view.
                            val itemAnimModifier = Modifier.animateItem(placementSpec = null)

                            if (showDayChip || showUnreadDivider) {
                                Column(itemAnimModifier) {
                                    if (showDayChip) {
                                        val dayLabel = remember(msg.time) { formatDay(msg.time) }
                                        ServiceMessageChip(dayLabel)
                                    }
                                    if (showUnreadDivider) NewMessagesDivider()
                                    ChatMessageItemBody(
                                        msg = msg,
                                        myId = myId,
                                        isDialog = isDialog,
                                        startsRun = startsRun,
                                        highlighted = highlighted,
                                        selecting = selecting,
                                        activeSearchQuery = activeSearchQuery,
                                        quickReaction = quickReaction,
                                        contacts = contacts,
                                        senderAvatars = senderAvatars,
                                        senderDistrict = userDistricts[msg.senderId],
                                        selectedState = currentSelected,
                                        voiceState = currentVoice,
                                        videoNoteStateHolder = currentVideoNote,
                                        downloadedFilesState = currentDownloadedFiles,
                                        downloadingFilesState = currentDownloadingFiles,
                                        pressingButtonsState = currentPressingButtons,
                                        contactIdsState = currentContactIds,
                                        onOpenMenu = onOpenMenu,
                                        onToggleSelected = onToggleSelected,
                                        onReact = onReact,
                                        onJumpToMessage = onJumpToId,
                                        onOpenUser = onOpenUser,
                                        onMediaClick = onMediaClick,
                                        onReply = onReply,
                                        onFileClick = onFileClick,
                                        onLinkClick = onLinkClick,
                                        onVoiceClick = onVoiceClick,
                                        onVoiceSeek = onVoiceSeek,
                                        onVideoNoteClick = onVideoNoteClick,
                                        onRetrySend = onRetrySend,
                                        onDiscardSend = onDiscardSend,
                                        onBotButton = onBotButton,
                                        onVote = onVote,
                                        onWriteTo = onWriteTo,
                                        onAddContactPrompt = onAddContactPrompt,
                                        incomingColor = incomingColor,
                                        outgoingColor = outgoingColor,
                                        messageTextStyle = messageTextStyle,
                                        uriHandler = uriHandler,
                                        clipboard = clipboard,
                                        swipeScope = swipeScope,
                                        haptic = haptic,
                                        swipeTriggerPx = swipeTriggerPx,
                                        swipeMaxPx = swipeMaxPx,
                                        rowModifier = Modifier,
                                    )
                                }
                            } else {
                                ChatMessageItemBody(
                                    msg = msg,
                                    myId = myId,
                                    isDialog = isDialog,
                                    startsRun = startsRun,
                                    highlighted = highlighted,
                                    selecting = selecting,
                                    activeSearchQuery = activeSearchQuery,
                                    quickReaction = quickReaction,
                                    contacts = contacts,
                                    senderAvatars = senderAvatars,
                                    senderDistrict = userDistricts[msg.senderId],
                                    selectedState = currentSelected,
                                    voiceState = currentVoice,
                                    videoNoteStateHolder = currentVideoNote,
                                    downloadedFilesState = currentDownloadedFiles,
                                    downloadingFilesState = currentDownloadingFiles,
                                    pressingButtonsState = currentPressingButtons,
                                    contactIdsState = currentContactIds,
                                    onOpenMenu = onOpenMenu,
                                    onToggleSelected = onToggleSelected,
                                    onReact = onReact,
                                    onJumpToMessage = onJumpToId,
                                    onOpenUser = onOpenUser,
                                    onMediaClick = onMediaClick,
                                    onReply = onReply,
                                    onFileClick = onFileClick,
                                    onLinkClick = onLinkClick,
                                    onVoiceClick = onVoiceClick,
                                    onVoiceSeek = onVoiceSeek,
                                    onVideoNoteClick = onVideoNoteClick,
                                    onRetrySend = onRetrySend,
                                    onDiscardSend = onDiscardSend,
                                    onBotButton = onBotButton,
                                    onVote = onVote,
                                    onWriteTo = onWriteTo,
                                    onAddContactPrompt = onAddContactPrompt,
                                    incomingColor = incomingColor,
                                    outgoingColor = outgoingColor,
                                    messageTextStyle = messageTextStyle,
                                    uriHandler = uriHandler,
                                    clipboard = clipboard,
                                    swipeScope = swipeScope,
                                    haptic = haptic,
                                    swipeTriggerPx = swipeTriggerPx,
                                    swipeMaxPx = swipeMaxPx,
                                    rowModifier = itemAnimModifier,
                                )
                            }
                        }
                    }

                    FloatingDateChip(
                        listState = listState,
                        messages = messages,
                        bubbleColor = incomingColor,
                    )

                    JumpToLatestButton(
                        listState = listState,
                        messagesCount = messages.size,
                        bubbleColor = incomingColor,
                    )
                }
            }
        }
    }

    ChatOverlaysAndDialogs(
        chat = chat,
        messages = messages,
        myId = myId,
        isDialog = isDialog,
        menuTarget = ui.menuTarget,
        onDismissMenu = { ui.menuTarget = null },
        onPinFromMenu = { target, pin ->
            if (pin) ui.pinTarget = target else onPin(target, false, false)
            ui.menuTarget = null
        },
        readMarks = readMarks,
        reactionsMenu = reactionsMenu,
        onSelectMessage = { id ->
            ui.selected = ui.selected + id
            ui.menuTarget = null
        },
        onReactFromMenu = { target, emoji ->
            onReact(target, emoji)
            ui.menuTarget = null
        },
        onReplyFromMenu = { target ->
            onReply(target)
            ui.menuTarget = null
        },
        onForwardFromMenu = { target ->
            onForward(target)
            ui.menuTarget = null
        },
        onEditFromMenu = { target ->
            ui.draftBeforeEdit = fieldState.value.text
            ui.spansBeforeEdit = draftSpansState.value
            ui.editing = target
            setDraftText(target.text, target.spans)
            ui.menuTarget = null
        },
        onDeleteFromMenu = { target ->
            ui.deleteTargets = listOf(target)
            ui.menuTarget = null
        },
        onShowReadByFromMenu = { target ->
            onShowReadBy(target)
            ui.menuTarget = null
        },
        onShowReactionsFromMenu = { target ->
            onShowReactions(target)
            ui.menuTarget = null
        },
        reactionsMessageId = reactionsMessageId,
        reactedBy = reactedBy,
        readerInfo = readerInfo,
        onCloseReactions = onCloseReactions,
        onOpenUser = onOpenUser,
        readingMessageId = readingMessageId,
        readMarksLoading = readMarksLoading,
        onCloseReadBy = onCloseReadBy,
        showPinned = ui.showPinned,
        onDismissPinned = { ui.showPinned = false },
        onLinkClick = onLinkClick,
        deleteTargets = ui.deleteTargets,
        onDismissDelete = { ui.deleteTargets = emptyList() },
        onConfirmDeleteMany = { targets, forAll ->
            onDeleteMany(targets, forAll)
            ui.deleteTargets = emptyList()
            ui.selected = emptySet()
        },
        confirmAction = menus.confirmAction,
        onDismissConfirmAction = { menus.confirmAction = false },
        onLeaveGroup = onLeaveGroup,
        onDeleteChat = onDeleteChat,
    )
}

@Composable
private fun PinConfirmDialog(
    target: Message,
    isChannel: Boolean,
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val notifyState = remember(target.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Закрепить сообщение?") },
        text = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.small))
                    .toggleable(value = notifyState.value, onValueChange = { notifyState.value = it }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = notifyState.value, onCheckedChange = null)
                Spacer(Modifier.width(Spacing.s))
                Text(if (isChannel) "Уведомить подписчиков" else "Уведомить участников")
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(notifyState.value) }) { Text("Закрепить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun ChatPaneLayout(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier) {
        topBar()
        content()
        bottomBar()
    }
}
