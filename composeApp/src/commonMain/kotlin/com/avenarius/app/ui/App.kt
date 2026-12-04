package com.avenarius.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.avenarius.app.model.CallDirection
import com.avenarius.app.model.CallStatus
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
            .apply {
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
    val state by viewModel.state.collectAsStateWithLifecycle()
    // A link the app couldn't resolve itself goes to the browser, so a tap never ends
    // in silence.
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(state.openExternally) {
        state.openExternally?.let { url ->
            uriHandler.openUriSafely(url)
            viewModel.consumedExternalLink()
        }
    }
    val dark = state.theme.isDark()
    AvenariusTheme(dark, state.accent, state.uiScale, state.fontScale) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Intercept the Android system back so leaving a chat returns to the
            // list (and code/password screens return to login) instead of exiting.
            PlatformBackHandler(enabled = viewModel.canGoBack(state.screen, state.tab)) {
                viewModel.onBack()
            }

            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    // Thin "reconnecting" strip while we transparently re-establish the
                    // connection — shown over the chat list / open chat, never a bounce.
                    val showBar = state.reconnecting && (state.screen == Screen.CHATS || state.screen == Screen.CHAT)
                    if (showBar) {
                        // On a cold start the cached chat list is already on screen while
                        // the first sync runs, so the strip says "connecting" — calling
                        // that a *re*connection would be wrong.
                        ReconnectingBar(reconnecting = state.syncedOnce)
                    }
                    // The strip took the status-bar inset, so the screen's top bar mustn't add it again.
                    Box(Modifier.weight(1f).then(if (showBar) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
                        when (state.screen) {
                            Screen.LOADING -> LoadingScreen(reconnecting = state.reconnecting)
                            Screen.LOGIN ->
                                LoginScreen(
                                    busy = state.busy,
                                    error = state.error,
                                    onSubmit = viewModel::requestCode,
                                )
                            Screen.CODE ->
                                CodeScreen(
                                    busy = state.busy,
                                    error = state.error,
                                    codeLength = state.codeLength,
                                    onSubmit = viewModel::submitCode,
                                )
                            Screen.PASSWORD ->
                                PasswordScreen(
                                    busy = state.busy,
                                    error = state.error,
                                    hint = state.passwordHint,
                                    email = state.passwordEmail,
                                    onSubmit = viewModel::submitPassword,
                                    onForgotPassword = viewModel::startPasswordRestore,
                                )
                            Screen.PASSWORD_RESTORE ->
                                state.restore?.let { restore ->
                                    RestorePasswordScreen(
                                        restore = restore,
                                        busy = state.busy,
                                        error = state.error,
                                        onSubmitCode = viewModel::restoreSubmitCode,
                                        onResendCode = viewModel::restoreResendCode,
                                        onSubmitPassword = viewModel::restoreSubmitPassword,
                                        onSubmitHint = viewModel::restoreSubmitHint,
                                    )
                                }
                            Screen.LOGIN_RESTRICTED ->
                                RestrictedLoginScreen(
                                    detail = state.loginRestrictedDetail,
                                    recoveryUrl = state.recoveryUrl,
                                    onRetry = viewModel::restartLogin,
                                )
                            Screen.TWOFA ->
                                state.twoFa?.let { flow ->
                                    TwoFaScreen(
                                        flow = flow,
                                        busy = state.busy,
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
                            Screen.REGISTER ->
                                RegisterScreen(
                                    busy = state.busy,
                                    error = state.error,
                                    onSubmit = viewModel::submitRegister,
                                )
                            Screen.CHATS -> MainScreen(state, viewModel)
                            Screen.USER ->
                                UserScreen(
                                    user = state.viewingUser,
                                    isMe = state.viewingUser?.id == state.account?.userId,
                                    onBack = viewModel::closeUser,
                                    onWrite = viewModel::openDialogWith,
                                    onAvatarClick = viewModel::openImage,
                                    onEdit = viewModel::openEditProfile,
                                )
                            Screen.EDIT_PROFILE ->
                                EditProfileScreen(
                                    initialFirstName = state.account?.firstName ?: "",
                                    initialLastName = state.account?.lastName ?: "",
                                    initialDescription = state.viewingUser?.description ?: "",
                                    currentAvatarUrl = state.account?.avatarUrl,
                                    busy = state.busy,
                                    onBack = viewModel::onBack,
                                    onSave = viewModel::saveProfile,
                                )
                            Screen.CHAT -> {
                                val currentChat = state.currentChat
                                val chatId = currentChat?.id
                                val pendingForChat = chatId?.let { state.pendingSends[it] }.orEmpty()
                                val visibleMessages =
                                    remember(state.messages, pendingForChat) {
                                        if (pendingForChat.isEmpty()) {
                                            state.messages
                                        } else {
                                            (state.messages + pendingForChat).sortedBy { it.time }
                                        }
                                    }
                                val mergedContacts =
                                    remember(state.contacts, state.groupMembers) {
                                        if (state.groupMembers.isEmpty()) {
                                            state.contacts
                                        } else {
                                            state.contacts + state.groupMembers.mapValues { it.value.name }
                                        }
                                    }
                                val senderAvatars =
                                    remember(state.contactsList, state.groupMembers) {
                                        val base = state.contactsList.associate { it.id to it.avatarUrl }
                                        if (state.groupMembers.isEmpty()) {
                                            base
                                        } else {
                                            base +
                                                state.groupMembers.mapValues { it.value.avatarUrl }
                                        }
                                    }
                                val chatTyping = chatId?.let { state.typing[it] }
                                val typingText =
                                    remember(chatId, chatTyping, currentChat?.isDialog, mergedContacts) {
                                        state.typingText(chatId, mergedContacts)
                                    }
                                val downloadedFileIds = remember(state.downloadedFiles) { state.downloadedFiles.keys }
                                val onOpenGroup: () -> Unit =
                                    remember(currentChat, viewModel) {
                                        {
                                            if (currentChat != null) viewModel.openGroup(currentChat)
                                        }
                                    }
                                ChatScreen(
                                    chat = currentChat,
                                    messages = visibleMessages,
                                    myId = state.account?.userId ?: -1L,
                                    contacts = mergedContacts,
                                    senderAvatars = senderAvatars,
                                    unreadAtOpen = state.openUnreadCount,
                                    busy = state.busy,
                                    error = state.error,
                                    loadingOlder = state.loadingOlder,
                                    replyingTo = state.replyingTo,
                                    sendingAttachment = state.sendingAttachment,
                                    stagedMedia = state.stagedMedia,
                                    initialDraft = state.draft,
                                    typingText = typingText,
                                    onlineUsers = state.onlineUsers,
                                    presence = state.presence,
                                    onLoadOlder = viewModel::loadOlder,
                                    onBack = viewModel::backToChats,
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
                                    onDeleteMessage = viewModel::deleteMessage,
                                    onRetrySend = viewModel::retrySend,
                                    onDiscardSend = viewModel::discardPendingSend,
                                    onLinkClick = viewModel::openLink,
                                    onSendVoice = viewModel::sendVoice,
                                    onSendVideoNote = viewModel::sendVideoNote,
                                    onVoiceClick = viewModel::toggleVoice,
                                    onVoiceSeek = viewModel::seekVoice,
                                    playingVoice = state.playingVoice,
                                    onVideoNoteClick = viewModel::toggleVideoNote,
                                    playingVideoNote = state.playingVideoNote,
                                    onFileClick = viewModel::openOrDownloadFile,
                                    downloadedFiles = downloadedFileIds,
                                    downloadingFiles = state.downloadingFiles,
                                    onCancelReply = viewModel::cancelReply,
                                    onDeleteChat = viewModel::deleteCurrentChat,
                                    onLeaveGroup = viewModel::leaveCurrentGroup,
                                    onOpenGroup = onOpenGroup,
                                    readMarks = state.readMarks,
                                    readingMessageId = state.readingMessageId,
                                    readMarksLoading = state.readMarksLoading,
                                    onShowReadBy = viewModel::openReadBy,
                                    onCloseReadBy = viewModel::closeReadBy,
                                    readerInfo = viewModel::readerInfo,
                                    recentEmojis = state.recentEmojis,
                                    onEmojiUsed = viewModel::recordEmojiUsed,
                                )
                            }
                            Screen.GROUP ->
                                GroupScreen(
                                    group = state.viewingGroup,
                                    members = state.groupMemberList,
                                    loading = state.groupMembersLoading,
                                    myId = state.account?.userId ?: -1L,
                                    contacts = state.contactsList,
                                    notice = state.notice,
                                    onNoticeShown = viewModel::clearNotice,
                                    onBack = viewModel::closeGroup,
                                    onOpenUser = viewModel::openUser,
                                    onAddMembers = viewModel::addMembersToGroup,
                                    onRemoveMember = viewModel::removeGroupMember,
                                    onSetAdmin = viewModel::setGroupAdmin,
                                )
                            Screen.SHARE_PICK ->
                                SharePickScreen(
                                    chats = state.chats,
                                    contacts = state.contactsList,
                                    myId = state.account?.userId ?: -1L,
                                    count = state.sharePending.size,
                                    onPick = viewModel::pickShareTarget,
                                    onCancel = viewModel::cancelShare,
                                )
                            Screen.ABOUT -> AboutScreen(onBack = viewModel::onBack)
                        }
                    }
                }
                // Full-screen image/video viewer, layered above everything.
                state.mediaViewer?.let {
                    MediaViewerOverlay(
                        viewer = it,
                        canForward = it.source != null,
                        onDownload = viewModel::downloadCurrentMedia,
                        onForward = viewModel::forwardCurrentMedia,
                        onShare = viewModel::shareCurrentMedia,
                        onClose = viewModel::closeMedia,
                    )
                }
                // Call UI, layered above everything: incoming-call prompt or the in-call screen.
                state.call?.let { call ->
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
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingScreen(reconnecting: Boolean) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator()
            if (reconnecting) {
                Text("Переподключение…", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ReconnectingBar(reconnecting: Boolean) {
    Row(
        // Edge-to-edge: sit below the status bar instead of under its icons.
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .statusBarsPadding()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            if (reconnecting) "Переподключение…" else "Подключение…",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}
