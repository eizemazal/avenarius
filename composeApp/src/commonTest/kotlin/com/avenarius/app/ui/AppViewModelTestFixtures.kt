package com.avenarius.app.ui

import com.avenarius.app.data.AppCache
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.MessageCache
import com.avenarius.app.data.Prefs
import com.avenarius.app.model.Account
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.Poll
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.BlockedPage
import com.avenarius.app.net.CodeResult
import com.avenarius.app.net.EmailCodeInfo
import com.avenarius.app.net.FoldersUpdate
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.MaxApi
import com.avenarius.app.net.MessageDeletion
import com.avenarius.app.net.MessageHit
import com.avenarius.app.net.Presence
import com.avenarius.app.net.ReactionUpdate
import com.avenarius.app.net.ReadMark
import com.avenarius.app.net.SearchPage
import com.avenarius.app.net.SessionInfo
import com.avenarius.app.net.SyncResult
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest

/**
 * A scriptable [MaxApi] for driving [AppViewModel] without a network. Server
 * pushes are simulated by emitting into the public shared flows; outgoing calls
 * are recorded so tests can assert on them.
 */
internal class FakeMaxClient : MaxApi {
    private val _incoming = MutableSharedFlow<Message>(extraBufferCapacity = 16)
    private val _readMarks = MutableSharedFlow<ReadMark>(extraBufferCapacity = 16)
    private val _presence = MutableSharedFlow<Presence>(extraBufferCapacity = 16)
    private val _reactionUpdates = MutableSharedFlow<ReactionUpdate>(extraBufferCapacity = 16)
    private val _chatUpdates = MutableSharedFlow<Chat>(extraBufferCapacity = 16)
    private val _deletions = MutableSharedFlow<MessageDeletion>(extraBufferCapacity = 16)
    private val _drops = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    override val incoming: SharedFlow<Message> get() = _incoming
    override val readMarks: SharedFlow<ReadMark> get() = _readMarks
    override val presence: SharedFlow<Presence> get() = _presence
    override val reactionUpdates: SharedFlow<ReactionUpdate> get() = _reactionUpdates
    override val chatUpdates: SharedFlow<Chat> get() = _chatUpdates
    override val deletions: SharedFlow<MessageDeletion> get() = _deletions
    private val _incomingCalls = MutableSharedFlow<IncomingCall>(extraBufferCapacity = 8)
    override val incomingCalls: SharedFlow<IncomingCall> get() = _incomingCalls
    override val drops: SharedFlow<Unit> get() = _drops
    override var isConnected: Boolean = false
        private set

    // --- scriptable responses ---
    var account = Account(userId = 100L, firstName = "Тест")
    var chats: List<Chat> = emptyList()
    var contacts: Map<Long, String> = emptyMap()
    var contactsList: List<UserInfo> = emptyList()
    var peers: Map<Long, UserInfo> = emptyMap()
    var online: Set<Long> = emptySet()
    var refreshedToken: String? = null
    var codeResult: CodeResult = CodeResult.Success("login-token")
    var pinLimit: Int? = null

    /** Fails the SMS-code check with this (what a suspended profile looks like to the ViewModel). */
    var codeError: Throwable? = null

    /** When set, [sync] throws it — lets a test hold the session unestablished. */
    var syncFailure: Throwable? = null
    var history: List<Message> = emptyList()
    var userToReturn: UserInfo? = null
    var usersById: Map<Long, UserInfo> = emptyMap()
    var chatMembersByChat: Map<Long, List<UserInfo>> = emptyMap()
    var searchResultsToReturn: List<SearchResult> = emptyList()

    /** What [getReadMarks] returns (userId → mark), for the "who read" sheet. */
    var readMarksToReturn: Map<Long, Long> = emptyMap()
    var readMarksRequested = mutableListOf<Long>()

    // --- recorded calls ---
    var connectCount = 0
    var disconnectCount = 0
    val markReadCalls = mutableListOf<Triple<Long, String, Long>>()
    val sentMessages = mutableListOf<Pair<Long, String>>()

    fun emitIncoming(message: Message) = _incoming.tryEmit(message)

