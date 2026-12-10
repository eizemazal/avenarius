package com.avenarius.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.avenarius.app.model.CallDirection
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.dialogPeerId
import com.avenarius.app.ui.components.openUriSafely
import com.avenarius.app.ui.screens.AboutScreen
import com.avenarius.app.ui.screens.CallScreen
import com.avenarius.app.ui.screens.ChatScreen
import com.avenarius.app.ui.screens.CodeScreen
import com.avenarius.app.ui.screens.EditProfileScreen
import com.avenarius.app.ui.screens.GroupScreen
import com.avenarius.app.ui.screens.IncomingCallOverlay
import com.avenarius.app.ui.screens.LoginScreen
import com.avenarius.app.ui.screens.MainScreen
import com.avenarius.app.ui.screens.MediaViewerOverlay
import com.avenarius.app.ui.screens.PasswordScreen
import com.avenarius.app.ui.screens.RegisterScreen
import com.avenarius.app.ui.screens.RestorePasswordScreen
import com.avenarius.app.ui.screens.RestrictedLoginScreen
import com.avenarius.app.ui.screens.SharePickScreen
import com.avenarius.app.ui.screens.TwoFaScreen
import com.avenarius.app.ui.screens.UserScreen
import com.avenarius.app.ui.theme.AvenariusTheme
import com.avenarius.app.ui.theme.aurora
import com.avenarius.app.ui.theme.isDark
import okio.Path.Companion.toPath

/** Ceiling for the on-disk thumbnail cache. */
private const val IMAGE_CACHE_MAX_BYTES = 256L * 1024 * 1024

