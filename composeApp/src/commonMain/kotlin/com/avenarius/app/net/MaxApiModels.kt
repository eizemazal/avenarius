package com.avenarius.app.net

import com.avenarius.app.model.Account
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MaxLink
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.Poll
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** A server push that [messageIds] were deleted in [chatId] (NOTIF_MSG_DELETE). */
data class MessageDeletion(
    val chatId: Long,
    val messageIds: List<String>,
)

/** A read-mark update: [userId] has read everything up to [mark] (ms) in [chatId]. */
data class ReadMark(
    val chatId: Long,
    val userId: Long,
    val mark: Long,
)

/**
 * Account privacy (CONFIG `settings.user`); the "who" fields are [ALL], [CONTACTS] or
 * [NOBODY] (the server takes only the first two for [searchByPhone]).
 */
data class Privacy(
    val searchByPhone: String = ALL,
    val incomingCall: String = ALL,
    val chatsInvite: String = ALL,
    /** Server `HIDDEN`: hide our online status. */
    val hideOnline: Boolean = false,
    val showReadMarks: Boolean = true,
) {
    companion object {
        const val ALL = "ALL"
        const val CONTACTS = "CONTACTS"

        /** What the official client writes for "nobody"; the server may answer `NOBODY` too. */
        const val NOBODY = "_NONE_"
    }
}

/**
 * A user's presence (sync reply or push, opcode 132). [status]: 1 online, 2 "recently",
 * 3 "long ago" (last seen hidden); absent means [seen] (epoch seconds) is exact.
 */
data class Presence(
    val userId: Long,
    val online: Boolean,
    val seen: Long? = null,
    val status: Int? = null,
)

/** [userId] is typing in [chatId] (server push NOTIF_TYPING, opcode 129). */
data class TypingEvent(
    val chatId: Long,
    val userId: Long,
)

/** A recovery code was sent to the account's e-mail (reply to AUTH_VERIFY_EMAIL). */
data class EmailCodeInfo(
    /** Digits in the code, when the server says. */
    val codeLength: Int?,
    /** How long before another code may be requested. */
    val resendAfterMs: Long,
)

/** State of the account's login password (2FA), from AUTH_2FA_DETAILS. Nulls = unknown. */
data class TwoFaDetails(
    val enabled: Boolean?,
    val hint: String?,
    /** Masked recovery e-mail, if one is linked. */
    val email: String?,
)

/**
 * A live reaction-count change for a message (server push, opcode 155). The push
 * carries only aggregate counts (no "did I react"), so [reactions] always has
 * `mine = false`; the ViewModel re-derives our own reaction from local state.
 */
data class ReactionUpdate(
    val chatId: Long,
    val messageId: String,
    val reactions: List<Reaction>,
)

/** Result of submitting an SMS code. */
sealed interface CodeResult {
    data class Success(
        val loginToken: String,
    ) : CodeResult

    data class NeedPassword(
        val trackId: String,
        val hint: String?,
        /** Masked recovery e-mail, if the account has one (for the "forgot password" hint). */
        val email: String? = null,
    ) : CodeResult

    /** This phone has no account yet — registration (a name) is required. */
    data object NeedRegister : CodeResult

    /**
     * The code was accepted, but the server refuses to sign this device in until the
     * account has a login password — and none is set. It can only be created from a
     * device that is already signed in (the official client shows the same dead end).
     */
    data object PasswordRequiredNotSet : CodeResult
}

/** The server rejected our login token outright: the session is dead, re-login is required. */
class AuthRejectedException(
    message: String,
) : RuntimeException(message)

/**
 * The server won't sign this device in until the account has a login password (2FA).
 * [serverText] is the server's own wording, shown as a detail under our explanation.
 */
class PasswordSetupRequiredException(
    val serverText: String?,
) : RuntimeException(serverText ?: "Для входа нужен пароль")

/** The multi-step login (code → password) expired server-side; start over from the phone. */
class AuthSessionExpiredException(
    message: String,
) : RuntimeException(message)

/**
 * The profile is suspended or blocked (`error.profile.suspended`, `auth.blocked`,
 * `error.profile.blocked`): Max lets the owner restore it on the recovery site, not here.
 * [serverText] is the server's own wording, shown as a detail under our explanation.
 */
class ProfileSuspendedException(
    val serverText: String?,
) : RuntimeException(serverText ?: "Профиль приостановлен")