    fun emitReadMark(mark: ReadMark) = _readMarks.tryEmit(mark)

    fun emitPresence(p: Presence) = _presence.tryEmit(p)

    fun emitReactionUpdate(u: ReactionUpdate) = _reactionUpdates.tryEmit(u)

    fun emitChatUpdate(c: Chat) = _chatUpdates.tryEmit(c)

    override suspend fun connect(
        deviceId: String,
        mtInstance: String,
    ) {
        connectCount++
        isConnected = true
    }

    override suspend fun startCall(
        peerId: Long,
        isVideo: Boolean,
    ): CallSetup = error("not used in tests")

    override suspend fun acceptCall(
        conversationId: String,
        peerId: Long,
        isVideo: Boolean,
    ): CallSetup = error("not used in tests")

    override suspend fun hangupCall(
        conversationId: String,
        reason: String,
        peerId: Long?,
    ) = Unit

    var mutedChats = mutableSetOf<Long>()

    override suspend fun setChatMuted(
        chatId: Long,
        muted: Boolean,
    ) {
        muteFailure?.let { throw it }
        if (muted) mutedChats.add(chatId) else mutedChats.remove(chatId)
    }

    var muteFailure: Throwable? = null
    var reactionFailure: Throwable? = null
    var leaveFailure: Throwable? = null

    override fun disconnect() {
        disconnectCount++
        isConnected = false
    }

    override suspend fun startAuth(phone: String): Int = 6

    override suspend fun checkCode(code: String): CodeResult {
        codeError?.let { throw it }
        return codeResult
    }

    override suspend fun register(
        firstName: String,
        lastName: String?,
    ): String = "reg-token"

    override suspend fun checkPassword(
        password: String,
        trackId: String,
    ): String = "pwd-token"

    // Forgotten-password flow: records the calls so tests can check order and arguments.
    val restoreCalls = mutableListOf<String>()
    var restoreCodeFailure: Throwable? = null

    override suspend fun restoreSendEmailCode(trackId: String): EmailCodeInfo {
        restoreCalls += "send:$trackId"
        return EmailCodeInfo(codeLength = 6, resendAfterMs = 60_000)
    }

    override suspend fun restoreCheckEmailCode(
        trackId: String,
        code: String,
    ) {
        restoreCodeFailure?.let { throw it }
        restoreCalls += "check:$trackId:$code"
    }

    override suspend fun twoFaValidatePassword(
        trackId: String,
        password: String,
    ) {
        restoreCalls += "validatePassword:$password"
    }

    override suspend fun twoFaValidateHint(
        trackId: String,
        hint: String,
    ) {
        restoreCalls += "validateHint:$hint"
    }

    override suspend fun restorePassword(
        trackId: String,
        password: String,
        hint: String?,
    ): String {
        restoreCalls += "restore:$trackId:$password:$hint"
        return "restored-token"
    }

    val syncTokens = mutableListOf<String>()
    var closeSessionsToken: String? = "new-token"
    var closeSessionsFailure: Throwable? = null
    var closeSessionsCalls = 0

    override suspend fun closeOtherSessions(): String? {
        closeSessionsCalls++
        closeSessionsFailure?.let { throw it }
        return closeSessionsToken
    }

    override suspend fun sync(token: String): SyncResult {
        syncTokens += token
        syncFailure?.let { throw it }
        return SyncResult(
            account = account,
            chats = chats,
            contacts = contacts,
            contactsList = contactsList,
            online = online,
            refreshedToken = refreshedToken,
            pinLimit = pinLimit,
            peers = peers,
        )
    }

    override suspend fun fetchHistory(
        chatId: Long,
        fromTime: Long,
        count: Int,
    ): List<Message> {
        historyCalls++
        historyHook?.invoke()
        historyGate?.await()
        return history.filter { it.time <= fromTime }.takeLast(count)
    }

    var historyCalls = 0

    /** Run at the start of every [fetchHistory], e.g. to poke the ViewModel mid-paging. */
    var historyHook: (() -> Unit)? = null

