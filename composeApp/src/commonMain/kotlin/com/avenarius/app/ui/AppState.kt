package com.avenarius.app.ui

import com.avenarius.app.data.Prefs
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Account
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.CallState
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.Message
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.CodeResult
import com.avenarius.app.net.MessageHit
import com.avenarius.app.net.Presence
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.SessionInfo
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.ThemeMode
import kotlinx.coroutines.flow.map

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
    val chatTyping = typing[chatId] ?: return null
    val isDialog = if (currentChat?.id == chatId) currentChat.isDialog else chats.firstOrNull { it.id == chatId }?.isDialog ?: true
    return formatTypingText(chatTyping, isDialog, names)
}

/** Formats the active typist label for a single chat without requiring the full [AppState]. */
internal fun formatTypingText(
    chatTyping: Map<Long, Long>?,
    isDialog: Boolean,
    names: Map<Long, String>,
): String? {
    if (chatTyping.isNullOrEmpty()) return null
    val now = nowMillis()
    val users = chatTyping.filterValues { it > now }.keys
    if (users.isEmpty()) return null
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
    val firstUnreadMessageId: String? = null,
    val openHistoryLoaded: Boolean = false,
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
    /** Most recently chosen emojis (picker + reactions), newest first. */
    val recentEmojis: List<String> = emptyList(),
    /** Google Spreadsheet / XLSX / CSV URL configured in Settings → Данные. */
    val spreadsheetUrl: String = Prefs.DEFAULT_SPREADSHEET_URL,
    /** Parsed snapshot of the configured spreadsheet, used for automatic lookup in chats. */
    val spreadsheet: SpreadsheetSnapshot? = null,
    /** True while the spreadsheet is being downloaded or parsed. */
    val spreadsheetLoading: Boolean = false,
    /** Last spreadsheet sync error, if any. */
    val spreadsheetError: String? = null,
    /** True when the configured Google Spreadsheet requires signing in to Google. */
    val spreadsheetNeedsAuth: Boolean = false,
    /** Live or most-recent bulk contact import status for [SpreadsheetSheet]. */
    val spreadsheetContactImport: SpreadsheetContactImportProgress? = null,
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
            return if (pending.isEmpty()) messages else mergeMessagesByTime(messages, pending)
        }
}

/** Progress and outcome of importing multiple contacts from a spreadsheet tab into MAX contacts. */
data class SpreadsheetContactImportProgress(
    val sheetLabel: String,
    val processed: Int,
    val total: Int,
    val added: Int = 0,
    val alreadySaved: Int = 0,
    val notOnMax: Int = 0,
    val failed: Int = 0,
    val savedLocallyOnly: Int = 0,
    val waitingForRateLimit: Boolean = false,
    val finished: Boolean = false,
    val stoppedByRateLimit: Boolean = false,
    val summaryMessage: String? = null,
)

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

/** Resolves `userId -> district` from [AppState.spreadsheet] across known contacts and peers. */
fun AppState.resolveKnownUserDistricts(): Map<Long, String> =
    resolveKnownUserDistricts(
        spreadsheet = spreadsheet,
        myId = account?.userId ?: -1L,
        contactsList = contactsList,
        groupMembers = groupMembers,
        groupMemberList = groupMemberList,
        viewingUser = viewingUser,
    )

/** Pure overload allowing callers to memoize strictly on the source fields rather than all of [AppState]. */
internal fun resolveKnownUserDistricts(
    spreadsheet: SpreadsheetSnapshot?,
    myId: Long,
    contactsList: List<UserInfo>,
    groupMembers: Map<Long, UserInfo>,
    groupMemberList: List<UserInfo>,
    viewingUser: UserInfo?,
): Map<Long, String> {
    val sheet = spreadsheet ?: return emptyMap()
    return sheet.resolveUserDistricts(
        buildList(contactsList.size + groupMembers.size + groupMemberList.size + 1) {
            for (u in contactsList) {
                if (u.id != myId) add(u)
            }
            for (u in groupMembers.values) {
                if (u.id != myId) add(u)
            }
            for (u in groupMemberList) {
                if (u.id != myId) add(u)
            }
            viewingUser?.takeIf { it.id != myId }?.let(::add)
        },
    )
}