/** A user resolved by phone lookup. */
data class FoundUser(
    val userId: Long,
    val name: String,
)

/** Result of a sync (chats + profile + contacts + a possibly-rolled token). */
data class SyncResult(
    val account: Account,
    val chats: List<Chat>,
    /** userId -> display name, for avatars and sender labels. */
    val contacts: Map<Long, String>,
    /** Full contact info for the Contacts page. */
    val contactsList: List<UserInfo>,
    /** Ids of users currently online (presence carries a `status` field). */
    val online: Set<Long>,
    /** The server rolls the login token on each sync; persist it if present. */
    val refreshedToken: String?,
    /** Last-seen info per user, for the chat header. */
    val presence: Map<Long, Presence> = emptyMap(),
    /** Privacy settings from the login reply's `config.user`; null if absent. */
    val privacy: Privacy? = null,
    /** The server's reaction picker (`config.server.reactions-menu`); empty if absent. */
    val reactionsMenu: List<String> = emptyList(),
    /** How many chats may be pinned, when the server's config says. */
    val pinLimit: Int? = null,
    /** Polls may be sent in 1:1 dialogs too (`config.server.polls-in-p2p-chats`). */
    val pollsInDialogs: Boolean = false,
    /** Non-contact / blocked dialog peers resolved during sync (for avatars and profiles). */
    val peers: Map<Long, UserInfo> = emptyMap(),
)

/** A message found by search, with its chat when the server sent one along. */
data class MessageHit(
    val message: Message,
    val chat: Chat?,
)

/** A page of public search results; [marker] asks for the next one (null: no more). */
data class SearchPage(
    val results: List<SearchResult>,
    val marker: Long? = null,
)

/**
 * Chat folders as the server sent them (FOLDERS_GET, a FOLDERS_* reply or the NOTIF_FOLDERS push):
 * [folders] may be only the changed ones; [order], when present, is the full order.
 */
data class FoldersUpdate(
    val folders: List<ChatFolder>,
    val order: List<String>? = null,
)

/** These folders with [update]'s upserted, then put in (and cut down to) its order when it has one. */
fun List<ChatFolder>.applying(update: FoldersUpdate): List<ChatFolder> {
    val byId = associateBy { it.id } + update.folders.associateBy { it.id }
    return update.order?.mapNotNull { byId[it] } ?: byId.values.toList()
}

/**
 * The server's full folder order after [update]: its order when it sends one (system folders it lists by id
 * alone included), else this one with any new folder at the end.
 */
fun List<String>.applyingOrder(update: FoldersUpdate): List<String> =
    update.order ?: (this + update.folders.map { it.id }.filterNot { it in this })

/** This order with [a] and [b] trading places; every other id, system ones included, stays where it was. */
fun List<String>.swapping(
    a: String,
    b: String,
): List<String> =
    (this + listOf(a, b).filterNot { it in this }).map {
        when (it) {
            a -> b
            b -> a
            else -> it
        }
    }

/** A page of the black list: the users we could read, and how many entries the server sent ([received]). */
data class BlockedPage(
    val users: List<UserInfo>,
    val received: Int,
) {
    companion object {
        /** Entries per page, as the official client asks. */
        const val SIZE = 40
    }
}

/** One signed-in device from Settings → Устройства (SESSIONS_INFO). */
data class SessionInfo(
    /** Client / platform label, e.g. "MAX Android". */
    val client: String,
    /** Device and OS line. */
    val info: String,
    /** Where it signed in from (city, country, maybe the IP). */
    val location: String,
    /** Last activity, epoch ms (0 if unknown). */
    val time: Long,
    val current: Boolean,
)

/**
 * Protocol surface used by the UI/ViewModel. Implemented by [MaxClient] for real;
 * a fake implementation drives the ViewModel tests.
 */
interface MaxApi {
    val incoming: SharedFlow<Message>
    val readMarks: SharedFlow<ReadMark>
    val presence: SharedFlow<Presence>
    val reactionUpdates: SharedFlow<ReactionUpdate>

    /** Someone started/kept typing in a chat (NOTIF_TYPING). Defaults to silent for fakes. */
    val typing: SharedFlow<TypingEvent> get() = MutableSharedFlow()

    /**
     * The profile-recovery web URL from the server's session-init (`recovery-url`), or null
     * until we've connected. The official client opens this for a restricted account; the
     * carrier verification happens on that page, not in this protocol.
     */
    val recoveryUrl: String? get() = null