    var lastReplyToId: String? = null
    val reactionCalls = mutableListOf<Triple<Long, String, String?>>()
    val deletedChats = mutableListOf<Long>()
    var lastDeleteForAll: Boolean? = null
    val leftGroups = mutableListOf<Long>()
    val approvedQrLinks = mutableListOf<String>()
    val addedMembers = mutableListOf<Pair<Long, List<Long>>>()
    val removedMembers = mutableListOf<Pair<Long, Long>>()
    val adminChanges = mutableListOf<Triple<Long, Long, Boolean>>()
    val createdGroups = mutableListOf<Pair<String, List<Long>>>()

    /** Formatting carried by the most recent send. */
    var lastSpans: List<TextSpan> = emptyList()

    /** Attaches carried by the most recent send. */
    var lastAttaches: List<OutAttach> = emptyList()

    /** Attach counts of every accepted send, in order. */
    val sentAttachCounts = mutableListOf<Int>()

    /** Sends carrying more than this are rejected the way the real server does. */
    var maxAttachesAccepted = Int.MAX_VALUE

    /** When set, [sendMessage] waits on it — lets a test inspect the in-flight state. */
    var sendGate: CompletableDeferred<Unit>? = null

    /** When set, [sendMessage] throws it. */
    var sendFailure: Throwable? = null

    /** Number of sends to refuse before accepting one (server-side processing lag). */
    var sendFailuresRemaining = 0

    /** Every call to [sendMessage], accepted or not. */
    var sendAttempts = 0

    override suspend fun sendMessage(
        chatId: Long,
        text: String,
        cid: Long,
        replyToId: String?,
        attaches: List<OutAttach>,
        spans: List<TextSpan>,
    ): Message? {
        sendAttempts++
        sendGate?.await()
        sendFailure?.let { throw it }
        if (sendFailuresRemaining > 0) {
            sendFailuresRemaining--
            error("errors.send-message.attachment.not-ready")
        }
        if (attaches.size > maxAttachesAccepted) {
            error("errors.send-message.attachment.max-size-reached")
        }
        if (attaches.isNotEmpty()) sentAttachCounts += attaches.size
        sentMessages += chatId to text
        lastReplyToId = replyToId
        lastAttaches = attaches
        lastSpans = spans
        return Message(id = "srv-$cid", cid = cid, chatId = chatId, senderId = account.userId, text = text, time = cid)
    }

    /** Names of the items handed to an upload, in order. */
    val uploaded = mutableListOf<String>()

    /** File names that should fail to upload. */
    var failingUploads = setOf<String>()

    /** When set, every upload parks half-way through, mid-progress. */
    var uploadGate: CompletableDeferred<Unit>? = null

    private suspend fun record(
        content: MediaContent,
        fileName: String,
        onProgress: ((Float) -> Unit)?,
    ) {
        uploaded += fileName
        // A real client streams the content; draining it here proves the handle is
        // still usable at upload time.
        content.openChannel().toByteArray()
        if (fileName in failingUploads) error("Загрузка не удалась: $fileName")
        onProgress?.invoke(0.5f)
        uploadGate?.await()
        onProgress?.invoke(1f)
    }

