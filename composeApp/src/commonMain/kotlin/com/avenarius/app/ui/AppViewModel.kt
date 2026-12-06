package com.avenarius.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.avenarius.app.data.AppCache
import com.avenarius.app.data.CachedSession
import com.avenarius.app.data.MessageCache
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.RatePrompt
import com.avenarius.app.model.Account
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.CallState
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.DeviceContact
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.MaxLink
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.PendingAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.Poll
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.RecordedVoice
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.editable
import com.avenarius.app.model.isSavedMessages
import com.avenarius.app.model.parseMaxLink
import com.avenarius.app.model.previewLabel
import com.avenarius.app.model.remapSpans
import com.avenarius.app.net.AuthRejectedException
import com.avenarius.app.net.AuthSessionExpiredException
import com.avenarius.app.net.BlockedPage
import com.avenarius.app.net.CallEngine
import com.avenarius.app.net.CallSession
import com.avenarius.app.net.CodeResult
import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.net.FoldersUpdate
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.MaxApi
import com.avenarius.app.net.MessageHit
import com.avenarius.app.net.PasswordSetupRequiredException
import com.avenarius.app.net.Presence
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.ProfileSuspendedException
import com.avenarius.app.net.SessionInfo
import com.avenarius.app.net.SyncResult
import com.avenarius.app.net.applying
import com.avenarius.app.net.applyingOrder
import com.avenarius.app.net.swapping
import com.avenarius.app.ui.AppLinks.MAX_RECOVERY_DEFAULT
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.ThemeMode
import com.avenarius.app.ui.theme.accentOf
import com.avenarius.app.ui.theme.prefValue
import com.avenarius.app.ui.theme.themeModeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

enum class Screen {
    LOADING,
    LOGIN,
    CODE,
    PASSWORD,

    /** The server requires a login password this account hasn't set (see [CodeResult.PasswordRequiredNotSet]). */
    LOGIN_RESTRICTED,

    /** "Забыли пароль?" during sign-in: restoring the login password via the recovery e-mail. */
    PASSWORD_RESTORE,
    REGISTER,
    CHATS,
    CHAT,
    USER,
    SHARE_PICK,
    ABOUT,
    EDIT_PROFILE,
    GROUP,

    /** Settings → "Пароль для входа": set up / change / remove the login password (2FA). */
    TWOFA,
}

/** Steps of the login-password (2FA) settings flow, as in the official client. */
enum class TwoFaStep {
    /** No password yet: explanation + "Установить пароль". */
    INTRO,

    /** "Придумайте пароль" + repeat. */
    PASSWORD,

    /** "Подсказка (необязательно)". */
    HINT,

    /** "Укажите почту для восстановления пароля" / skip. */
    EMAIL,

    /** "Какой код пришёл на почту?" */
    EMAIL_CODE,

    /** "Вы установили пароль". */
    DONE_SET,

    /** Password exists: confirm it before managing. */
    CHECK,

    /** "Изменить пароль" / "Отключить пароль". */
    MANAGE,

    /** "Вы отключили пароль". */
    DONE_REMOVED,
}

/** UI state of the 2FA settings flow ([Screen.TWOFA]). */
data class TwoFaFlow(
    val step: TwoFaStep,
    /** Whether a password is currently set (null while unknown). */
    val enabled: Boolean?,
    val hint: String? = null,
    /** Linked recovery e-mail (masked), if any. */
    val email: String? = null,
    /** E-mail a verification code was just sent to. */
    val pendingEmail: String? = null,
    /** True when changing an existing password rather than setting the first one. */
    val changing: Boolean = false,
    /**
     * Error/refusal text for the current step. Kept here, not in the global `error`,
     * so a background reconnect (which clears `error` on success) can't wipe it while
     * the user is still reading it.
     */
    val notice: String? = null,
)

/** Screens that exist only with a live session (i.e. everything past the login steps). */
fun Screen.isSignedIn(): Boolean =
    when (this) {
        Screen.LOADING, Screen.LOGIN, Screen.CODE, Screen.PASSWORD, Screen.PASSWORD_RESTORE, Screen.LOGIN_RESTRICTED,
        Screen.REGISTER,
        -> false
        else -> true
    }

/** Bottom-navigation tabs on the main (CHATS) screen. */
enum class Tab { CHATS, CONTACTS, SETTINGS }

/** Steps of restoring a forgotten login password at sign-in, as in the official client. */
enum class RestoreStep { EMAIL_CODE, NEW_PASSWORD, HINT }

/** UI state of [Screen.PASSWORD_RESTORE]. */
data class PasswordRestore(
    val step: RestoreStep,
    /** Masked recovery e-mail the code went to. */
    val email: String,
    val codeLength: Int? = null,
    /** Epoch ms from which another code may be requested. */
    val resendAtMs: Long = 0L,
)

/**
 * The "печатает…" line for [chatId], or null when nobody is typing there right now.
 * Dialogs need no name; groups name one or two typists and count beyond that, as the
 * official client does.
 */
fun AppState.typingText(
    chatId: Long?,
    names: Map<Long, String>,
): String? {
    if (chatId == null) return null
    val now = nowMillis()
    val users = typing[chatId]?.filterValues { it > now }?.keys.orEmpty()
    if (users.isEmpty()) return null
    val isDialog = chats.firstOrNull { it.id == chatId }?.isDialog ?: true
    if (isDialog) return "печатает…"
    val labels = users.map { names[it] ?: "Кто-то" }
    return when (labels.size) {
        1 -> "${labels[0]} печатает…"
        2 -> "${labels[0]}, ${labels[1]} печатают…"
        else -> "${labels.size} ${plural(labels.size, "участник", "участника", "участников")} печатают…"
    }
}

/** The info pages' attachment tabs, and the attach types each asks CHAT_MEDIA for. */
enum class MediaKind(
    val label: String,
    val types: List<String>,
    val matches: (Message) -> Boolean,
) {
    MEDIA("Медиа", listOf("PHOTO", "VIDEO"), { it.media.isNotEmpty() }),
    FILES("Файлы", listOf("FILE"), { it.files.isNotEmpty() }),
    LINKS("Ссылки", listOf("SHARE"), { it.linkPreview != null }),
    VOICE("Голосовые", listOf("AUDIO"), { it.voice != null }),
}

/** One info-page tab of a chat's attachments, newest first, and where its loading stands. */
data class ChatMedia(
    val chatId: Long,
    val kind: MediaKind,
    val items: List<Message> = emptyList(),
    val loading: Boolean = true,
    /** Nothing older left to load. */
    val end: Boolean = false,
    /** The oldest message the server returned (matching the tab or not): the next page starts there. */
    val anchor: String? = null,
    /** Every id the server returned so far, to tell a page that brought nothing new. */
    val seen: Set<String> = emptySet(),
    val pages: Int = 0,
)

/** Full-screen media viewer overlay state. */
sealed interface MediaViewer {
    /** The downloadable/shareable URL of the currently shown media (null while loading). */
    val url: String?
        get() = null

    /** The message this media came from, if any (enables "forward"); null for avatars. */
    val source: Message?
        get() = null

    /** True for video (affects the suggested filename/mime on download/share). */
    val isVideo: Boolean
        get() = false

    data object Loading : MediaViewer

    data class Image(
        override val url: String,
        override val source: Message? = null,
        /** The photos the viewer swipes through (this one included); empty for a lone image. */
        val gallery: List<Image> = emptyList(),
    ) : MediaViewer

    data class Video(
        override val url: String,
        override val source: Message? = null,
    ) : MediaViewer {
        override val isVideo = true
    }
}

data class AppState(
    val screen: Screen = Screen.LOADING,
    val busy: Boolean = false,
    val error: String? = null,
    val account: Account? = null,
    val chats: List<Chat> = emptyList(),
    val currentChat: Chat? = null,
    val messages: List<Message> = emptyList(),
    val codeLength: Int = 6,
    /** True while a pull-to-refresh re-sync of the chat list is in flight. */
    val refreshing: Boolean = false,
    /** userId -> display name, for avatars and sender labels. */
    val contacts: Map<Long, String> = emptyMap(),
    /** Unread count of the open chat at the moment it was opened (for the divider). */
    val openUnreadCount: Int = 0,
    /** True while older messages are being loaded (scroll-up pagination). */
    val loadingOlder: Boolean = false,
    /** True once the top of the chat history has been reached. */
    val noMoreOlder: Boolean = false,
    /** True while the app is transparently re-establishing a dropped connection. */
    val reconnecting: Boolean = false,
    /** Non-null when a full-screen image/video viewer is open. */
    val mediaViewer: MediaViewer? = null,
    /** Optional server-provided hint shown on the password screen. */
    val passwordHint: String? = null,
    /** Masked recovery e-mail for the password step (tells the user recovery is possible). */
    val passwordEmail: String? = null,
    /** The forgotten-password flow while [Screen.PASSWORD_RESTORE] is open. */
    val restore: PasswordRestore? = null,
    /** The server's own words when it demanded a login password (shown on [Screen.LOGIN_RESTRICTED]). */
    val loginRestrictedDetail: String? = null,
    /** True when the restriction is a suspended profile (recovery, not the password dead end). */
    val loginSuspended: Boolean = false,
    /** Profile-recovery web URL for the restricted-login screen (server's `recovery-url`, or default). */
    val recoveryUrl: String = "",
    /** The login-password settings flow while [Screen.TWOFA] is open. */
    val twoFa: TwoFaFlow? = null,
    /** Selected bottom-nav tab on the main screen. */
    val tab: Tab = Tab.CHATS,
    /** Full contact list for the Contacts tab. */
    val contactsList: List<UserInfo> = emptyList(),
    /** Ids of users currently online (for the green presence dot). */
    val onlineUsers: Set<Long> = emptySet(),
    /** Last-seen info per user, for the chat header ("был(а) в сети в 08:15"). */
    val presence: Map<Long, Presence> = emptyMap(),
    /** Account privacy settings; null until the first sync (and in demo mode). */
    val privacy: Privacy? = null,
    /** Who is typing where: chatId → (userId → epoch-ms until which the hint is valid). */
    val typing: Map<Long, Map<Long, Long>> = emptyMap(),
    /** The user whose profile page is open (Screen.USER). */
    val viewingUser: UserInfo? = null,
    /** The group whose info page is open (Screen.GROUP). */
    val viewingGroup: Chat? = null,
    /** Members of [viewingGroup], resolved with names/avatars. */
    val groupMemberList: List<UserInfo> = emptyList(),
    /** True while [groupMemberList] is loading. */
    val groupMembersLoading: Boolean = false,
    /** Live results while searching by name in the new-chat dialog. */
    val searchResults: List<SearchResult> = emptyList(),
    val searching: Boolean = false,
    /** The message currently being replied to (shown as a banner above the input). */
    val replyingTo: Message? = null,
    /** True while a picked photo/video is being uploaded and sent. */
    val sendingAttachment: Boolean = false,
    /** Media shared in from another app, awaiting a chat pick (Screen.SHARE_PICK). */
    val sharePending: List<PickedMedia> = emptyList(),
    /** Media to pre-stage in the chat that's just been opened (e.g. from a share). */
    val stagedMedia: List<PickedMedia> = emptyList(),
    /** Resolved info for group senders who aren't in our contacts (name + avatar). */
    val groupMembers: Map<Long, UserInfo> = emptyMap(),
    /** Selected app theme (System/Dark/Light). */
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** How many chats may be pinned (server config); null = no limit known. */
    val pinLimit: Int? = null,
    /** Polls may be sent in 1:1 dialogs (server config). */
    val pollsInDialogs: Boolean = false,
    /** Appearance settings, persisted like [theme]. */
    val accent: Accent = Accent.BLUE,
    val uiScale: Float = 1f,
    val fontScale: Float = 1f,
    /** The chat background preset (an index into WALLPAPERS). */
    val wallpaper: Int = 1,
    /** A message awaiting a chat pick to forward it (Screen.SHARE_PICK). */
    val forwarding: List<Message> = emptyList(),
    /** "Отправка по вводу": Enter sends instead of breaking the line. */
    val sendOnEnter: Boolean = false,
    /** The emoji a double tap on a message reacts with; null = off. */
    val quickReaction: String? = null,
    /** The server's reaction picker; empty until the first sync (the UI then uses its own). */
    val reactionsMenu: List<String> = emptyList(),
    /** Signed-in devices for the "Устройства" sheet; null until loaded. */
    val sessions: List<SessionInfo>? = null,
    /** True in the offline Google Play review "demo account" session. */
    val demoMode: Boolean = false,
    /** Show the "rate the app" card on the chat list (see [AppViewModel.rateNow]). */
    val showRatePrompt: Boolean = false,
    /** Transient message shown as a snackbar (e.g. "web login confirmed"). */
    val notice: String? = null,
    /**
     * The message whose "who read this" sheet is open, if any. The sheet is a chat
     * overlay keyed by message id, so it survives the live read-mark pushes.
     */
    val readingMessageId: String? = null,
    /** Per-user read marks (userId → ms) for the open sheet's chat, live-updated. */
    val readMarks: Map<Long, Long> = emptyMap(),
    /** True while the read marks for a freshly opened sheet are being refreshed. */
    val readMarksLoading: Boolean = false,
    /**
     * A URL the app couldn't handle itself and wants opened in a browser. The UI
     * consumes it and calls [consumedExternalLink].
     */
    val openExternally: String? = null,
    /** The saved unsent text of the chat being opened (restored into the input). */
    val draft: String = "",
    /** Saved unsent text per chat id, previewed in the chat list ("Черновик: …"). */
    val drafts: Map<Long, String> = emptyMap(),
    /** fileId -> platform reference, for attachments already saved to the device. */
    val downloadedFiles: Map<Long, String> = emptyMap(),
    /** File attachments being fetched right now, as fileId -> fraction done (0..1). */
    val downloadingFiles: Map<Long, Float> = emptyMap(),
    /** Size of the cached conversation data (snapshot, drafts, message history). */
    val dataCacheBytes: Long = 0,
    /** Size of Coil's on-disk thumbnail cache — usually the bulk of it. */
    val imageCacheBytes: Long = 0,
    /**
     * Messages created locally whose attachments are still uploading, keyed by chat.
     *
     * Kept out of [messages] on purpose: that list is cleared whenever a chat is
     * left or opened, which would drop an in-flight send from view while it was
     * still running. These survive navigation and reappear with the chat.
     */
    val pendingSends: Map<Long, List<Message>> = emptyMap(),
    /** False until the first successful sync of this launch (drives the status bar text). */
    val syncedOnce: Boolean = false,
    /** The voice message playing right now, if any. */
    val playingVoice: PlayingVoice? = null,
    /** The round video message playing right now, if any. */
    val playingVideoNote: PlayingVideoNote? = null,
    /** The in-progress voice/video call (ringing, dialing, or active), or null. */
    val call: CallState? = null,
    /** The open info page's attachment tab. */
    val infoMedia: ChatMedia? = null,
    /** The chat being opened should start with its in-chat search showing (the info page's «Найти»). */
    val searchOnOpen: Boolean = false,
    /** The info page whose «Найти» showed the open chat: back from the chat returns there. */
    val searchBackTo: Screen? = null,
    /** That «Найти» opened the chat itself (it was not open under the page): back closes it too. */
    val searchOpenedChat: Boolean = false,
    /** Marker for the next page of the chat-list search's public results; null: no more. */
    val searchMarker: Long? = null,
    /** The chat-list search's «СООБЩЕНИЯ»: one hit per chat. */
    val messageHits: List<MessageHit> = emptyList(),
    /** The server's hits for the open chat's in-chat search. */
    val chatSearchHits: List<Message> = emptyList(),
    /** A message of the open chat to scroll to and flash once it is loaded (a search hit). */
    val jumpTo: String? = null,
    /** The message whose «Реакции» sheet is open, if any. */
    val reactionsMessageId: String? = null,
    /** Who reacted with what in that sheet (emoji → user ids); null while loading. */
    val reactedBy: Map<String, List<Long>>? = null,
    /** Bot buttons whose press is on its way to the server. */
    val pressingButtons: Set<BotButton> = emptySet(),
    /** Settings → Безопасность → Чёрный список; null while loading. */
    val blockedUsers: List<UserInfo>? = null,
    /** The account's server-side chat folders, in their order («Все» included); empty = none (or not loaded). */
    val folders: List<ChatFolder> = emptyList(),
    /** The server's folder order as it sent it: system folders that come as an id alone are kept, so a reorder sends them back. */
    val folderOrder: List<String> = emptyList(),
    /** The sticker panel's sets and recents, loaded once a session; null until then. */
    val stickerShelf: StickerShelf? = null,
    /** Stickers fetched so far, by id. */
    val stickers: Map<Long, Sticker> = emptyMap(),
) {
    /**
     * The open chat's messages with its still-sending bubbles merged in.
     *
     * Ordered by time, not appended: a bubble that failed a while ago belongs where
     * it was written, so anything sent since shows up below it rather than above.
     */
    val visibleMessages: List<Message>
        get() {
            val pending = currentChat?.let { pendingSends[it.id] }.orEmpty()
            return if (pending.isEmpty()) messages else (messages + pending).sortedBy { it.time }
        }
}

/**
 * Holds all app state and drives the [MaxClient]. Lives in commonMain, so the
 * exact same logic runs on Android and on desktop.
 */