    /** Tells the server we are typing in [chatId] (MSG_TYPING, opcode 65); best-effort. */
    suspend fun sendTyping(chatId: Long) = Unit

    /** The devices signed in to this account; empty where the mode has none (demo). */
    suspend fun getSessions(): List<SessionInfo> = emptyList()

    /** Signs out every other device; returns the new login token the server issues for this one. */
    suspend fun closeOtherSessions(): String? = null

    // --- Login password (2FA) management, mirroring the official client's Settings →
    // Безопасность → Пароль для входа. Every step is bound to a server-side "track"
    // (AUTH_CREATE_TRACK) that the final AUTH_SET_2FA commits. Defaults throw so the
    // demo/test fakes need not implement them.

    /** Opens a 2FA change track; returns its id. */
    suspend fun twoFaCreateTrack(): String = error("Недоступно в этом режиме")

    /** Current password state (enabled, hint, recovery e-mail); [trackId] optional. */
    suspend fun twoFaDetails(trackId: String?): TwoFaDetails = error("Недоступно в этом режиме")

    /** Server-side password rules check; throws with the reason if it is not acceptable. */
    suspend fun twoFaValidatePassword(
        trackId: String,
        password: String,
    ): Unit = error("Недоступно в этом режиме")

    suspend fun twoFaValidateHint(
        trackId: String,
        hint: String,
    ): Unit = error("Недоступно в этом режиме")

    /** Sends a verification code to [email]. */
    suspend fun twoFaVerifyEmail(
        trackId: String,
        email: String,
    ): Unit = error("Недоступно в этом режиме")

    /** Confirms the e-mail with the [code] it received. */
    suspend fun twoFaCheckEmail(
        trackId: String,
        code: String,
    ): Unit = error("Недоступно в этом режиме")

    /** Confirms the current password before changing/removing it; returns the track to use. */
    suspend fun twoFaCheckPassword(
        trackId: String,
        password: String,
    ): String = error("Недоступно в этом режиме")

    /** Commits a new/updated password (+ optional hint / verified e-mail) on [trackId]. */
    suspend fun twoFaSet(
        trackId: String,
        password: String,
        hint: String?,
        update: Boolean,
        withEmail: Boolean,
    ): Unit = error("Недоступно в этом режиме")

    /** Turns the login password off on [trackId] (a password-confirmed track). */
    suspend fun twoFaRemove(trackId: String): Unit = error("Недоступно в этом режиме")

    // --- Forgotten login password, during sign-in (the official client's "Забыли пароль?").
    // All on the password challenge's trackId: e-mail code → check it → new password (+hint)
    // → AUTH_LOGIN_RESTORE_PASSWORD, whose reply signs the user in.

    /** Sends a recovery code to the account's linked e-mail. */
    suspend fun restoreSendEmailCode(trackId: String): EmailCodeInfo = error("Недоступно в этом режиме")

    suspend fun restoreCheckEmailCode(
        trackId: String,
        code: String,
    ): Unit = error("Недоступно в этом режиме")

    /** Sets the new password (checked with [twoFaValidatePassword] first); returns the login token. */
    suspend fun restorePassword(
        trackId: String,
        password: String,
        hint: String?,
    ): String = error("Недоступно в этом режиме")

    /** A chat that was created or updated (NOTIF_CHAT) — upsert it into the list. */
    val chatUpdates: SharedFlow<Chat>

    /** Messages the other party deleted (NOTIF_MSG_DELETE) — drop them from the chat. */
    val deletions: SharedFlow<MessageDeletion>

    /** Inbound calls ringing (NOTIF_CALL_START) — show the incoming-call UI. */
    val incomingCalls: SharedFlow<IncomingCall>
    val drops: SharedFlow<Unit>
    val isConnected: Boolean

    suspend fun connect(
        deviceId: String,
        mtInstance: String,
    )

    fun disconnect()

    /**
     * STAGE 1 of placing a call: sends VIDEO_CHAT_START_ACTIVE for a 1:1 call with
     * [peerId] and returns the [CallSetup] (SFU endpoints + ICE credentials) parsed
     * from the reply. The caller then opens the media session (STAGE 2).
     */
    suspend fun startCall(
        peerId: Long,
        isVideo: Boolean,
    ): CallSetup

    /**
     * STAGE 1 of accepting an inbound call: the callee also sends VIDEO_CHAT_START_ACTIVE
     * for [conversationId] to obtain its own [CallSetup], then joins the SFU.
     */
    suspend fun acceptCall(
        conversationId: String,
        peerId: Long,
        isVideo: Boolean,
    ): CallSetup