    override suspend fun uploadPhoto(
        content: MediaContent,
        fileName: String,
        mime: String,
        profile: Boolean,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Photo {
        record(content, fileName, onProgress)
        return OutAttach.Photo(token = "fake-token")
    }

    override suspend fun updateProfile(
        firstName: String,
        lastName: String?,
        description: String?,
        photoToken: String?,
    ) {}

    override suspend fun forwardMessage(
        toChatId: Long,
        messageId: String,
        fromChatId: Long,
        cid: Long,
    ): Message? {
        forwarded += Triple(toChatId, messageId, fromChatId)
        return Message(id = "fwd-$cid", cid = cid, chatId = toChatId, senderId = account.userId, text = "", time = cid)
    }

    /** Every [forwardMessage] call as (to chat, message id, from chat), in order. */
    val forwarded = mutableListOf<Triple<Long, String, Long>>()

    var sessionsToReturn: List<SessionInfo> = emptyList()
    var sessionsFailure: Throwable? = null

    override suspend fun getSessions(): List<SessionInfo> {
        sessionsFailure?.let { throw it }
        return sessionsToReturn
    }

    val editedMessages = mutableListOf<Triple<Long, String, String>>()
    val deletedMessages = mutableListOf<Triple<Long, List<String>, Boolean>>()

    val editedSpans = mutableListOf<List<TextSpan>>()

    override suspend fun editMessage(
        chatId: Long,
        messageId: String,
        text: String,
        spans: List<TextSpan>?,
    ) {
        editedMessages += Triple(chatId, messageId, text)
        editedSpans += listOfNotNull(spans)
        if (spans == null) editsWithoutElements++
    }

    /** Edits sent with `elements` left out (null spans). */
    var editsWithoutElements = 0

    override suspend fun deleteMessages(
        chatId: Long,
        messageIds: List<String>,
        forAll: Boolean,
    ) {
        deletedMessages += Triple(chatId, messageIds, forAll)
        deleteFailure?.let { throw it }
    }

    var deleteFailure: Throwable? = null

    override suspend fun uploadVideo(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Video {
        record(content, fileName, onProgress)
        return OutAttach.Video(videoId = 1L, token = "fake-token")
    }

    /** Recordings handed to [uploadVoice], with their reported length. */
    val uploadedVoices = mutableListOf<Int>()

    var voiceUploadFailure: Throwable? = null

    val uploadedVideoNotes = mutableListOf<Int>()

    override suspend fun uploadVideoNote(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.VideoNote {
        uploadedVideoNotes += durationSeconds
        content.openChannel().toByteArray()
        return OutAttach.VideoNote(token = "note-token", durationSeconds = durationSeconds)
    }

    override suspend fun uploadVoice(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Voice {
        content.openChannel().toByteArray()
        voiceUploadFailure?.let { throw it }
        uploadedVoices += durationSeconds
        onProgress?.invoke(1f)
        return OutAttach.Voice(token = "voice-token", durationSeconds = durationSeconds)
    }

    override suspend fun uploadFile(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.File {
        record(content, fileName, onProgress)
        return OutAttach.File(fileId = 1L)
    }

    override suspend fun markRead(
        chatId: Long,
        messageId: String,
        mark: Long,
    ) {
        markReadCalls += Triple(chatId, messageId, mark)
    }

    override suspend fun reportHostReachability() = Unit

    override suspend fun setReaction(
        chatId: Long,
        messageId: String,
        emoji: String?,
    ) {
        reactionCalls += Triple(chatId, messageId, emoji)
        reactionFailure?.let { throw it }
    }

    override suspend fun deleteChat(
        chatId: Long,
        lastEventTime: Long,
        forAll: Boolean,
    ) {
        deletedChats += chatId
        lastDeleteForAll = forAll
    }

    /** Chat handed back by [joinByLink]; null means "joined, but no chat described". */
    var joinResult: Chat? = null

    val joinedLinks = mutableListOf<String>()

    /** Only this spelling of a link is accepted; others are refused like the server. */
    var acceptedJoinForm: String? = null

    override suspend fun joinByLink(link: String): Chat? {
        joinedLinks += link
        acceptedJoinForm?.let { if (link != it) error("Ссылка не найдена") }
        return joinResult
    }

    override suspend fun leaveGroup(chatId: Long) {
        leftGroups += chatId
        leaveFailure?.let { throw it }
    }

    override suspend fun approveQrLogin(qrLink: String) {
        approvedQrLinks += qrLink
    }

    override suspend fun getChatMembers(chatId: Long): List<UserInfo> = chatMembersByChat[chatId].orEmpty()

    override suspend fun getReadMarks(chatId: Long): Map<Long, Long> {
        readMarksRequested += chatId
        return readMarksToReturn
    }

    override suspend fun addMembers(
        chatId: Long,
        userIds: List<Long>,
    ) {
        addedMembers += chatId to userIds
    }

    override suspend fun removeMember(
        chatId: Long,
        userId: Long,
    ) {
        removedMembers += chatId to userId
    }

    override suspend fun setAdmin(
        chatId: Long,
        userId: Long,
        admin: Boolean,
    ) {
        adminChanges += Triple(chatId, userId, admin)
    }

    override suspend fun createGroup(
        title: String,
        memberIds: List<Long>,
        photoToken: String?,
    ): Long {
        createdGroups += title to memberIds
        return 999L
    }

    var foundByPhone: FoundUser = FoundUser(1L, "Найден")
    var foundByPhoneMap: Map<String, FoundUser?>? = null
    val phoneLookups = mutableListOf<String>()

    override suspend fun findByPhone(phone: String): FoundUser {
        phoneLookups += phone
        val map = foundByPhoneMap
        return if (map != null) map[phone] ?: error("not found") else foundByPhone
    }

    override suspend fun addContact(
        userId: Long,
        firstName: String,
    ) {}

    override fun dialogChatId(
        myId: Long,
        otherId: Long,
    ): Long = myId xor otherId

    override suspend fun fetchUser(userId: Long): UserInfo? = usersById[userId] ?: userToReturn

    /** CHAT_MEDIA answers, and the (chatId, types, anchor, withAnchor) each request carried. */
    var chatMedia: List<Message> = emptyList()

    /** When set, answers every CHAT_MEDIA request by its anchor. */
    var chatMediaPage: ((String) -> List<Message>)? = null
    val chatMediaCalls = mutableListOf<List<Any>>()

    override suspend fun fetchChatMedia(
        chatId: Long,
        types: List<String>,
        anchor: String,
        count: Int,
        withAnchor: Boolean,
    ): List<Message> {
        chatMediaCalls += listOf(chatId, types, anchor, withAnchor)
        chatMediaPage?.let { return it(anchor) }
        return if (withAnchor) chatMedia else emptyList()
    }

    val votes = mutableListOf<List<Int>>()
    var voteFailure: Throwable? = null
    var voteGate: CompletableDeferred<Unit>? = null

    override suspend fun votePoll(
        chatId: Long,
        messageId: String,
        poll: Poll,
        answerIds: List<Int>,
    ): Poll? {
        votes += answerIds
        voteGate?.await()
        voteFailure?.let { throw it }
        return null
    }

    var reactionUsers: List<Pair<Long, String>> = emptyList()

    override suspend fun getReactionUsers(
        chatId: Long,
        messageId: String,
    ): List<Pair<Long, String>> = reactionUsers

    val pressed = mutableListOf<BotButton>()
    var pressGate: CompletableDeferred<Unit>? = null

    override suspend fun pressBotButton(button: BotButton) {
        pressed += button
        pressGate?.await()
    }

    val clearCalls = mutableListOf<Pair<Long, Long>>()
    var clearFailure: Throwable? = null

    override suspend fun clearHistory(
        chatId: Long,
        lastEventTime: Long,
    ) {
        clearCalls += chatId to lastEventTime
        clearFailure?.let { throw it }
    }

    var unreadMarks = mutableListOf<Pair<Long, Long>>()
    var unreadFailure: Throwable? = null

    override suspend fun markUnread(
        chatId: Long,
        mark: Long,
    ) {
        unreadMarks += chatId to mark
        unreadFailure?.let { throw it }
    }

    val blockCalls = mutableListOf<Pair<Long, Boolean>>()
    var blockFailure: Throwable? = null
    var blockedToReturn: List<UserInfo> = emptyList()

    override suspend fun setBlocked(
        userId: Long,
        blocked: Boolean,
    ) {
        blockCalls += userId to blocked
        blockFailure?.let { throw it }
    }

    /** When set, every page starts at 0 whatever `from` says (a server that ignores it). */
    var blockedIgnoresFrom = false
    val blockedFroms = mutableListOf<Int>()

    override suspend fun getBlockedPage(from: Int): BlockedPage {
        blockedFroms += from
        val page = blockedToReturn.drop(if (blockedIgnoresFrom) 0 else from).take(BlockedPage.SIZE)
        return BlockedPage(page, page.size)
    }

    data class ChatEdit(
        val chatId: Long,
        val title: String?,
        val description: String?,
        val photoToken: String?,
        val options: Map<String, Boolean>,
    )

    val chatEdits = mutableListOf<ChatEdit>()
    var chatEditFailure: Throwable? = null
    val createdChannels = mutableListOf<String>()

    override suspend fun editChat(
        chatId: Long,
        title: String?,
        description: String?,
        photoToken: String?,
        options: Map<String, Boolean>,
    ): Chat? {
        chatEdits += ChatEdit(chatId, title, description, photoToken, options)
        chatEditFailure?.let { throw it }
        return null
    }

    override suspend fun createChannel(
        title: String,
        photoToken: String?,
    ): Long {
        createdChannels += title
        return -77L
    }

    val addedContacts = mutableListOf<Triple<Long, String, String?>>()
    val renames = mutableListOf<Triple<Long, String, String?>>()
    val removedContacts = mutableListOf<Long>()
    var contactFailure: Throwable? = null

    override suspend fun addContact(
        userId: Long,
        firstName: String,
        lastName: String?,
    ): UserInfo? {
        addedContacts += Triple(userId, firstName, lastName)
        contactFailure?.let { throw it }
        return null
    }

    override suspend fun renameContact(
        userId: Long,
        firstName: String,
        lastName: String?,
    ): UserInfo? {
        renames += Triple(userId, firstName, lastName)
        contactFailure?.let { throw it }
        return null
    }

    override suspend fun removeContact(userId: Long) {
        removedContacts += userId
        contactFailure?.let { throw it }
    }

    var shelfCalls = 0
    var shelf = StickerShelf(emptyList(), emptyList())
    val stickerAsks = mutableListOf<List<Long>>()

    override suspend fun getStickerShelf(): StickerShelf {
        shelfCalls++
        return shelf
    }

    override suspend fun getStickers(ids: List<Long>): List<Sticker> {
        stickerAsks += ids
        return ids.map { Sticker(it, "https://s/$it") }
    }

    var foldersToReturn: FoldersUpdate? = null
    val savedFolders = mutableListOf<ChatFolder>()
    val folderOrders = mutableListOf<List<String>>()
    val deletedFolders = mutableListOf<String>()
    var folderFailure: Throwable? = null

    override suspend fun getFolders(): FoldersUpdate? = foldersToReturn

    /** When not empty, each [saveFolder] waits for the next gate; failing a gate refuses that write. */
    val folderGates = ArrayDeque<CompletableDeferred<Unit>>()

    override suspend fun saveFolder(folder: ChatFolder) {
        savedFolders += folder
        folderGates.removeFirstOrNull()?.await()
        folderFailure?.let { throw it }
    }

    override suspend fun reorderFolders(order: List<String>) {
        folderOrders += order
        folderFailure?.let { throw it }
    }

    override suspend fun deleteFolder(id: String) {
        deletedFolders += id
        folderFailure?.let { throw it }
    }

    val pinCalls = mutableListOf<Pair<Long, String?>>()
    var pinFailure: Throwable? = null

    val pinNotifies = mutableListOf<Boolean>()

    override suspend fun pinMessage(
        chatId: Long,
        messageId: String?,
        notify: Boolean,
    ): Chat? {
        pinCalls += chatId to messageId
        pinNotifies += notify
        pinFailure?.let { throw it }
        return null
    }

    /** Every batch asked of [fetchUsers]; answered from [usersToReturn]. */
    val userBatches = mutableListOf<List<Long>>()
    var usersToReturn: List<UserInfo> = emptyList()

    override suspend fun fetchUsers(ids: List<Long>): List<UserInfo> {
        userBatches += ids
        return usersToReturn.filter { it.id in ids }
    }

    val presenceBatches = mutableListOf<List<Long>>()
    var presenceToReturn: Map<Long, Presence> = emptyMap()

    override suspend fun fetchPresence(ids: List<Long>): Map<Long, Presence> {
        presenceBatches += ids
        return presenceToReturn.filterKeys { it in ids }
    }

    var searchMarker: Long? = null
    val searchMarkersAsked = mutableListOf<Long?>()

    override suspend fun searchChats(
        query: String,
        marker: Long?,
    ): SearchPage {
        searchMarkersAsked += marker
        return SearchPage(searchResultsToReturn, searchMarker.takeIf { marker == null })
    }

    var messageHits: List<MessageHit> = emptyList()
    val messageSearches = mutableListOf<Pair<Long?, String>>()

    override suspend fun searchMessages(
        chatId: Long?,
        query: String,
    ): List<MessageHit> {
        messageSearches += chatId to query
        return messageHits
    }

    override suspend fun fetchContactName(userId: Long): String? = null

    override suspend fun getVideoUrl(
        chatId: Long,
        messageId: Long,
        videoId: Long,
    ): String? {
        videoRequests += videoId
        return videoUrl
    }

    /** When set, [fetchHistory] waits on it — lets a test see the pre-fetch state. */
    var historyGate: CompletableDeferred<Unit>? = null

    /** URL handed back for a file attachment; null means "no link". */
    var fileUrl: String? = null

    val fileUrlRequests = mutableListOf<Long>()

    /** URL handed back for a voice message; null means "no link". */
    var audioUrl: String? = null

    val audioRequests = mutableListOf<Long>()

    /** When set, [getAudioUrl] waits on it — holds the bubble in its loading state. */
    var audioGate: CompletableDeferred<Unit>? = null

    /** URL handed back for a video; null means "no link". */
    var videoUrl: String? = null

    val videoRequests = mutableListOf<Long>()

    override suspend fun getAudioUrl(
        chatId: Long,
        messageId: Long,
        audioId: Long,
        token: String?,
    ): String? {
        audioRequests += audioId
        audioGate?.await()
        return audioUrl
    }

    override suspend fun getFileUrl(
        chatId: Long,
        messageId: Long,
        fileId: Long,
    ): String? {
        fileUrlRequests += fileId
        return fileUrl
    }
}

/**
 * [MediaContent] that records how often it is opened, so a test can tell whether
 * staging an attachment reads it (it must not — that is what used to OOM).
 */
internal class CountingContent(
    private val payload: ByteArray = ByteArray(32),
) : MediaContent {
    var opens = 0
        private set

    override val size: Long get() = payload.size.toLong()
    override val previewModel: Any = "counting-content"

    override fun openChannel(): ByteReadChannel {
        opens++
        return ByteReadChannel(payload)
    }
}

/**
 * Stand-in for the platform player. The real desktop one hands the clip to the
 * system, which opened a browser tab per test run.
 */
internal class FakeVoicePlayer : VoicePlayback {
    val played = mutableListOf<String>()
    val seeks = mutableListOf<Float>()
    var pauses = 0
    var resumes = 0
    var stops = 0

    /** Set to have [play] report that audio started (and then progress/finish). */
    var autoStart = false

    override fun play(
        url: String,
        durationHintMs: Long,
        onStarted: () -> Unit,
        onProgress: (Float) -> Unit,
        onFinished: () -> Unit,
    ) {
        played += url
        if (autoStart) onStarted()
    }

    override fun pause() {
        pauses++
    }

    override fun resume() {
        resumes++
    }

    override fun seekTo(fraction: Float) {
        seeks += fraction
    }

    override fun stop() {
        stops++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
abstract class BaseAppViewModelTest {
    internal lateinit var fake: FakeMaxClient
    internal lateinit var prefs: Prefs
    internal lateinit var player: FakeVoicePlayer
    internal lateinit var testDispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        // viewModelScope runs on Dispatchers.Main; an unconfined test dispatcher
        // runs launched work eagerly so each call's effects are visible at once.
        testDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        fake = FakeMaxClient()
        player = FakeVoicePlayer()
        prefs = Prefs(InMemoryStorage())
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun viewModel() =
        AppViewModel(
            prefs,
            fake,
            // Zero, so the voice-send retry doesn't park on a delay the unconfined
            // test dispatcher never advances.
            voiceSendRetryDelayMs = 0,
            voicePlayer = player,
            ioDispatcher = Dispatchers.Main.immediate,
            groupCallsAvailable = false,
        )

    /** Logs in (token preset) and returns a ViewModel already on the CHATS screen. */
    internal fun loggedIn(chats: List<Chat> = emptyList()): AppViewModel {
        prefs.token = "tok"
        fake.chats = chats
        return viewModel()
    }

    internal fun cache() = AppCache(prefs.storage)

    internal fun messageCache() = MessageCache(prefs.storage)
}