@Composable
fun App(viewModel: AppViewModel) {
    // Register Coil's Ktor-based network fetcher so AsyncImage can load CDN URLs,
    // and give it a disk cache: a custom ImageLoader has none by default, so every
    // thumbnail was re-downloaded each time its chat was opened.
    setSingletonImageLoaderFactory { context ->
        ImageLoader
            .Builder(context)
            .components { add(KtorNetworkFetcherFactory()) }
            .memoryCache {
                MemoryCache
                    .Builder()
                    .maxSizePercent(context, 0.20)
                    .build()
            }.apply {
                imageCacheDirectory()?.let { path ->
                    diskCache {
                        DiskCache
                            .Builder()
                            .directory(path.toPath())
                            .maxSizeBytes(IMAGE_CACHE_MAX_BYTES)
                            .build()
                            // Published so settings can report and clear it.
                            .also { ImageDiskCache.instance = it }
                    }
                }
            }.build()
    }
    val stateState = viewModel.state.collectAsStateWithLifecycle()
    val openExternally by remember(stateState) { derivedStateOf { stateState.value.openExternally } }
    // A link the app couldn't resolve itself goes to the browser, so a tap never ends
    // in silence. Guarded so no coroutine/effect node is allocated during normal frames.
    val uriHandler = LocalUriHandler.current
    val pendingExternalUrl = openExternally
    if (pendingExternalUrl != null) {
        LaunchedEffect(pendingExternalUrl) {
            uriHandler.openUriSafely(pendingExternalUrl)
            viewModel.consumedExternalLink()
        }
    }
    val theme by remember(stateState) { derivedStateOf { stateState.value.theme } }
    val accent by remember(stateState) { derivedStateOf { stateState.value.accent } }
    val uiScale by remember(stateState) { derivedStateOf { stateState.value.uiScale } }
    val fontScale by remember(stateState) { derivedStateOf { stateState.value.fontScale } }
    val targetScreen by remember(stateState) { derivedStateOf { stateState.value.screen } }
    val canGoBack by remember(stateState, viewModel) {
        derivedStateOf {
            val s = stateState.value
            viewModel.canGoBack(s.screen, s.tab)
        }
    }
    val openChatId by remember(stateState) { derivedStateOf { stateState.value.currentChat?.id } }
    val dark = theme.isDark()
    AvenariusTheme(dark, accent, uiScale, fontScale) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Intercept the Android system back so leaving a chat returns to the
            // list (and code/password screens return to login) instead of exiting.
            PlatformBackHandler(enabled = canGoBack) {
                viewModel.onBack()
            }

            Box(Modifier.fillMaxSize()) {
                // The connection state is shown inside each screen's header (see
                // MainScreen / ChatScreen), not as a strip that pushes the UI down.
                val mainState = rememberSaveableStateHolder()
                // A chat keeps its scroll position while an info page is on top of it; leaving it
                // (or opening another chat) forgets it, so the next open lands on the unread again.
                val lastChatId = remember { arrayOf<Long?>(null) }
                val currentOpenChatId = openChatId
                SideEffect {
                    val prev = lastChatId[0]
                    if (prev != currentOpenChatId) {
                        if (prev != null) mainState.removeState("chat-$prev")
                        lastChatId[0] = currentOpenChatId
                    }
                }
                AnimatedContent(
                    targetState = targetScreen,
                    transitionSpec = {
                        // Fast fade + subtle slide with unclipped SizeTransform minimizes dual-LazyColumn overlap frames.
                        val dir = if (targetState.depth() >= initialState.depth()) 1 else -1
                        (
                            (slideInHorizontally(tween(140)) { it / 8 * dir } + fadeIn(tween(120))) togetherWith
                                (slideOutHorizontally(tween(90)) { -it / 10 * dir } + fadeOut(tween(80)))
                        ).using(SizeTransform(clip = false))
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "screen",
                ) { screen ->
                    ActiveScreenContent(
                        screen = screen,
                        stateState = stateState,
                        viewModel = viewModel,
                        mainState = mainState,
                    )
                }
                AppOverlays(stateState = stateState, viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun ActiveScreenContent(
    screen: Screen,
    stateState: State<AppState>,
    viewModel: AppViewModel,
    mainState: SaveableStateHolder,
) {
    // A screen that is animating out keeps the state it was last shown with (without
    // subscribing to live mutations mid-slide), so it neither blanks out nor recomposes.
    // Crucially, screenState is NOT read in ActiveScreenContent itself — each branch
    // subscribes only to its own derived slices so high-frequency ticks don't wake the router.
    val shown = remember { arrayOf(stateState.value) }
    val screenState =
        remember(stateState, screen) {
            derivedStateOf {
                val live = stateState.value
                if (live.screen == screen) {
                    shown[0] = live
                    live
                } else {
                    shown[0]
                }
            }
        }
    Box(Modifier.fillMaxSize()) {
        when (screen) {
            Screen.LOADING -> {
                val reconnecting by remember(screenState) { derivedStateOf { screenState.value.reconnecting } }
                LoadingScreen(reconnecting = reconnecting)
            }
            Screen.LOGIN -> {
                val busy by remember(screenState) { derivedStateOf { screenState.value.busy } }
                val error by remember(screenState) { derivedStateOf { screenState.value.error } }
                LoginScreen(
                    busy = busy,
                    error = error,
                    onSubmit = viewModel::requestCode,
                )
            }
            Screen.CODE -> {
                val busy by remember(screenState) { derivedStateOf { screenState.value.busy } }
                val error by remember(screenState) { derivedStateOf { screenState.value.error } }
                val codeLength by remember(screenState) { derivedStateOf { screenState.value.codeLength } }
                CodeScreen(
                    busy = busy,
                    error = error,
                    codeLength = codeLength,
                    onSubmit = viewModel::submitCode,
                )
            }
            Screen.PASSWORD -> {
                val busy by remember(screenState) { derivedStateOf { screenState.value.busy } }
                val error by remember(screenState) { derivedStateOf { screenState.value.error } }
                val hint by remember(screenState) { derivedStateOf { screenState.value.passwordHint } }
                val email by remember(screenState) { derivedStateOf { screenState.value.passwordEmail } }
                PasswordScreen(
                    busy = busy,
                    error = error,
                    hint = hint,
                    email = email,
                    onSubmit = viewModel::submitPassword,
                    onForgotPassword = viewModel::startPasswordRestore,
                )
            }
            Screen.PASSWORD_RESTORE -> {
                val restore by remember(screenState) { derivedStateOf { screenState.value.restore } }
                val busy by remember(screenState) { derivedStateOf { screenState.value.busy } }
                val error by remember(screenState) { derivedStateOf { screenState.value.error } }
                restore?.let { activeRestore ->
                    RestorePasswordScreen(
                        restore = activeRestore,
                        busy = busy,
                        error = error,
                        onSubmitCode = viewModel::restoreSubmitCode,
                        onResendCode = viewModel::restoreResendCode,
                        onSubmitPassword = viewModel::restoreSubmitPassword,
                        onSubmitHint = viewModel::restoreSubmitHint,
                    )
                }
            }
            Screen.LOGIN_RESTRICTED -> {
                val detail by remember(screenState) { derivedStateOf { screenState.value.loginRestrictedDetail } }
                val recoveryUrl by remember(screenState) { derivedStateOf { screenState.value.recoveryUrl } }
                val suspended by remember(screenState) { derivedStateOf { screenState.value.loginSuspended } }
                RestrictedLoginScreen(
                    detail = detail,
                    recoveryUrl = recoveryUrl,
                    suspended = suspended,
                    onRetry = viewModel::restartLogin,
                )
            }
            Screen.TWOFA -> {
                val twoFa by remember(screenState) { derivedStateOf { screenState.value.twoFa } }
                val busy by remember(screenState) { derivedStateOf { screenState.value.busy } }
                twoFa?.let { flow ->
                    TwoFaScreen(
                        flow = flow,
                        busy = busy,
                        error = flow.notice,
                        onBack = viewModel::closeTwoFa,
                        onStartSetup = viewModel::twoFaStartSetup,
                        onSubmitPassword = viewModel::twoFaSubmitPassword,
                        onSubmitHint = viewModel::twoFaSubmitHint,
                        onSubmitEmail = viewModel::twoFaSubmitEmail,
                        onSkipEmail = viewModel::twoFaSkipEmail,
                        onSubmitEmailCode = viewModel::twoFaSubmitEmailCode,
                        onCheckPassword = viewModel::twoFaCheckPassword,
                        onChangePassword = viewModel::twoFaChangePassword,
                        onDisable = viewModel::twoFaDisable,
                    )
                }
            }
            Screen.REGISTER -> {
                val busy by remember(screenState) { derivedStateOf { screenState.value.busy } }
                val error by remember(screenState) { derivedStateOf { screenState.value.error } }
                RegisterScreen(
                    busy = busy,
                    error = error,
                    onSubmit = viewModel::submitRegister,
                )
            }
            // Kept across visits (settings scroll, list position) while a chat or a page is open on top.
            Screen.CHATS -> mainState.SaveableStateProvider("main") { MainScreen(screenState, viewModel) }
            Screen.USER -> UserScreen(screenState.value, viewModel)
            Screen.EDIT_PROFILE -> {
                val account by remember(screenState) { derivedStateOf { screenState.value.account } }
                val viewingUser by remember(screenState) { derivedStateOf { screenState.value.viewingUser } }
                val busy by remember(screenState) { derivedStateOf { screenState.value.busy } }
                EditProfileScreen(
                    initialFirstName = account?.firstName ?: "",
                    initialLastName = account?.lastName ?: "",
                    initialDescription = viewingUser?.description ?: "",
                    // Our profile (and so the bio) is in: until then saving could wipe the bio.
                    profileLoaded = viewingUser?.id != null && viewingUser?.id == account?.userId,
                    currentAvatarUrl = account?.avatarUrl,
                    busy = busy,
                    onBack = viewModel::onBack,
                    onSave = viewModel::saveProfile,
                )
            }
            Screen.CHAT -> ChatScreenHost(screenState = screenState, viewModel = viewModel, mainState = mainState)
            Screen.GROUP -> GroupScreen(screenState.value, viewModel)
            Screen.SHARE_PICK -> {
                val chats by remember(screenState) { derivedStateOf { screenState.value.chats } }
                val contacts by remember(screenState) { derivedStateOf { screenState.value.contactsList } }
                val myId by remember(screenState) { derivedStateOf { screenState.value.account?.userId ?: -1L } }
                val count by remember(screenState) {
                    derivedStateOf { screenState.value.sharePending.size + screenState.value.forwarding.size }
                }
                SharePickScreen(
                    chats = chats,
                    contacts = contacts,
                    myId = myId,
                    count = count,
                    onPick = viewModel::pickShareTarget,
                    onCancel = viewModel::cancelShare,
                )
            }
            Screen.ABOUT -> AboutScreen(onBack = viewModel::onBack)
        }
    }
}

@Composable
private fun <T> rememberChatState(
    screenState: State<AppState>,
    select: (AppState) -> T,
): State<T> = remember(screenState) { derivedStateOf { select(screenState.value) } }

@Composable
private fun ChatScreenHost(
    screenState: State<AppState>,
    viewModel: AppViewModel,
    mainState: SaveableStateHolder,
) {
    val chatId by rememberChatState(screenState) { it.currentChat?.id }
    mainState.SaveableStateProvider("chat-$chatId") {
        val currentChat by rememberChatState(screenState) { it.currentChat }
        val myId by rememberChatState(screenState) { it.account?.userId ?: -1L }
        val rawMessages by rememberChatState(screenState) { it.messages }
        val pendingForChat by remember(screenState, chatId) {
            derivedStateOf { chatId?.let { screenState.value.pendingSends[it] }.orEmpty() }
        }
        val messages =
            remember(rawMessages, pendingForChat) {
                if (pendingForChat.isEmpty()) rawMessages else mergeMessagesByTime(rawMessages, pendingForChat)
            }
        val rawContacts by rememberChatState(screenState) { it.contacts }
        val contactsList by rememberChatState(screenState) { it.contactsList }
        val groupMembers by rememberChatState(screenState) { it.groupMembers }
        val groupMemberList by rememberChatState(screenState) { it.groupMemberList }
        val viewingUser by rememberChatState(screenState) { it.viewingUser }
        val contacts =
            remember(rawContacts, groupMembers) {
                if (groupMembers.isEmpty()) {
                    rawContacts
                } else {
                    rawContacts + groupMembers.mapValues { it.value.name }
                }
            }
        val senderAvatars =
            remember(contactsList, groupMembers) {
                val base = contactsList.associate { it.id to it.avatarUrl }
                if (groupMembers.isEmpty()) {
                    base
                } else {
                    base + groupMembers.mapValues { it.value.avatarUrl }
                }
            }
        val partnerId = currentChat?.dialogPeerId(myId, excludeSavedMessages = true)
        val chatOnlineUsers by remember(screenState, partnerId) {
            derivedStateOf {
                if (partnerId != null && partnerId in screenState.value.onlineUsers) setOf(partnerId) else emptySet()
            }
        }
        val chatPresence by remember(screenState, partnerId) {
            derivedStateOf {
                val p = partnerId?.let { screenState.value.presence[it] }
                if (partnerId != null && p != null) mapOf(partnerId to p) else emptyMap()
            }
        }
        val chatTyping by remember(screenState, chatId) {
            derivedStateOf { chatId?.let { screenState.value.typing[it] } }
        }
        val isDialogChat = currentChat?.isDialog ?: true
        val typingText = remember(chatTyping, isDialogChat, contacts) { formatTypingText(chatTyping, isDialogChat, contacts) }
        val connecting by remember(screenState) {
            derivedStateOf {
                val s = screenState.value
                if (s.reconnecting) (if (s.syncedOnce) "Переподключение…" else "Подключение…") else null
            }
        }
        // High-frequency transient states are collected from dedicated flows and passed as State<T>
        // holders without reading `.value` here, bypassing AppState, ChatScreenHost, and ChatScreen.
        val playingVoiceState = viewModel.playingVoice.collectAsStateWithLifecycle()
        val playingVideoNoteState = rememberChatState(screenState) { it.playingVideoNote }
        val downloadedFilesState = rememberChatState(screenState) { it.downloadedFiles.keys }
        val downloadingFilesState = viewModel.downloadingFiles.collectAsStateWithLifecycle()
        val pressingButtonsState = rememberChatState(screenState) { it.pressingButtons }
        val contactIds = remember(contactsList) { contactsList.mapTo(HashSet()) { it.id } }

        val unreadAtOpen by rememberChatState(screenState) { it.openUnreadCount }
        val firstUnreadMessageId by rememberChatState(screenState) { it.firstUnreadMessageId }
        val openHistoryLoaded by rememberChatState(screenState) { it.openHistoryLoaded }
        val busy by rememberChatState(screenState) { it.busy }
        val error by rememberChatState(screenState) { it.error }
        val loadingOlder by rememberChatState(screenState) { it.loadingOlder }
        val replyingTo by rememberChatState(screenState) { it.replyingTo }
        val sendingAttachment by rememberChatState(screenState) { it.sendingAttachment }
        val stagedMedia by rememberChatState(screenState) { it.stagedMedia }
        val initialDraft by rememberChatState(screenState) { it.draft }
        val readMarks by rememberChatState(screenState) { it.readMarks }
        val readingMessageId by rememberChatState(screenState) { it.readingMessageId }
        val readMarksLoading by rememberChatState(screenState) { it.readMarksLoading }
        val quickReaction by rememberChatState(screenState) { it.quickReaction }
        val sendOnEnter by rememberChatState(screenState) { it.sendOnEnter }
        val reactionsMenu by rememberChatState(screenState) { it.reactionsMenu }
        val startSearch by rememberChatState(screenState) { it.searchOnOpen }
        val serverHits by rememberChatState(screenState) { it.chatSearchHits }
        val jumpTo by rememberChatState(screenState) { it.jumpTo }
        val reactionsMessageId by rememberChatState(screenState) { it.reactionsMessageId }
        val reactedBy by rememberChatState(screenState) { it.reactedBy }
        val stickerShelf by rememberChatState(screenState) { it.stickerShelf }
        val stickers by rememberChatState(screenState) { it.stickers }
        val pollsInDialogs by rememberChatState(screenState) { it.pollsInDialogs }
        val wallpaper by rememberChatState(screenState) { it.wallpaper }
        val searchLeavesChat by rememberChatState(screenState) { it.searchOpenedChat }
        val recentEmojis by rememberChatState(screenState) { it.recentEmojis }
        val spreadsheetUrl by rememberChatState(screenState) { it.spreadsheetUrl }
        val spreadsheet by rememberChatState(screenState) { it.spreadsheet }
        val spreadsheetLoading by rememberChatState(screenState) { it.spreadsheetLoading }
        val spreadsheetError by rememberChatState(screenState) { it.spreadsheetError }
        val spreadsheetNeedsAuth by rememberChatState(screenState) { it.spreadsheetNeedsAuth }
        val spreadsheetContactImport by rememberChatState(screenState) { it.spreadsheetContactImport }
        val existingContactPhones =
            remember(contactsList) {
                contactsList
                    .mapNotNullTo(HashSet()) { c ->
                        if (!c.notContact) c.phone?.let(::normalizeContactPhone)?.takeIf { it.isNotEmpty() } else null
                    }
            }
        val userDistricts =
            remember(spreadsheet, myId, contactsList, groupMembers, groupMemberList, viewingUser) {
                resolveKnownUserDistricts(spreadsheet, myId, contactsList, groupMembers, groupMemberList, viewingUser)
            }

        val onOpenGroup: () -> Unit =
            remember(currentChat, viewModel) {
                { currentChat?.let(viewModel::openGroup) }
            }
        val onClearHistory: () -> Unit =
            remember(currentChat, viewModel) {
                { currentChat?.let(viewModel::clearHistory) }
            }
        val onRefreshSpreadsheet: () -> Unit =
            remember(viewModel) {
                { viewModel.refreshSpreadsheet(silent = false) }
            }

        ChatScreen(
            chat = currentChat,
            messages = messages,
            myId = myId,
            contacts = contacts,
            senderAvatars = senderAvatars,
            unreadAtOpen = unreadAtOpen,
            firstUnreadMessageId = firstUnreadMessageId,
            openHistoryLoaded = openHistoryLoaded,
            onReachedEnd = viewModel::markChatReadAtEnd,
            busy = busy,
            error = error,
            onDismissError = viewModel::dismissError,
            loadingOlder = loadingOlder,
            replyingTo = replyingTo,
            sendingAttachment = sendingAttachment,
            stagedMedia = stagedMedia,
            initialDraft = initialDraft,
            typingText = typingText,
            onlineUsers = chatOnlineUsers,
            presence = chatPresence,
            connecting = connecting,
            onLoadOlder = viewModel::loadOlder,
            onBack = viewModel::onBack,
            onStartCall = viewModel::startCall,
            onToggleMute = viewModel::toggleMuteCurrentChat,
            onDraftChange = viewModel::setDraft,
            onSend = viewModel::sendMessage,
            onSendMedia = viewModel::sendMedia,
            onStagedConsumed = viewModel::consumeStagedMedia,
            onMediaClick = viewModel::openMedia,
            onOpenUser = viewModel::openUser,
            onReact = viewModel::toggleReaction,
            onReply = viewModel::startReply,
            onForward = viewModel::startForward,
            onEditMessage = viewModel::editMessage,
            onRetrySend = viewModel::retrySend,
            onDiscardSend = viewModel::discardPendingSend,
            onLinkClick = viewModel::openLink,
            onSendVoice = viewModel::sendVoice,
            onSendVideoNote = viewModel::sendVideoNote,
            onVoiceClick = viewModel::toggleVoice,
            onVoiceSeek = viewModel::seekVoice,
            playingVoice = null,
            playingVoiceState = playingVoiceState,
            onVideoNoteClick = viewModel::toggleVideoNote,
            playingVideoNote = null,
            playingVideoNoteState = playingVideoNoteState,
            onFileClick = viewModel::openOrDownloadFile,
            downloadedFiles = emptySet(),
            downloadedFilesState = downloadedFilesState,
            downloadingFiles = emptyMap(),
            downloadingFilesState = downloadingFilesState,
            onCancelReply = viewModel::cancelReply,
            onDeleteChat = viewModel::deleteCurrentChat,
            onLeaveGroup = viewModel::leaveCurrentGroup,
            onOpenGroup = onOpenGroup,
            readMarks = readMarks,
            readingMessageId = readingMessageId,
            readMarksLoading = readMarksLoading,
            onShowReadBy = viewModel::openReadBy,
            onCloseReadBy = viewModel::closeReadBy,
            readerInfo = viewModel::readerInfo,
            quickReaction = quickReaction,
            sendOnEnter = sendOnEnter,
            reactionsMenu = reactionsMenu,
            onForwardMany = viewModel::startForward,
            onDeleteMany = viewModel::deleteMessages,
            onPin = viewModel::setPinned,
            startSearch = startSearch,
            onSearchStarted = viewModel::searchOpened,
            onSearch = viewModel::searchOpenChat,
            serverHits = serverHits,
            onLoadUntil = viewModel::loadUntil,
            jumpTo = jumpTo,
            onJumped = viewModel::jumped,
            onClearHistory = onClearHistory,
            pressingButtons = emptySet(),
            pressingButtonsState = pressingButtonsState,
            onBotButton = viewModel::pressBotButton,
            reactionsMessageId = reactionsMessageId,
            reactedBy = reactedBy,
            onShowReactions = viewModel::openReactions,
            onCloseReactions = viewModel::closeReactions,
            onVote = viewModel::vote,
            onWriteTo = viewModel::openDialogWith,
            contactIds = contactIds,
            onAddContact = viewModel::addUserToContacts,
            onAddContactByPhone = viewModel::addContactByPhone,
            stickerShelf = stickerShelf,
            stickers = stickers,
            onOpenStickers = viewModel::loadStickerShelf,
            onLoadStickers = viewModel::loadStickers,
            onSendSticker = viewModel::sendSticker,
            pollsInDialogs = pollsInDialogs,
            onSendPoll = viewModel::sendPoll,
            wallpaper = wallpaper,
            searchLeavesChat = searchLeavesChat,
            recentEmojis = recentEmojis,
            onEmojiUsed = viewModel::recordEmojiUsed,
            spreadsheetUrl = spreadsheetUrl,
            spreadsheet = spreadsheet,
            spreadsheetLoading = spreadsheetLoading,
            spreadsheetError = spreadsheetError,
            spreadsheetNeedsAuth = spreadsheetNeedsAuth,
            onSaveSpreadsheetUrl = viewModel::setSpreadsheetUrl,
            onRefreshSpreadsheet = onRefreshSpreadsheet,
            onImportSpreadsheetFile = viewModel::importSpreadsheetFile,
            existingContactPhones = existingContactPhones,
            spreadsheetContactImport = spreadsheetContactImport,
            onImportSheetContacts = viewModel::importContactsFromSpreadsheet,
            onCancelSpreadsheetContactImport = viewModel::cancelSpreadsheetContactImport,
            userDistricts = userDistricts,
        )
    }
}

@Composable
private fun BoxScope.AppOverlays(
    stateState: State<AppState>,
    viewModel: AppViewModel,
) {
    // Notices (server refusals, "copied") on every screen but the main one, which has its own host.
    val snackbar = remember { SnackbarHostState() }
    val notice by remember(stateState) { derivedStateOf { stateState.value.notice } }
    val ownHost by remember(stateState) { derivedStateOf { stateState.value.screen == Screen.CHATS } }
    LaunchedEffect(notice, ownHost) {
        if (!ownHost) {
            notice?.let {
                snackbar.showSnackbar(it)
                viewModel.clearNotice()
            }
        }
    }
    SnackbarHost(
        snackbar,
        Modifier
            .align(Alignment.BottomCenter)
            .imePadding()
            .navigationBarsPadding()
            .padding(bottom = 72.dp),
    )
    // Full-screen image/video viewer, layered above everything.
    val mediaViewer by remember(stateState) { derivedStateOf { stateState.value.mediaViewer } }
    mediaViewer?.let {
        MediaViewerOverlay(
            viewer = it,
            canForward = it.source != null,
            onDownload = viewModel::downloadCurrentMedia,
            onForward = viewModel::forwardCurrentMedia,
            onShare = viewModel::shareCurrentMedia,
            onGalleryPage = viewModel::showGalleryPhoto,
            onClose = viewModel::closeMedia,
        )
    }
    // Call UI, layered above everything: incoming-call prompt or the in-call screen.
    val activeCall by remember(stateState) { derivedStateOf { stateState.value.call } }
    activeCall?.let { call ->
        if (call.status == CallStatus.RINGING && call.direction == CallDirection.INCOMING) {
            IncomingCallOverlay(
                call = call,
                onAccept = viewModel::acceptCall,
                onDecline = viewModel::declineCall,
            )
        } else {
            CallScreen(
                call = call,
                engine = viewModel.currentCallEngine(),
                onHangup = viewModel::hangupCall,
                onToggleMic = viewModel::toggleCallMic,
                onToggleCamera = viewModel::toggleCallCamera,
                onSwitchCamera = viewModel::switchCallCamera,
                onDismiss = viewModel::dismissCall,
                onToggleSpeaker = viewModel::toggleCallSpeaker,
            )
        }
    }
}

/** How deep a screen sits in the navigation, to pick the direction of the transition. */
private fun Screen.depth(): Int =
    when (this) {
        Screen.LOADING -> 0
        Screen.LOGIN -> 1
        Screen.CODE, Screen.LOGIN_RESTRICTED, Screen.REGISTER -> 2
        Screen.PASSWORD -> 3
        Screen.PASSWORD_RESTORE -> 4
        Screen.CHATS -> 5
        Screen.CHAT, Screen.SHARE_PICK, Screen.ABOUT, Screen.TWOFA -> 6
        Screen.USER, Screen.GROUP -> 7
        Screen.EDIT_PROFILE -> 8
    }

@Composable
private fun LoadingScreen(reconnecting: Boolean) {
    Box(Modifier.fillMaxSize().aurora(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(strokeWidth = 3.dp)
            if (reconnecting) {
                Text("Переподключение…", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