    suspend fun createGroupCall(): MaxLink.JoinCall = error("Групповые звонки недоступны")

    suspend fun joinGroupCall(invite: MaxLink.JoinCall): CallSetup = error("Групповые звонки недоступны")

    /**
     * Ends or declines the call [conversationId] on the Max socket. [reason] is one of
     * the official client's hangup types — HUNGUP (ended after connecting), CANCELED
     * (caller gave up before an answer), REJECTED (callee declined), MISSED — and is
     * what the other side sees; [peerId] is the other participant.
     */
    suspend fun hangupCall(
        conversationId: String,
        reason: String,
        peerId: Long?,
    )

    /** Saves privacy settings; returns what the server now holds. */
    suspend fun updatePrivacy(privacy: Privacy): Privacy = privacy

    /**
     * Pins [messageId] in [chatId] (null unpins) and returns the chat as the server now
     * has it, when it says. The default does nothing.
     */
    suspend fun pinMessage(
        chatId: Long,
        messageId: String?,
        notify: Boolean = false,
    ): Chat? = null

    /**
     * Messages of [chatId] carrying attaches of [types] (PHOTO, VIDEO, FILE, SHARE, AUDIO),
     * up to [count] older than message [anchor], newest included when [withAnchor]. Backs
     * the info pages' Медиа / Файлы / Ссылки / Голосовые tabs. The default has none.
     */
    suspend fun fetchChatMedia(
        chatId: Long,
        types: List<String>,
        anchor: String,
        count: Int,
        withAnchor: Boolean,
    ): List<Message> = emptyList()

    /** Blocks [userId] (they can't write, call or add us to chats) or unblocks them. The default does nothing. */
    suspend fun setBlocked(
        userId: Long,
        blocked: Boolean,
    ) = Unit

    /** Empties [chatId]'s history for us up to [lastEventTime] (the chat itself stays). The default does nothing. */
    suspend fun clearHistory(
        chatId: Long,
        lastEventTime: Long,
    ) = Unit

    /**
     * Marks [chatId] unread (the chat list's «Отметить непрочитанным»). [mark] is a time in
     * ms; what the server wants there was never measured. The default does nothing.
     */
    suspend fun markUnread(
        chatId: Long,
        mark: Long,
    ) = Unit

    /** Presses a bot's CALLBACK [button]; the bot answers with a message or a toast of its own. The default does nothing. */
    suspend fun pressBotButton(button: BotButton) = Unit

    /** Who reacted to [messageId] in [chatId], as (userId, emoji) pairs; empty where the mode has none. */
    suspend fun getReactionUsers(
        chatId: Long,
        messageId: String,
    ): List<Pair<Long, String>> = emptyList()

    /** Votes in [poll] of message [messageId] for [answerIds] (empty retracts); returns the poll as the server now counts it. */
    suspend fun votePoll(
        chatId: Long,
        messageId: String,
        poll: Poll,
        answerIds: List<Int>,
    ): Poll? = null

    /** A page of the black list from offset [from]: who we blocked, and how many entries the server sent. */
    suspend fun getBlockedPage(from: Int): BlockedPage = BlockedPage(emptyList(), 0)

    /** The user's sticker sets and recent stickers; empty where the mode has none. */
    suspend fun getStickerShelf(): StickerShelf = StickerShelf(emptyList(), emptyList())

    /** Stickers by id (their still images). */
    suspend fun getStickers(ids: List<Long>): List<Sticker> = emptyList()

    /** Folder changes pushed by the server (NOTIF_FOLDERS). Defaults to silent for fakes. */
    val folderUpdates: SharedFlow<FoldersUpdate> get() = MutableSharedFlow()

    /** The account's chat folders in their order; null where the mode has none. */
    suspend fun getFolders(): FoldersUpdate? = null

    /** Creates [folder] (under an id the server hasn't seen) or replaces it: the whole folder is sent. */
    suspend fun saveFolder(folder: ChatFolder) = Unit

    /** Puts the folders in [order]: every id the server listed (system ones too), «Все» first. */
    suspend fun reorderFolders(order: List<String>) = Unit

    /** Deletes folder [id]; its chats stay. */
    suspend fun deleteFolder(id: String) = Unit