class AppViewModel(
    private val prefs: Prefs,
    // The client is app-scoped (shared with the background service), so the
    // ViewModel must NOT create or tear it down — it's injected.
    realClient: MaxApi,
    private val cache: AppCache = AppCache(prefs.storage),
    private val messageCache: MessageCache = MessageCache(prefs.storage),
    /** Pause before re-sending a recording the server wasn't ready for; 0 in tests. */
    private val voiceSendRetryDelayMs: Long = VOICE_SEND_RETRY_DELAY_MS,
    /** The audio player. Substituted in tests, which must not touch the real one. */
    private val voicePlayer: VoicePlayback = VoiceAudio,
    /**
     * Orchestrates voice/video calls (STAGE 1 + STAGE 2 + WebRTC). App-scoped on
     * Android (shared with the background service so an inbound call rings without
     * the Activity); the default is for desktop and tests.
     */
    private val callSession: CallSession = CallSession(realClient, ::nowMillis),
) : ViewModel() {
    // Swappable: the demo login (Google Play review account) replaces this with an
    // offline [DemoMaxApi] so it never touches the real servers. [originalClient] is
    // the real one, restored on logout.
    private val originalClient: MaxApi = realClient
    private var client: MaxApi = realClient

    /** The live media engine, for the call screen's video renderers. */
    fun currentCallEngine(): CallEngine? = callSession.engine

    private val _state =
        MutableStateFlow(
            AppState(
                theme = themeModeOf(prefs.theme),
                accent = accentOf(prefs.accent),
                uiScale = prefs.uiScale,
                fontScale = prefs.fontScale,
                sendOnEnter = prefs.sendOnEnter,
                quickReaction = prefs.quickReaction,
                wallpaper = prefs.chatWallpaper,
            ),
        )

    /** Who qualifies for the rating card; persisted per install. */
    private val ratePrompt = RatePrompt(prefs.storage)
    private var ratePromptShownThisSession = false
    private var lastCallEndAt = 0L
    private var lastReconnectAt = 0L
    val state: StateFlow<AppState> = _state.asStateFlow()

    /** Persists and applies the selected app theme. */
    fun setTheme(mode: ThemeMode) {
        prefs.theme = mode.prefValue()
        _state.update { it.copy(theme = mode) }
    }

    fun setAccent(accent: Accent) {
        prefs.accent = accent.name
        _state.update { it.copy(accent = accent) }
    }

    fun setUiScale(scale: Float) {
        prefs.uiScale = scale
        _state.update { it.copy(uiScale = prefs.uiScale) }
    }

    fun setFontScale(scale: Float) {
        prefs.fontScale = scale
        _state.update { it.copy(fontScale = prefs.fontScale) }
    }

    /**
     * Handles a link the user tapped (in a message) or opened from outside the app.
     *
     * A Max link is resolved in-app; anything else is left to the caller, which
     * returns false so it can hand the URL to the browser.
     */
    fun openLink(url: String): Boolean {
        when (val link = parseMaxLink(url) ?: return false) {
            is MaxLink.JoinCall -> _state.update { it.copy(notice = "Групповые звонки по ссылке пока не поддерживаются") }
            is MaxLink.Invite -> openInvite(link)
        }
        return true
    }

    // ---------------------------------------------------------------------
    // Calls
    // ---------------------------------------------------------------------

    /** Places an outgoing call to [userId]. Ignored in demo mode. */
    fun startCall(
        userId: Long,
        isVideo: Boolean,
    ) {
        if (_state.value.demoMode) {
            _state.update { it.copy(notice = "Звонки недоступны в демо-режиме") }
            return
        }
        val chatId = _state.value.currentChat?.id ?: userId
        val name = _state.value.contacts[userId] ?: _state.value.currentChat?.title
        val avatar =
            _state.value.contactsList
                .firstOrNull { it.id == userId }
                ?.avatarUrl
        callSession.placeCall(userId, chatId, isVideo, peerName = name, peerAvatarUrl = avatar)
    }

    fun acceptCall() = callSession.accept()

    fun declineCall() = callSession.decline()

    fun hangupCall() = callSession.hangup()

    fun toggleCallMic() = callSession.toggleMic()

    fun toggleCallCamera() = callSession.toggleCamera()

    fun switchCallCamera() = callSession.switchCamera()

    /** Dismisses an ENDED call from the UI. */
    fun dismissCall() = callSession.clear()

    /**
     * Opens what an invite points at: a chat we are already in, or one the server
     * lets us join.
     */
    private fun openInvite(invite: MaxLink.Invite) {
        // Already a member? Then this is just a pointer to a chat we have.
        knownChatFor(invite)?.let { chat ->
            openChat(chat)
            return
        }
        if (prefs.token == null) {
            // Not signed in yet: remember it and act once the session is up.
            pendingInvite = invite
            return
        }
        launchBusy {
            val outcome = joinByAnyForm(invite)
            val joined = outcome.getOrNull()
            if (outcome.isFailure) {
                // The server didn't recognise the invite in any form we know. Hand it
                // to the browser rather than leaving a tap that appears to do nothing.
                _state.update {
                    it.copy(
                        notice = "Ссылку не удалось открыть в приложении",
                        openExternally = invite.url,
                        error = null,
                    )
                }
                return@launchBusy
            }
            if (joined != null) {
                _state.update { s ->
                    val merged =
                        if (s.chats.any { it.id == joined.id }) {
                            s.chats.map { if (it.id == joined.id) joined else it }
                        } else {
                            s.chats + joined
                        }
                    s.copy(chats = merged.sortedByDescending { it.lastEventTime })
                }
                openChat(joined)
                return@launchBusy
            }
            // The server accepted the join but didn't describe the chat: re-sync and
            // find it by its link rather than guessing at the reply's shape. Awaited,
            // so the lookup below sees the fresh list.
            resync()
            val found = knownChatFor(invite)
            if (found != null) {
                openChat(found)
            } else {
                _state.update {
                    it.copy(notice = "Ссылку не удалось открыть в приложении", openExternally = invite.url)
                }
            }
        }
    }

    /**
     * Joins with whichever spelling of the invite the server accepts.
     *
     * The hash alone is what the official client sends, so it is tried first; the
     * other forms cover a deployment that wants the whole link. Only if every form is
     * refused does this fail — the caller then falls back to a browser.
     */
    private suspend fun joinByAnyForm(invite: MaxLink.Invite): Result<Chat?> {
        var last: Result<Chat?> = Result.failure(IllegalStateException("Ссылка не найдена"))
        for (form in listOf(invite.token, invite.url, invite.link).distinct()) {
            last = runCatching { client.joinByLink(form) }
            if (last.isSuccess) return last
        }
        return last
    }

    /** Called once the UI has opened [AppState.openExternally]. */
    fun consumedExternalLink() = _state.update { it.copy(openExternally = null) }

    /** A chat we already have whose public link points at the same thing as [invite]. */
    private fun knownChatFor(invite: MaxLink.Invite): Chat? =
        _state.value.chats.firstOrNull { chat ->
            val parsed = chat.link?.let { parseMaxLink(it) }
            parsed is MaxLink.Invite && parsed.token == invite.token
        }

    // An invite that arrived before the session was up.
    private var pendingInvite: MaxLink.Invite? = null

    /** Opens the "About" screen. */
    fun openAbout() = _state.update { it.copy(screen = Screen.ABOUT) }

    // ------------------------------------------------------------------ login password (2FA)

    private var twoFaTrackId: String? = null
    private var twoFaPassword: String? = null
    private var twoFaHint: String? = null
    private var twoFaEmailVerified = false

    /** Opens Settings → "Пароль для входа". Asks the server for the current state first. */
    fun openTwoFa() {
        val known = _state.value.account?.twoFaEnabled
        twoFaTrackId = null
        twoFaPassword = null
        twoFaHint = null
        twoFaEmailVerified = false
        _state.update {
            it.copy(
                screen = Screen.TWOFA,
                error = null,
                twoFa = TwoFaFlow(step = if (known == true) TwoFaStep.CHECK else TwoFaStep.INTRO, enabled = known),
            )
        }
        viewModelScope.launch {
            // The official client asks for details on a track; try track-less first (no
            // side effects), then open a track and keep it for the steps that follow.
            var details = runCatching { client.twoFaDetails(null) }.getOrNull()
            if (details?.enabled == null) {
                details =
                    runCatching {
                        val track = client.twoFaCreateTrack()
                        twoFaTrackId = track
                        client.twoFaDetails(track)
                    }.getOrElse { e ->
                        // e.g. the server's "password can be changed only 24 h after
                        // login" — show it here rather than on the first tap.
                        _state.update { s -> s.copy(twoFa = s.twoFa?.copy(notice = e.message)) }
                        null
                    } ?: details
            }
            details ?: return@launch
            val enabled = details.enabled ?: known
            _state.update { s ->
                val flow = s.twoFa ?: return@update s
                // Only re-route while still on the entry step — never yank the user out
                // of a step they have already started.
                val step =
                    when {
                        flow.step != TwoFaStep.INTRO && flow.step != TwoFaStep.CHECK -> flow.step
                        enabled == true -> TwoFaStep.CHECK
                        else -> TwoFaStep.INTRO
                    }
                s.copy(
                    twoFa = flow.copy(step = step, enabled = enabled, hint = details.hint, email = details.email),
                    account = if (enabled != null) s.account?.copy(twoFaEnabled = enabled) else s.account,
                )
            }
        }
    }

    fun closeTwoFa() = _state.update { it.copy(screen = Screen.CHATS, tab = Tab.SETTINGS, twoFa = null, error = null) }

    /** Moves the flow on; a step change also retires the previous step's notice. */
    private fun updateTwoFa(block: (TwoFaFlow) -> TwoFaFlow) =
        _state.update { s -> s.copy(twoFa = s.twoFa?.let(block)?.copy(notice = null)) }

    /** [launchBusy] for the 2FA flow: failures land in [TwoFaFlow.notice], not the global error. */
    private fun launchTwoFa(block: suspend () -> Unit) {
        _state.update { s -> s.copy(busy = true, twoFa = s.twoFa?.copy(notice = null)) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { s -> s.copy(twoFa = s.twoFa?.copy(notice = e.message ?: "Ошибка")) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** "Установить пароль" on the intro step. */
    fun twoFaStartSetup() =
        launchTwoFa {
            if (twoFaTrackId == null) twoFaTrackId = client.twoFaCreateTrack()
            updateTwoFa { it.copy(step = TwoFaStep.PASSWORD, changing = false) }
        }

    /** "Изменить пароль" on the manage step (track already password-confirmed). */
    fun twoFaChangePassword() = updateTwoFa { it.copy(step = TwoFaStep.PASSWORD, changing = true) }

    fun twoFaSubmitPassword(
        password: String,
        repeat: String,
    ) {
        if (password != repeat) {
            _state.update { s -> s.copy(twoFa = s.twoFa?.copy(notice = "Пароли не совпадают, попробуйте ещё раз")) }
            return
        }
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            client.twoFaValidatePassword(track, password)
            twoFaPassword = password
            updateTwoFa { it.copy(step = TwoFaStep.HINT) }
        }
    }

    /** Hint step; a blank hint is simply skipped. */
    fun twoFaSubmitHint(hint: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            val h = hint.trim().ifBlank { null }
            if (h != null) client.twoFaValidateHint(track, h)
            twoFaHint = h
            // The official client asks for a recovery e-mail only when none is linked.
            if (_state.value.twoFa?.email == null) {
                updateTwoFa { it.copy(step = TwoFaStep.EMAIL) }
            } else {
                commitTwoFaPassword()
            }
        }

    fun twoFaSubmitEmail(email: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            val e = email.trim()
            client.twoFaVerifyEmail(track, e)
            updateTwoFa { it.copy(step = TwoFaStep.EMAIL_CODE, pendingEmail = e) }
        }

    /** "Пропустить" on the e-mail step. */
    fun twoFaSkipEmail() = launchTwoFa { commitTwoFaPassword() }

    fun twoFaSubmitEmailCode(code: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Настройка пароля не начата")
            client.twoFaCheckEmail(track, code.trim())
            twoFaEmailVerified = true
            commitTwoFaPassword()
        }

    private suspend fun commitTwoFaPassword() {
        val track = twoFaTrackId ?: error("Настройка пароля не начата")
        val password = twoFaPassword ?: error("Пароль не задан")
        val changing = _state.value.twoFa?.changing == true
        client.twoFaSet(track, password, twoFaHint, update = changing, withEmail = twoFaEmailVerified)
        twoFaPassword = null
        _state.update { s ->
            s.copy(
                account = s.account?.copy(twoFaEnabled = true),
                twoFa = s.twoFa?.copy(step = TwoFaStep.DONE_SET, enabled = true, hint = twoFaHint),
            )
        }
    }

    /** Confirms the existing password (manage/remove need a password-confirmed track). */
    fun twoFaCheckPassword(password: String) =
        launchTwoFa {
            val track = twoFaTrackId ?: client.twoFaCreateTrack().also { twoFaTrackId = it }
            twoFaTrackId = client.twoFaCheckPassword(track, password)
            updateTwoFa { it.copy(step = TwoFaStep.MANAGE) }
        }

    /** "Отключить пароль" (after the confirmation dialog). */
    fun twoFaDisable() =
        launchTwoFa {
            val track = twoFaTrackId ?: error("Сначала подтвердите пароль")
            client.twoFaRemove(track)
            _state.update { s ->
                s.copy(
                    account = s.account?.copy(twoFaEnabled = false),
                    twoFa = s.twoFa?.copy(step = TwoFaStep.DONE_REMOVED, enabled = false, hint = null),
                )
            }
        }

    // Where the profile editor was opened from (our profile page or Settings), to go back there.
    private var editProfileReturn = Screen.CHATS

    /** Opens the edit-profile screen (for the signed-in user). */
    fun openEditProfile() {
        val s = _state.value
        val myId = s.account?.userId ?: return
        editProfileReturn = s.screen
        _state.update { it.copy(screen = Screen.EDIT_PROFILE) }
        // From Settings our profile isn't loaded: fetch it, or the bio field would start
        // blank and saving would wipe the bio.
        if (s.viewingUser?.id != myId) {
            _state.update { it.copy(viewingUser = null) }
            viewModelScope.launch {
                runCatching { client.fetchUser(myId) }.getOrNull()?.let { me ->
                    _state.update { if (it.screen == Screen.EDIT_PROFILE) it.copy(viewingUser = me) else it }
                }
            }
        }
    }

    private fun AppState.leavingEditProfile() =
        copy(screen = editProfileReturn, viewingUser = viewingUser.takeIf { editProfileReturn == Screen.USER })

    /**
     * Saves the profile: uploads [avatar] (if any) as the new photo, then PROFILE-updates
     * name + bio. On success refreshes our account/profile and goes back where the editor was opened from.
     */
    fun saveProfile(
        firstName: String,
        lastName: String,
        description: String,
        avatar: PickedMedia?,
    ) {
        val myId = _state.value.account?.userId ?: return
        launchBusy {
            val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime, profile = true).token }
            client.updateProfile(
                firstName.trim(),
                lastName.trim().ifBlank { null },
                description.trim().ifBlank { null },
                token,
            )
            // Re-fetch our own profile so the new avatar/bio show immediately.
            val me = runCatching { client.fetchUser(myId) }.getOrNull()
            _state.update { s ->
                s
                    .copy(
                        account =
                            s.account?.copy(
                                firstName = firstName.trim(),
                                lastName = lastName.trim().ifBlank { null },
                                avatarUrl = me?.avatarUrl ?: s.account.avatarUrl,
                            ),
                        viewingUser = me ?: s.viewingUser,
                    ).leavingEditProfile()
            }
        }
    }

    private var pendingPhone: String? = null

    // Google Play review "demo account": this phone + code starts an offline session.
    private var demoPending = false

    /**
     * A media send in progress: its items and whatever has uploaded so far. Held
     * here rather than in [AppState] because it owns live content handles; the
     * state only carries what the bubble needs to draw itself.
     */
    private class OutgoingSend(
        val chatId: Long,
        val cid: Long,
        val caption: String,
        val replyToId: String?,
        val items: List<PickedMedia>,
        /** Set instead of [items] when this send is one self-contained recording. */
        val solo: SoloRecording? = null,
        /** Parallel to [items]; non-null once that item has uploaded. */
        val attaches: MutableList<OutAttach?> = MutableList(items.size) { null },
    ) {
        /** A solo send has one attachment, tracked separately from [attaches]. */
        var soloAttach: OutAttach? = null
    }

    /**
     * A recording sent on its own: a voice message or a round video message. They
     * differ only in which upload they use and how they are drawn, so they share the
     * send, retry and cancel machinery.
     */
    private class SoloRecording(
        val content: MediaContent,
        val durationSeconds: Int,
        val isVideoNote: Boolean,
    )

    // Retry material for the bubbles in [AppState.pendingSends], keyed by cid.
    private val outgoing = mutableMapOf<Long, OutgoingSend>()

    private var lastCid = 0L

    /**
     * A client id for an outgoing message. Wall-clock millis on its own can repeat —
     * two sends inside the same millisecond would share a cid, which the server uses
     * to deduplicate and we use to match a bubble to its echo — so it only ever
     * moves forward.
     */
    private fun nextCid(): Long {
        val now = nowMillis()
        lastCid = if (now > lastCid) now else lastCid + 1
        return lastCid
    }

    // cids with an upload/send job running, so a retry can't double-fire.
    private val activeSends = mutableMapOf<Long, Job>()

    // Users already asked for this session (whether or not the server answered). Declared
    // before init, which resolves titles on its first sync.
    private val askedUsers = mutableSetOf<Long>()

    // Unsent per-chat input, loaded once and written back on a debounce.
    private val drafts: MutableMap<Long, String> by lazy { cache.drafts().toMutableMap() }
    private var draftFlushJob: Job? = null

    init {
        // Mirror the call session's state into AppState for the call UI.
        viewModelScope.launch {
            callSession.state.collect { call ->
                if (call?.status == CallStatus.ENDED) lastCallEndAt = nowMillis()
                // A call is never the moment to ask for a rating.
                _state.update { it.copy(call = call, showRatePrompt = it.showRatePrompt && call == null) }
            }
        }
        // An inbound call is ringing (the session picks it up itself); we only know the
        // caller's name/avatar, so supply those for the call UI.
        viewModelScope.launch {
            originalClient.incomingCalls.collect { call ->
                val name = _state.value.contacts[call.callerId]
                val avatar =
                    _state.value.contactsList
                        .firstOrNull { it.id == call.callerId }
                        ?.avatarUrl
                if (name != null || avatar != null) callSession.setPeerInfo(call.conversationId, name, avatar)
            }
        }
        // Forward server-pushed messages into whichever chat is open AND keep the
        // chat-list row live (preview text, timestamp, unread badge, ordering).
        viewModelScope.launch {
            client.incoming.collect { msg ->
                clearTyping(msg.chatId, msg.senderId)
                val openChatId = _state.value.currentChat?.id
                val isOpen = openChatId == msg.chatId
                val fromMe =
                    _state.value.account
                        ?.userId
                        ?.let { it == msg.senderId } ?: false
                val alreadyShown = isOpen && _state.value.messages.any { it.id != null && it.id == msg.id }
                _state.update { s ->
                    // Replace an existing message (picks up edits/reaction changes if
                    // they arrive as op128) or append a genuinely new one.
                    val messages =
                        when {
                            !isOpen -> s.messages
                            alreadyShown -> s.messages.map { if (it.id == msg.id) msg else it }
                            else -> s.messages + msg
                        }
                    // Our own echo (matched on the cid we sent): the server's copy is
                    // now in the list, so the local bubble has done its job.
                    val prunedPending =
                        msg.cid?.let { cid ->
                            outgoing.remove(cid)
                            s.pendingSends.minusPending(msg.chatId, cid)
                        } ?: s.pendingSends
                    val known = s.chats.any { it.id == msg.chatId }
                    val updated =
                        if (known) {
                            s.chats.withLastMessage(msg).map { c ->
                                // Bump the badge only for chats we aren't looking at,
                                // and never for our own (echoed) messages.
                                if (c.id == msg.chatId && !isOpen && !fromMe) c.copy(unreadCount = c.unreadCount + 1) else c
                            }
                        } else {
                            // A message for a chat not in our list: a dialog we deleted that
                            // the other side revived, or a new dialog whose NOTIF_CHAT we
                            // missed. Synthesize a row so it appears immediately (the title
                            // is refined on the next sync). For a 1:1 dialog the chatId is
                            // myId xor otherUserId, so it equals myId xor senderId here.
                            val myId = s.account?.userId
                            val isDialog = myId != null && msg.chatId == (myId xor msg.senderId)
                            val title =
                                if (isDialog) s.contacts[msg.senderId] ?: "Диалог ${msg.chatId}" else "Чат"
                            s.chats +
                                Chat(
                                    id = msg.chatId,
                                    title = title,
                                    lastMessageText = msg.previewLabel(),
                                    lastEventTime = msg.time,
                                    lastSenderId = msg.senderId,
                                    lastMessageTime = msg.time,
                                    unreadCount = if (fromMe) 0 else 1,
                                    isDialog = isDialog,
                                )
                        }
                    s.copy(
                        messages = messages,
                        pendingSends = prunedPending,
                        chats = updated.sortedByDescending { it.lastEventTime },
                    )
                }
                // We're looking at this chat -> immediately mark the new message read.
                // The mark is the message's own (server) time: "now" would also mark
                // anything that arrived after it as read.
                val mid = msg.id
                if (isOpen && mid != null) {
                    runCatching { client.markRead(msg.chatId, mid, msg.time) }
                }
                if (isOpen && !fromMe) resolveUnknownSenders(listOf(msg))
            }
        }
        // Apply read-mark updates (op130): turn our sent messages ✓ -> ✓✓ live.
        viewModelScope.launch {
            client.readMarks.collect { rm ->
                val myId = _state.value.account?.userId ?: return@collect
                // Our own mark: we read this chat on another device (e.g. the official app).
                if (rm.userId == myId) {
                    // shortcut: a partial read elsewhere also clears the whole badge; count the messages after the mark if that matters.
                    _state.update { s -> s.copy(chats = s.chats.map { if (it.id == rm.chatId) it.copy(unreadCount = 0) else it }) }
                    return@collect
                }
                // Only the OTHER party reading our messages flips them to ✓✓.
                _state.update { s ->
                    // Persist the new read mark on the chat so re-opening it (same
                    // session) still shows ✓✓ — not just the currently open messages.
                    val chats =
                        s.chats.map {
                            if (it.id == rm.chatId) {
                                it.copy(
                                    otherReadMark = maxOf(it.otherReadMark, rm.mark),
                                    readMarks = it.readMarks.plusMark(rm.userId, rm.mark),
                                )
                            } else {
                                it
                            }
                        }
                    val current =
                        s.currentChat?.let {
                            if (it.id == rm.chatId) {
                                it.copy(
                                    otherReadMark = maxOf(it.otherReadMark, rm.mark),
                                    readMarks = it.readMarks.plusMark(rm.userId, rm.mark),
                                )
                            } else {
                                it
                            }
                        }
                    // Keep an open "who read this" sheet current too.
                    val sheetMarks = if (s.currentChat?.id == rm.chatId) s.readMarks.plusMark(rm.userId, rm.mark) else s.readMarks
                    val messages =
                        if (s.currentChat?.id == rm.chatId) {
                            s.messages.map { m ->
                                if (m.senderId == myId && m.time <= rm.mark && m.status != MessageStatus.READ) {
                                    m.copy(status = MessageStatus.READ)
                                } else {
                                    m
                                }
                            }
                        } else {
                            s.messages
                        }
                    s.copy(chats = chats, currentChat = current, messages = messages, readMarks = sheetMarks)
                }
            }
        }
        // Live presence: flip the green dot on/off as contacts come and go.
        viewModelScope.launch {
            client.presence.collect { p ->
                _state.update {
                    it.copy(
                        onlineUsers = if (p.online) it.onlineUsers + p.userId else it.onlineUsers - p.userId,
                        presence = it.presence + (p.userId to p),
                    )
                }
            }
        }
        // Typing pushes (op129): remember who is typing where and forget them after
        // TYPING_TTL_MS without a repeat (the sender re-sends every few seconds while typing).
        viewModelScope.launch {
            client.typing.collect { t ->
                if (t.userId == _state.value.account?.userId) return@collect
                val until = nowMillis() + TYPING_TTL_MS
                _state.update { s ->
                    val perChat = (s.typing[t.chatId] ?: emptyMap()) + (t.userId to until)
                    s.copy(typing = s.typing + (t.chatId to perChat))
                }
                launch {
                    delay(TYPING_TTL_MS)
                    pruneTyping(t.chatId)
                }
            }
        }
        // Live reaction counts (op155): the push has counts only, so we keep our own
        // reaction flag from local state and just refresh the numbers/emojis.
        viewModelScope.launch {
            client.reactionUpdates.collect { u ->
                _state.update { s ->
                    if (s.currentChat?.id != u.chatId) {
                        s
                    } else {
                        s.copy(
                            messages =
                                s.messages.map { m ->
                                    if (m.id != u.messageId) {
                                        m
                                    } else {
                                        val mineEmoji = m.reactions.firstOrNull { it.mine }?.emoji
                                        m.copy(reactions = u.reactions.map { it.copy(mine = it.emoji == mineEmoji) })
                                    }
                                },
                        )
                    }
                }
            }
        }
        // Live chat-list updates (op135): a chat created/updated (added to a group,
        // a new dialog from someone) appears immediately instead of only after sync.
        viewModelScope.launch {
            client.chatUpdates.collect { chat ->
                _state.update { s ->
                    // Resolve a dialog's title from our contacts if the push lacked one.
                    val resolved =
                        if (chat.isDialog && chat.title.startsWith("Диалог ") && s.account != null) {
                            s.contacts[chat.id xor s.account.userId]?.let { chat.copy(title = it) } ?: chat
                        } else {
                            chat
                        }

                    // Mute state lives in the config, not on the chat object, and a title we
                    // already resolved beats the push's placeholder: keep ours.
                    fun over(old: Chat) =
                        resolved.copy(
                            muted = old.muted,
                            favIndex = old.favIndex,
                            title = if (resolved.title.startsWith("Диалог ")) old.title else resolved.title,
                        )
                    val merged =
                        if (s.chats.any { it.id == chat.id }) {
                            s.chats.map { if (it.id == chat.id) over(it) else it }
                        } else {
                            s.chats + resolved
                        }
                    s.copy(
                        chats = merged.sortedByDescending { it.lastEventTime },
                        // The open chat follows too, so its pinned bar is right after someone (un)pins.
                        currentChat = s.currentChat?.let { if (it.id == chat.id) over(it) else it },
                    )
                }
                // A pushed dialog from a non-contact still reads "Диалог <id>" — resolve it.
                resolveDialogTitles()
            }
        }
        // Folders changed on another device (op277).
        viewModelScope.launch {
            client.folderUpdates.collect { u ->
                _state.update { it.copy(folders = it.folders.applying(u), folderOrder = it.folderOrder.applyingOrder(u)) }
                // Pins travel with the folder: a pin made or removed elsewhere lands here too.
                applyFolderPins()
            }
        }
        // The other party deleted a message (op142): drop it from the open chat live.
        viewModelScope.launch {
            client.deletions.collect { d ->
                _state.update { s ->
                    if (s.currentChat?.id != d.chatId) {
                        s
                    } else {
                        s.copy(messages = s.messages.filterNot { it.id != null && it.id in d.messageIds })
                    }
                }
            }
        }
        // Auto-reconnect transparently whenever the connection drops — from ANY signed-in
        // screen. A drop is a one-shot event: ignoring it because the user happened to be
        // in settings left the app offline until restart (every request then failed
        // with "Нет соединения с сервером").
        viewModelScope.launch {
            client.drops.collect {
                if (prefs.token != null && _state.value.screen.isSignedIn()) connectWithRetry(freshSession = false)
            }
        }
        // Safety net for a drop that slipped through anyway (e.g. one that arrived while
        // the client was being swapped): whenever a signed-in screen is shown on a dead
        // transport, bring the connection back.
        viewModelScope.launch {
            _state
                .map { it.screen }
                .distinctUntilChanged()
                .collect { screen ->
                    if (screen.isSignedIn() && prefs.token != null && !_state.value.demoMode && !client.isConnected) {
                        connectWithRetry(freshSession = false)
                    }
                }
        }
        // Keep the warm-start snapshot fresh. Collected from the state (rather than
        // written at each mutation site) so every path that changes the chat list —
        // sync, live pushes, late dialog-title resolution — is covered. conflate()
        // plus a trailing delay throttles it to at most one write per interval.
        viewModelScope.launch {
            _state
                .map(::cacheableSnapshot)
                .distinctUntilChanged()
                .conflate()
                .collect { snapshot ->
                    if (snapshot != null) {
                        cache.saveSession(snapshot.copy(savedAt = nowMillis()))
                        delay(CACHE_WRITE_THROTTLE_MS)
                    }
                }
        }
        // Keep each open chat's cached tail current. Driven off the state so every
        // path is covered — history fetches, live pushes, edits, deletions — and
        // throttled the same way as the session snapshot.
        viewModelScope.launch {
            _state
                .map { s -> s.currentChat?.id?.let { id -> id to s.messages } }
                .distinctUntilChanged()
                .conflate()
                .collect { open ->
                    // An empty list is "not loaded yet" far more often than "this chat
                    // is empty", so it is left alone rather than wiping a good cache.
                    if (open != null && open.second.isNotEmpty() && !_state.value.demoMode) {
                        messageCache.save(open.first, open.second)
                        delay(CACHE_WRITE_THROTTLE_MS)
                    }
                }
        }
        // Auto-login if we already have a token.
        if (prefs.token == null) {
            _state.update { it.copy(screen = Screen.LOGIN) }
        } else {
            restoreCachedSession()
            connectWithRetry(freshSession = true)
        }
    }

    /**
     * The slice of the state worth persisting, or null when there is nothing to
     * cache (not signed in, or in the offline demo session — whose fake data must
     * never overwrite a real account's snapshot). [CachedSession.savedAt] is left
     * at 0 here so the timestamp doesn't defeat distinctUntilChanged.
     */
    private fun cacheableSnapshot(s: AppState): CachedSession? {
        if (s.demoMode) return null
        val account = s.account ?: return null
        return CachedSession(
            userId = account.userId,
            account = account,
            chats = s.chats,
            contacts = s.contacts,
            contactsList = s.contactsList,
            peers = s.groupMembers,
        )
    }

    /**
     * Paints the last known chat list before the network answers. Without it the
     * first frames after launch show placeholder dialog titles ("Диалог <id>"),
     * because a dialog's title is derived from the contact map when the chat is
     * parsed — and is only patched up later, one fetchUser per dialog.
     */
    private fun restoreCachedSession() {
        // Drafts and download records are stored separately from the chat-list
        // snapshot, so they are restored even when there is no snapshot to paint.
        if (drafts.isNotEmpty()) _state.update { it.copy(drafts = drafts.toMap()) }
        cache.downloadedFiles().takeIf { it.isNotEmpty() }?.let { refs ->
            _state.update { it.copy(downloadedFiles = refs) }
        }
        val cached = prefs.userId?.let { cache.loadSession(it) } ?: return
        _state.update {
            it.copy(
                screen = Screen.CHATS,
                account = cached.account ?: it.account,
                chats = cached.chats,
                contacts = cached.contacts,
                contactsList = cached.contactsList,
                groupMembers = cached.peers,
            )
        }
    }

    private var connectJob: Job? = null

    /**
     * Records the unsent text of the open chat so it survives leaving the screen.
     * Held in memory and flushed to storage shortly after typing stops (or at once
     * when the chat closes), to avoid a write per keystroke.
     */
    fun setDraft(text: String) {
        val chatId = _state.value.currentChat?.id ?: return
        if (text.isBlank()) drafts.remove(chatId) else drafts[chatId] = text
        notifyTyping(chatId, text)
        draftFlushJob?.cancel()
        draftFlushJob =
            viewModelScope.launch {
                delay(DRAFT_FLUSH_DELAY_MS)
                persistDrafts()
            }
    }

    private fun flushDrafts() {
        draftFlushJob?.cancel()
        persistDrafts()
    }

    private var lastTypingChatId = 0L
    private var lastTypingSentAt = 0L

    /** Sends MSG_TYPING at most once per [TYPING_SEND_INTERVAL_MS] per chat while the user types. */
    private fun notifyTyping(
        chatId: Long,
        text: String,
    ) {
        if (text.isBlank() || _state.value.demoMode) return
        val now = nowMillis()
        if (chatId == lastTypingChatId && now - lastTypingSentAt < TYPING_SEND_INTERVAL_MS) return
        lastTypingChatId = chatId
        lastTypingSentAt = now
        viewModelScope.launch { runCatching { client.sendTyping(chatId) } }
    }

    /** Drops expired typing entries for [chatId] (and the chat's map once empty). */
    private fun pruneTyping(chatId: Long) {
        val now = nowMillis()
        _state.update { s ->
            val perChat = s.typing[chatId]?.filterValues { it > now }.orEmpty()
            s.copy(typing = if (perChat.isEmpty()) s.typing - chatId else s.typing + (chatId to perChat))
        }
    }

    /** A message from [userId] in [chatId] ends their typing hint at once. */
    private fun clearTyping(
        chatId: Long,
        userId: Long,
    ) {
        _state.update { s ->
            val perChat = s.typing[chatId] ?: return@update s
            if (userId !in perChat) return@update s
            val rest = perChat - userId
            s.copy(typing = if (rest.isEmpty()) s.typing - chatId else s.typing + (chatId to rest))
        }
    }

    /**
     * Writes drafts to storage and publishes them for the chat list. Deliberately
     * not done per keystroke: the list isn't on screen while typing, so a write
     * (and a state update) once typing settles or the chat closes is enough.
     */
    private fun persistDrafts() {
        cache.saveDrafts(drafts)
        _state.update { it.copy(drafts = drafts.toMap()) }
    }

    /** Drops all locally stored data (snapshot + drafts). Used when the account goes away. */
    private fun wipeLocalData() {
        draftFlushJob?.cancel()
        drafts.clear()
        cache.clearAll()
        messageCache.clear()
        outgoing.clear()
        activeSends.values.forEach { it.cancel() }
        activeSends.clear()
    }

    /**
     * Forgets the cached conversation snapshot. Drafts (unsent user content) are
     * kept, and the live session is untouched — the snapshot simply gets rewritten
     * on the next sync or incoming message.
     */
    fun clearCache() {
        cache.clearCache()
        messageCache.clear()
        _state.update { it.copy(notice = "Кэш очищен") }
        refreshCacheSize()
        // Emptying the image cache can mean deleting thousands of files, so it goes
        // off the main thread — and the size is re-read once it's done.
        viewModelScope.launch {
            withContext(Dispatchers.Default) { ImageDiskCache.clear() }
            refreshCacheSize()
        }
    }

    /**
     * Re-reads what the caches hold (the settings screen shows it). Both parts are
     * cheap to measure: the data side is a handful of files, and Coil tracks its own
     * size rather than walking the directory.
     */
    fun refreshCacheSize() =
        _state.update {
            it.copy(
                dataCacheBytes = cache.sizeBytes() + messageCache.sizeBytes(),
                imageCacheBytes = ImageDiskCache.sizeBytes,
            )
        }

    /**
     * Establishes the session and keeps retrying on transient failures (with
     * backoff) instead of bouncing to login. Only a real auth rejection logs out.
     * [freshSession] forces a clean reconnect (needed when a previous session may
     * still be alive, since sync is once-per-connection).
     */
    private fun connectWithRetry(freshSession: Boolean) {
        if (connectJob?.isActive == true) return
        val token = prefs.token ?: return
        connectJob =
            viewModelScope.launch {
                if (freshSession && client.isConnected) client.disconnect()
                _state.update { it.copy(reconnecting = true) }
                var backoff = 1_000L
                while (isActive) {
                    try {
                        client.connect(prefs.deviceId, prefs.mtInstance)
                        val result = client.sync(token)
                        applySync(result) { s ->
                            s.copy(screen = if (s.screen == Screen.LOADING) Screen.CHATS else s.screen, reconnecting = false, busy = false)
                        }
                        lastReconnectAt = nowMillis()
                        ratePrompt.recordUse(lastReconnectAt)
                        resolveDialogTitles()
                        afterSync()
                        _state.value.currentChat?.let { reloadOpenChat(it) } // catch up missed messages
                        return@launch
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        val msg = e.message ?: "Ошибка"
                        // A typed rejection from sync, or the legacy text heuristic — but
                        // never on the raw-payload fallback ("Ответ сервера: {...}"), where
                        // any chat title containing "вход" would wipe the account.
                        val authRejected =
                            e is AuthRejectedException ||
                                (!msg.contains("Ответ сервера") && (msg.contains("вход", true) || msg.contains("авториз", true)))
                        if (authRejected) {
                            // Genuine auth rejection -> the token is dead, must re-login.
                            prefs.clear()
                            wipeLocalData()
                            client.disconnect()
                            _state.update { AppState(screen = Screen.LOGIN, error = msg) }
                            return@launch
                        }
                        // Transient (connectivity/other): keep retrying with backoff. Sync
                        // is once-per-connection, so retrying over the same (already synced,
                        // or half-dead) socket can never succeed — start each attempt fresh.
                        runCatching { client.disconnect() }
                        _state.update { it.copy(reconnecting = true) }
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(20_000L)
                    }
                }
            }
    }

    private fun reloadOpenChat(chat: Chat) {
        viewModelScope.launch {
            runCatching {
                val history = withReadMarks(client.fetchHistory(chat.id, fromTime = nowMillis(), count = 50), chat)
                _state.update { if (it.currentChat?.id == chat.id) it.copy(messages = history) else it }
            }
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private var passwordTrackId: String? = null

    fun requestCode(phone: String) =
        run {
            // Server expects clean international format, e.g. +79991234567.
            val normalized = "+" + phone.filter { it.isDigit() }
            // Demo account (Play review): skip the network entirely.
            if (normalized == DEMO_PHONE) {
                demoPending = true
                _state.update { it.copy(screen = Screen.CODE, codeLength = DEMO_CODE.length, busy = false, error = null) }
                return@run
            }
            demoPending = false
            pendingPhone = normalized
            launchBusy {
                client.connect(prefs.deviceId, prefs.mtInstance)
                val len = client.startAuth(normalized)
                _state.update { it.copy(screen = Screen.CODE, codeLength = len) }
            }
        }

    fun submitCode(code: String) {
        if (demoPending) {
            if (code.trim() == DEMO_CODE) {
                startDemo()
            } else {
                _state.update { it.copy(error = "Неверный код") }
            }
            return
        }
        launchBusy {
            val result =
                try {
                    client.checkCode(code)
                } catch (e: PasswordSetupRequiredException) {
                    // Same dead end as PasswordRequiredNotSet, but the server said so in
                    // words: explain what to do instead of showing only its message.
                    client.disconnect()
                    _state.update {
                        it.copy(
                            screen = Screen.LOGIN_RESTRICTED,
                            loginRestrictedDetail = e.serverText,
                            loginSuspended = false,
                            recoveryUrl = recoveryUrlOrDefault(),
                        )
                    }
                    return@launchBusy
                } catch (e: ProfileSuspendedException) {
                    // Suspended or blocked: Max restores it on the recovery site, not here.
                    client.disconnect()
                    _state.update {
                        it.copy(
                            screen = Screen.LOGIN_RESTRICTED,
                            loginRestrictedDetail = e.serverText,
                            loginSuspended = true,
                            recoveryUrl = recoveryUrlOrDefault(),
                        )
                    }
                    return@launchBusy
                }
            when (result) {
                is CodeResult.Success -> {
                    prefs.token = result.loginToken
                    connectAndSync(result.loginToken)
                }
                is CodeResult.NeedPassword -> {
                    passwordTrackId = result.trackId
                    _state.update {
                        it.copy(screen = Screen.PASSWORD, passwordHint = result.hint, passwordEmail = result.email)
                    }
                }
                CodeResult.NeedRegister -> {
                    _state.update { it.copy(screen = Screen.REGISTER) }
                }
                CodeResult.PasswordRequiredNotSet -> {
                    // Nothing more this device can do: the password must be created on a
                    // device that is already signed in; then the user retries from the phone.
                    client.disconnect()
                    _state.update {
                        it.copy(
                            screen = Screen.LOGIN_RESTRICTED,
                            loginRestrictedDetail = null,
                            loginSuspended = false,
                            recoveryUrl = recoveryUrlOrDefault(),
                        )
                    }
                }
            }
        }
    }

    /** The server-provided recovery URL, or the official default. */
    private fun recoveryUrlOrDefault(): String = client.recoveryUrl?.takeIf { it.isNotBlank() } ?: MAX_RECOVERY_DEFAULT

    /** "Повторить вход" on the restricted screen (or an expired login step): start over. */
    fun restartLogin() {
        passwordTrackId = null
        _state.update {
            it.copy(
                screen = Screen.LOGIN,
                error = null,
                passwordHint = null,
                passwordEmail = null,
                loginRestrictedDetail = null,
                loginSuspended = false,
                restore = null,
            )
        }
    }

    /** Starts the offline demo session against [DemoMaxApi] (no network). */
    private fun startDemo() {
        demoPending = false
        val demo = DemoMaxApi()
        client = demo
        viewModelScope.launch {
            val result = client.sync("demo")
            _state.update {
                it.copy(
                    screen = Screen.CHATS,
                    demoMode = true,
                    account = result.account,
                    chats = result.chats,
                    contacts = result.contacts,
                    contactsList = result.contactsList,
                    onlineUsers = result.online,
                    presence = result.presence,
                    privacy = result.privacy,
                    reactionsMenu = result.reactionsMenu,
                    pinLimit = result.pinLimit,
                    pollsInDialogs = result.pollsInDialogs,
                    // The demo has no live pushes, so its typing hint is set once and stays.
                    typing = demo.typingNow,
                    busy = false,
                    error = null,
                    reconnecting = false,
                )
            }
            loadFolders()
        }
    }

    fun submitRegister(firstName: String) =
        launchBusy {
            val token = client.register(firstName.trim())
            prefs.token = token
            connectAndSync(token)
        }

    fun submitPassword(password: String) =
        launchBusy {
            val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
            val token =
                try {
                    client.checkPassword(password, trackId)
                } catch (e: AuthSessionExpiredException) {
                    // The password track is dead (timed out / attempts exhausted): the
                    // official client sends the user back to the phone step, so do we.
                    restartLogin()
                    _state.update { it.copy(error = e.message) }
                    return@launchBusy
                }
            prefs.token = token
            connectAndSync(token)
        }

    // ------------------------------------------------------------------ forgotten password

    private var restoreNewPassword: String? = null

    /**
     * "Забыли пароль?" on the password step. Only possible when the account has a recovery
     * e-mail (the challenge names it); the code goes there, on the challenge's own track.
     */
    fun startPasswordRestore() {
        val email = _state.value.passwordEmail ?: return
        launchBusy {
            val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
            val info = restoreCall { client.restoreSendEmailCode(trackId) } ?: return@launchBusy
            restoreNewPassword = null
            _state.update {
                it.copy(
                    screen = Screen.PASSWORD_RESTORE,
                    restore = PasswordRestore(RestoreStep.EMAIL_CODE, email, info.codeLength, nowMillis() + info.resendAfterMs),
                )
            }
        }
    }

    fun restoreResendCode() =
        launchBusy {
            val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
            val info = restoreCall { client.restoreSendEmailCode(trackId) } ?: return@launchBusy
            _state.update { s ->
                s.copy(
                    restore =
                        s.restore?.copy(
                            codeLength = info.codeLength ?: s.restore.codeLength,
                            resendAtMs =
                                nowMillis() + info.resendAfterMs,
                        ),
                )
            }
        }

    fun restoreSubmitCode(code: String) =
        launchBusy {
            val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
            restoreCall { client.restoreCheckEmailCode(trackId, code.trim()) } ?: return@launchBusy
            _state.update { s -> s.copy(restore = s.restore?.copy(step = RestoreStep.NEW_PASSWORD)) }
        }

    fun restoreSubmitPassword(
        password: String,
        repeat: String,
    ) {
        if (password != repeat) {
            _state.update { it.copy(error = "Пароли не совпадают, попробуйте ещё раз") }
            return
        }
        launchBusy {
            val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
            restoreCall { client.twoFaValidatePassword(trackId, password) } ?: return@launchBusy
            restoreNewPassword = password
            _state.update { s -> s.copy(restore = s.restore?.copy(step = RestoreStep.HINT)) }
        }
    }

    /** Last step: optional hint, then set the password — which also signs the user in. */
    fun restoreSubmitHint(hint: String) =
        launchBusy {
            val trackId = passwordTrackId ?: error("Нет идентификатора пароля")
            val password = restoreNewPassword ?: error("Сначала придумайте пароль")
            val h = hint.trim().ifBlank { null }
            if (h != null) restoreCall { client.twoFaValidateHint(trackId, h) } ?: return@launchBusy
            val token = restoreCall { client.restorePassword(trackId, password, h) } ?: return@launchBusy
            restoreNewPassword = null
            _state.update { it.copy(restore = null) }
            prefs.token = token
            connectAndSync(token)
        }

    /** Back from the restore flow to the password step. */
    fun cancelPasswordRestore() {
        restoreNewPassword = null
        _state.update { it.copy(screen = Screen.PASSWORD, restore = null, error = null) }
    }

    /** Runs a restore step; a dead track sends the user back to the phone step, like elsewhere. */
    private suspend fun <T> restoreCall(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: AuthSessionExpiredException) {
            restoreNewPassword = null
            restartLogin()
            _state.update { it.copy(error = e.message, restore = null) }
            null
        }

    private suspend fun connectAndSync(token: String) {
        // The shared client may already be connected (and already synced once) from
        // a previous Activity/background session, and sync is once-per-connection —
        // so always (re)connect fresh here.
        client.disconnect()
        client.connect(prefs.deviceId, prefs.mtInstance)
        val result = client.sync(token)
        applySync(result) { it.copy(screen = Screen.CHATS, busy = false) }
        ratePrompt.recordUse(nowMillis())
        resolveDialogTitles()
        afterSync()
        pendingInvite?.let { invite ->
            pendingInvite = null
            openInvite(invite)
        }
        // If a notification asked us to open a specific chat, do it now.
        val pending = pendingOpenChatId
        if (pending != null) {
            pendingOpenChatId = null
            result.chats.firstOrNull { it.id == pending }?.let { openChat(it) }
        }
    }

    private var pendingOpenChatId: Long? = null

    /** Opens a chat by id (used when a message notification is tapped). */
    fun openChatById(id: Long) {
        val chat = _state.value.chats.firstOrNull { it.id == id }
        if (chat != null) openChat(chat) else pendingOpenChatId = id // open once chats load
    }

    fun openChat(
        chat: Chat,
        /** A message to load history back to and scroll to (a search hit). */
        jumpTo: Message? = null,
    ) {
        // Snapshot the unread count now (for the "new messages" divider), since
        // we're about to clear it by marking the chat read.
        // Paint the cached tail straight away; the history fetch below replaces it.
        val cached = messageCache.load(chat.id)
        _state.update {
            it.copy(
                screen = Screen.CHAT,
                currentChat = chat,
                // With unread messages the cache can't place the first unread (it lacks the new ones): wait for the server page.
                messages = if (chat.unreadCount > 0) emptyList() else cached,
                draft = drafts[chat.id] ?: "",
                openUnreadCount = chat.unreadCount,
                loadingOlder = false,
                noMoreOlder = false,
                chatSearchHits = emptyList(),
                jumpTo = null,
                searchBackTo = null,
                searchOpenedChat = false,
                reactionsMessageId = null,
                reactedBy = null,
            )
        }
        launchBusy {
            val history =
                withReadMarks(
                    client.fetchHistory(chat.id, fromTime = nowMillis(), count = 50),
                    chat,
                )
            _state.update { it.copy(messages = history) }
            // Cached at once rather than waiting for the throttled collector: this is
            // the authoritative copy, and it's what the next open will paint.
            if (!_state.value.demoMode) messageCache.save(chat.id, history)
            resolveUnknownSenders(history)
            // Mark read on the server and clear the local unread badge.
            history.lastOrNull()?.let { last ->
                val lastId = last.id
                if (lastId != null) {
                    runCatching { client.markRead(chat.id, lastId, last.time) }
                }
            }
            _state.update { s ->
                s.copy(chats = s.chats.map { if (it.id == chat.id) it.copy(unreadCount = 0) else it })
            }
            if (jumpTo != null) {
                // Flagged, so a scroll to the top can't fetch the same page alongside it.
                _state.update { it.copy(loadingOlder = true) }
                try {
                    pageBackTo(chat, jumpTo)
                } finally {
                    _state.update { it.copy(loadingOlder = false) }
                }
                _state.update { it.copy(jumpTo = jumpTo.id) }
            }
        }
    }

    /** Opens "Избранное" (notes to self), creating the row if the chat was never used. */
    fun openSavedMessages() =
        openChat(
            _state.value.chats.firstOrNull { it.isSavedMessages }
                ?: Chat(id = 0L, title = "Избранное", lastMessageText = null, lastEventTime = nowMillis(), isDialog = true),
        )

    fun backToChats() {
        stopVoice()
        _state.update { it.copy(playingVideoNote = null) }
        // Decided before the chat is closed: its draft and failed sends matter.
        val offerRating = isCalmMomentForRating()
        flushDrafts()
        _state.update {
            it.copy(
                screen = Screen.CHATS,
                currentChat = null,
                messages = emptyList(),
                draft = "",
                searchBackTo = null,
                searchOpenedChat = false,
            )
        }
        if (offerRating) {
            ratePromptShownThisSession = true
            _state.update { it.copy(showRatePrompt = true) }
        }
    }

    /**
     * The user just finished reading a chat and is back on the list — a relaxed moment —
     * and nothing suggests they are busy or annoyed: no call now or in the last minutes,
     * nothing left unsent in the chat they're leaving, not straight after a reconnect,
     * and at most once per session. Whether they qualify at all is [RatePrompt]'s call.
     */
    private fun isCalmMomentForRating(): Boolean {
        val s = _state.value
        val now = nowMillis()
        val chatId = s.currentChat?.id
        return !ratePromptShownThisSession &&
            !s.demoMode &&
            s.call == null &&
            now - lastCallEndAt >= RATE_AFTER_CALL_MS &&
            now - lastReconnectAt >= RATE_AFTER_RECONNECT_MS &&
            (chatId == null || drafts[chatId].isNullOrBlank()) &&
            s.visibleMessages.none { m -> m.pending.any { it.state == UploadState.FAILED } } &&
            ratePrompt.isEligible(now)
    }

    /** "Оценить": the UI opens the review flow; we just never ask again. */
    fun rateNow() {
        ratePrompt.rated()
        _state.update { it.copy(showRatePrompt = false) }
    }

    fun rateLater() {
        ratePrompt.later(nowMillis())
        _state.update { it.copy(showRatePrompt = false) }
    }

    fun rateNever() {
        ratePrompt.never()
        _state.update { it.copy(showRatePrompt = false) }
    }

    fun selectTab(tab: Tab) = _state.update { it.copy(tab = tab) }

    /** Opens a user's profile page (from a chat, the chat list, or contacts). */
    fun openUser(userId: Long) {
        // Seed from cached info, then fetch full details.
        val cached =
            _state.value.contactsList.firstOrNull { it.id == userId }
                ?: _state.value.contacts[userId]?.let { UserInfo(userId, it) }
        _state.update { it.copy(screen = Screen.USER, viewingUser = cached) }
        viewModelScope.launch {
            runCatching { client.fetchUser(userId) }.getOrNull()?.let { full ->
                _state.update { if (it.screen == Screen.USER) it.copy(viewingUser = full) else it }
            }
        }
    }

    fun closeUser() {
        // Return to the conversation if one is open, otherwise the main screen.
        _state.update {
            it.copy(screen = if (it.currentChat != null) Screen.CHAT else Screen.CHATS, viewingUser = null, infoMedia = null)
        }
    }

    /** Opens the group info page for [chat] and loads its member list. */
    fun openGroup(chat: Chat) {
        _state.update {
            it.copy(screen = Screen.GROUP, viewingGroup = chat, groupMemberList = emptyList(), groupMembersLoading = true)
        }
        viewModelScope.launch {
            val members = runCatching { client.getChatMembers(chat.id) }.getOrDefault(emptyList())
            // Owner + admins first, then the rest, each alphabetical.
            val sorted =
                members.sortedWith(
                    compareByDescending<UserInfo> { it.id == chat.ownerId }
                        .thenByDescending { it.id in chat.adminIds }
                        .thenBy { it.name.lowercase() },
                )
            _state.update {
                if (it.screen == Screen.GROUP && it.viewingGroup?.id == chat.id) {
                    it.copy(groupMemberList = sorted, groupMembersLoading = false)
                } else {
                    it
                }
            }
        }
    }

    fun closeGroup() {
        _state.update {
            it.copy(screen = if (it.currentChat != null) Screen.CHAT else Screen.CHATS, viewingGroup = null, infoMedia = null)
        }
    }

    /**
     * Opens the "who read this message" sheet for [message] (group/channel chats).
     *
     * Seeded from the chat's `participants` read marks we already have, then refreshed
     * from the server — our copy can be hours old by the time the user asks. The
     * refresh is best-effort: if it fails the seed is still shown.
     */
    fun openReadBy(message: Message) {
        val chatId = message.chatId
        val seed =
            _state.value.currentChat
                ?.takeIf { it.id == chatId }
                ?.readMarks ?: emptyMap()
        _state.update { it.copy(readingMessageId = message.id, readMarks = seed, readMarksLoading = true) }
        viewModelScope.launch {
            val fresh = runCatching { client.getReadMarks(chatId) }.getOrNull()
            _state.update { s ->
                // The user may have closed the sheet (or switched chats) meanwhile.
                if (s.currentChat?.id != chatId) {
                    s
                } else {
                    s.copy(
                        readMarksLoading = false,
                        // Merge rather than replace: pushes that landed during the fetch
                        // are at least as new as the reply.
                        readMarks = fresh?.let { f -> seed.plusMarks(f) } ?: s.readMarks,
                    )
                }
            }
        }
    }

    /** Opens the «Реакции» sheet: who reacted to [message], grouped by emoji. */
    fun openReactions(message: Message) {
        val id = message.id ?: return
        _state.update { it.copy(reactionsMessageId = id, reactedBy = null) }
        viewModelScope.launch {
            val result = runCatching { client.getReactionUsers(message.chatId, id) }
            _state.update { s ->
                when {
                    s.reactionsMessageId != id -> s
                    result.isFailure ->
                        s.copy(reactionsMessageId = null, notice = result.exceptionOrNull()?.message ?: "Не удалось загрузить реакции")
                    else -> s.copy(reactedBy = result.getOrThrow().groupBy({ it.second }, { it.first }))
                }
            }
            // Reactors who are neither contacts nor known members get their names fetched.
            result.getOrNull()?.let { pairs -> resolveUsers(pairs.map { it.first }) }
        }
    }

    fun closeReactions() = _state.update { it.copy(reactionsMessageId = null, reactedBy = null) }

    /** Fetches, in one batch, the users among [ids] we have no name for (for lists of people). */
    private suspend fun resolveUsers(ids: List<Long>) {
        val s = _state.value
        val unknown = ids.distinct().filter { it != s.account?.userId && it !in s.contacts && it !in s.groupMembers }
        if (unknown.isEmpty()) return
        val fetched = runCatching { client.fetchUsers(unknown) }.getOrDefault(emptyList())
        if (fetched.isNotEmpty()) _state.update { st -> st.copy(groupMembers = st.groupMembers + fetched.associateBy { it.id }) }
    }

    /** Closes the "who read this message" sheet. */
    fun closeReadBy() =
        _state.update {
            it.copy(readingMessageId = null, readMarksLoading = false, readMarks = emptyMap())
        }

    /** Reader [userId] as a name+avatar pair, preferring the open group's member list. */
    fun readerInfo(userId: Long): UserInfo {
        val s = _state.value
        return s.groupMembers[userId]
            ?: s.contactsList.firstOrNull { it.id == userId }
            ?: UserInfo(id = userId, name = s.contacts[userId] ?: "Пользователь $userId")
    }

    /** Adds [userIds] to the currently-open group, then refreshes the member list. */
    fun addMembersToGroup(
        userIds: List<Long>,
        phones: List<String> = emptyList(),
    ) {
        val group = _state.value.viewingGroup ?: return
        if (userIds.isEmpty() && phones.isEmpty()) return
        launchBusyless {
            // Resolve the selected address-book phones to Max ids through the rate
            // limiter (spaced out). Stop early if we hit the cap.
            val resolved = mutableListOf<Long>()
            var notOnMax = 0
            var rateLimited = false
            for (p in phones) {
                when (val r = lookupByPhone(p)) {
                    is LookupResult.Ok -> resolved += r.user.userId
                    is LookupResult.NotOnMax -> notOnMax++
                    is LookupResult.RateLimited -> {
                        rateLimited = true
                        break
                    }
                }
            }
            val allIds = (userIds + resolved).distinct()
            if (allIds.isNotEmpty()) {
                client.addMembers(group.id, allIds)
                val members = runCatching { client.getChatMembers(group.id) }.getOrDefault(_state.value.groupMemberList)
                val sorted =
                    members.sortedWith(
                        compareByDescending<UserInfo> { it.id == group.ownerId }
                            .thenByDescending { it.id in group.adminIds }
                            .thenBy { it.name.lowercase() },
                    )
                _state.update { it.copy(groupMemberList = sorted) }
            }
            val msg =
                when {
                    rateLimited -> RATE_LIMIT_MSG
                    notOnMax > 0 -> "Не добавлено: $notOnMax ${plural(notOnMax, "контакт", "контакта", "контактов")} не в MAX"
                    else -> null
                }
            if (msg != null) _state.update { it.copy(notice = msg) }
        }
    }

    /** Removes [userId] from the currently-open group. */
    fun removeGroupMember(userId: Long) {
        val group = _state.value.viewingGroup ?: return
        launchBusyless {
            client.removeMember(group.id, userId)
            _state.update {
                it.copy(
                    groupMemberList = it.groupMemberList.filterNot { m -> m.id == userId },
                    viewingGroup = it.viewingGroup?.let { g -> g.copy(memberIds = g.memberIds - userId) },
                )
            }
        }
    }

    /** Grants ([admin] = true) or revokes admin rights for [userId] in the open group. */
    fun setGroupAdmin(
        userId: Long,
        admin: Boolean,
    ) {
        val group = _state.value.viewingGroup ?: return
        launchBusyless {
            client.setAdmin(group.id, userId, admin)
            // Reflect the role change immediately (the badge reads viewingGroup.adminIds).
            _state.update {
                val g = it.viewingGroup ?: return@update it
                it.copy(viewingGroup = g.copy(adminIds = if (admin) g.adminIds + userId else g.adminIds - userId))
            }
        }
    }

    /**
     * Creates a group with [name], [memberIds] and an optional [avatar], then opens it.
     */
    fun createGroup(
        name: String,
        memberIds: List<Long>,
        phones: List<String>,
        avatar: PickedMedia?,
    ) {
        val title = name.trim()
        if (title.isEmpty()) return
        launchBusy {
            val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime).token }
            // Resolve selected address-book phones through the rate limiter (spaced).
            val resolved = mutableListOf<Long>()
            var rateLimited = false
            for (p in phones) {
                when (val r = lookupByPhone(p)) {
                    is LookupResult.Ok -> resolved += r.user.userId
                    is LookupResult.NotOnMax -> {}
                    is LookupResult.RateLimited -> {
                        rateLimited = true
                        break
                    }
                }
            }
            if (rateLimited) _state.update { it.copy(notice = RATE_LIMIT_MSG) }
            syncAndOpen(client.createGroup(title, (memberIds + resolved).distinct(), token))
        }
    }

    /** «Создать канал»: [title], an optional [description] (set right after) and photo. */
    fun createChannel(
        name: String,
        description: String,
        avatar: PickedMedia?,
    ) {
        val title = name.trim()
        if (title.isEmpty()) return
        launchBusy {
            val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime).token }
            val newId = client.createChannel(title, token)
            if (newId != null && description.isNotBlank()) {
                // The channel exists either way; a refused description is only said.
                runCatching { client.editChat(newId, description = description.trim()) }
                    .onFailure { e -> _state.update { it.copy(notice = e.message ?: "Не удалось сохранить описание") } }
            }
            syncAndOpen(newId)
        }
    }

    /** Re-syncs so a chat we just created is in the list, then opens it if we learned its id. */
    private suspend fun syncAndOpen(newId: Long?) {
        // The demo keeps no token but its offline sync still has the new chat.
        val syncToken = prefs.token ?: "demo".takeIf { _state.value.demoMode }
        if (syncToken != null) {
            runCatching {
                client.disconnect()
                client.connect(prefs.deviceId, prefs.mtInstance)
                val result = client.sync(syncToken)
                result.refreshedToken?.let { if (it != prefs.token) prefs.token = it }
                _state.update {
                    it.copy(chats = withLocalPins(result.chats), contacts = result.contacts, contactsList = result.contactsList)
                }
            }
        }
        val chat = newId?.let { id -> _state.value.chats.firstOrNull { it.id == id } }
        if (chat != null) openChat(chat) else _state.update { it.copy(screen = Screen.CHATS, busy = false) }
    }

    /**
     * Saves the group/channel editor: only what the user changed since the editor opened on [opened] is sent
     * ([options] are the flags as the editor shows them). Name, description and flags show at once on [chat]
     * and revert if refused; a new photo shows once uploaded.
     */
    fun editChat(
        chat: Chat,
        title: String,
        description: String,
        avatar: PickedMedia?,
        options: Map<String, Boolean>,
        opened: Chat = chat,
    ) {
        val newTitle = title.trim().takeIf { it.isNotEmpty() && it != opened.title }
        val newDescription = description.trim().takeIf { it != (opened.description ?: "") }
        val flips = options.filter { (k, v) -> (k in opened.options) != v }
        if (newTitle == null && newDescription == null && flips.isEmpty() && avatar == null) return
        val shown =
            chat
                .copy(
                    title = newTitle ?: chat.title,
                    description = if (newDescription != null) newDescription.ifEmpty { null } else chat.description,
                    options = chat.options + flips.filterValues { it }.keys - flips.filterValues { !it }.keys,
                ).let { it.copy(allCanPin = "ALL_CAN_PIN_MESSAGE" in it.options) }
        showChat(shown)
        viewModelScope.launch {
            try {
                val token = avatar?.let { client.uploadPhoto(it.content, it.fileName, it.mime).token }
                client.editChat(chat.id, newTitle, newDescription, token, flips)?.let(::showChat)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                showChat(chat)
                _state.update { it.copy(notice = e.message ?: "Не удалось изменить чат") }
            }
        }
    }

    /** «Изменить контакт»: our own name for [user]. Shows at once; reverts if refused. */
    fun renameContact(
        user: UserInfo,
        firstName: String,
        lastName: String,
    ) {
        val first = firstName.trim()
        val last = lastName.trim().ifEmpty { null }
        if (first.isEmpty()) return
        val renamed = user.copy(name = listOfNotNull(first, last).joinToString(" "), firstName = first, lastName = last)
        showUser(renamed)
        viewModelScope.launch {
            try {
                client.renameContact(user.id, first, last)?.let(::showUser)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                showUser(user)
                _state.update { it.copy(notice = e.message ?: "Не удалось изменить контакт") }
            }
        }
    }

    /** «Удалить контакт»: off the Contacts tab (the dialog stays). Optimistic; back if refused. */
    fun removeContact(user: UserInfo) {
        val before = _state.value.contactsList
        _state.update { s -> s.copy(contactsList = s.contactsList.filterNot { it.id == user.id }) }
        viewModelScope.launch {
            try {
                client.removeContact(user.id)
                _state.update { it.copy(notice = "Контакт удалён") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { s ->
                    s.copy(
                        contactsList = if (s.contactsList.none { it.id == user.id }) before else s.contactsList,
                        notice = e.message ?: "Не удалось удалить контакт",
                    )
                }
            }
        }
    }

    /** Puts [user]'s name wherever it shows: their page, the contacts, the dialog's title. Only the name: the rest of an open page stays. */
    private fun showUser(user: UserInfo) {
        val myId = _state.value.account?.userId

        fun retitle(c: Chat) = if (myId != null && c.isDialog && c.id == (myId xor user.id) && c.id != 0L) c.copy(title = user.name) else c
        _state.update { s ->
            s.copy(
                viewingUser =
                    s.viewingUser?.let {
                        if (it.id == user.id) it.copy(name = user.name, firstName = user.firstName, lastName = user.lastName) else it
                    },
                contacts = if (user.id in s.contacts) s.contacts + (user.id to user.name) else s.contacts,
                contactsList =
                    s.contactsList.map {
                        if (it.id ==
                            user.id
                        ) {
                            it.copy(name = user.name, firstName = user.firstName, lastName = user.lastName)
                        } else {
                            it
                        }
                    },
                chats = s.chats.map(::retitle),
                // The open dialog's header too, for going straight back from their page.
                currentChat = s.currentChat?.let(::retitle),
            )
        }
    }

    /** «Сбросить ссылку»: a new private invite link; the old one stops working. */
    fun revokeChatLink(chat: Chat) {
        viewModelScope.launch {
            try {
                val updated = client.revokeChatLink(chat.id)
                updated?.let(::showChat)
                _state.update {
                    it.copy(
                        notice =
                            if (updated?.link !=
                                null
                            ) {
                                "Ссылка сброшена"
                            } else {
                                "Ссылка сброшена, новая появится после обновления"
                            },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(notice = e.message ?: "Не удалось сбросить ссылку") }
            }
        }
    }

    /** Puts [chat] wherever it is shown (list, open chat, info page), keeping what the server's copy lacks (mute, pin). */
    private fun showChat(chat: Chat) {
        fun over(old: Chat) = chat.copy(muted = old.muted, favIndex = old.favIndex, pinnedMessage = chat.pinnedMessage ?: old.pinnedMessage)
        _state.update { s ->
            s.copy(
                chats = s.chats.map { if (it.id == chat.id) over(it) else it },
                currentChat = s.currentChat?.let { if (it.id == chat.id) over(it) else it },
                viewingGroup = s.viewingGroup?.let { if (it.id == chat.id) over(it) else it },
            )
        }
    }

    // Device address book (pushed in from the UI, which owns the READ_CONTACTS flow).
    private var deviceContacts: List<DeviceContact> = emptyList()
    private var lastSearchQuery: String = ""

    /** The new-chat picker supplies the loaded address book; re-rank if a query is live. */
    fun setDeviceContacts(list: List<DeviceContact>) {
        deviceContacts = list
        if (lastSearchQuery.isNotBlank()) searchUsers(lastSearchQuery)
    }

    /**
     * New-chat search, ranked: your Max contacts (those with an existing chat first),
     * then address-book contacts not already among them, then public results (channels).
     */
    fun searchUsers(query: String) {
        val q = query.trim()
        lastSearchQuery = q
        if (q.isBlank()) {
            _state.update { it.copy(searchResults = emptyList(), searching = false) }
            return
        }
        val myId = _state.value.account?.userId
        val s = _state.value
        // 1) Server contacts matching the query, ones with an existing chat ranked first.
        val serverLocal =
            if (myId == null) {
                emptyList()
            } else {
                s.contactsList
                    .filter { it.name.contains(q, ignoreCase = true) }
                    .map { u -> u to client.dialogChatId(myId, u.id) }
                    .sortedByDescending { (_, cid) -> s.chats.any { it.id == cid } }
                    .map { (u, cid) -> SearchResult(cid, u.name, u.avatarUrl, isDialog = true) }
            }
        // 2) Address-book contacts. We dedup only by NAME (not phone): a person saved
        // under a different name in Max vs. the address book must still be findable by
        // the local name, so we keep the book entry even when the phone is a contact.
        val serverNames = s.contactsList.map { it.name.lowercase() }.toSet()
        val book =
            deviceContacts
                .filter { it.name.contains(q, ignoreCase = true) && it.name.lowercase() !in serverNames }
                .distinctBy { it.phone }
                .map { c ->
                    SearchResult(
                        // Synthetic negative id (real dialog ids are positive) so list keys stay unique.
                        chatId = -(c.phone.filter(Char::isDigit).toLongOrNull() ?: c.phone.hashCode().toLong()),
                        title = c.name,
                        avatarUrl = null,
                        isDialog = true,
                        phone = c.phone,
                        subtitle = c.phone,
                    )
                }
        _state.update { it.copy(searchResults = (serverLocal + book).distinctBy { r -> r.chatId }, searching = true, searchMarker = null) }
        viewModelScope.launch {
            // 3) Public search (channels etc.) ranked last.
            val remote = runCatching { client.searchChats(q) }.getOrNull()
            if (lastSearchQuery == q) {
                _state.update {
                    it.copy(
                        searchResults = (serverLocal + book + remote?.results.orEmpty()).distinctBy { r -> r.chatId },
                        searchMarker = remote?.marker,
                        searching = false,
                    )
                }
            }
        }
    }

    // The query of the latest «СООБЩЕНИЯ» search, so a slow answer to an older one is dropped.
    private var messageSearchQuery = ""

    /** «СООБЩЕНИЯ» of the chat-list search: [query] across all chats (CHAT_SEARCH). The caller debounces. */
    fun searchAllMessages(query: String) {
        val q = query.trim()
        messageSearchQuery = q
        if (q.length < 2) {
            _state.update { it.copy(messageHits = emptyList()) }
            return
        }
        viewModelScope.launch {
            val hits = runCatching { client.searchMessages(null, q) }.getOrDefault(emptyList())
            if (messageSearchQuery == q) _state.update { it.copy(messageHits = hits) }
        }
    }

    /** «Показать больше» under the public results: their next page. */
    fun searchMore() {
        val q = lastSearchQuery
        val marker = _state.value.searchMarker ?: return
        if (_state.value.searching) return
        _state.update { it.copy(searching = true) }
        viewModelScope.launch {
            val page = runCatching { client.searchChats(q, marker) }.getOrNull()
            if (lastSearchQuery != q) return@launch
            _state.update {
                it.copy(
                    searchResults = (it.searchResults + page?.results.orEmpty()).distinctBy { r -> r.chatId },
                    // A failed page keeps its marker, so «Показать больше» can be tried again.
                    searchMarker = if (page == null) marker else page.marker,
                    searching = false,
                )
            }
        }
    }

    fun clearSearch() =
        _state.update {
            it.copy(searchResults = emptyList(), searching = false, searchMarker = null, messageHits = emptyList())
        }

    /** Opens the chat of a «СООБЩЕНИЯ» hit at that message. */
    fun openMessageHit(hit: MessageHit) {
        val chatId = hit.message.chatId
        val chat =
            _state.value.chats.firstOrNull { it.id == chatId }
                ?: hit.chat
                ?: Chat(id = chatId, title = "Чат", lastMessageText = null, lastEventTime = hit.message.time)
        openChat(chat, jumpTo = hit.message)
    }

    // The query of the latest in-chat search, so a slow answer to an older one is dropped.
    private var chatSearchQuery = ""

    /** The open chat's in-chat search on the server (its loaded messages are searched by the screen itself). */
    fun searchOpenChat(query: String) {
        val chat = _state.value.currentChat ?: return
        chatSearchQuery = query
        _state.update { it.copy(chatSearchHits = emptyList()) }
        if (query.isBlank()) return
        viewModelScope.launch {
            val hits = runCatching { client.searchMessages(chat.id, query) }.getOrDefault(emptyList()).map { it.message }
            if (chatSearchQuery == query && _state.value.currentChat?.id == chat.id) _state.update { it.copy(chatSearchHits = hits) }
        }
    }

    /** Loads history back to [target] (a search hit older than what is loaded) so the screen can scroll to it. */
    fun loadUntil(target: Message) {
        val chat = _state.value.currentChat ?: return
        if (_state.value.loadingOlder) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                pageBackTo(chat, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "Не удалось загрузить историю") }
            } finally {
                _state.update { it.copy(loadingOlder = false) }
            }
        }
    }

    /**
     * Prepends history pages until [target] is loaded or passed. History is kept contiguous
     * (the cached tail and the unread divider depend on it), so this pages rather than
     * jumping to a window around the hit.
     */
    private suspend fun pageBackTo(
        chat: Chat,
        target: Message,
    ) {
        repeat(MAX_JUMP_PAGES) {
            val loaded = _state.value.messages
            if (loaded.any { it.id == target.id }) return
            // shortcut: a hit older than MAX_JUMP_PAGES pages stays out of reach; load around the hit instead (op 49 forward+backward) if that matters.
            if ((loaded.firstOrNull()?.time ?: 0L) < target.time || !fetchOlderPage(chat)) return
        }
        if (_state.value.messages.none { it.id == target.id }) _state.update { it.copy(notice = "Сообщение слишком далеко в истории") }
    }

    fun jumped() = _state.update { it.copy(jumpTo = null) }

    /** Opens a chat/channel chosen from search results. */
    fun openSearchResult(result: SearchResult) {
        openChat(
            Chat(
                id = result.chatId,
                title = result.title,
                lastMessageText = null,
                lastEventTime = nowMillis(),
                unreadCount = 0,
                isDialog = result.isDialog,
            ),
        )
    }

    /** Opens (or starts) a dialog with a user found via search/contacts. */
    fun openDialogWith(user: UserInfo) {
        val myId = _state.value.account?.userId ?: return
        _state.update { it.copy(contacts = it.contacts + (user.id to user.name)) }
        val chat =
            Chat(
                id = client.dialogChatId(myId, user.id),
                title = user.name,
                lastMessageText = null,
                lastEventTime = nowMillis(),
                unreadCount = 0,
                isDialog = true,
            )
        openChat(chat)
    }

    /** Opens the full-screen viewer for a tapped photo/video. */
    fun openMedia(
        media: MediaAttach,
        messageId: String?,
    ) {
        val s = _state.value
        // From the open chat or an info page's media tab (which may be another chat).
        val source = messageId?.let { id -> (s.messages + s.infoMedia?.items.orEmpty()).firstOrNull { it.id == id } }
        when (media.type) {
            MediaType.PHOTO -> {
                // Swipe through the photos of the list the tap came from: the chat or the info page's media tab.
                val list = if (source != null && s.messages.any { it.id == source.id }) s.messages else s.infoMedia?.items.orEmpty()
                val gallery = list.flatMap { m -> m.media.filter { it.type == MediaType.PHOTO }.map { MediaViewer.Image(it.url, m) } }
                val current = MediaViewer.Image(media.url, source)
                _state.update { it.copy(mediaViewer = current.copy(gallery = if (current in gallery) gallery else emptyList())) }
            }
            MediaType.VIDEO -> {
                val chatId = source?.chatId ?: s.currentChat?.id
                val mid = messageId?.toLongOrNull()
                if (chatId == null || mid == null || media.videoId == 0L) {
                    _state.update { it.copy(mediaViewer = MediaViewer.Image(media.url, source)) } // fallback: thumbnail
                    return
                }
                _state.update { it.copy(mediaViewer = MediaViewer.Loading) }
                viewModelScope.launch {
                    val url = runCatching { client.getVideoUrl(chatId, mid, media.videoId) }.getOrNull()
                    _state.update {
                        it.copy(
                            mediaViewer =
                                if (url != null) MediaViewer.Video(url, source) else MediaViewer.Image(media.url, source),
                        )
                    }
                }
            }
        }
    }

    /** Saves the media currently shown in the viewer to the device's Downloads. */
    fun downloadCurrentMedia() {
        val v = _state.value.mediaViewer ?: return
        val url = v.url ?: return
        // The platform reports its own outcome (a toast); nothing here needs the result.
        launchBusyless { downloadToDevice(url, suggestedMediaName(v), if (v.isVideo) "video/mp4" else "image/jpeg") }
    }

    /** Shares the media currently shown in the viewer to other apps (Android share sheet). */
    fun shareCurrentMedia() {
        val v = _state.value.mediaViewer ?: return
        val url = v.url ?: return
        shareMediaToOtherApps(url, suggestedMediaName(v), if (v.isVideo) "video/mp4" else "image/jpeg")
    }

    /** Forwards the source message of the media currently shown to a chat (picker). */
    fun forwardCurrentMedia() {
        val source = _state.value.mediaViewer?.source ?: return
        closeMedia()
        startForward(source)
    }

    private fun suggestedMediaName(v: MediaViewer): String {
        val ts = nowMillis()
        return if (v.isVideo) "video_$ts.mp4" else "photo_$ts.jpg"
    }

    /** Opens an arbitrary image URL (e.g. a profile avatar) in the full-screen viewer. */
    fun openImage(url: String) = _state.update { it.copy(mediaViewer = MediaViewer.Image(url)) }

    fun closeMedia() = _state.update { it.copy(mediaViewer = null) }

    /** The viewer swiped to another photo of its gallery: download/share/forward now act on that one. */
    fun showGalleryPhoto(index: Int) =
        _state.update { s ->
            val v = s.mediaViewer as? MediaViewer.Image ?: return@update s
            v.gallery.getOrNull(index)?.let { s.copy(mediaViewer = it.copy(gallery = v.gallery)) } ?: s
        }

    /** Reconstructs ✓✓ on loaded history: our messages the other side has already read. */
    private fun withReadMarks(
        messages: List<Message>,
        chat: Chat,
    ): List<Message> {
        val myId = _state.value.account?.userId ?: return messages
        if (chat.otherReadMark <= 0) return messages
        return messages.map { m ->
            if (m.senderId == myId && m.time <= chat.otherReadMark && m.status != MessageStatus.READ) {
                m.copy(status = MessageStatus.READ)
            } else {
                m
            }
        }
    }

    /** Loads an older page of messages when the user scrolls to the top. */
    fun loadOlder() {
        val s = _state.value
        val chat = s.currentChat ?: return
        if (s.messages.isEmpty() || s.loadingOlder || s.noMoreOlder) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                fetchOlderPage(chat)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "Не удалось загрузить историю") }
            } finally {
                _state.update { it.copy(loadingOlder = false) }
            }
        }
    }

    /** Prepends the page of history before the oldest loaded message; false when there was none. */
    private suspend fun fetchOlderPage(chat: Chat): Boolean {
        val oldest = _state.value.messages.firstOrNull() ?: return false
        val older = client.fetchHistory(chat.id, fromTime = oldest.time, count = 50)
        val existingIds =
            _state.value.messages
                .mapNotNull { it.id }
                .toSet()
        // Only a page with nothing older than our oldest is the end; one that brought only
        // messages we already hold is not.
        val anyOlder = older.any { it.time < oldest.time }
        val fresh =
            withReadMarks(
                older.filter { it.time < oldest.time && (it.id == null || it.id !in existingIds) },
                chat,
            )
        _state.update { it.copy(messages = fresh + it.messages, noMoreOlder = !anyOlder) }
        return anyOlder
    }

    /** Resolves a phone number to a Max user and opens a dialog with them. */
    fun startChatByPhone(phone: String) {
        val normalized = "+" + phone.filter { it.isDigit() }
        val myId = _state.value.account?.userId ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = lookupByPhone(normalized)
            _state.update { it.copy(busy = false) }
            when (result) {
                is LookupResult.RateLimited -> _state.update { it.copy(notice = RATE_LIMIT_MSG) }
                is LookupResult.NotOnMax ->
                    _state.update { it.copy(notice = "У этого контакта нет аккаунта MAX") }
                is LookupResult.Ok -> {
                    val found = result.user
                    runCatching { client.addContact(found.userId, found.name) }
                    _state.update { it.copy(contacts = it.contacts + (found.userId to found.name)) }
                    openChat(
                        Chat(
                            id = client.dialogChatId(myId, found.userId),
                            title = found.name,
                            lastMessageText = null,
                            lastEventTime = nowMillis(),
                            unreadCount = 0,
                            isDialog = true,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Handles the platform "back" action. Returns the user one screen up the
     * stack instead of leaving the app. The chat list / login are roots, so
     * [PlatformBackHandler] is disabled there and the system handles it (exit).
     */
    fun onBack() {
        val s = _state.value
        when (s.screen) {
            Screen.USER -> closeUser()
            Screen.GROUP -> closeGroup()
            Screen.CHAT ->
                when (val info = s.searchBackTo) {
                    null -> backToChats()
                    else -> {
                        if (s.searchOpenedChat) backToChats()
                        _state.update { it.copy(screen = info, searchBackTo = null, searchOpenedChat = false) }
                    }
                }
            Screen.SHARE_PICK -> cancelShare()
            Screen.ABOUT -> _state.update { it.copy(screen = Screen.CHATS) }
            Screen.TWOFA -> closeTwoFa()
            Screen.EDIT_PROFILE -> _state.update { it.leavingEditProfile() }
            Screen.PASSWORD_RESTORE -> cancelPasswordRestore()
            Screen.CODE, Screen.PASSWORD, Screen.REGISTER, Screen.LOGIN_RESTRICTED -> restartLogin()
            Screen.CHATS -> if (s.tab != Tab.CHATS) _state.update { it.copy(tab = Tab.CHATS) }
            else -> Unit
        }
    }

    /** True when there is a screen/tab to go back to (so we should intercept "back"). */
    fun canGoBack(
        screen: Screen,
        tab: Tab,
    ): Boolean =
        when (screen) {
            Screen.CHAT, Screen.USER, Screen.GROUP, Screen.CODE, Screen.PASSWORD, Screen.PASSWORD_RESTORE, Screen.REGISTER,
            Screen.LOGIN_RESTRICTED, Screen.SHARE_PICK, Screen.ABOUT, Screen.EDIT_PROFILE, Screen.TWOFA,
            -> true
            Screen.CHATS -> tab != Tab.CHATS
            else -> false
        }

    /** Pull-to-refresh on the chat list: re-runs sync over the open connection. */
    fun refresh() {
        // No early return: every path (demo, no session, failure) goes through the finally below.
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                resync()
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "Ошибка обновления") }
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /**
     * Re-establishes the session and reloads the chat list, suspending until it is
     * done — callers that need the fresh list (following an invite link, say) must be
     * able to await it rather than read the state a moment too early.
     */
    private suspend fun resync() {
        val token = prefs.token ?: return
        // The server allows sync (op 19) only ONCE per connection, so this
        // re-establishes a fresh session. It also recovers a dropped connection.
        client.disconnect()
        client.connect(prefs.deviceId, prefs.mtInstance)
        val result = client.sync(token)
        applySync(result)
        resolveDialogTitles()
        afterSync()
    }

    /**
     * Puts a sync's result into the state the same way on every path (first sync, reconnect, pull-to-refresh), so
     * what the server holds (pins and mutes among it) reads back alike everywhere; [extra] adds a path's own changes.
     */
    private fun applySync(
        result: SyncResult,
        extra: (AppState) -> AppState = { it },
    ) {
        // The server rolls the login token on each sync: persist it so it doesn't expire between launches.
        result.refreshedToken?.let { if (it != prefs.token) prefs.token = it }
        prefs.userId = result.account.userId
        _state.update {
            extra(
                it.copy(
                    account = result.account,
                    chats = withLocalPins(result.chats),
                    contacts = result.contacts,
                    contactsList = result.contactsList,
                    onlineUsers = result.online,
                    presence = result.presence,
                    privacy = result.privacy,
                    reactionsMenu = result.reactionsMenu,
                    pinLimit = result.pinLimit,
                    pollsInDialogs = result.pollsInDialogs,
                    error = null,
                    syncedOnce = true,
                ),
            )
        }
    }

    /** Sends [text] to the open chat with its formatting [spans] (moved along if trimming shifts the text). */
    fun sendMessage(
        text: String,
        spans: List<TextSpan> = emptyList(),
    ) {
        val chat = _state.value.currentChat ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        // Trimming moves the text left by its leading blanks and cuts the tail: the runs follow.
        val lead = text.indexOfFirst { !it.isWhitespace() }
        val elements =
            spans.mapNotNull { s ->
                val from = (s.from - lead).coerceAtLeast(0)
                val end = (s.from + s.length - lead).coerceAtMost(trimmed.length)
                s.copy(from = from, length = end - from).takeIf { end > from }
            }
        val cid = nextCid()
        val replyToId = _state.value.replyingTo?.id
        _state.update { it.copy(replyingTo = null) } // clear the reply banner on send
        launchBusyless {
            val sent = client.sendMessage(chat.id, trimmed, cid, replyToId, spans = elements)
            if (sent != null) {
                ratePrompt.recordMessageSent()
                _state.update { s ->
                    val chats = s.chats.withLastMessage(sent)
                    if (s.messages.any { it.id == sent.id }) {
                        s.copy(chats = chats)
                    } else {
                        s.copy(messages = s.messages + sent, chats = chats)
                    }
                }
            }
        }
    }

    /**
     * Sends [items] (photos, videos and/or files) as a SINGLE message carrying all
     * attaches, with an optional [caption].
     *
     * The bubble goes into the chat straight away with a thumbnail per item, and
     * each item's progress ring fills as its upload runs — rather than hiding the
     * whole batch behind one spinner until every byte is up. A single failed item
     * no longer costs the whole batch: whatever uploaded is still sent, and the
     * rest stays behind as a failed bubble that [retrySend] can pick up.
     */
    fun sendMedia(
        items: List<PickedMedia>,
        caption: String,
    ) {
        val chat = _state.value.currentChat ?: return
        val myId = _state.value.account?.userId ?: return
        if (items.isEmpty()) return
        val replyToId = _state.value.replyingTo?.id
        // A message can only carry so many attachments (the official client caps it
        // with a server-set `max-attach-count`, 10 by default), so a bigger pick goes
        // out as several messages. The caption rides on the first one.
        val sends =
            items.chunked(MAX_ATTACHES_PER_MESSAGE).mapIndexed { chunkIndex, chunk ->
                OutgoingSend(
                    chatId = chat.id,
                    cid = nextCid(),
                    caption = if (chunkIndex == 0) caption.trim() else "",
                    replyToId = if (chunkIndex == 0) replyToId else null,
                    items = chunk,
                )
            }
        sends.forEach { send -> outgoing[send.cid] = send }
        _state.update { st ->
            st.copy(
                replyingTo = null,
                pendingSends =
                    sends.fold(st.pendingSends) { acc, send ->
                        acc.plusPending(
                            chat.id,
                            Message(
                                id = null,
                                cid = send.cid,
                                chatId = send.chatId,
                                senderId = myId,
                                text = send.caption,
                                time = send.cid,
                                pending = send.items.map { PendingAttach(it.content.previewModel, it.kind) },
                            ),
                        )
                    },
            )
        }
        startSend(sends)
    }

    /**
     * Drops a pending send: cancels its upload if one is running, and takes the
     * bubble off the chat. The way out of a send that won't go through.
     */
    fun discardPendingSend(message: Message) {
        val cid = message.cid ?: return
        if (message.id != null) return // a delivered message isn't ours to discard
        activeSends.remove(cid)?.cancel()
        outgoing.remove(cid)
        _state.update {
            it.copy(
                pendingSends = it.pendingSends.minusPending(message.chatId, cid),
                sendingAttachment = activeSends.isNotEmpty(),
            )
        }
    }

    /**
     * Sends a finished recording as a voice message.
     *
     * Uses the same optimistic bubble as any other attachment, so it appears at once
     * with a progress ring and can be retried or discarded if the upload fails.
     */
    fun sendVoice(recorded: RecordedVoice) =
        sendSolo(
            SoloRecording(
                content = recorded.content,
                durationSeconds = recorded.durationSeconds,
                isVideoNote = false,
            ),
        )

    /**
     * Sends [media] as a round video message rather than a plain video attachment.
     */
    fun sendVideoNote(media: PickedMedia) =
        sendSolo(
            SoloRecording(
                content = media.content,
                // The camera capture doesn't report a length; the server and the
                // receiving client can work it out from the file.
                durationSeconds = 0,
                isVideoNote = true,
            ),
        )

    private fun sendSolo(recording: SoloRecording) {
        val chat = _state.value.currentChat ?: return
        val myId = _state.value.account?.userId ?: return
        val send =
            OutgoingSend(
                chatId = chat.id,
                cid = nextCid(),
                caption = "",
                replyToId = _state.value.replyingTo?.id,
                items = emptyList(),
                solo = recording,
            )
        outgoing[send.cid] = send
        _state.update {
            it.copy(
                replyingTo = null,
                pendingSends =
                    it.pendingSends.plusPending(
                        chat.id,
                        Message(
                            id = null,
                            cid = send.cid,
                            chatId = send.chatId,
                            senderId = myId,
                            text = "",
                            time = send.cid,
                            // Its own thumbnail-less pending entry: the bubble shows a
                            // ring while the clip goes up.
                            pending = listOf(PendingAttach(preview = null, kind = PickedKind.FILE)),
                        ),
                    ),
            )
        }
        startSend(listOf(send))
    }

    /**
     * Retries a bubble whose attachments failed. Items that had already uploaded are
     * not sent up again, and the original cid is reused so a send the server did
     * receive (but never acknowledged to us) is deduplicated rather than doubled.
     */
    fun retrySend(message: Message) {
        val cid = message.cid ?: return
        val send = outgoing[cid] ?: return
        if (cid in activeSends) return // already on its way
        mapPending(send.chatId, cid) { m ->
            m.copy(
                pending =
                    m.pending.mapIndexed { i, p ->
                        if (send.attaches.getOrNull(i) == null) {
                            p.copy(state = UploadState.QUEUED, progress = 0f)
                        } else {
                            p
                        }
                    },
            )
        }
        _state.update { it.copy(error = null) }
        startSend(listOf(send))
    }

    /**
     * Runs [sends] one after another in a single job, so uploads take turns on the
     * connection instead of fighting over it, and any of their bubbles can cancel it.
     */
    private fun startSend(sends: List<OutgoingSend>) {
        val queue = sends.filter { it.cid !in activeSends }
        if (queue.isEmpty()) return
        // LAZY: the job must be registered before it runs, or a fast completion would
        // tidy up entries that hadn't been added yet.
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    queue.forEach { send -> performSend(send) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    _state.update { it.copy(error = e.message ?: "Ошибка отправки") }
                } finally {
                    queue.forEach { activeSends.remove(it.cid) }
                    _state.update { it.copy(sendingAttachment = activeSends.isNotEmpty()) }
                }
            }
        queue.forEach { activeSends[it.cid] = job }
        _state.update { it.copy(sendingAttachment = true) }
        job.start()
    }

    /** Uploads whatever [send] still needs, then delivers it. */
    private suspend fun performSend(send: OutgoingSend) {
        send.solo?.let { recording ->
            performSoloSend(send, recording)
            return
        }
        var failed = 0
        send.items.forEachIndexed { index, media ->
            if (send.attaches[index] != null) return@forEachIndexed // already up
            updatePending(send.chatId, send.cid, index) {
                it.copy(state = UploadState.UPLOADING, progress = 0f)
            }
            // Progress arrives per written buffer; only meaningful steps are
            // published, so a big file doesn't cause a state update per chunk.
            val onProgress: (Float) -> Unit = { fraction ->
                updatePending(send.chatId, send.cid, index) { p ->
                    if (fraction - p.progress >= PROGRESS_STEP || fraction >= 1f) {
                        p.copy(progress = fraction)
                    } else {
                        p
                    }
                }
            }
            try {
                send.attaches[index] =
                    when (media.kind) {
                        PickedKind.PHOTO ->
                            client.uploadPhoto(media.content, media.fileName, media.mime, onProgress = onProgress)
                        PickedKind.VIDEO ->
                            client.uploadVideo(media.content, media.fileName, media.mime, onProgress)
                        PickedKind.FILE ->
                            client.uploadFile(media.content, media.fileName, media.mime, onProgress)
                    }
                updatePending(send.chatId, send.cid, index) {
                    it.copy(state = UploadState.DONE, progress = 1f)
                }
            } catch (e: CancellationException) {
                // Discarded mid-upload: stop here rather than working through the rest.
                throw e
            } catch (e: Throwable) {
                // One bad item must not sink the others.
                failed++
                ratePrompt.recordProblem(nowMillis())
                updatePending(send.chatId, send.cid, index) { it.copy(state = UploadState.FAILED) }
            }
        }
        val ready = send.attaches.filterNotNull()
        if (ready.isEmpty()) {
            // Nothing made it: the bubble stays, showing what failed.
            _state.update { it.copy(error = "Не удалось загрузить вложения") }
            return
        }
        val sent =
            try {
                deliver(send, ready, send.cid, send.caption)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Uploaded, but the message itself didn't go out — the bubble has
                // to say so rather than showing finished rings. The attaches are
                // kept, so a retry goes straight to sending.
                markPendingFailed(send.chatId, send.cid)
                throw e
            }
        finishSend(send, sent, failed)
    }

    /**
     * Sends a recording, briefly retrying a refusal.
     *
     * A freshly uploaded clip is refused for a moment while the server finishes with
     * it, and it doesn't announce when it's done — so the send is attempted again a
     * couple of times with a short backoff. That is fast when the clip is already
     * usable, and it is what the user was otherwise doing by hand. Three attempts at
     * most: a genuine rejection should surface rather than hide behind retries.
     *
     * Every attempt reuses the same cid, so a send the server did receive is
     * deduplicated rather than doubled.
     */
    private suspend fun deliverSolo(
        send: OutgoingSend,
        attach: OutAttach,
    ): List<Message> {
        var last: Throwable? = null
        for (attempt in 0 until VOICE_SEND_ATTEMPTS) {
            if (attempt > 0) delay(voiceSendRetryDelayMs * attempt)
            try {
                return deliver(send, listOf(attach), send.cid, caption = "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                last = e
                // Printed so the reason a fresh recording is refused can be read off
                // logcat (`./dev.sh logs`). If it turns out not to be the server still
                // ingesting the clip, this ladder is the wrong fix and should go.
                println("Avenarius: voice send attempt ${attempt + 1} refused: ${e.message}")
            }
        }
        throw last ?: IllegalStateException("Не удалось отправить голосовое сообщение")
    }

    /** Uploads a recording (if it isn't up already) and sends it. */
    private suspend fun performSoloSend(
        send: OutgoingSend,
        recording: SoloRecording,
    ) {
        updatePending(send.chatId, send.cid, 0) { it.copy(state = UploadState.UPLOADING, progress = 0f) }
        val attach =
            send.soloAttach ?: run {
                val onProgress: (Float) -> Unit = { fraction ->
                    updatePending(send.chatId, send.cid, 0) { p ->
                        if (fraction - p.progress >= PROGRESS_STEP || fraction >= 1f) {
                            p.copy(progress = fraction)
                        } else {
                            p
                        }
                    }
                }
                try {
                    if (recording.isVideoNote) {
                        client.uploadVideoNote(recording.content, recording.durationSeconds, onProgress)
                    } else {
                        client.uploadVoice(recording.content, recording.durationSeconds, onProgress)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    markPendingFailed(send.chatId, send.cid)
                    throw e
                }
            }
        // Kept, so a retry after a failed send doesn't upload the clip again.
        send.soloAttach = attach
        updatePending(send.chatId, send.cid, 0) { it.copy(state = UploadState.DONE, progress = 1f) }
        val sent =
            try {
                deliverSolo(send, attach)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                markPendingFailed(send.chatId, send.cid)
                throw e
            }
        finishSend(send, sent, failedCount = 0)
    }

    /**
     * Sends [attaches] as one message — or, if the server says that is more than a
     * message may carry, as two halves and so on down.
     *
     * The ceiling isn't published (the official client reads a `max-attach-count`
     * from its server config, 10 by default) and this error may also be about total
     * size rather than count, so it is discovered here instead of assumed. Only the
     * first message keeps the caption.
     */
    private suspend fun deliver(
        send: OutgoingSend,
        attaches: List<OutAttach>,
        cid: Long,
        caption: String,
        replyToId: String? = send.replyToId,
    ): List<Message> =
        try {
            listOfNotNull(client.sendMessage(send.chatId, caption, cid, replyToId, attaches))
        } catch (e: Throwable) {
            if (attaches.size <= 1 || !isAttachLimitError(e)) throw e
            // Caption and reply link stay with the first message of a split.
            val half = attaches.size / 2
            deliver(send, attaches.take(half), cid, caption, replyToId) +
                deliver(send, attaches.drop(half), nextCid(), caption = "", replyToId = null)
        }

    /** True if [error] is the server refusing a message for carrying too much. */
    private fun isAttachLimitError(error: Throwable): Boolean {
        val text = error.message ?: return false
        return text.contains("max-size-reached", ignoreCase = true) ||
            text.contains("attachment.max", ignoreCase = true)
    }

    /**
     * Retires [send]'s bubble now that its message is away. Items that never
     * uploaded are left behind as their own failed bubble (under a fresh cid, since
     * [send]'s belongs to the message just sent) so they can still be retried.
     */
    private fun finishSend(
        send: OutgoingSend,
        sent: List<Message>,
        failedCount: Int,
    ) {
        outgoing.remove(send.cid)
        val leftovers = send.items.filterIndexed { i, _ -> send.attaches[i] == null }
        val leftover =
            leftovers
                .takeIf { it.isNotEmpty() }
                ?.let { OutgoingSend(send.chatId, nextCid(), caption = "", replyToId = null, items = it) }
                ?.also { outgoing[it.cid] = it }
        val leftoverBubble =
            leftover?.let { ls ->
                Message(
                    id = null,
                    cid = ls.cid,
                    chatId = ls.chatId,
                    senderId = _state.value.account?.userId ?: 0L,
                    text = "",
                    time = ls.cid,
                    pending = ls.items.map { PendingAttach(it.content.previewModel, it.kind, UploadState.FAILED) },
                )
            }
        _state.update { s ->
            val retired = s.pendingSends.minusPending(send.chatId, send.cid)
            s.copy(
                pendingSends = if (leftoverBubble == null) retired else retired.plusPending(send.chatId, leftoverBubble),
                messages =
                    if (s.currentChat?.id == send.chatId) {
                        // Skip any the server already pushed to us.
                        val known = s.messages.mapNotNull { it.id }.toSet()
                        s.messages + sent.filter { it.id !in known }
                    } else {
                        s.messages
                    },
                notice = if (failedCount > 0) "Не отправлено вложений: $failedCount" else s.notice,
                chats = sent.fold(s.chats) { chats, m -> chats.withLastMessage(m) },
            )
        }
    }

    /** Marks every pending attachment of the local message [cid] as failed. */
    private fun markPendingFailed(
        chatId: Long,
        cid: Long,
    ) = mapPending(chatId, cid) { m -> m.copy(pending = m.pending.map { it.copy(state = UploadState.FAILED) }) }

    /** Applies [transform] to the [index]-th pending attachment of local message [cid]. */
    private fun updatePending(
        chatId: Long,
        cid: Long,
        index: Int,
        transform: (PendingAttach) -> PendingAttach,
    ) = mapPending(chatId, cid) { m ->
        if (index !in m.pending.indices) {
            m
        } else {
            m.copy(pending = m.pending.mapIndexed { i, p -> if (i == index) transform(p) else p })
        }
    }

    private fun mapPending(
        chatId: Long,
        cid: Long,
        transform: (Message) -> Message,
    ) {
        _state.update { s ->
            val current = s.pendingSends[chatId] ?: return@update s
            s.copy(
                pendingSends =
                    s.pendingSends + (chatId to current.map { if (it.cid == cid) transform(it) else it }),
            )
        }
    }

    /**
     * Entry point for media shared in from another app: show the chat picker so the
     * user can choose a destination. Ignored if we aren't signed in yet.
     */
    fun beginShare(items: List<PickedMedia>) {
        if (items.isEmpty() || prefs.token == null) return
        _state.update { it.copy(sharePending = items, screen = Screen.SHARE_PICK) }
    }

    /** Begins forwarding [msg]: show the chat picker to choose where to send it. */
    fun startForward(msg: Message) = startForward(listOf(msg))

    /** Begins forwarding several messages at once (multi-select); unsent ones are skipped. */
    fun startForward(msgs: List<Message>) {
        val sendable = msgs.filter { it.id != null }
        if (sendable.isEmpty()) return
        _state.update { it.copy(forwarding = sendable, screen = Screen.SHARE_PICK) }
    }

    /** Deletes several messages at once (multi-select), for us only. */
    fun deleteMessages(
        msgs: List<Message>,
        forAll: Boolean = false,
    ) {
        msgs.filter { it.id == null }.forEach(::discardPendingSend)
        msgs.filter { it.id != null }.groupBy { it.chatId }.forEach { (chatId, list) -> removeMessages(chatId, list, forAll) }
    }

    /**
     * Picks the destination [chat] for a pending share or forward: open it, then stage
     * the shared media or send the forwarded message.
     */
    fun pickShareTarget(chat: Chat) {
        val media = _state.value.sharePending
        val fwd = _state.value.forwarding
        _state.update { it.copy(sharePending = emptyList(), forwarding = emptyList(), stagedMedia = media) }
        openChat(chat)
        if (fwd.isNotEmpty()) {
            launchBusyless {
                // One at a time and in order, so they land as they were written.
                for (m in fwd.sortedBy { it.time }) {
                    val sent = client.forwardMessage(chat.id, m.id ?: continue, m.chatId, nextCid())
                    if (sent != null) {
                        _state.update { s ->
                            val chats = s.chats.withLastMessage(sent)
                            if (s.messages.any { it.id == sent.id }) {
                                s.copy(
                                    chats = chats,
                                )
                            } else {
                                s.copy(messages = s.messages + sent, chats = chats)
                            }
                        }
                    }
                }
            }
        }
    }

    fun cancelShare() = _state.update { it.copy(sharePending = emptyList(), forwarding = emptyList(), screen = Screen.CHATS) }

    /** ChatScreen calls this once it has moved [AppState.stagedMedia] into its input. */
    fun consumeStagedMedia() = _state.update { it.copy(stagedMedia = emptyList()) }

    /**
     * For group chats, fetches display info for senders not in our contacts so their
     * name + avatar show instead of a "—" placeholder. Results are cached in state.
     */
    private fun resolveUnknownSenders(messages: List<Message>) {
        val s = _state.value
        val chat = s.currentChat ?: return
        val myId = s.account?.userId
        val ids =
            buildSet {
                // Group message senders (a dialog has one obvious peer).
                if (!chat.isDialog) messages.forEach { add(it.senderId) }
                // Original authors of forwarded messages (relevant in any chat type).
                messages.forEach { m -> m.forwardedFrom?.let { add(it) } }
                // Actors + affected members of group service events ("X added Y").
                messages.forEach { m ->
                    m.service?.let { s ->
                        add(s.actorId)
                        addAll(s.userIds)
                    }
                }
            }
        val unknown =
            ids.filter { it != 0L && it != myId && !s.contacts.containsKey(it) && !s.groupMembers.containsKey(it) && it !in askedUsers }
        if (unknown.isEmpty()) return
        askedUsers += unknown
        viewModelScope.launch {
            val fetched = runCatching { client.fetchUsers(unknown) }.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                _state.update { st -> st.copy(groupMembers = st.groupMembers + fetched.associateBy { it.id }) }
            }
        }
    }

    /**
     * People the chat list needs but we have no name for, fetched in one batch: peers of
     * dialogs titled "Диалог <id>" (no title from the server, not in our contacts) and
     * the last senders of groups, for the "Имя: …" preview prefix. Their profiles are
     * cached so the list avatars resolve too.
     */
    private fun resolveDialogTitles() {
        val s = _state.value
        val myId = s.account?.userId ?: return
        val peers = s.chats.filter { it.isDialog && it.title.startsWith("Диалог ") }.map { it.id xor myId }
        val senders =
            s.chats
                .filter { !it.isDialog && !it.isChannel }
                .map { it.lastSenderId }
                .filter { it != 0L && it != myId && it !in s.contacts && it !in s.groupMembers }
        // Each id is asked once a session: one the server never answers for must not be asked on every push.
        val ids = (peers + senders).distinct().filter { it !in askedUsers }
        if (ids.isEmpty()) return
        askedUsers += ids
        viewModelScope.launch {
            val fetched = runCatching { client.fetchUsers(ids) }.getOrDefault(emptyList())
            if (fetched.isEmpty()) return@launch
            val byId = fetched.associateBy { it.id }
            _state.update { st ->
                st.copy(
                    chats =
                        st.chats.map { c ->
                            if (c.isDialog && c.title.startsWith("Диалог ")) {
                                byId[c.id xor myId]?.let { c.copy(title = it.name) } ?: c
                            } else {
                                c
                            }
                        },
                    groupMembers = st.groupMembers + byId,
                )
            }
        }
    }

    /**
     * Opens a file attachment if it has already been saved to the device, and
     * downloads it otherwise — so the same tap does the obvious thing, and a file
     * fetched once can be opened again straight from the message.
     */
    fun openOrDownloadFile(
        message: Message,
        file: FileAttach,
    ) {
        if (file.fileId in _state.value.downloadingFiles) return
        val msgId = message.id?.toLongOrNull() ?: return
        launchBusyless {
            _state.value.downloadedFiles[file.fileId]?.let { existing ->
                if (openDownloadedFile(existing, file.name)) return@launchBusyless
                // Gone from the device (cleared Downloads, moved, revoked): forget it
                // and fetch again, rather than leaving a button that does nothing.
                forgetDownloadedFile(file.fileId)
            }
            _state.update { it.copy(downloadingFiles = it.downloadingFiles + (file.fileId to 0f)) }
            try {
                val url =
                    client.getFileUrl(message.chatId, msgId, file.fileId)
                        ?: error("Не удалось получить ссылку на файл")
                // Progress goes to the row in the message; the platform stays quiet
                // (no toast) so it doesn't cover the very indicator it duplicates.
                val reference =
                    downloadToDevice(url, file.name, "application/octet-stream") { fraction ->
                        _state.update { st ->
                            val shown = st.downloadingFiles[file.fileId] ?: 0f
                            if (fraction - shown >= PROGRESS_STEP || fraction >= 1f) {
                                st.copy(downloadingFiles = st.downloadingFiles + (file.fileId to fraction))
                            } else {
                                st
                            }
                        }
                    }
                if (reference != null) {
                    val refs = _state.value.downloadedFiles + (file.fileId to reference)
                    cache.saveDownloadedFiles(refs)
                    _state.update { it.copy(downloadedFiles = refs) }
                }
            } finally {
                _state.update { it.copy(downloadingFiles = it.downloadingFiles - file.fileId) }
            }
        }
    }

    /**
     * Starts or stops a voice message. Tapping the one already playing stops it;
     * tapping another switches to it, since only one clip plays at a time.
     */
    fun toggleVoice(message: Message) {
        val voice = message.voice ?: return
        val id = message.id ?: return
        val current = _state.value.playingVoice
        if (current?.messageId == id) {
            // Same bubble: pause and resume in place. Stopping here would throw the
            // position away, which is what made the pause button look like a rewind.
            if (current.paused) {
                voicePlayer.resume()
                _state.update { it.copy(playingVoice = current.copy(paused = false)) }
            } else {
                voicePlayer.pause()
                _state.update { it.copy(playingVoice = current.copy(paused = true)) }
            }
            return
        }
        voicePlayer.stop()
        // A circle and a voice clip must not play over each other.
        _state.update { it.copy(playingVoice = PlayingVoice(messageId = id), playingVideoNote = null) }
        launchBusyless {
            // Reported rather than swallowed: "no link in the reply" and "the server
            // refused" need telling apart when this goes wrong.
            val resolved =
                runCatching {
                    client.getAudioUrl(message.chatId, id.toLongOrNull() ?: 0L, voice.audioId, voice.token)
                }
            val url = resolved.getOrNull()
            if (url == null) {
                val reason =
                    resolved.exceptionOrNull()?.message
                        ?: "Сервер не вернул ссылку на аудио"
                _state.update { it.copy(playingVoice = null, error = reason) }
                return@launchBusyless
            }
            // The bubble may have been stopped (or another started) while we fetched.
            if (_state.value.playingVoice?.messageId != id) return@launchBusyless
            voicePlayer.play(
                url = url,
                // The player often can't tell how long a streamed clip is; the attach can.
                durationHintMs = voice.durationSeconds * 1000L,
                onStarted = {
                    // A position of 0 (rather than null) is what tells the bubble it is
                    // playing rather than still loading.
                    _state.update { s ->
                        val playing = s.playingVoice
                        if (playing?.messageId != id) s else s.copy(playingVoice = playing.copy(progress = 0f))
                    }
                },
                onProgress = { fraction ->
                    _state.update { s ->
                        val playing = s.playingVoice
                        if (playing?.messageId != id) {
                            s
                        } else {
                            s.copy(playingVoice = playing.copy(progress = fraction))
                        }
                    }
                },
                onFinished = {
                    _state.update { s -> if (s.playingVoice?.messageId == id) s.copy(playingVoice = null) else s }
                },
            )
        }
    }

    /** Jumps to [fraction] (0..1) of the voice message that is loaded. */
    fun seekVoice(fraction: Float) {
        val playing = _state.value.playingVoice ?: return
        voicePlayer.seekTo(fraction)
        // Moved at once so the bar follows the finger; the next tick confirms it.
        _state.update { it.copy(playingVoice = playing.copy(progress = fraction.coerceIn(0f, 1f))) }
    }

    /**
     * Starts or stops a round video message, played inside its own circle rather than
     * in the full-screen viewer. Tapping the one already playing stops it.
     */
    fun toggleVideoNote(message: Message) {
        val note = message.media.firstOrNull { it.isVideoNote } ?: return
        val id = message.id ?: return
        if (_state.value.playingVideoNote?.messageId == id) {
            _state.update { it.copy(playingVideoNote = null) }
            return
        }
        // Only one thing plays at a time.
        stopVoice()
        _state.update { it.copy(playingVideoNote = PlayingVideoNote(messageId = id)) }
        launchBusyless {
            val resolved =
                runCatching { client.getVideoUrl(message.chatId, id.toLongOrNull() ?: 0L, note.videoId) }
            val url = resolved.getOrNull()
            if (url == null) {
                _state.update {
                    it.copy(
                        playingVideoNote = null,
                        error = resolved.exceptionOrNull()?.message ?: "Не удалось воспроизвести видеосообщение",
                    )
                }
                return@launchBusyless
            }
            // It may have been stopped (or another started) while the URL was fetched.
            _state.update { s ->
                if (s.playingVideoNote?.messageId != id) s else s.copy(playingVideoNote = PlayingVideoNote(id, url))
            }
        }
    }

    /** Stops voice playback, if any. */
    fun stopVoice() {
        voicePlayer.stop()
        _state.update { it.copy(playingVoice = null) }
    }

    private fun forgetDownloadedFile(fileId: Long) {
        val refs = _state.value.downloadedFiles - fileId
        cache.saveDownloadedFiles(refs)
        _state.update { it.copy(downloadedFiles = refs) }
    }

    /** Edits our own [msg] to [newText] (optimistically updates the bubble). */
    fun editMessage(
        msg: Message,
        newText: String,
    ) {
        val id = msg.id ?: return
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || trimmed == msg.text) return
        // Mentions can't be carried over, so a message with one is edited without `elements`
        // at all: the server then keeps its runs rather than losing the mentions.
        val spans = remapSpans(msg.text, trimmed, msg.spans).takeIf { msg.spans.all { it.editable } }
        val edited = msg.copy(text = trimmed, spans = spans ?: msg.spans, edited = true)
        _state.update { s ->
            s.copy(messages = s.messages.map { if (it.id == id) edited else it }, chats = s.chats.withLastMessage(edited))
        }
        launchBusyless { client.editMessage(msg.chatId, id, trimmed, spans) }
    }

    /** Deletes [msg] ([forAll] = for everyone), removing it from the open chat. */
    fun deleteMessage(
        msg: Message,
        forAll: Boolean,
    ) {
        // A bubble that never made it to the server is deleted locally.
        if (msg.id == null) {
            discardPendingSend(msg)
            return
        }
        removeMessages(msg.chatId, listOf(msg), forAll)
    }

    /** Deletes [msgs] of [chatId] in one MSG_DELETE. Optimistic; a refusal puts them back with a notice. */
    private fun removeMessages(
        chatId: Long,
        msgs: List<Message>,
        forAll: Boolean,
    ) {
        val ids = msgs.mapNotNull { it.id }.toSet()
        val s0 = _state.value
        val row = s0.chats.firstOrNull { it.id == chatId }
        _state.update { s ->
            val left = s.messages.filterNot { it.id in ids }
            val chats = if (s.currentChat?.id == chatId) msgs.fold(s.chats) { c, m -> c.withoutMessage(m, left) } else s.chats
            s.copy(messages = left, chats = chats)
        }
        launchReverting("Не удалось удалить сообщения", { client.deleteMessages(chatId, ids.toList(), forAll) }) { s ->
            s.copy(
                messages = if (s.currentChat?.id == chatId) (s.messages + msgs).distinctBy { it.id }.sortedBy { it.time } else s.messages,
                chats = s.chats.map { if (it.id == chatId && row != null && it.lastMessageTime <= row.lastMessageTime) row else it },
            )
        }
    }

    /** Begins replying to [msg] (shows a banner above the input). */
    fun startReply(msg: Message) = _state.update { it.copy(replyingTo = msg) }

    fun cancelReply() = _state.update { it.copy(replyingTo = null) }

    /**
     * Toggles our [emoji] reaction on [msg]: tapping the one we already chose removes
     * it. Updates the bubble optimistically, then tells the server.
     */
    fun toggleReaction(
        msg: Message,
        emoji: String,
    ) {
        val id = msg.id ?: return
        val chatId = msg.chatId
        // Tapping our current reaction clears it; otherwise it replaces/sets ours.
        val had = msg.reactions.any { it.mine && it.emoji == emoji }
        val target = if (had) null else emoji
        val before = msg.reactions.firstOrNull { it.mine }?.emoji
        _state.update { s ->
            s.copy(messages = s.messages.map { if (it.id == id) applyMyReaction(it, target) else it })
        }
        launchReverting("Не удалось изменить реакцию", { client.setReaction(chatId, id, target) }) { s ->
            s.copy(messages = s.messages.map { if (it.id == id) applyMyReaction(it, before) else it })
        }
    }

    /** Pins [msg] in its chat, or unpins it when [pin] is false. Optimistic; reverts with a notice if refused. */
    fun setPinned(
        msg: Message,
        pin: Boolean,
        /** Notify the members (the confirm dialog's «Уведомить участников»). */
        notify: Boolean = false,
    ) {
        val chatId = msg.chatId
        val before =
            _state.value.chats
                .firstOrNull { it.id == chatId }
                ?.pinnedMessage ?: _state.value.currentChat?.pinnedMessage

        fun apply(pinned: Message?) =
            _state.update { s ->
                s.copy(
                    currentChat = s.currentChat?.let { if (it.id == chatId) it.copy(pinnedMessage = pinned) else it },
                    chats = s.chats.map { if (it.id == chatId) it.copy(pinnedMessage = pinned) else it },
                )
            }
        apply(msg.takeIf { pin })
        viewModelScope.launch {
            try {
                // The server's copy, when it sends one, is the truth (it may carry more than ours).
                client.pinMessage(chatId, msg.id.takeIf { pin }, notify)?.let { apply(it.pinnedMessage) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                apply(before)
                _state.update { it.copy(notice = e.message ?: if (pin) "Не удалось закрепить" else "Не удалось открепить") }
            }
        }
    }

    /** Loads the [kind] tab of [chatId]'s info page, or its next (older) page when [more]. */
    fun loadChatMedia(
        chatId: Long,
        kind: MediaKind,
        more: Boolean = false,
    ) {
        val current = _state.value.infoMedia?.takeIf { it.chatId == chatId && it.kind == kind }
        if (more && (current == null || current.loading || current.end || current.anchor == null)) return
        if (!more && current != null) return // already showing (or loading) this tab
        _state.update { it.copy(infoMedia = (current ?: ChatMedia(chatId, kind)).copy(loading = true)) }
        viewModelScope.launch {
            val anchor = if (more) current?.anchor else newestMessageId(chatId)
            val page =
                anchor?.let { a ->
                    runCatching { client.fetchChatMedia(chatId, kind.types, a, MEDIA_PAGE, withAnchor = !more) }.getOrNull()
                }
            _state.update { s ->
                val now = s.infoMedia?.takeIf { it.chatId == chatId && it.kind == kind } ?: return@update s
                val raw = page.orEmpty().filter { it.id != null }
                val fresh = raw.filter { it.id !in now.seen }
                // The next page is anchored on what the server returned, not on what this tab shows:
                // a page of messages the tab can't draw must still move it on.
                val oldest = raw.minByOrNull { it.time }?.id
                val shown = fresh.filter(kind.matches).sortedByDescending { it.time }
                val pages = now.pages + 1
                val end = page == null || page.size < MEDIA_PAGE || fresh.isEmpty() || oldest == now.anchor || pages >= MAX_MEDIA_PAGES
                val media =
                    if (!more && shown.isEmpty()) {
                        // A miss on the first page (refused, empty, or a shape we can't read):
                        // show what this device already holds rather than a blank tab.
                        now.copy(items = localMessages(chatId).filter(kind.matches).sortedByDescending { it.time }, end = true)
                    } else {
                        now.copy(items = now.items + shown, end = end)
                    }
                s.copy(
                    infoMedia =
                        media.copy(
                            loading = false,
                            anchor = oldest ?: now.anchor,
                            seen = now.seen + fresh.mapNotNull { it.id },
                            pages = pages,
                        ),
                )
            }
        }
    }

    /** The newest message id of [chatId]: the anchor CHAT_MEDIA pages back from. */
    private suspend fun newestMessageId(chatId: Long): String? {
        val s = _state.value
        if (s.currentChat?.id == chatId) {
            s.messages
                .lastOrNull { it.id != null }
                ?.id
                ?.let { return it }
        }
        return runCatching { client.fetchHistory(chatId, fromTime = nowMillis(), count = 1) }.getOrNull()?.lastOrNull { it.id != null }?.id
    }

    private fun localMessages(chatId: Long): List<Message> =
        _state.value.let { s -> if (s.currentChat?.id == chatId) s.messages else messageCache.load(chatId) }

    /** The info page's «Найти»: [chat] with its in-chat search open. */
    fun searchInChat(chat: Chat) {
        val from = _state.value.screen
        val wasOpen = _state.value.currentChat?.id == chat.id
        if (wasOpen) {
            _state.update { it.copy(screen = Screen.CHAT) }
        } else {
            openChat(chat)
        }
        _state.update { it.copy(searchOnOpen = true, searchBackTo = from, searchOpenedChat = !wasOpen) }
    }

    fun searchOpened() = _state.update { it.copy(searchOnOpen = false) }

    // Polls with a vote on its way: one request per poll at a time, so replies can't land out of order.
    private val votingPolls = mutableSetOf<String>()

    /** Sets our answers in [msg]'s poll to [ids] (empty retracts). Optimistic; ignored while a vote is in flight. */
    fun vote(
        msg: Message,
        ids: Set<Int>,
    ) {
        val id = msg.id ?: return
        // The live copy: a bubble's captured message may be a tap behind.
        val poll =
            _state.value.messages
                .firstOrNull { it.id == id }
                ?.poll ?: msg.poll ?: return
        val mine =
            poll.answers
                .filter { it.mine }
                .map { it.id }
                .toSet()
        if (id in votingPolls || !poll.canChoose || ids == mine || (ids.isEmpty() && !poll.revote)) return
        votingPolls += id

        fun show(p: Poll) = _state.update { s -> s.copy(messages = s.messages.map { if (it.id == id) it.copy(poll = p) else it }) }
        show(poll.withMyVotes(ids))
        viewModelScope.launch {
            try {
                client.votePoll(msg.chatId, id, poll, ids.toList())?.let { counted ->
                    // A tally that doesn't say which answers are ours keeps the ones we just picked.
                    show(
                        if (counted.voted ||
                            ids.isEmpty()
                        ) {
                            counted
                        } else {
                            counted.copy(answers = counted.answers.map { it.copy(mine = it.id in ids) })
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                show(poll)
                _state.update { it.copy(notice = e.message ?: "Не удалось проголосовать") }
            } finally {
                votingPolls -= id
            }
        }
    }

    /** Presses a bot's CALLBACK [button]; it shows busy until the server has it. */
    fun pressBotButton(button: BotButton) {
        if (!button.isCallback || button in _state.value.pressingButtons) return
        _state.update { it.copy(pressingButtons = it.pressingButtons + button) }
        viewModelScope.launch {
            try {
                client.pressBotButton(button)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(notice = e.message ?: "Бот не ответил на кнопку") }
            } finally {
                _state.update { it.copy(pressingButtons = it.pressingButtons - button) }
            }
        }
    }

    /** «Отметить непрочитанным»: the row gets an unread badge. Optimistic; reverts if refused. */
    fun markUnread(chat: Chat) {
        val before =
            _state.value.chats
                .firstOrNull { it.id == chat.id }
                ?.unreadCount ?: chat.unreadCount

        fun badge(count: Int) =
            _state.update { s ->
                s.copy(
                    chats =
                        s.chats.map {
                            if (it.id ==
                                chat.id
                            ) {
                                it.copy(unreadCount = count)
                            } else {
                                it
                            }
                        },
                )
            }
        badge(maxOf(before, 1))
        viewModelScope.launch {
            try {
                client.markUnread(chat.id, chat.lastMessageTime.takeIf { it > 0 } ?: chat.lastEventTime)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                badge(before)
                _state.update { it.copy(notice = e.message ?: "Не удалось отметить непрочитанным") }
            }
        }
    }

    /** «Стереть переписку»: empties [chat]'s history for us, keeping the chat. Optimistic; reverts if refused. */
    fun clearHistory(chat: Chat) {
        val s0 = _state.value
        val open = s0.currentChat?.id == chat.id
        val before = s0.messages.takeIf { open }
        val row = s0.chats.firstOrNull { it.id == chat.id }
        // Up to the newest thing we know of in it.
        val upTo = maxOf(chat.lastEventTime, row?.lastEventTime ?: 0L, before?.lastOrNull()?.time ?: 0L)
        // What CHAT_CLEAR does with no time was never measured: don't ask.
        if (upTo <= 0L) {
            _state.update { it.copy(notice = "Переписка пуста") }
            return
        }
        _state.update { s ->
            s.copy(
                messages = if (open) emptyList() else s.messages,
                chats =
                    s.chats.map {
                        if (it.id ==
                            chat.id
                        ) {
                            it.copy(lastMessageText = null, lastSenderId = 0L, lastMessageTime = 0L, unreadCount = 0)
                        } else {
                            it
                        }
                    },
            )
        }
        viewModelScope.launch {
            try {
                client.clearHistory(chat.id, upTo)
                // The disk copy goes only once the server has agreed.
                if (!s0.demoMode) messageCache.save(chat.id, emptyList())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Put back what the clear took, keeping anything that arrived since.
                _state.update { s ->
                    s.copy(
                        messages =
                            if (before != null && s.currentChat?.id == chat.id) {
                                (before + s.messages).distinctBy { it.id ?: it.cid ?: it.time }.sortedBy { it.time }
                            } else {
                                s.messages
                            },
                        chats =
                            s.chats.map { c ->
                                if (c.id == chat.id && row != null && c.lastMessageTime == 0L) {
                                    c.copy(
                                        lastMessageText = row.lastMessageText,
                                        lastSenderId = row.lastSenderId,
                                        lastMessageTime = row.lastMessageTime,
                                        unreadCount = row.unreadCount,
                                    )
                                } else {
                                    c
                                }
                            },
                        notice = e.message ?: "Не удалось стереть переписку",
                    )
                }
            }
        }
    }

    /** Blocks or unblocks [user]. Optimistic; reverts with a notice if the server refuses. */
    fun setBlocked(
        user: UserInfo,
        blocked: Boolean,
    ) {
        val before = _state.value.blockedUsers

        fun apply(on: Boolean) =
            _state.update { s ->
                s.copy(
                    viewingUser = s.viewingUser?.let { if (it.id == user.id) it.copy(blocked = on) else it },
                    blockedUsers =
                        s.blockedUsers?.let { list ->
                            if (on) {
                                (
                                    list.filterNot { it.id == user.id } +
                                        user.copy(
                                            blocked = true,
                                        )
                                )
                            } else {
                                list.filterNot { it.id == user.id }
                            }
                        },
                )
            }
        apply(blocked)
        viewModelScope.launch {
            try {
                client.setBlocked(user.id, blocked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                apply(!blocked)
                _state.update { it.copy(blockedUsers = before, notice = e.message ?: "Не удалось изменить чёрный список") }
            }
        }
    }

    /** Loads the black list for its settings sheet. */
    fun loadBlockedUsers() {
        _state.update { it.copy(blockedUsers = null) }
        viewModelScope.launch {
            try {
                // `from` counts the raw entries received, so one we can't read doesn't shift the pages.
                // A page with nothing new, a short one, or the cap ends it, in case the server ignores `from`.
                val list = LinkedHashMap<Long, UserInfo>()
                var from = 0
                for (i in 0 until MAX_BLACKLIST_PAGES) {
                    val page = client.getBlockedPage(from)
                    val fresh = page.users.filter { it.id !in list }
                    fresh.forEach { list[it.id] = it }
                    from += page.received
                    if (page.received < BlockedPage.SIZE || fresh.isEmpty()) break
                }
                _state.update { it.copy(blockedUsers = list.values.toList()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(blockedUsers = emptyList(), notice = e.message ?: "Не удалось загрузить чёрный список") }
            }
        }
    }

    /** Fetches the chat folders once a sync is in; a refusal keeps the built-in chips. */
    private fun loadFolders() {
        viewModelScope.launch {
            val update = runCatching { client.getFolders() }.getOrNull() ?: return@launch
            _state.update {
                it.copy(
                    folders = emptyList<ChatFolder>().applying(update),
                    folderOrder = emptyList<String>().applyingOrder(update),
                )
            }
            applyFolderPins()
        }
    }

    // Folder writes go one at a time. For a folder with writes still to finish, what the server last
    // accepted (null: it has no such folder) and how many writes are left.
    private val folderWrites = Mutex()
    private val folderAccepted = mutableMapOf<String, ChatFolder?>()
    private val folderWritesLeft = mutableMapOf<String, Int>()

    /**
     * Creates or changes [folder] (sent whole). Optimistic; a refusal says so ([failureNotice]
     * names what the user tried — a folder edit or a pin) and, unless a newer change of the
     * folder is still on its way, puts back what the server last accepted.
     */
    fun saveFolder(
        folder: ChatFolder,
        failureNotice: String = "Не удалось сохранить папку",
    ) {
        val id = folder.id
        if (id !in folderAccepted) folderAccepted[id] = _state.value.folders.firstOrNull { it.id == id }
        folderWritesLeft[id] = (folderWritesLeft[id] ?: 0) + 1
        val update = FoldersUpdate(listOf(folder))
        _state.update { it.copy(folders = it.folders.applying(update), folderOrder = it.folderOrder.applyingOrder(update)) }
        // Folder pins follow the folder: the «Все» favorites decide which rows are pinned.
        applyFolderPins()
        viewModelScope.launch {
            folderWrites.withLock {
                try {
                    client.saveFolder(folder)
                    folderAccepted[id] = folder
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val accepted = folderAccepted[id]
                    val newer = (folderWritesLeft[id] ?: 1) > 1
                    _state.update { s ->
                        when {
                            newer -> s // the newer write carries this change too
                            accepted != null -> s.copy(folders = s.folders.map { if (it.id == id) accepted else it })
                            else -> s.copy(folders = s.folders.filterNot { it.id == id }, folderOrder = s.folderOrder - id)
                        }.copy(notice = e.message ?: failureNotice)
                    }
                    // The pins follow the folder back, too.
                    applyFolderPins()
                } finally {
                    val left = (folderWritesLeft[id] ?: 1) - 1
                    if (left > 0) {
                        folderWritesLeft[id] = left
                    } else {
                        folderWritesLeft.remove(id)
                        folderAccepted.remove(id)
                    }
                }
            }
        }
    }

    /** A new folder named [title] holding [chatIds]. */
    @OptIn(ExperimentalUuidApi::class)
    fun createFolder(
        title: String,
        chatIds: List<Long>,
    ) = saveFolder(ChatFolder(id = Uuid.random().toString(), title = title.trim(), include = chatIds))

    /** Puts [chatId] into folder [folderId] by hand, or takes it out when it is there. */
    fun toggleChatInFolder(
        folderId: String,
        chatId: Long,
    ) {
        val folder = _state.value.folders.firstOrNull { it.id == folderId } ?: return
        saveFolder(folder.copy(include = if (chatId in folder.include) folder.include - chatId else folder.include + chatId))
    }

    /** Deletes folder [id] (its chats stay). Optimistic; reverts if refused. */
    fun deleteFolder(id: String) {
        val before = _state.value.folders
        if (before.none { it.id == id }) return
        val beforeOrder = _state.value.folderOrder
        _state.update { s -> s.copy(folders = s.folders.filterNot { it.id == id }, folderOrder = s.folderOrder - id) }
        launchReverting("Не удалось удалить папку", { client.deleteFolder(id) }) { s ->
            if (s.folders.any { it.id == id }) s else s.copy(folders = before, folderOrder = beforeOrder)
        }
    }

    /** Moves folder [id] one place up ([by] = -1) or down (1); «Все» stays first. Optimistic. */
    fun moveFolder(
        id: String,
        by: Int,
    ) {
        val before = _state.value.folders
        val i = before.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j !in before.indices || before[i].isAll || before[j].isAll) return
        val moved = before.toMutableList().apply { add(j, removeAt(i)) }
        // The two trade places inside the server's own order, so ids it sent without a folder go back too.
        val beforeOrder = _state.value.folderOrder
        val order = beforeOrder.swapping(before[i].id, before[j].id)
        _state.update { it.copy(folders = moved, folderOrder = order) }
        launchReverting("Не удалось изменить порядок папок", { client.reorderFolders(order) }) { s ->
            s.copy(folders = s.folders.sortedBy { f -> before.indexOfFirst { it.id == f.id } }, folderOrder = beforeOrder)
        }
    }

    private var shelfLoading = false

    // Sticker ids asked for, so a set opened twice (or a recomposition) asks once.
    private val stickersAsked = mutableSetOf<Long>()

    /** The sticker panel opened: its sets are loaded once a session (a failure lets the next opening retry). */
    fun loadStickerShelf() {
        if (_state.value.stickerShelf != null || shelfLoading) return
        shelfLoading = true
        viewModelScope.launch {
            try {
                val shelf = client.getStickerShelf()
                _state.update { it.copy(stickerShelf = shelf) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(notice = e.message ?: "Не удалось загрузить стикеры") }
            } finally {
                shelfLoading = false
            }
        }
    }

    /** Fetches whichever of [ids] (the open set, or the recents) aren't known yet, in one go. */
    fun loadStickers(ids: List<Long>) {
        val missing = ids.filter { it !in _state.value.stickers && it !in stickersAsked }
        if (missing.isEmpty()) return
        stickersAsked += missing
        viewModelScope.launch {
            try {
                val got = client.getStickers(missing)
                _state.update { it.copy(stickers = it.stickers + got.associateBy { s -> s.id }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                stickersAsked -= missing.toSet()
                _state.update { it.copy(notice = e.message ?: "Не удалось загрузить стикеры") }
            }
        }
    }

    /** Sends [sticker] to the open chat (a reply, if one is set up), and puts it first among the recents. */
    fun sendSticker(sticker: Sticker) {
        val chat = _state.value.currentChat ?: return
        val replyToId = _state.value.replyingTo?.id
        _state.update { s ->
            s.copy(
                replyingTo = null,
                stickerShelf = s.stickerShelf?.let { it.copy(recent = listOf(sticker.id) + (it.recent - sticker.id)) },
            )
        }
        sendLone(chat.id, OutAttach.Sticker(sticker.id), replyToId)
    }

    /** Sends a message that is only [attach] (a sticker, a poll) to [chatId] and shows the server's echo. */
    private fun sendLone(
        chatId: Long,
        attach: OutAttach,
        replyToId: String? = null,
    ) {
        launchBusyless {
            val sent = client.sendMessage(chatId, "", nextCid(), replyToId, listOf(attach)) ?: return@launchBusyless
            _state.update { s ->
                val chats = s.chats.withLastMessage(sent)
                if (s.messages.any { it.id == sent.id } ||
                    s.currentChat?.id != chatId
                ) {
                    s.copy(chats = chats)
                } else {
                    s.copy(messages = s.messages + sent, chats = chats)
                }
            }
        }
    }

    /** Sends a new poll to the open chat: [question], 2–12 [answers], the server's [settings] bits. */
    fun sendPoll(
        question: String,
        answers: List<String>,
        settings: Int,
    ) {
        val chat = _state.value.currentChat ?: return
        val title = question.trim()
        val texts = answers.map { it.trim() }.filter { it.isNotEmpty() }
        if (title.isEmpty() || texts.size < 2) return
        sendLone(chat.id, OutAttach.Poll(title, texts, settings))
    }

    /** A transient message in the snackbar. */
    fun showNotice(text: String) = _state.update { it.copy(notice = text) }

    /** Mutes/unmutes notifications for the open chat (optimistic; persisted server-side). */
    fun toggleMuteCurrentChat() {
        _state.value.currentChat?.let(::toggleMute)
    }

    /** Mutes/unmutes [chat] (from the open chat's menu or a chat-list long press). */
    fun toggleMute(chat: Chat) {
        val newMuted = !chat.muted

        fun mute(
            s: AppState,
            on: Boolean,
        ) = s.copy(
            currentChat = s.currentChat?.let { if (it.id == chat.id) it.copy(muted = on) else it },
            viewingGroup = s.viewingGroup?.let { if (it.id == chat.id) it.copy(muted = on) else it },
            chats = s.chats.map { if (it.id == chat.id) it.copy(muted = on) else it },
        )
        _state.update { mute(it, newMuted) }
        launchReverting("Не удалось изменить уведомления", { client.setChatMuted(chat.id, newMuted) }) { mute(it, chat.muted) }
    }

    /** Saves privacy settings optimistically; reverts and says so if the server refuses. */
    fun updatePrivacy(privacy: Privacy) {
        val before = _state.value.privacy
        _state.update { it.copy(privacy = privacy) }
        viewModelScope.launch {
            try {
                val saved = client.updatePrivacy(privacy)
                _state.update { it.copy(privacy = saved) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(privacy = before, notice = e.message ?: "Не удалось сохранить настройки") }
            }
        }
    }

    fun setWallpaper(preset: Int) {
        prefs.chatWallpaper = preset
        _state.update { it.copy(wallpaper = preset) }
    }

    fun setSendOnEnter(on: Boolean) {
        prefs.sendOnEnter = on
        _state.update { it.copy(sendOnEnter = on) }
    }

    /** Sets the double-tap reaction; null turns the gesture off. */
    fun setQuickReaction(emoji: String?) {
        prefs.quickReaction = emoji
        _state.update { it.copy(quickReaction = emoji) }
    }

    /** Loads the signed-in devices for the settings sheet. */
    fun loadSessions() {
        _state.update { it.copy(sessions = null) }
        viewModelScope.launch {
            try {
                val list = client.getSessions()
                _state.update { it.copy(sessions = list) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(sessions = emptyList(), notice = e.message ?: "Не удалось получить список устройств") }
            }
        }
    }

    /**
     * «Завершить все сессии, кроме текущей». The server answers with a new login token for this
     * device, which replaces the stored one exactly as a sync's refreshed token does. Without one
     * (no token, or the reply lost) the outcome is unknown, and the notice says so.
     */
    fun closeOtherSessions() {
        viewModelScope.launch {
            try {
                val token = client.closeOtherSessions()
                if (token == null) {
                    // The server may have ended them and revoked our token without us getting the new one.
                    _state.update { it.copy(notice = "Не удалось узнать, завершены ли другие сеансы. Возможно, придётся войти заново.") }
                    return@launch
                }
                if (token != prefs.token) prefs.token = token
                _state.update { it.copy(notice = "Другие сеансы завершены") }
                loadSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(notice = e.message ?: "Не удалось завершить сеансы") }
            }
        }
    }

    /**
     * Pins [chatId] at the top of the list, or unpins it. A pin is the chat's id in the «Все»
     * folder's `favorites` (FOLDERS_UPDATE, newest first) — the mechanism the official client
     * uses, and the only one the server keeps across syncs, devices and logins (a CONFIG
     * `favIndex` write is accepted but reported back as 0 at the next sync, as measured).
     * The row pins optimistically; a refusal reverts it with a notice, but the device's own
     * copy of the pin ([Prefs.pinnedAt]) keeps it usable until folder data loads. The demo
     * keeps its pins in its own offline data, not on the device.
     */
    fun togglePin(chatId: Long) {
        val s = _state.value
        val chat = s.chats.firstOrNull { it.id == chatId } ?: return
        val pin = chat.favIndex == 0L
        val limit = s.pinLimit
        if (pin && limit != null && s.chats.count { it.favIndex > 0 } >= limit) {
            _state.update { it.copy(notice = "Закрепить можно не больше $limit ${plural(limit, "чата", "чатов", "чатов")}") }
            return
        }
        // The device's copy of the pin: the fallback while the folder list is unavailable, and
        // what a refused server write leaves working. On unpin it must go too, or the next
        // merge would pin the chat right back.
        if (!s.demoMode) prefs.pinnedAt = if (pin) prefs.pinnedAt + (chatId to nowMillis()) else prefs.pinnedAt - chatId
        val all = s.folders.firstOrNull { it.isAll }
        if (all == null) {
            // No folder data (FOLDERS_GET failed or hasn't finished): the local pin is all we can keep.
            val index = if (pin) nowMillis() else 0L
            _state.update { st -> st.copy(chats = st.chats.map { if (it.id == chatId) it.copy(favIndex = index) else it }) }
            return
        }
        // The folder is the pin list: the id goes to the head, so the newest pin sorts first.
        val favorites = if (pin) (listOf(chatId) + all.favorites).distinct() else all.favorites - chatId
        saveFolder(all.copy(favorites = favorites), "Не удалось закрепить чат")
    }

    /**
     * [chats] as the server sent them, with this device's pins added: pinned when either side says so,
     * at the later of the two times, so the latest pin stays on top. A pin from before times were kept
     * counts as the oldest. (The folder list isn't known yet at sync time; [applyFolderPins] follows
     * once it loads.)
     */
    private fun withLocalPins(chats: List<Chat>): List<Chat> {
        val local = prefs.pinnedAt
        if (local.isEmpty()) return chats
        return chats.map { c -> local[c.id]?.let { at -> c.copy(favIndex = maxOf(c.favIndex, at, 1L)) } ?: c }
    }

    /**
     * Re-reads the chat pins from the «Все» folder's `favorites` — the server's pin list, newest
     * first, and the only thing that survives a re-login (the device's own pins do not). The chat's
     * `favIndex` is only a display sort key: the position in the list decides; a chat the list no
     * longer names is unpinned, unless this device keeps a local pin for it. Runs whenever the
     * folders change (load, our own writes, a push from another device).
     */
    private fun applyFolderPins() {
        _state.update { s ->
            val favorites = s.folders.firstOrNull { it.isAll }?.favorites ?: return@update s
            val local = prefs.pinnedAt
            s.copy(
                chats =
                    s.chats.map { c ->
                        val i = favorites.indexOf(c.id)
                        when {
                            i >= 0 -> c.copy(favIndex = (favorites.size - i).toLong().coerceAtLeast(1L))
                            local.containsKey(c.id) -> c.copy(favIndex = local.getValue(c.id).coerceAtLeast(1L))
                            // Not in the list: a server-reported favIndex is stale by the next sync
                            // anyway (measured), so the folder's word stands — the pin is off.
                            else -> c.copy(favIndex = 0L)
                        }
                    },
            )
        }
    }

    /** Runs once a sync is in: the folders. */
    private fun afterSync() {
        loadFolders()
    }

    /** Deletes the current 1:1 chat (removes it locally and returns to the list). */
    fun deleteCurrentChat() {
        val chat = _state.value.currentChat ?: return
        launchBusy {
            // Removes our own copy. Max doesn't allow deleting a dialog for the other
            // party (the official client can't either), so forAll stays false.
            client.deleteChat(chat.id, chat.lastEventTime, forAll = false)
            _state.update {
                it.copy(
                    screen = Screen.CHATS,
                    currentChat = null,
                    messages = emptyList(),
                    chats = it.chats.filterNot { c -> c.id == chat.id },
                )
            }
        }
    }

    /** Leaves the current group chat (removes it locally and returns to the list). */
    fun leaveCurrentGroup() {
        _state.value.currentChat?.let(::leaveGroup)
    }

    /** Leaves [chat] (a group or channel), drops it from the list and returns there. */
    fun leaveGroup(chat: Chat) {
        viewModelScope.launch {
            try {
                client.leaveGroup(chat.id)
                _state.update {
                    it.copy(
                        screen = Screen.CHATS,
                        currentChat = null,
                        viewingGroup = null,
                        messages = emptyList(),
                        chats = it.chats.filterNot { c -> c.id == chat.id },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Nothing was taken away yet: we stay in the chat and say why.
                _state.update { it.copy(notice = e.message ?: "Не удалось выйти из чата") }
            }
        }
    }

    /**
     * Confirms a web/desktop login from a scanned QR code ([qrLink] = the raw
     * decoded string). Shows a snackbar with the outcome.
     */
    fun confirmWebLogin(qrLink: String) {
        val link = qrLink.trim()
        if (link.isEmpty()) return
        viewModelScope.launch {
            val result = runCatching { client.approveQrLogin(link) }
            _state.update {
                it.copy(
                    notice =
                        if (result.isSuccess) {
                            "Вход в веб-версию подтверждён"
                        } else {
                            "Не удалось подтвердить вход: ${result.exceptionOrNull()?.message ?: "ошибка"}"
                        },
                )
            }
        }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    fun logout() {
        prefs.clear()
        wipeLocalData()
        client.disconnect()
        client = originalClient // leave demo mode if we were in it
        demoPending = false
        _state.update {
            // Appearance is per device, not per account.
            AppState(
                screen = Screen.LOGIN,
                theme = it.theme,
                accent = it.accent,
                uiScale = it.uiScale,
                fontScale = it.fontScale,
                wallpaper = it.wallpaper,
            )
        }
    }

    // --- helpers ---

    // Timestamps (ms) of recent findByPhone calls, oldest first, for rate limiting.
    private val phoneLookupTimes = ArrayDeque<Long>()

    /**
     * Gated wrapper around [MaxApi.findByPhone]. Rapid phone lookups look like number
     * enumeration to Max's anti-abuse system and can LOCK the account, so all lookups
     * go through here: a minimum spacing plus short- and long-window caps. When a limit
     * is hit it returns [LookupResult.RateLimited] WITHOUT calling the server. A call
     * that does go out is spaced by [LOOKUP_MIN_SPACING_MS] (awaited via delay).
     */
    private suspend fun lookupByPhone(phone: String): LookupResult {
        val now = nowMillis()
        while (phoneLookupTimes.isNotEmpty() && now - phoneLookupTimes.first() > LOOKUP_LONG_WINDOW_MS) {
            phoneLookupTimes.removeFirst()
        }
        val inShort = phoneLookupTimes.count { now - it <= LOOKUP_SHORT_WINDOW_MS }
        if (phoneLookupTimes.size >= LOOKUP_MAX_PER_LONG || inShort >= LOOKUP_MAX_PER_SHORT) {
            return LookupResult.RateLimited
        }
        phoneLookupTimes.lastOrNull()?.let { last ->
            val since = now - last
            if (since < LOOKUP_MIN_SPACING_MS) delay(LOOKUP_MIN_SPACING_MS - since)
        }
        // Count the request even if it fails — the server still saw it.
        phoneLookupTimes.addLast(nowMillis())
        val found = runCatching { client.findByPhone(phone) }.getOrNull()
        return if (found != null) LookupResult.Ok(found) else LookupResult.NotOnMax
    }

    /** Returns [msg] with our own reaction changed to [emoji] (or removed when null). */
    private fun applyMyReaction(
        msg: Message,
        emoji: String?,
    ): Message {
        if (msg.reactions.firstOrNull { it.mine }?.emoji == emoji) return msg
        // Drop our previous reaction (decrement, removing the bucket if it empties).
        var list =
            msg.reactions.mapNotNull { r ->
                if (!r.mine) {
                    r
                } else {
                    (r.count - 1).takeIf { it > 0 }?.let { r.copy(count = it, mine = false) }
                }
            }
        if (emoji != null) {
            val idx = list.indexOfFirst { it.emoji == emoji }
            list =
                if (idx >= 0) {
                    list.mapIndexed { i, r -> if (i == idx) r.copy(count = r.count + 1, mine = true) else r }
                } else {
                    list + Reaction(emoji, 1, mine = true)
                }
        }
        return msg.copy(reactions = list)
    }

    private fun launchBusy(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: Throwable) {
                _state.update { it.copy(busy = false, error = e.message ?: "Ошибка") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Runs [call] for a change already shown optimistically; if the server refuses, [revert]
     * undoes it and the server's words (or [fallback]) go to the snackbar.
     */
    private fun launchReverting(
        fallback: String,
        call: suspend () -> Unit,
        revert: (AppState) -> AppState,
    ) {
        viewModelScope.launch {
            try {
                call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { revert(it).copy(notice = e.message ?: fallback) }
            }
        }
    }

    /** Like [launchBusy] but does not toggle the global busy spinner (for sends). */
    private fun launchBusyless(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ratePrompt.recordProblem(nowMillis())
                _state.update { it.copy(error = e.message ?: "Ошибка отправки") }
            }
        }
    }

    // NOTE: we intentionally do NOT disconnect in onCleared — the client is
    // app-scoped and kept alive by the background service. Only logout disconnects.

    companion object {
        // Offline demo account for Google Play review (no real server access).
        const val DEMO_PHONE = "+79990000000"
        const val DEMO_CODE = "00000"

        // Phone-lookup rate limiting. Rapid findByPhone bursts read as number
        // enumeration to Max and can lock the account, so lookups are spaced out and
        // capped. Conservative on purpose — the exact server limit is unknown.
        const val LOOKUP_MIN_SPACING_MS = 3_000L
        const val LOOKUP_SHORT_WINDOW_MS = 60_000L
        const val LOOKUP_MAX_PER_SHORT = 5
        const val LOOKUP_LONG_WINDOW_MS = 3_600_000L
        const val LOOKUP_MAX_PER_LONG = 20
        const val RATE_LIMIT_MSG = "Слишком много проверок номеров. Подождите немного и повторите."

        // Attachments per message. Mirrors the official client's `max-attach-count`
        // default; the server can be stricter, which [deliver] discovers.
        const val MAX_ATTACHES_PER_MESSAGE = 10

        // Backoff step before re-sending a recording the server wasn't ready for:
        // the second attempt waits one step, the third waits two.
        //
        // 700ms, not less: at 250ms the ladder sometimes ran out before the server was
        // ready and the send failed outright. The visible cost is a brief pause with a
        // full progress ring, which is the better trade.
        const val VOICE_SEND_RETRY_DELAY_MS = 700L

        const val VOICE_SEND_ATTEMPTS = 3

        // Smallest upload-progress change worth publishing to the UI.
        const val PROGRESS_STEP = 0.02f

        // How long to wait after the last keystroke before writing a draft to storage.
        const val DRAFT_FLUSH_DELAY_MS = 800L

        /** No rating card within this long after a call ends. */
        const val RATE_AFTER_CALL_MS = 5 * 60_000L

        /** ...nor right after a reconnect (the user may be catching up). */
        const val RATE_AFTER_RECONNECT_MS = 60_000L

        /** How long a typing hint stays up without a repeat push. */
        const val TYPING_TTL_MS = 6_000L

        /** Minimum gap between our own MSG_TYPING sends for one chat. */
        const val TYPING_SEND_INTERVAL_MS = 5_000L

        /** History pages a jump to a search hit may load before giving up. */
        const val MAX_JUMP_PAGES = 40

        /** Messages asked of CHAT_MEDIA per page of an info-page tab. */
        const val MEDIA_PAGE = 60

        /** Pages an info-page tab may load in one visit. */
        const val MAX_MEDIA_PAGES = 20

        /** Black-list pages, at most (1000 people). */
        const val MAX_BLACKLIST_PAGES = 25

        // Minimum interval between warm-start snapshot writes.
        const val CACHE_WRITE_THROTTLE_MS = 1_000L
    }
}

/** These chats with [msg] as its row's newest message (unless the row has a newer one), newest first. */
private fun List<Chat>.withLastMessage(msg: Message): List<Chat> =
    map { c ->
        if (c.id != msg.chatId || msg.time < c.lastMessageTime) {
            c
        } else {
            c.copy(
                lastMessageText = msg.previewLabel().ifBlank { c.lastMessageText },
                lastEventTime = maxOf(c.lastEventTime, msg.time),
                lastSenderId = msg.senderId,
                lastMessageTime = msg.time,
            )
        }
    }.sortedByDescending { it.lastEventTime }

/**
 * When [removed] was its row's newest message, the row falls back to the newest of [left] (that chat's loaded
 * messages), its time too when the removed one was the row's latest event.
 */
private fun List<Chat>.withoutMessage(
    removed: Message,
    left: List<Message>,
): List<Chat> =
    map { c ->
        if (c.id != removed.chatId || removed.time < c.lastMessageTime) {
            c
        } else {
            val newest = left.lastOrNull()
            c.copy(
                lastMessageText = newest?.previewLabel()?.ifBlank { null },
                lastSenderId = newest?.senderId ?: 0L,
                lastMessageTime = newest?.time ?: 0L,
                lastEventTime = if (newest != null && removed.time >= c.lastEventTime) newest.time else c.lastEventTime,
            )
        }
    }.sortedByDescending { it.lastEventTime }

/** The voice message currently playing, and how far through it is. */
data class PlayingVoice(
    /** Server id of the message whose bubble is playing. */
    val messageId: String,
    /**
     * Position as 0..1, or null while the clip is still being fetched and started —
     * which is what distinguishes "loading" from "playing" in the bubble.
     */
    val progress: Float? = null,
    /** Held at its position rather than playing. The clip is still loaded. */
    val paused: Boolean = false,
)

/** The round video message playing in place, and the stream it plays. */
data class PlayingVideoNote(
    /** Server id of the message whose circle is playing. */
    val messageId: String,
    /** The playable stream, or null while it is being resolved. */
    val url: String? = null,
)

/**
 * Records [userId]'s read mark, keeping the highest — marks only move forward, and a
 * late/duplicate push must never pull a reader back.
 */
private fun Map<Long, Long>.plusMark(
    userId: Long,
    mark: Long,
): Map<Long, Long> {
    val current = this[userId] ?: Long.MIN_VALUE
    return if (current >= mark) this else this + (userId to mark)
}

/** Per-user merge of two read-mark maps (see [plusMark]). */
private fun Map<Long, Long>.plusMarks(other: Map<Long, Long>): Map<Long, Long> =
    other.entries.fold(this) { acc, (userId, mark) -> acc.plusMark(userId, mark) }

/** Adds [message] to the pending-send list of [chatId]. */
private fun Map<Long, List<Message>>.plusPending(
    chatId: Long,
    message: Message,
): Map<Long, List<Message>> = this + (chatId to (this[chatId].orEmpty() + message))

/** Removes the pending send with [cid] from [chatId], dropping the key when empty. */
private fun Map<Long, List<Message>>.minusPending(
    chatId: Long,
    cid: Long,
): Map<Long, List<Message>> {
    val current = this[chatId] ?: return this
    val remaining = current.filterNot { it.cid == cid }
    return when {
        remaining.size == current.size -> this
        remaining.isEmpty() -> this - chatId
        else -> this + (chatId to remaining)
    }
}

/** Outcome of a rate-limited phone lookup. */
private sealed interface LookupResult {
    data class Ok(
        val user: FoundUser,
    ) : LookupResult

    data object NotOnMax : LookupResult

    data object RateLimited : LookupResult
}
