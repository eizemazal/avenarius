package com.avenarius.app.ui

import androidx.lifecycle.ViewModelStore
import com.avenarius.app.data.AppCache
import com.avenarius.app.data.CachedSession
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.MessageCache
import com.avenarius.app.data.Prefs
import com.avenarius.app.model.Account
import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.Chat
import com.avenarius.app.model.DeviceContact
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.RecordedVoice
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.ServiceEvent
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.VoiceAttach
import com.avenarius.app.net.AuthRejectedException
import com.avenarius.app.net.AuthSessionExpiredException
import com.avenarius.app.net.CallEngine
import com.avenarius.app.net.CallEngineEvent
import com.avenarius.app.net.CallSession
import com.avenarius.app.net.CallSignaling
import com.avenarius.app.net.CallSignalingClient
import com.avenarius.app.net.CodeResult
import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.net.EmailCodeInfo
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.MaxApi
import com.avenarius.app.net.MessageDeletion
import com.avenarius.app.net.PasswordSetupRequiredException
import com.avenarius.app.net.Presence
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.ReactionUpdate
import com.avenarius.app.net.ReadMark
import com.avenarius.app.net.SearchPage
import com.avenarius.app.net.SyncResult
import com.avenarius.app.net.TwoFaDetails
import com.avenarius.app.net.TypingEvent
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.ThemeMode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FullFakeMaxApi : MaxApi {
    val incomingFlow = MutableSharedFlow<Message>(extraBufferCapacity = 16)
    val readMarksFlow = MutableSharedFlow<ReadMark>(extraBufferCapacity = 16)
    val presenceFlow = MutableSharedFlow<Presence>(extraBufferCapacity = 16)
    val reactionFlow = MutableSharedFlow<ReactionUpdate>(extraBufferCapacity = 16)
    val typingFlow = MutableSharedFlow<TypingEvent>(extraBufferCapacity = 16)
    val chatUpdatesFlow = MutableSharedFlow<Chat>(extraBufferCapacity = 16)
    val deletionsFlow = MutableSharedFlow<MessageDeletion>(extraBufferCapacity = 16)
    val incomingCallsFlow = MutableSharedFlow<IncomingCall>(extraBufferCapacity = 16)
    val dropsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

    override val incoming: SharedFlow<Message> get() = incomingFlow
    override val readMarks: SharedFlow<ReadMark> get() = readMarksFlow
    override val presence: SharedFlow<Presence> get() = presenceFlow
    override val reactionUpdates: SharedFlow<ReactionUpdate> get() = reactionFlow
    override val typing: SharedFlow<TypingEvent> get() = typingFlow
    override val chatUpdates: SharedFlow<Chat> get() = chatUpdatesFlow
    override val deletions: SharedFlow<MessageDeletion> get() = deletionsFlow
    override val incomingCalls: SharedFlow<IncomingCall> get() = incomingCallsFlow
    override val drops: SharedFlow<Unit> get() = dropsFlow

    override var recoveryUrl: String? = null
    override var isConnected: Boolean = false

    var account = Account(userId = 100L, firstName = "Иван", lastName = "Петров")
    var chats: List<Chat> = emptyList()
    var contacts: Map<Long, String> = emptyMap()
    var contactsList: List<UserInfo> = emptyList()
    var peersMap: Map<Long, UserInfo> = emptyMap()
    var online: Set<Long> = emptySet()
    var presenceMap: Map<Long, Presence> = emptyMap()
    var privacy: Privacy? = Privacy()
    var refreshedToken: String? = null
    var syncFailure: Throwable? = null

    var startAuthCodeLength = 6
    var checkCodeHandler: () -> CodeResult = { CodeResult.Success("tok-ok") }
    var checkPasswordHandler: (String, String) -> String = { _, _ -> "pwd-tok" }
    var registerToken = "reg-tok"

    var twoFaDetailsHandler: (String?) -> TwoFaDetails = { TwoFaDetails(enabled = false, hint = null, email = null) }
    var twoFaTrackHandler: () -> String = { "2fa-track-1" }
    var twoFaFailStep: Throwable? = null
    val twoFaLog = mutableListOf<String>()

    var restoreFail: Throwable? = null
    val restoreLog = mutableListOf<String>()

    var historyByChat: MutableMap<Long, List<Message>> = mutableMapOf()
    var historyFailure: Throwable? = null

    var usersById: MutableMap<Long, UserInfo> = mutableMapOf()
    var membersByChat: MutableMap<Long, List<UserInfo>> = mutableMapOf()
    var phoneDirectory: MutableMap<String, FoundUser?> = mutableMapOf()
    var searchResults: List<SearchResult> = emptyList()
    var videoUrlToReturn: String? = "https://cdn.example/video.mp4"
    var audioUrlToReturn: String? = "https://cdn.example/voice.ogg"
    var fileUrlToReturn: String? = "https://cdn.example/file.bin"
    var privacyFailure: Throwable? = null
    var qrApproveFailure: Throwable? = null
    var createdGroupId: Long? = 777L

    val typingSent = mutableListOf<Long>()
    val mutedUpdates = mutableListOf<Pair<Long, Boolean>>()
    val profileUpdates = mutableListOf<String>()
    val addedContacts = mutableListOf<Pair<Long, String>>()
    val callHangups = mutableListOf<Triple<String, String, Long?>>()

    override suspend fun sendTyping(chatId: Long) {
        typingSent += chatId
    }

    override suspend fun connect(
        deviceId: String,
        mtInstance: String,
    ) {
        isConnected = true
    }

    override fun disconnect() {
        isConnected = false
    }

    override suspend fun startCall(
        peerId: Long,
        isVideo: Boolean,
    ): CallSetup =
        CallSetup(
            conversationId = "conv-out",
            internalId = 1L,
            externalId = "caller-1",
            wsEndpoint = "wss://sfu.example/ws",
        )

    override suspend fun acceptCall(
        conversationId: String,
        peerId: Long,
        isVideo: Boolean,
    ): CallSetup =
        CallSetup(
            conversationId = conversationId,
            internalId = 2L,
            externalId = "callee-1",
            wsEndpoint = "wss://sfu.example/ws",
        )

    override suspend fun hangupCall(
        conversationId: String,
        reason: String,
        peerId: Long?,
    ) {
        callHangups += Triple(conversationId, reason, peerId)
    }

    override suspend fun updatePrivacy(privacy: Privacy): Privacy {
        privacyFailure?.let { throw it }
        this.privacy = privacy
        return privacy
    }

    override suspend fun setChatMuted(
        chatId: Long,
        muted: Boolean,
    ) {
        mutedUpdates += chatId to muted
    }

    override suspend fun startAuth(phone: String): Int = startAuthCodeLength

    override suspend fun checkCode(code: String): CodeResult = checkCodeHandler()

    override suspend fun register(
        firstName: String,
        lastName: String?,
    ): String = registerToken

    override suspend fun checkPassword(
        password: String,
        trackId: String,
    ): String = checkPasswordHandler(password, trackId)

    override suspend fun twoFaCreateTrack(): String {
        twoFaFailStep?.let { throw it }
        return twoFaTrackHandler().also { twoFaLog += "createTrack:$it" }
    }

    override suspend fun twoFaDetails(trackId: String?): TwoFaDetails = twoFaDetailsHandler(trackId)

    override suspend fun twoFaValidatePassword(
        trackId: String,
        password: String,
    ) {
        twoFaFailStep?.let { throw it }
        restoreFail?.let { throw it }
        twoFaLog += "validatePwd:$trackId:$password"
    }

    override suspend fun twoFaValidateHint(
        trackId: String,
        hint: String,
    ) {
        twoFaFailStep?.let { throw it }
        restoreFail?.let { throw it }
        twoFaLog += "validateHint:$trackId:$hint"
    }

    override suspend fun twoFaVerifyEmail(
        trackId: String,
        email: String,
    ) {
        twoFaFailStep?.let { throw it }
        twoFaLog += "verifyEmail:$trackId:$email"
    }

    override suspend fun twoFaCheckEmail(
        trackId: String,
        code: String,
    ) {
        twoFaFailStep?.let { throw it }
        twoFaLog += "checkEmail:$trackId:$code"
    }

    override suspend fun twoFaCheckPassword(
        trackId: String,
        password: String,
    ): String {
        twoFaFailStep?.let { throw it }
        twoFaLog += "checkPwd:$trackId:$password"
        return "$trackId-checked"
    }

    override suspend fun twoFaSet(
        trackId: String,
        password: String,
        hint: String?,
        update: Boolean,
        withEmail: Boolean,
    ) {
        twoFaFailStep?.let { throw it }
        twoFaLog += "set:$trackId:$password:$hint:$update:$withEmail"
    }

    override suspend fun twoFaRemove(trackId: String) {
        twoFaFailStep?.let { throw it }
        twoFaLog += "remove:$trackId"
    }

    override suspend fun restoreSendEmailCode(trackId: String): EmailCodeInfo {
        restoreFail?.let { throw it }
        restoreLog += "sendEmailCode:$trackId"
        return EmailCodeInfo(codeLength = 5, resendAfterMs = 30_000L)
    }

    override suspend fun restoreCheckEmailCode(
        trackId: String,
        code: String,
    ) {
        restoreFail?.let { throw it }
        restoreLog += "checkEmailCode:$trackId:$code"
    }

    override suspend fun restorePassword(
        trackId: String,
        password: String,
        hint: String?,
    ): String {
        restoreFail?.let { throw it }
        restoreLog += "restorePwd:$trackId:$password:$hint"
        return "restored-login-tok"
    }

    override suspend fun sync(token: String): SyncResult {
        syncFailure?.let { throw it }
        return SyncResult(
            account = account,
            chats = chats,
            contacts = contacts,
            contactsList = contactsList,
            peers = peersMap,
            online = online,
            refreshedToken = refreshedToken,
            presence = presenceMap,
            privacy = privacy,
        )
    }

    override suspend fun fetchHistory(
        chatId: Long,
        fromTime: Long,
        count: Int,
    ): List<Message> {
        historyFailure?.let { throw it }
        return historyByChat[chatId].orEmpty()
    }

    override suspend fun sendMessage(
        chatId: Long,
        text: String,
        cid: Long,
        replyToId: String?,
        attaches: List<OutAttach>,
        spans: List<TextSpan>,
    ): Message =
        Message(
            id = "m-$cid",
            cid = cid,
            chatId = chatId,
            senderId = account.userId,
            text = text,
            time = cid,
        )

    override suspend fun uploadPhoto(
        content: MediaContent,
        fileName: String,
        mime: String,
        profile: Boolean,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Photo {
        onProgress?.invoke(0.5f)
        onProgress?.invoke(1f)
        return OutAttach.Photo("photo-tok-$fileName")
    }

    override suspend fun forwardMessage(
        toChatId: Long,
        messageId: String,
        fromChatId: Long,
        cid: Long,
    ): Message =
        Message(
            id = "fwd-$cid",
            cid = cid,
            chatId = toChatId,
            senderId = account.userId,
            text = "forwarded",
            time = cid,
            forwardedFrom = 55L,
        )

    val edits = mutableListOf<Triple<Long, String, String>>()
    val deletes = mutableListOf<Triple<Long, List<String>, Boolean>>()

    override suspend fun editMessage(
        chatId: Long,
        messageId: String,
        text: String,
        spans: List<TextSpan>?,
    ) {
        edits += Triple(chatId, messageId, text)
    }

    override suspend fun deleteMessages(
        chatId: Long,
        messageIds: List<String>,
        forAll: Boolean,
    ) {
        deletes += Triple(chatId, messageIds, forAll)
    }

    override suspend fun updateProfile(
        firstName: String,
        lastName: String?,
        description: String?,
        photoToken: String?,
    ) {
        profileUpdates += "$firstName|$lastName|$description|$photoToken"
    }

    override suspend fun getAudioUrl(
        chatId: Long,
        messageId: Long,
        audioId: Long,
        token: String?,
    ): String? = audioUrlToReturn

    override suspend fun uploadVideo(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Video = OutAttach.Video(11L, "vid-tok")

    override suspend fun uploadVideoNote(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.VideoNote = OutAttach.VideoNote("note-tok", durationSeconds)

    override suspend fun uploadVoice(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Voice = OutAttach.Voice("voice-tok", durationSeconds)

    override suspend fun uploadFile(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.File = OutAttach.File(22L)

    override suspend fun markRead(
        chatId: Long,
        messageId: String,
        mark: Long,
    ) = Unit

    override suspend fun reportHostReachability() = Unit

    val reactionsSet = mutableListOf<Triple<Long, String, String?>>()

    override suspend fun setReaction(
        chatId: Long,
        messageId: String,
        emoji: String?,
    ) {
        reactionsSet += Triple(chatId, messageId, emoji)
    }

    val chatsDeleted = mutableListOf<Long>()
    val groupsLeft = mutableListOf<Long>()

    override suspend fun deleteChat(
        chatId: Long,
        lastEventTime: Long,
        forAll: Boolean,
    ) {
        chatsDeleted += chatId
    }

    var joinByLinkHandler: (String) -> Chat? = { null }

    override suspend fun joinByLink(link: String): Chat? = joinByLinkHandler(link)

    override suspend fun leaveGroup(chatId: Long) {
        groupsLeft += chatId
    }

    val approvedQrs = mutableListOf<String>()

    override suspend fun approveQrLogin(qrLink: String) {
        qrApproveFailure?.let { throw it }
        approvedQrs += qrLink
    }

    override suspend fun getChatMembers(chatId: Long): List<UserInfo> = membersByChat[chatId].orEmpty()

    override suspend fun getReadMarks(chatId: Long): Map<Long, Long> = emptyMap()

    val membersAdded = mutableListOf<Pair<Long, List<Long>>>()
    val membersRemoved = mutableListOf<Pair<Long, Long>>()
    val adminUpdates = mutableListOf<Triple<Long, Long, Boolean>>()

    override suspend fun addMembers(
        chatId: Long,
        userIds: List<Long>,
    ) {
        membersAdded += chatId to userIds
    }

    override suspend fun removeMember(
        chatId: Long,
        userId: Long,
    ) {
        membersRemoved += chatId to userId
    }

    override suspend fun setAdmin(
        chatId: Long,
        userId: Long,
        admin: Boolean,
    ) {
        adminUpdates += Triple(chatId, userId, admin)
    }

    override suspend fun createGroup(
        title: String,
        memberIds: List<Long>,
        photoToken: String?,
    ): Long? {
        val id = createdGroupId
        if (id != null) {
            chats = chats + Chat(id = id, title = title, lastMessageText = null, lastEventTime = 9_999L, unreadCount = 0, isDialog = false)
        }
        return id
    }

    override suspend fun findByPhone(phone: String): FoundUser =
        if (phone in phoneDirectory) {
            phoneDirectory[phone] ?: error("Не найден: $phone")
        } else {
            FoundUser(333L, "По Номеру")
        }

    override suspend fun addContact(
        userId: Long,
        firstName: String,
    ) {
        addedContacts += userId to firstName
    }

    override fun dialogChatId(
        myId: Long,
        otherId: Long,
    ): Long = myId xor otherId

    override suspend fun fetchUser(userId: Long): UserInfo? = usersById[userId]

    override suspend fun searchChats(
        query: String,
        marker: Long?,
    ): SearchPage = SearchPage(searchResults)

    override suspend fun fetchContactName(userId: Long): String? = usersById[userId]?.name

    override suspend fun getVideoUrl(
        chatId: Long,
        messageId: Long,
        videoId: Long,
    ): String? = videoUrlToReturn

    override suspend fun getFileUrl(
        chatId: Long,
        messageId: Long,
        fileId: Long,
    ): String? = fileUrlToReturn
}

private class StubCallEngine : CallEngine {
    override val events = MutableSharedFlow<CallEngineEvent>(extraBufferCapacity = 8)
    var micOn = true
    var camOn = false
    var switchedCount = 0

    override suspend fun createOffer(): String = "v=0-offer"

    override suspend fun setRemoteDescription(
        type: String,
        sdp: String,
    ) = Unit

    override suspend fun createAnswer(): String = "v=0-answer"

    override fun addRemoteCandidate(
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
    ) = Unit

    override fun setMicEnabled(enabled: Boolean) {
        micOn = enabled
    }

    override fun setCameraEnabled(enabled: Boolean) {
        camOn = enabled
    }

    override fun switchCamera() {
        switchedCount++
    }

    override fun close() = Unit
}

private class StubSignalingClient : CallSignalingClient {
    override val remoteSdp = MutableSharedFlow<CallSignaling.RemoteSdp>(extraBufferCapacity = 4)
    override val remoteCandidate = MutableSharedFlow<CallSignaling.RemoteCandidate>(extraBufferCapacity = 4)
    override val events = MutableSharedFlow<CallSignaling.SignalingEvent>(extraBufferCapacity = 4)

    override suspend fun connect() = Unit

    override suspend fun sendSdp(
        participantId: Long,
        type: String,
        sdp: String,
    ) = Unit

    override suspend fun sendCandidate(
        participantId: Long,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        usernameFragment: String?,
    ) = Unit

    override suspend fun acceptCall(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    ) = Unit

    override suspend fun changeMediaSettings(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    ) = Unit

    override suspend fun hangup(reason: String) = Unit

    override fun close() = Unit
}

private class SilentVoicePlayer : VoicePlayback {
    var onStartedCb: (() -> Unit)? = null
    var onProgressCb: ((Float) -> Unit)? = null
    var onFinishedCb: (() -> Unit)? = null

    override fun play(
        url: String,
        durationHintMs: Long,
        onStarted: () -> Unit,
        onProgress: (Float) -> Unit,
        onFinished: () -> Unit,
    ) {
        onStartedCb = onStarted
        onProgressCb = onProgress
        onFinishedCb = onFinished
    }

    override fun pause() = Unit

    override fun resume() = Unit

    override fun seekTo(fraction: Float) = Unit

    override fun stop() = Unit
}

private fun testMedia(
    name: String = "pic.jpg",
    kind: PickedKind = PickedKind.PHOTO,
): PickedMedia =
    PickedMedia(
        content =
            object : MediaContent {
                override val size: Long = 8L
                override val previewModel: Any = name

                override fun openChannel(): ByteReadChannel = ByteReadChannel(ByteArray(8))
            },
        fileName = name,
        mime = if (kind == PickedKind.VIDEO) "video/mp4" else "image/jpeg",
        kind = kind,
    )

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelAdditionalTest {
    private lateinit var testDispatcher: kotlinx.coroutines.test.TestDispatcher
    private var vmStore = ViewModelStore()
    private var vmSeq = 0

    @BeforeTest
    fun setUp() {
        vmStore = ViewModelStore()
        testDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        vmStore.clear()
        Dispatchers.resetMain()
    }

    private fun newVm(
        signedIn: Boolean = true,
        api: FullFakeMaxApi = FullFakeMaxApi(),
        storage: InMemoryStorage = InMemoryStorage(),
        voice: SilentVoicePlayer = SilentVoicePlayer(),
        callEngine: StubCallEngine = StubCallEngine(),
    ): Pair<AppViewModel, FullFakeMaxApi> {
        val prefs = Prefs(storage)
        if (signedIn) {
            prefs.token = "tok-initial"
            prefs.userId = api.account.userId
        }
        val session =
            CallSession(
                api = api,
                nowMs = ::nowMillis,
                engineFactory = { _, _ -> callEngine },
                signalingFactory = { _, _ -> StubSignalingClient() },
                ringTimeoutMs = 5_000L,
            )
        val vm =
            AppViewModel(
                prefs = prefs,
                realClient = api,
                cache = AppCache(storage),
                messageCache = MessageCache(storage),
                voiceSendRetryDelayMs = 0L,
                voicePlayer = voice,
                callSession = session,
                ioDispatcher = Dispatchers.Main.immediate,
                groupCallsAvailable = false,
            )
        vmStore.put("vm-${++vmSeq}", vm)
        return vm to api
    }

    @Test
    fun helpersScreenSignedInTypingTextMediaViewerAndAppLinks() {
        for (s in Screen.entries) {
            val expected =
                s !in
                    setOf(
                        Screen.LOADING,
                        Screen.LOGIN,
                        Screen.CODE,
                        Screen.PASSWORD,
                        Screen.PASSWORD_RESTORE,
                        Screen.LOGIN_RESTRICTED,
                        Screen.REGISTER,
                    )
            assertEquals(expected, s.isSignedIn(), "Screen $s")
        }

        val future = nowMillis() + 30_000L
        val past = nowMillis() - 1_000L
        val dialog = Chat(1L, "Анна", null, 1L, 0, isDialog = true)
        val group = Chat(2L, "Команда", null, 1L, 0, isDialog = false)
        val names = mapOf(10L to "Анна", 11L to "Борис")

        val stEmpty = AppState(chats = listOf(dialog, group))
        assertNull(stEmpty.typingText(null, names))
        assertNull(stEmpty.typingText(1L, names))
        assertNull(stEmpty.copy(typing = mapOf(1L to mapOf(10L to past))).typingText(1L, names))

        assertEquals(
            "печатает…",
            stEmpty.copy(typing = mapOf(1L to mapOf(10L to future))).typingText(1L, names),
        )
        assertEquals(
            "Анна печатает…",
            stEmpty.copy(typing = mapOf(2L to mapOf(10L to future))).typingText(2L, names),
        )
        assertEquals(
            "Анна, Борис печатают…",
            stEmpty.copy(typing = mapOf(2L to mapOf(10L to future, 11L to future))).typingText(2L, names),
        )
        assertEquals(
            "3 участника печатают…",
            stEmpty.copy(typing = mapOf(2L to mapOf(10L to future, 11L to future, 12L to future))).typingText(2L, names),
        )
        assertEquals(
            "Кто-то печатает…",
            stEmpty.copy(typing = mapOf(2L to mapOf(99L to future))).typingText(2L, names),
        )

        val src = Message(id = "m1", cid = null, chatId = 1L, senderId = 10L, text = "hi", time = 1L)
        assertNull(MediaViewer.Loading.url)
        assertNull(MediaViewer.Loading.source)
        assertFalse(MediaViewer.Loading.isVideo)

        val img = MediaViewer.Image("https://img", src)
        assertEquals("https://img", img.url)
        assertEquals(src, img.source)
        assertFalse(img.isVideo)

        val vid = MediaViewer.Video("https://vid", src)
        assertEquals("https://vid", vid.url)
        assertEquals(src, vid.source)
        assertTrue(vid.isVideo)

        assertTrue(AppLinks.loginHelp().endsWith("/docs/login.md"))
        assertTrue(AppLinks.loginHelp("2fa").endsWith("/docs/login.md#2fa"))
    }

    @Test
    fun authLoginDemoRegisterPasswordRestrictedAndRestoreFlows() {
        val (vm, api) = newVm(signedIn = false)
        assertEquals(Screen.LOGIN, vm.state.value.screen)

        // Demo login flow (wrong code first, then right code -> demo mode + logout)
        vm.requestCode("7 (999) 000-00-00")
        assertEquals(Screen.CODE, vm.state.value.screen)
        assertEquals(AppViewModel.DEMO_CODE.length, vm.state.value.codeLength)
        vm.submitCode("99999")
        assertEquals("Неверный код", vm.state.value.error)
        vm.dismissError()
        assertNull(vm.state.value.error)

        vm.submitCode(AppViewModel.DEMO_CODE)
        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertTrue(vm.state.value.demoMode)
        vm.startCall(2L, isVideo = false)
        assertEquals("Звонки недоступны в демо-режиме", vm.state.value.notice)
        vm.clearNotice()
        assertNull(vm.state.value.notice)
        vm.logout()
        assertEquals(Screen.LOGIN, vm.state.value.screen)
        assertFalse(vm.state.value.demoMode)

        // Normal phone -> NeedRegister -> submitRegister
        vm.requestCode("+7 912 345-67-89")
        assertEquals(Screen.CODE, vm.state.value.screen)
        api.checkCodeHandler = { CodeResult.NeedRegister }
        vm.submitCode("123456")
        assertEquals(Screen.REGISTER, vm.state.value.screen)
        api.refreshedToken = "rolled-tok"
        vm.submitRegister("  Алексей  ")
        assertEquals(Screen.CHATS, vm.state.value.screen)
        vm.logout()

        // PasswordRequiredNotSet & PasswordSetupRequiredException
        vm.requestCode("+79123456789")
        api.recoveryUrl = "https://custom.recovery/url"
        api.checkCodeHandler = { CodeResult.PasswordRequiredNotSet }
        vm.submitCode("123456")
        assertEquals(Screen.LOGIN_RESTRICTED, vm.state.value.screen)
        assertEquals("https://custom.recovery/url", vm.state.value.recoveryUrl)
        vm.restartLogin()
        assertEquals(Screen.LOGIN, vm.state.value.screen)

        vm.requestCode("+79123456789")
        api.recoveryUrl = null
        api.checkCodeHandler = { throw PasswordSetupRequiredException("Нужен облачный пароль") }
        vm.submitCode("123456")
        assertEquals(Screen.LOGIN_RESTRICTED, vm.state.value.screen)
        assertEquals("Нужен облачный пароль", vm.state.value.loginRestrictedDetail)
        assertEquals(AppLinks.MAX_RECOVERY_DEFAULT, vm.state.value.recoveryUrl)
        vm.restartLogin()

        // NeedPassword -> expired password track -> restartLogin; then NeedPassword -> restore flow
        vm.requestCode("+79123456789")
        api.checkCodeHandler = { CodeResult.NeedPassword("trk-1", hint = "кот", email = "u***@mail.ru") }
        vm.submitCode("123456")
        assertEquals(Screen.PASSWORD, vm.state.value.screen)
        assertEquals("кот", vm.state.value.passwordHint)
        api.checkPasswordHandler = { _, _ -> throw AuthSessionExpiredException("Сессия истекла") }
        vm.submitPassword("wrong")
        assertEquals(Screen.LOGIN, vm.state.value.screen)
        assertEquals("Сессия истекла", vm.state.value.error)

        // Password restore: start -> resend -> cancel -> start -> code -> mismatch -> password -> hint -> signed in
        vm.requestCode("+79123456789")
        vm.submitCode("123456")
        vm.startPasswordRestore()
        assertEquals(Screen.PASSWORD_RESTORE, vm.state.value.screen)
        vm.restoreResendCode()
        assertEquals(
            RestoreStep.EMAIL_CODE,
            vm.state.value.restore
                ?.step,
        )
        vm.cancelPasswordRestore()
        assertEquals(Screen.PASSWORD, vm.state.value.screen)

        vm.startPasswordRestore()
        vm.restoreSubmitCode("54321")
        assertEquals(
            RestoreStep.NEW_PASSWORD,
            vm.state.value.restore
                ?.step,
        )
        vm.restoreSubmitPassword("pass1", "pass2")
        assertNotNull(vm.state.value.error)
        vm.restoreSubmitPassword("pass1", "pass1")
        assertEquals(
            RestoreStep.HINT,
            vm.state.value.restore
                ?.step,
        )
        vm.restoreSubmitHint("моя подсказка")
        assertEquals(Screen.CHATS, vm.state.value.screen)

        // Restore session expired bounce
        vm.logout()
        vm.requestCode("+79123456789")
        vm.submitCode("123456")
        vm.startPasswordRestore()
        api.restoreFail = AuthSessionExpiredException("Истёк код")
        vm.restoreSubmitCode("00000")
        assertEquals(Screen.LOGIN, vm.state.value.screen)
        api.restoreFail = null

        // Direct password success
        vm.requestCode("+79123456789")
        vm.submitCode("123456")
        api.checkPasswordHandler = { _, _ -> "ok-pwd-token" }
        vm.submitPassword("secret")
        assertEquals(Screen.CHATS, vm.state.value.screen)
    }

    @Test
    fun twoFaSetupWithEmailSkipEmailManageChangeAndDisableFlows() {
        val (vm, api) = newVm(signedIn = true)

        // 1) Not enabled yet, details returns null enabled first so track is opened, then setup with email verification
        var detailCalls = 0
        api.twoFaDetailsHandler = { track ->
            detailCalls++
            if (track == null) {
                TwoFaDetails(enabled = null, hint = null, email = null)
            } else {
                TwoFaDetails(enabled = false, hint = null, email = null)
            }
        }
        vm.openTwoFa()
        assertEquals(Screen.TWOFA, vm.state.value.screen)
        assertEquals(
            TwoFaStep.INTRO,
            vm.state.value.twoFa
                ?.step,
        )
        assertTrue(detailCalls >= 2)

        vm.twoFaStartSetup()
        assertEquals(
            TwoFaStep.PASSWORD,
            vm.state.value.twoFa
                ?.step,
        )
        vm.twoFaSubmitPassword("abc", "xyz")
        assertNotNull(
            vm.state.value.twoFa
                ?.notice,
        )
        vm.twoFaSubmitPassword("Strong123", "Strong123")
        assertEquals(
            TwoFaStep.HINT,
            vm.state.value.twoFa
                ?.step,
        )

        vm.twoFaSubmitHint("  подсказка ")
        assertEquals(
            TwoFaStep.EMAIL,
            vm.state.value.twoFa
                ?.step,
        )
        vm.twoFaSubmitEmail(" user@example.com ")
        assertEquals(
            TwoFaStep.EMAIL_CODE,
            vm.state.value.twoFa
                ?.step,
        )
        assertEquals(
            "user@example.com",
            vm.state.value.twoFa
                ?.pendingEmail,
        )
        vm.twoFaSubmitEmailCode(" 112233 ")
        assertEquals(
            TwoFaStep.DONE_SET,
            vm.state.value.twoFa
                ?.step,
        )
        assertEquals(
            true,
            vm.state.value.account
                ?.twoFaEnabled,
        )
        vm.closeTwoFa()
        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertEquals(Tab.SETTINGS, vm.state.value.tab)

        // 2) Enabled = true -> CHECK -> MANAGE -> change password (with existing linked email, blank hint)
        api.twoFaDetailsHandler = { TwoFaDetails(enabled = true, hint = "старая", email = "u***@example.com") }
        vm.openTwoFa()
        assertEquals(
            TwoFaStep.CHECK,
            vm.state.value.twoFa
                ?.step,
        )
        vm.twoFaCheckPassword("Strong123")
        assertEquals(
            TwoFaStep.MANAGE,
            vm.state.value.twoFa
                ?.step,
        )
        vm.twoFaChangePassword()
        assertEquals(
            TwoFaStep.PASSWORD,
            vm.state.value.twoFa
                ?.step,
        )
        assertEquals(
            true,
            vm.state.value.twoFa
                ?.changing,
        )
        vm.twoFaSubmitPassword("NewPass456", "NewPass456")
        assertEquals(
            TwoFaStep.HINT,
            vm.state.value.twoFa
                ?.step,
        )
        // Since email is already linked, submitting hint commits immediately!
        vm.twoFaSubmitHint("   ")
        assertEquals(
            TwoFaStep.DONE_SET,
            vm.state.value.twoFa
                ?.step,
        )

        // 3) Disable password + skipEmail branch + error handling in launchTwoFa & openTwoFa
        vm.openTwoFa()
        vm.twoFaCheckPassword("NewPass456")
        vm.twoFaDisable()
        assertEquals(
            TwoFaStep.DONE_REMOVED,
            vm.state.value.twoFa
                ?.step,
        )
        assertEquals(
            false,
            vm.state.value.account
                ?.twoFaEnabled,
        )

        api.twoFaDetailsHandler = { TwoFaDetails(enabled = false, hint = null, email = null) }
        vm.openTwoFa()
        vm.twoFaStartSetup()
        vm.twoFaSubmitPassword("SkipPass1", "SkipPass1")
        vm.twoFaSubmitHint("")
        assertEquals(
            TwoFaStep.EMAIL,
            vm.state.value.twoFa
                ?.step,
        )
        vm.twoFaSkipEmail()
        assertEquals(
            TwoFaStep.DONE_SET,
            vm.state.value.twoFa
                ?.step,
        )

        // Error in openTwoFa track creation & launchTwoFa
        api.twoFaDetailsHandler = { TwoFaDetails(enabled = null, hint = null, email = null) }
        api.twoFaFailStep = IllegalStateException("Подождите 24 часа")
        vm.openTwoFa()
        assertEquals(
            "Подождите 24 часа",
            vm.state.value.twoFa
                ?.notice,
        )
        vm.twoFaStartSetup()
        assertEquals(
            "Подождите 24 часа",
            vm.state.value.twoFa
                ?.notice,
        )
    }

    @Test
    fun groupsContactsSearchSharingMediaViewerAndMessageActions() {
        val api = FullFakeMaxApi()
        val peer1 = UserInfo(id = 10L, name = "Анна", avatarUrl = "https://ava/10")
        val peer2 = UserInfo(id = 11L, name = "Борис")
        val peer3 = UserInfo(id = 12L, name = "Виктор")
        val dialogId = api.dialogChatId(api.account.userId, peer1.id)
        val group =
            Chat(
                id = 500L,
                title = "Разработка",
                lastMessageText = "Привет",
                lastEventTime = 1_000L,
                unreadCount = 2,
                isDialog = false,
                ownerId = 12L,
                adminIds = setOf(11L),
                memberIds = setOf(10L, 11L, 12L),
                otherReadMark = 500L,
            )
        val dialog = Chat(id = dialogId, title = "Анна", lastMessageText = "Ок", lastEventTime = 900L, unreadCount = 0, isDialog = true)
        api.chats = listOf(group, dialog)
        api.contacts = mapOf(peer1.id to peer1.name)
        api.contactsList = listOf(peer1, peer2)
        api.membersByChat[group.id] = listOf(peer1, peer2, peer3)
        api.usersById[55L] = UserInfo(55L, "Автор Пересылки")
        api.usersById[66L] = UserInfo(66L, "Участник События")
        api.historyByChat[group.id] =
            listOf(
                Message(
                    id = "101",
                    cid = null,
                    chatId = group.id,
                    senderId = api.account.userId,
                    text = "Моё сообщение",
                    time = 400L,
                    status = MessageStatus.SENT,
                    media =
                        listOf(
                            MediaAttach(MediaType.PHOTO, url = "https://img/1.jpg", width = 100, height = 100),
                            MediaAttach(MediaType.VIDEO, url = "https://img/thumb.jpg", width = 100, height = 100, videoId = 90L),
                            MediaAttach(
                                MediaType.VIDEO,
                                url = "https://img/note.jpg",
                                width = 100,
                                height = 100,
                                videoId = 91L,
                                isVideoNote = true,
                            ),
                        ),
                    files = listOf(FileAttach(fileId = 77L, name = "doc.pdf", size = 1024L)),
                    voice = VoiceAttach(audioId = 88L, durationSeconds = 4, token = "vtok"),
                ),
                Message(
                    id = "102",
                    cid = null,
                    chatId = group.id,
                    senderId = 66L,
                    text = "",
                    time = 600L,
                    forwardedFrom = 55L,
                    service = ServiceEvent(event = "new", actorId = 66L, userIds = listOf(10L)),
                ),
            )

        val voicePlayer = SilentVoicePlayer()
        val (vm, _) = newVm(signedIn = true, api = api, voice = voicePlayer)

        // Open group chat -> resolves read marks on own message + resolves unknown senders
        vm.openChatById(group.id)
        assertEquals(Screen.CHAT, vm.state.value.screen)
        assertEquals(
            MessageStatus.READ,
            vm.state.value.messages
                .first()
                .status,
        )
        assertTrue(55L in vm.state.value.groupMembers)
        assertTrue(66L in vm.state.value.groupMembers)

        // Load older messages: prepends older, then empty -> noMoreOlder, plus error path
        val initialGroupHistory = api.historyByChat[group.id].orEmpty()
        api.historyByChat[group.id] =
            listOf(
                Message(id = "100", cid = null, chatId = group.id, senderId = 10L, text = "Старое", time = 200L),
            ) + initialGroupHistory
        vm.loadOlder()
        assertEquals(
            "100",
            vm.state.value.messages
                .first()
                .id,
        )
        vm.loadOlder() // same id/not older -> empty fresh -> noMoreOlder = true
        assertTrue(vm.state.value.noMoreOlder)

        // Open media: PHOTO, VIDEO resolved, VIDEO fallback when null or videoId == 0, openImage, forwardCurrentMedia
        val msg101 =
            vm.state.value.messages
                .first { it.id == "101" }
        vm.openMedia(msg101.media[0], msg101.id)
        assertTrue(vm.state.value.mediaViewer is MediaViewer.Image)
        vm.openMedia(msg101.media[1], msg101.id)
        assertTrue(vm.state.value.mediaViewer is MediaViewer.Video)
        api.videoUrlToReturn = null
        vm.openMedia(msg101.media[1], msg101.id)
        assertTrue(vm.state.value.mediaViewer is MediaViewer.Image)
        vm.openMedia(MediaAttach(MediaType.VIDEO, url = "https://img/zero.jpg", width = 100, height = 100, videoId = 0L), msg101.id)
        assertTrue(vm.state.value.mediaViewer is MediaViewer.Image)
        vm.forwardCurrentMedia()
        assertEquals(Screen.SHARE_PICK, vm.state.value.screen)
        vm.pickShareTarget(dialog)
        assertEquals(Screen.CHAT, vm.state.value.screen)

        vm.openImage("https://ava/full.jpg")
        assertEquals(
            "https://ava/full.jpg",
            vm.state.value.mediaViewer
                ?.url,
        )
        vm.closeMedia()
        assertNull(vm.state.value.mediaViewer)

        // Share external media -> pick target -> consumeStagedMedia / cancelShare
        val sharedItem = testMedia("shared.jpg")
        vm.beginShare(listOf(sharedItem))
        assertEquals(Screen.SHARE_PICK, vm.state.value.screen)
        vm.cancelShare()
        assertEquals(Screen.CHATS, vm.state.value.screen)
        vm.beginShare(listOf(sharedItem))
        vm.pickShareTarget(group)
        assertEquals(1, vm.state.value.stagedMedia.size)
        vm.consumeStagedMedia()
        assertTrue(
            vm.state.value.stagedMedia
                .isEmpty(),
        )

        // Edit, reactions, reply, delete message
        val editable =
            vm.state.value.messages
                .first { it.id == "101" }
        vm.editMessage(editable, "   ") // ignored
        vm.editMessage(editable, "Обновлённый текст")
        assertEquals(1, api.edits.size)

        vm.toggleReaction(editable, "👍")
        val reacted =
            vm.state.value.messages
                .first { it.id == "101" }
        assertEquals(listOf(Reaction("👍", 1, mine = true)), reacted.reactions)
        vm.toggleReaction(reacted, "🔥")
        val switched =
            vm.state.value.messages
                .first { it.id == "101" }
        assertEquals(listOf(Reaction("🔥", 1, mine = true)), switched.reactions)
        vm.toggleReaction(switched, "🔥")
        assertTrue(
            vm.state.value.messages
                .first { it.id == "101" }
                .reactions
                .isEmpty(),
        )

        vm.startReply(editable)
        assertEquals(editable, vm.state.value.replyingTo)
        vm.cancelReply()
        assertNull(vm.state.value.replyingTo)

        // Voice & video note playback toggles
        api.videoUrlToReturn = "https://cdn.example/note.mp4"
        vm.toggleVideoNote(editable)
        assertEquals(
            "https://cdn.example/note.mp4",
            vm.state.value.playingVideoNote
                ?.url,
        )
        vm.toggleVideoNote(editable)
        assertNull(vm.state.value.playingVideoNote)

        api.videoUrlToReturn = null
        vm.toggleVideoNote(editable)
        assertNull(vm.state.value.playingVideoNote)
        assertNotNull(vm.state.value.error)
        vm.dismissError()

        vm.toggleVoice(editable)
        assertEquals(
            "101",
            vm.playingVoice.value
                ?.messageId,
        )
        voicePlayer.onStartedCb?.invoke()
        voicePlayer.onProgressCb?.invoke(0.4f)
        assertEquals(
            0.4f,
            vm.playingVoice.value
                ?.progress,
        )
        vm.seekVoice(0.8f)
        assertEquals(
            0.8f,
            vm.playingVoice.value
                ?.progress,
        )
        vm.toggleVoice(editable) // pause
        assertEquals(
            true,
            vm.playingVoice.value
                ?.paused,
        )
        vm.toggleVoice(editable) // resume
        assertEquals(
            false,
            vm.playingVoice.value
                ?.paused,
        )
        voicePlayer.onFinishedCb?.invoke()
        assertNull(vm.playingVoice.value)

        vm.deleteMessage(editable, forAll = true)
        assertEquals(1, api.deletes.size)

        // Group management screen: sorting (owner 12 -> admin 11 -> member 10), add/remove/admin, close
        vm.openGroup(group)
        assertEquals(Screen.GROUP, vm.state.value.screen)
        assertEquals(
            listOf(12L, 11L, 10L),
            vm.state.value.groupMemberList
                .map { it.id },
        )

        api.phoneDirectory["+79001112233"] = FoundUser(70L, "Новичок")
        api.phoneDirectory["+79009998877"] = null
        vm.addMembersToGroup(userIds = listOf(20L), phones = listOf("+79001112233"))
        assertTrue(api.membersAdded.any { 20L in it.second && 70L in it.second })

        vm.setGroupAdmin(10L, admin = true)
        assertTrue(
            10L in
                vm.state.value.viewingGroup!!
                    .adminIds,
        )
        vm.setGroupAdmin(10L, admin = false)
        assertFalse(
            10L in
                vm.state.value.viewingGroup!!
                    .adminIds,
        )

        vm.removeGroupMember(10L)
        assertFalse(
            vm.state.value.groupMemberList
                .any { it.id == 10L },
        )
        vm.closeGroup()
        assertEquals(Screen.CHAT, vm.state.value.screen)

        // Contacts, device contacts, searchUsers, openSearchResult, openDialogWith, createGroup
        vm.backToChats()
        api.searchResults = listOf(SearchResult(chatId = 888L, title = "Публичный канал", avatarUrl = null, isDialog = false))
        vm.setDeviceContacts(listOf(DeviceContact(name = "Анна Локальная", phone = "+79110001122")))
        vm.searchUsers("Анна")
        assertTrue(vm.state.value.searchResults.size >= 3)
        vm.setDeviceContacts(listOf(DeviceContact(name = "Анна Вторая", phone = "+79110001133")))
        vm.searchUsers("   ")
        assertTrue(
            vm.state.value.searchResults
                .isEmpty(),
        )
        vm.clearSearch()

        vm.openSearchResult(SearchResult(chatId = 888L, title = "Публичный канал", avatarUrl = null, isDialog = false))
        assertEquals(
            888L,
            vm.state.value.currentChat
                ?.id,
        )
        vm.backToChats()

        vm.openDialogWith(UserInfo(id = 44L, name = "Дмитрий"))
        assertEquals(
            api.dialogChatId(api.account.userId, 44L),
            vm.state.value.currentChat
                ?.id,
        )
        vm.backToChats()

        vm.createGroup("   ", emptyList(), emptyList(), null) // ignored
        vm.createGroup("Новая группа", listOf(10L), emptyList(), testMedia("group.jpg"))
        assertEquals(
            777L,
            vm.state.value.currentChat
                ?.id,
        )
    }

    @Test
    fun settingsProfilePrivacyCallsNavigationAndRealtimePushes(): Unit =
        runBlocking {
            val api = FullFakeMaxApi()
            val peerId = 200L
            val peerDialogId = api.dialogChatId(api.account.userId, peerId)
            api.usersById[peerId] = UserInfo(peerId, "Елена", avatarUrl = "https://ava/200")
            api.usersById[api.account.userId] = UserInfo(api.account.userId, "Иван Обновлённый", avatarUrl = "https://ava/me")
            api.chats =
                listOf(
                    Chat(
                        id = peerDialogId,
                        title = "Диалог $peerDialogId",
                        lastMessageText = "Привет",
                        lastEventTime = 500L,
                        unreadCount = 0,
                        isDialog = true,
                    ),
                    Chat(id = 600L, title = "Группа", lastMessageText = "Тест", lastEventTime = 600L, unreadCount = 0, isDialog = false),
                )
            api.contacts = mapOf(peerId to "Елена")
            api.contactsList = listOf(UserInfo(peerId, "Елена", avatarUrl = "https://ava/200"))

            val engine = StubCallEngine()
            val (vm, _) = newVm(signedIn = true, api = api, callEngine = engine)

            // Dialog title resolved via fetchUser on initial sync
            assertEquals(
                "Елена",
                vm.state.value.chats
                    .first { it.id == peerDialogId }
                    .title,
            )

            // Appearance & pin & mute & cache & refresh
            vm.setTheme(ThemeMode.DARK)
            assertEquals(ThemeMode.DARK, vm.state.value.theme)
            vm.setAccent(Accent.VIOLET)
            assertEquals(Accent.VIOLET, vm.state.value.accent)
            vm.setUiScale(1.1f)
            assertEquals(1.1f, vm.state.value.uiScale)
            vm.setFontScale(1.15f)
            assertEquals(1.15f, vm.state.value.fontScale)

            vm.togglePin(600L)
            val pinnedChats = vm.state.value.chats
            val pinned = pinnedChats.single { it.id == 600L }
            assertTrue(pinned.favIndex > 0L)
            vm.togglePin(600L)
            val unpinnedChats = vm.state.value.chats
            val unpinned = unpinnedChats.single { it.id == 600L }
            assertEquals(0L, unpinned.favIndex)

            vm.openChatById(600L)
            vm.toggleMuteCurrentChat()
            assertEquals(
                true,
                vm.state.value.currentChat
                    ?.muted,
            )
            vm.setDraft("Черновик текста")
            assertEquals(listOf(600L), api.typingSent)

            // Realtime pushes: typing, reactionUpdates, deletions, chatUpdates, readMarks, presence
            api.typingFlow.tryEmit(TypingEvent(chatId = 600L, userId = peerId))
            assertEquals("Елена печатает…", vm.state.value.typingText(600L, vm.state.value.contacts))

            api.incomingFlow.tryEmit(
                Message(
                    id = "m-live",
                    cid = null,
                    chatId = 600L,
                    senderId = peerId,
                    text = "Живое сообщение",
                    time = 900L,
                    reactions = listOf(Reaction("❤️", 1, mine = true)),
                ),
            )
            assertNull(vm.state.value.typingText(600L, vm.state.value.contacts))
            api.reactionFlow.tryEmit(
                ReactionUpdate(
                    chatId = 600L,
                    messageId = "m-live",
                    reactions = listOf(Reaction("❤️", 3, mine = false), Reaction("😂", 1, mine = false)),
                ),
            )
            val updatedLive =
                vm.state.value.messages
                    .first { it.id == "m-live" }
            assertEquals(true, updatedLive.reactions.first { it.emoji == "❤️" }.mine)

            api.deletionsFlow.tryEmit(MessageDeletion(chatId = 600L, messageIds = listOf("m-live")))
            assertFalse(
                vm.state.value.messages
                    .any { it.id == "m-live" },
            )

            api.presenceFlow.tryEmit(Presence(userId = peerId, online = true))
            assertTrue(peerId in vm.state.value.onlineUsers)
            api.presenceFlow.tryEmit(Presence(userId = peerId, online = false, seen = 1_700_000_000L))
            assertFalse(peerId in vm.state.value.onlineUsers)

            api.chatUpdatesFlow.tryEmit(
                Chat(id = 601L, title = "Новый чат", lastMessageText = "Хей", lastEventTime = 1_200L, unreadCount = 1, isDialog = false),
            )
            assertTrue(
                vm.state.value.chats
                    .any { it.id == 601L },
            )

            // Leave group & delete dialog
            vm.leaveCurrentGroup()
            assertEquals(Screen.CHATS, vm.state.value.screen)
            assertTrue(600L in api.groupsLeft)

            vm.openChatById(peerDialogId)
            vm.deleteCurrentChat()
            assertEquals(Screen.CHATS, vm.state.value.screen)
            assertTrue(peerDialogId in api.chatsDeleted)

            // Refresh success & error
            vm.refresh()
            assertFalse(vm.state.value.refreshing)
            api.syncFailure = IllegalStateException("Временный сбой")
            vm.refresh()
            assertEquals("Временный сбой", vm.state.value.error)
            api.syncFailure = null
            vm.dismissError()

            // Profile view & edit & saveProfile
            vm.openUser(peerId)
            assertEquals(Screen.USER, vm.state.value.screen)
            assertEquals(
                "Елена",
                vm.state.value.viewingUser
                    ?.name,
            )
            vm.openEditProfile()
            assertEquals(Screen.EDIT_PROFILE, vm.state.value.screen)
            vm.onBack()
            assertEquals(Screen.USER, vm.state.value.screen)
            vm.openEditProfile()
            vm.saveProfile("  Иван ", " Сидоров ", " Описание ", testMedia("ava.jpg"))
            assertEquals(Screen.USER, vm.state.value.screen)
            assertEquals(
                "Иван",
                vm.state.value.account
                    ?.firstName,
            )
            vm.onBack()
            assertEquals(Screen.CHATS, vm.state.value.screen)

            // Privacy update success & revert on error
            val strictPrivacy = Privacy(searchByPhone = Privacy.CONTACTS, hideOnline = true, showReadMarks = false)
            vm.updatePrivacy(strictPrivacy)
            assertEquals(strictPrivacy, vm.state.value.privacy)
            api.privacyFailure = IllegalStateException("Сервер отклонил")
            vm.updatePrivacy(Privacy())
            assertEquals(strictPrivacy, vm.state.value.privacy)
            assertEquals("Сервер отклонил", vm.state.value.notice)
            api.privacyFailure = null

            // QR login approve success & failure
            vm.confirmWebLogin("   ") // ignored
            vm.confirmWebLogin("max://qr/ok")
            assertEquals("Вход в веб-версию подтверждён", vm.state.value.notice)
            api.qrApproveFailure = IllegalStateException("Код устарел")
            vm.confirmWebLogin("max://qr/expired")
            assertTrue(
                vm.state.value.notice!!
                    .contains("Код устарел"),
            )

            // Cache size & clearCache + rateNow/rateLater/rateNever + openAbout & navigation stack
            vm.refreshCacheSize()
            vm.clearCache()
            assertEquals("Кэш очищен", vm.state.value.notice)
            vm.rateNow()
            vm.rateLater()
            vm.rateNever()

            vm.selectTab(Tab.SETTINGS)
            assertTrue(vm.canGoBack(Screen.CHATS, Tab.SETTINGS))
            assertFalse(vm.canGoBack(Screen.CHATS, Tab.CHATS))
            assertFalse(vm.canGoBack(Screen.LOGIN, Tab.CHATS))
            vm.onBack()
            assertEquals(Tab.CHATS, vm.state.value.tab)

            vm.openAbout()
            assertTrue(vm.canGoBack(Screen.ABOUT, Tab.CHATS))
            vm.onBack()
            assertEquals(Screen.CHATS, vm.state.value.screen)

            // Links: join call notice, external link false, consumedExternalLink
            assertFalse(vm.openLink("https://example.org/page"))
            assertTrue(vm.openLink("https://max.ru/joincall/abc123"))
            assertTrue(
                vm.state.value.notice!!
                    .contains("Групповые звонки"),
            )
            vm.consumedExternalLink()

            // Calls: outbound & inbound via CallSession
            vm.startCall(peerId, isVideo = true)
            delay(50)
            assertNotNull(vm.currentCallEngine())
            vm.toggleCallMic()
            vm.toggleCallCamera()
            vm.toggleCallSpeaker()
            vm.switchCallCamera()
            vm.hangupCall()
            delay(50)
            assertEquals(
                CallStatus.ENDED,
                vm.state.value.call
                    ?.status,
            )
            vm.dismissCall()
            delay(30)
            assertNull(vm.state.value.call)

            api.incomingCallsFlow.tryEmit(
                IncomingCall(
                    conversationId = "inc-1",
                    callerId = peerId,
                    chatId = peerDialogId,
                    kind = CallKind.AUDIO,
                ),
            )
            delay(50)
            assertEquals(
                CallStatus.RINGING,
                vm.state.value.call
                    ?.status,
            )
            vm.acceptCall()
            delay(50)
            vm.declineCall()
            vm.dismissCall()
            delay(30)

            // Solo recordings (sendVoice & sendVideoNote) + reloadOpenChat on reconnect + auth rejection on drop
            val recChat =
                Chat(id = 601L, title = "Новый чат", lastMessageText = null, lastEventTime = 1L, unreadCount = 0, isDialog = false)
            vm.openChat(recChat)
            vm.sendVoice(RecordedVoice(content = testMedia("v.ogg").content, durationSeconds = 3))
            vm.sendVideoNote(testMedia("note.mp4", PickedKind.VIDEO))
            assertEquals(
                2,
                vm.state.value.messages
                    .count { it.id?.startsWith("m-") == true },
            )

            // Reconnect while chat is open triggers reloadOpenChat
            api.historyByChat[601L] = listOf(Message("m-reloaded", null, 601L, peerId, "После реконнекта", 999L))
            api.dropsFlow.tryEmit(Unit)
            assertTrue(
                vm.state.value.messages
                    .any { it.id == "m-reloaded" },
            )

            // DemoMaxApi remaining endpoints
            val demo = DemoMaxApi()
            val demoContent = testMedia("d.jpg").content
            assertEquals("d.jpg", demo.uploadVideo(demoContent, "v.mp4", "video/mp4", null).token)
            assertEquals(OutAttach.VideoNote("", 4), demo.uploadVideoNote(demoContent, 4, null))
            assertEquals(OutAttach.Voice("", 2), demo.uploadVoice(demoContent, 2, null))
            assertTrue(demo.uploadFile(demoContent, "f.bin", "application/octet-stream", null).fileId > 0L)
            val original = demo.sendMessage(3L, "Для пересылки", 6L)
            val forwarded = assertNotNull(demo.forwardMessage(2L, assertNotNull(original.id), 3L, 7L))
            assertEquals(original.text, forwarded.text)
            assertEquals(7L, forwarded.cid)
            demo.editMessage(2L, "1", "x")
            demo.deleteMessages(2L, listOf("1"), false)
            demo.updateProfile("Иван", null, null, null)
            demo.markRead(2L, "1", 10L)
            demo.reportHostReachability()
            demo.setReaction(2L, "1", "👍")
            demo.deleteChat(2L, 1L, false)
            assertNull(demo.joinByLink("https://max.ru/join/x"))
            demo.approveQrLogin("qr")
            val demoChats = demo.sync("demo").chats
            val existingGroup = demoChats.first { it.readMarks.isNotEmpty() }.id
            assertTrue(demo.getChatMembers(existingGroup).isNotEmpty())
            assertTrue(demo.getReadMarks(existingGroup).isNotEmpty())
            assertTrue(demo.getReadMarks(99L).isEmpty())
            val newGroup = demo.createGroup("G", listOf(2L), null)
            demo.addMembers(newGroup, listOf(3L))
            demo.setAdmin(newGroup, 3L, true)
            demo.removeMember(newGroup, 3L)
            demo.leaveGroup(newGroup)
            assertTrue(demo.getChatMembers(newGroup).isEmpty())
            assertEquals(2L, demo.findByPhone("+7999").userId)
            demo.addContact(2L, "Алиса")
            assertEquals(3L, demo.dialogChatId(1L, 2L))
            assertNotNull(demo.fetchUser(999L))
            assertTrue(demo.searchChats("x").results.isEmpty())
            assertNull(demo.fetchContactName(999L))
            assertNull(demo.getVideoUrl(1L, 1L, 1L))
            assertNull(demo.getAudioUrl(1L, 1L, 1L, null))
            assertNull(demo.getFileUrl(1L, 1L, 1L))

            // Auth rejection on drop wipes session and returns to LOGIN
            api.syncFailure = AuthRejectedException("Сессия завершена")
            api.dropsFlow.tryEmit(Unit)
            assertEquals(Screen.LOGIN, vm.state.value.screen)
        }

    @Test
    fun warmCacheRestoreAndStartChatByPhonePaths() {
        val storage = InMemoryStorage()
        val prefs = Prefs(storage)
        prefs.token = "cached-tok"
        prefs.userId = 100L
        val cache = AppCache(storage)
        cache.saveDrafts(mapOf(10L to "Сохранённый черновик"))
        cache.saveDownloadedFiles(mapOf(5L to "/tmp/nonexistent_avenarius_test_file.bin"))
        cache.saveSession(
            CachedSession(
                userId = 100L,
                account = Account(100L, "Кэш"),
                chats = listOf(Chat(10L, "Из кэша", "Привет", 10L, 0, isDialog = true)),
                contacts = mapOf(20L to "Друг"),
            ),
        )
        val api = FullFakeMaxApi()
        api.syncFailure = IllegalStateException("offline") // hold sync so we observe restored cache first
        val (vm, _) = newVm(signedIn = true, api = api, storage = storage)
        assertEquals("Сохранённый черновик", vm.state.value.drafts[10L])
        assertEquals(mapOf(5L to "/tmp/nonexistent_avenarius_test_file.bin"), vm.state.value.downloadedFiles)

        // Now allow sync and test startChatByPhone (NotOnMax, Ok & RateLimited) + openInvite + file error
        api.syncFailure = null
        vm.refresh()
        api.phoneDirectory["+79991112233"] = null
        vm.startChatByPhone("+7 (999) 111-22-33")
        assertEquals("У этого контакта нет аккаунта MAX", vm.state.value.notice)

        api.phoneDirectory["+79990000001"] = FoundUser(555L, "Найденный")
        vm.startChatByPhone("+79990000001")
        testDispatcher.scheduler.advanceTimeBy(3_500L)
        assertEquals(
            api.dialogChatId(100L, 555L),
            vm.state.value.currentChat
                ?.id,
        )
        vm.backToChats()

        // Exhaust 5-per-minute phone lookup window -> RateLimited branch
        for (i in 2..6) {
            api.phoneDirectory["+7999000000$i"] = FoundUser(550L + i, "Контакт $i")
            vm.startChatByPhone("+7999000000$i")
            testDispatcher.scheduler.advanceTimeBy(3_500L)
        }
        assertTrue(
            vm.state.value.notice
                ?.contains("Подождите") == true,
        )

        // openInvite: already known chat, joined chat returned, join failure -> openExternally
        val knownLinkChat = Chat(910L, "По ссылке", null, 50L, 0, isDialog = false, link = "https://max.ru/join/known1")
        api.chats = api.chats + knownLinkChat
        vm.refresh()
        assertTrue(vm.openLink("https://max.ru/join/known1"))
        assertEquals(
            910L,
            vm.state.value.currentChat
                ?.id,
        )
        vm.backToChats()

        val joinedChat = Chat(911L, "Вступили", null, 60L, 0, isDialog = false, link = "https://max.ru/join/new1")
        api.joinByLinkHandler = { joinedChat }
        assertTrue(vm.openLink("https://max.ru/join/new1"))
        assertEquals(
            911L,
            vm.state.value.currentChat
                ?.id,
        )
        vm.backToChats()

        api.joinByLinkHandler = { error("invalid link") }
        assertTrue(vm.openLink("https://max.ru/join/broken"))
        assertEquals("https://max.ru/join/broken", vm.state.value.openExternally)
        vm.consumedExternalLink()

        // openOrDownloadFile when getFileUrl returns null
        api.fileUrlToReturn = null
        vm.openOrDownloadFile(
            Message("123", null, 911L, 200L, "", 1L),
            FileAttach(99L, "missing.pdf", 100L),
        )
        assertTrue(
            vm.state.value.error
                ?.contains("Не удалось получить ссылку") == true,
        )
    }

    @Test
    fun normalizePhoneAndColdStartContactPersistence() {
        assertEquals("+79991234567", normalizeContactPhone("8 (999) 123-45-67"))
        assertEquals("+79991234567", normalizeContactPhone("999 123-45-67"))
        assertEquals("+79991234567", normalizeContactPhone("79991234567"))
        assertEquals("+15551234567", normalizeContactPhone("+1 (555) 123-4567"))
        assertEquals("", normalizeContactPhone("   "))

        val storage = InMemoryStorage()
        val api1 = FullFakeMaxApi()
        api1.phoneDirectory["+79995550011"] = FoundUser(701L, "Дмитрий")
        api1.phoneDirectory["+79995550022"] = FoundUser(702L, "Елена")
        val (vm1, _) = newVm(signedIn = true, api = api1, storage = storage)

        // Russian domestic 8-prefixed and 10-digit numbers resolve to +7...
        vm1.addContactByPhone("8 (999) 555-00-11", "Дима", "Коллега")
        vm1.addContactByPhone("999 555-00-22", "", "")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(
            setOf(701L, 702L),
            vm1.state.value.contactsList
                .map { it.id }
                .toSet(),
        )

        // Simulate app restart (new ViewModel over the same storage) where sync has no 1:1 chats for 701/702,
        // and server CONTACT_INFO reports 701 still active while 702 was removed on another device.
        val api2 = FullFakeMaxApi()
        api2.usersById[701L] = UserInfo(701L, "Дима Коллега", firstName = "Дима", lastName = "Коллега", notContact = false)
        api2.usersById[702L] = UserInfo(702L, "Елена", firstName = "Елена", notContact = true)
        api2.peersMap = mapOf(703L to UserInfo(703L, "Случайный чат", notContact = true))
        val (vm2, _) = newVm(signedIn = true, api = api2, storage = storage)

        // 701 survives cold-start sync even without a 1:1 dialog; 702 (notContact = true) is pruned;
        // 703 (peer from sync) lands in groupMembers for avatar/title lookup without polluting contactsList.
        assertEquals(
            listOf(701L),
            vm2.state.value.contactsList
                .map { it.id },
        )
        assertEquals(
            "Случайный чат",
            vm2.state.value.groupMembers[703L]
                ?.name,
        )

        // Opening a profile whose fresh fetchUser returns notContact = true evicts any stale contactsList entry.
        api2.usersById[701L] = UserInfo(701L, "Дима Коллега", notContact = true)
        vm2.openUser(701L)
        assertTrue(
            vm2.state.value.contactsList
                .none { it.id == 701L },
        )
    }
}