    /** Mutes or unmutes notifications for [chatId] (server `dontDisturbUntil`). */
    suspend fun setChatMuted(
        chatId: Long,
        muted: Boolean,
    )

    suspend fun startAuth(phone: String): Int

    suspend fun checkCode(code: String): CodeResult

    suspend fun register(
        firstName: String,
        lastName: String? = null,
    ): String

    suspend fun checkPassword(
        password: String,
        trackId: String,
    ): String

    suspend fun sync(token: String): SyncResult

    suspend fun fetchHistory(
        chatId: Long,
        fromTime: Long,
        count: Int = 50,
    ): List<Message>

    /** Sends [text] (formatted by [spans]) with [attaches] to [chatId], as a reply to [replyToId] when set. */
    suspend fun sendMessage(
        chatId: Long,
        text: String,
        cid: Long,
        replyToId: String? = null,
        attaches: List<OutAttach> = emptyList(),
        spans: List<TextSpan> = emptyList(),
    ): Message?

    /**
     * Uploads a photo and returns the attach descriptor. [profile] = an avatar upload.
     * [onProgress] is called with 0..1 as the body goes out, for a determinate
     * progress ring on the staged thumbnail.
     */
    suspend fun uploadPhoto(
        content: MediaContent,
        fileName: String,
        mime: String,
        profile: Boolean = false,
        onProgress: ((Float) -> Unit)? = null,
    ): OutAttach.Photo

    /** Forwards message [messageId] (from chat [fromChatId]) into chat [toChatId]. */
    suspend fun forwardMessage(
        toChatId: Long,
        messageId: String,
        fromChatId: Long,
        cid: Long,
    ): Message?

    /** Edits our own message [messageId] in [chatId], replacing its text and formatting [spans] (null leaves `elements` out). */
    suspend fun editMessage(
        chatId: Long,
        messageId: String,
        text: String,
        spans: List<TextSpan>? = emptyList(),
    )

    /** Deletes [messageIds] in [chatId]. [forAll] = delete for everyone (only our own). */
    suspend fun deleteMessages(
        chatId: Long,
        messageIds: List<String>,
        forAll: Boolean,
    )

    /** Updates the signed-in user's profile (name, bio, and optionally a new avatar). */
    suspend fun updateProfile(
        firstName: String,
        lastName: String?,
        description: String?,
        photoToken: String?,
    )

    /** Resolves the playable URL of a voice message, or null if the server has none. */
    suspend fun getAudioUrl(
        chatId: Long,
        messageId: Long,
        audioId: Long,
        token: String? = null,
    ): String?

    /** Uploads a video (waits for server processing) and returns its attach descriptor. */
    suspend fun uploadVideo(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)? = null,
    ): OutAttach.Video

    /**
     * Uploads a voice recording and returns its attach. Uses the same upload slot as
     * video, asked for with the AUDIO media type.
     */
    suspend fun uploadVoice(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)? = null,
    ): OutAttach.Voice

    /**
     * Uploads a round video message. Same upload slot as video, asked for with the
     * VIDEO_MESSAGE media type.
     */
    suspend fun uploadVideoNote(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)? = null,
    ): OutAttach.VideoNote

    /** Uploads an arbitrary file (waits for server processing) and returns its attach. */
    suspend fun uploadFile(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)? = null,
    ): OutAttach.File

    suspend fun markRead(
        chatId: Long,
        messageId: String,
        mark: Long,
    )

    /**
     * Sends the `HOST_REACHABILITY` analytics event the official client emits when it
     * comes to the foreground. The official app probes a set of hosts (DNS + TCP),
     * the cellular operator, the connection type, the public IP and the VPN state and
     * reports all of it. Avenarius answers the command — so the server sees the same
     * signal real clients send and is less likely to flag us — but, being a privacy
     * client, it does NOT actually probe anything and NEVER includes the public IP or
     * VPN state (both are optional in the official payload). Fire-and-forget.
     */
    suspend fun reportHostReachability()

    /** Sets [emoji] as our reaction on a message, or removes our reaction when [emoji] is null. */
    suspend fun setReaction(
        chatId: Long,
        messageId: String,
        emoji: String?,
    )

    /**
     * Deletes a chat. [forAll] = true also removes the messages for the other
     * party (delete for everyone); [lastEventTime] is the chat's last event time.
     */
    suspend fun deleteChat(
        chatId: Long,
        lastEventTime: Long,
        forAll: Boolean,
    )

    /** Leaves/exits a group chat. */
    suspend fun leaveGroup(chatId: Long)

    /**
     * Changes [chatId]'s name, description, photo and/or option flags (only what is non-null is
     * sent); returns the chat as the server now has it, when it says. The default does nothing.
     */
    suspend fun editChat(
        chatId: Long,
        title: String? = null,
        description: String? = null,
        photoToken: String? = null,
        options: Map<String, Boolean> = emptyMap(),
    ): Chat? = null

    /** Our own name for contact [userId]; returns the contact as the server now has it, when it says. */
    suspend fun renameContact(
        userId: Long,
        firstName: String,
        lastName: String?,
    ): UserInfo? = null

    /** Takes [userId] off our contacts (the dialog stays). */
    suspend fun removeContact(userId: Long) = Unit

    /** Replaces [chatId]'s private invite link with a new one (the old stops working); returns the chat. */
    suspend fun revokeChatLink(chatId: Long): Chat? = null

    /** Creates a channel named [title] (optionally with a [photoToken]); returns its id when the server says. */
    suspend fun createChannel(
        title: String,
        photoToken: String?,
    ): Long? = null

    /**
     * Joins the chat or channel behind an invite [link] and returns it, or null if
     * the server accepted the request without describing the chat.
     */
    suspend fun joinByLink(link: String): Chat?

    /** Approves a web/desktop login by the token scanned from its QR code. */
    suspend fun approveQrLogin(qrLink: String)

    /** Returns the members of a group/channel chat (with names + avatars). */
    suspend fun getChatMembers(chatId: Long): List<UserInfo>

    /**
     * Fresh per-user read marks for [chatId]: userId → last read time (ms), us
     * excluded. Backs the "who read this message" list. Defaults to empty so the
     * demo/test fakes need not implement it.
     */
    suspend fun getReadMarks(chatId: Long): Map<Long, Long> = emptyMap()

    /** Adds [userIds] to a group/channel chat as regular members. */
    suspend fun addMembers(
        chatId: Long,
        userIds: List<Long>,
    )

    /** Removes [userId] from a group/channel chat. */
    suspend fun removeMember(
        chatId: Long,
        userId: Long,
    )

    /** Grants or revokes admin rights for [userId] in a group/channel chat. */
    suspend fun setAdmin(
        chatId: Long,
        userId: Long,
        admin: Boolean,
    )

    /**
     * Creates a new group with [title] and [memberIds] (optionally a [photoToken]
     * from [uploadPhoto]). Returns the new chat's id if the server provided it.
     */
    suspend fun createGroup(
        title: String,
        memberIds: List<Long>,
        photoToken: String?,
    ): Long?

    suspend fun findByPhone(phone: String): FoundUser

    suspend fun addContact(
        userId: Long,
        firstName: String,
    )

    /** Adds [userId] to our contacts under [firstName] and optional [lastName]; returns the server's copy when given. */
    suspend fun addContact(
        userId: Long,
        firstName: String,
        lastName: String?,
    ): UserInfo? {
        addContact(userId, firstName)
        return renameContact(userId, firstName, lastName)
    }

    fun dialogChatId(
        myId: Long,
        otherId: Long,
    ): Long

    suspend fun fetchUser(userId: Long): UserInfo?

    /** Several users in one go (CONTACT_INFO takes a list); the default asks one by one. */
    suspend fun fetchUsers(ids: List<Long>): List<UserInfo> = ids.mapNotNull { fetchUser(it) }

    /** Fetches online / last-seen presence for [ids] (CONTACT_PRESENCE). */
    suspend fun fetchPresence(ids: List<Long>): Map<Long, Presence> = emptyMap()

    /** Public chats/channels named like [query]; [marker] (from the previous page) for the next page. */
    suspend fun searchChats(
        query: String,
        marker: Long? = null,
    ): SearchPage

    /** Messages matching [query] in [chatId] (MSG_SEARCH), or across all chats when it is null (CHAT_SEARCH). */
    suspend fun searchMessages(
        chatId: Long?,
        query: String,
    ): List<MessageHit> = emptyList()

    suspend fun fetchContactName(userId: Long): String?

    suspend fun getVideoUrl(
        chatId: Long,
        messageId: Long,
        videoId: Long,
    ): String?

    /** Resolves a temporary download URL for a file attachment (FILE_DOWNLOAD). */
    suspend fun getFileUrl(
        chatId: Long,
        messageId: Long,
        fileId: Long,
    ): String?
}
