package com.avenarius.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.model.Account
import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.Chat
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.CallEngine
import com.avenarius.app.net.CallEngineEvent
import com.avenarius.app.net.CallSession
import com.avenarius.app.net.CallSignaling
import com.avenarius.app.net.CallSignalingClient
import com.avenarius.app.net.CodeResult
import com.avenarius.app.net.EmailCodeInfo
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.MaxApi
import com.avenarius.app.net.MessageDeletion
import com.avenarius.app.net.Presence
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.ReactionUpdate
import com.avenarius.app.net.ReadMark
import com.avenarius.app.net.SearchPage
import com.avenarius.app.net.SyncResult
import com.avenarius.app.net.TwoFaDetails
import com.avenarius.app.net.TypingEvent
import com.avenarius.app.ui.screens.MainScreen
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.test.BeforeTest
import kotlin.test.Test

internal open class UiFakeMaxApi : MaxApi {
    override val incoming: SharedFlow<Message> = MutableSharedFlow(extraBufferCapacity = 8)
    override val readMarks: SharedFlow<ReadMark> = MutableSharedFlow(extraBufferCapacity = 8)
    override val presence: SharedFlow<Presence> = MutableSharedFlow(extraBufferCapacity = 8)
    override val reactionUpdates: SharedFlow<ReactionUpdate> = MutableSharedFlow(extraBufferCapacity = 8)
    override val typing: SharedFlow<TypingEvent> = MutableSharedFlow(extraBufferCapacity = 8)
    override val chatUpdates: SharedFlow<Chat> = MutableSharedFlow(extraBufferCapacity = 8)
    override val deletions: SharedFlow<MessageDeletion> = MutableSharedFlow(extraBufferCapacity = 8)
    val incomingCallsFlow = MutableSharedFlow<IncomingCall>(extraBufferCapacity = 8)
    override val incomingCalls: SharedFlow<IncomingCall> get() = incomingCallsFlow
    val dropsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    override val drops: SharedFlow<Unit> get() = dropsFlow
    override val recoveryUrl: String = "https://max.ru/recover"
    override var isConnected: Boolean = true

    var account = Account(100L, "Иван", "Петров", twoFaEnabled = true)
    var chats: List<Chat> = emptyList()
    var contactsList: List<UserInfo> = emptyList()
    var searchResults: List<SearchResult> = emptyList()
    var privacy: Privacy? = Privacy()
    var syncGate: CompletableDeferred<Unit>? = null
    var checkCodeResult: CodeResult = CodeResult.Success("tok")

    override suspend fun sendTyping(chatId: Long) = Unit

    override suspend fun connect(
        deviceId: String,
        mtInstance: String,
    ) = Unit

    override fun disconnect() = Unit

    override suspend fun startCall(
        peerId: Long,
        isVideo: Boolean,
    ) = CallSetup("c1", 1L, "e1", "wss://sfu/ws")

    override suspend fun acceptCall(
        conversationId: String,
        peerId: Long,
        isVideo: Boolean,
    ) = CallSetup(conversationId, 2L, "e2", "wss://sfu/ws")

    override suspend fun hangupCall(
        conversationId: String,
        reason: String,
        peerId: Long?,
    ) = Unit

    override suspend fun updatePrivacy(privacy: Privacy): Privacy {
        this.privacy = privacy
        return privacy
    }

    override suspend fun setChatMuted(
        chatId: Long,
        muted: Boolean,
    ) = Unit

    override suspend fun startAuth(phone: String): Int = 6

    override suspend fun checkCode(code: String): CodeResult = checkCodeResult

    override suspend fun register(
        firstName: String,
        lastName: String?,
    ): String = "tok"

    override suspend fun checkPassword(
        password: String,
        trackId: String,
    ): String = "tok"

    override suspend fun twoFaCreateTrack(): String = "tr"

    override suspend fun twoFaDetails(trackId: String?): TwoFaDetails = TwoFaDetails(true, "hint", "u@m.ru")

    override suspend fun twoFaValidatePassword(
        trackId: String,
        password: String,
    ) = Unit

    override suspend fun twoFaValidateHint(
        trackId: String,
        hint: String,
    ) = Unit

    override suspend fun twoFaVerifyEmail(
        trackId: String,
        email: String,
    ) = Unit

    override suspend fun twoFaCheckEmail(
        trackId: String,
        code: String,
    ) = Unit

    override suspend fun twoFaCheckPassword(
        trackId: String,
        password: String,
    ): String = "tr2"

    override suspend fun twoFaSet(
        trackId: String,
        password: String,
        hint: String?,
        update: Boolean,
        withEmail: Boolean,
    ) = Unit

    override suspend fun twoFaRemove(trackId: String) = Unit

    override suspend fun restoreSendEmailCode(trackId: String): EmailCodeInfo = EmailCodeInfo(6, 0L)

    override suspend fun restoreCheckEmailCode(
        trackId: String,
        code: String,
    ) = Unit

    override suspend fun restorePassword(
        trackId: String,
        password: String,
        hint: String?,
    ): String = "tok"

    override suspend fun sync(token: String): SyncResult {
        syncGate?.await()
        return SyncResult(
            account = account,
            chats = chats,
            contacts = contactsList.associate { it.id to it.name },
            contactsList = contactsList,
            online = setOf(200L),
            refreshedToken = null,
            presence = emptyMap(),
            privacy = privacy,
        )
    }

    override suspend fun fetchHistory(
        chatId: Long,
        fromTime: Long,
        count: Int,
    ): List<Message> = emptyList()

    override suspend fun sendMessage(
        chatId: Long,
        text: String,
        cid: Long,
        replyToId: String?,
        attaches: List<OutAttach>,
        spans: List<TextSpan>,
    ): Message = Message("m-$cid", cid, chatId, account.userId, text, cid)

    override suspend fun uploadPhoto(
        content: MediaContent,
        fileName: String,
        mime: String,
        profile: Boolean,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Photo = OutAttach.Photo("pt")

    override suspend fun forwardMessage(
        toChatId: Long,
        messageId: String,
        fromChatId: Long,
        cid: Long,
    ): Message = Message("f-$cid", cid, toChatId, account.userId, "fwd", cid)

    override suspend fun editMessage(
        chatId: Long,
        messageId: String,
        text: String,
        spans: List<TextSpan>?,
    ) = Unit

    override suspend fun deleteMessages(
        chatId: Long,
        messageIds: List<String>,
        forAll: Boolean,
    ) = Unit

    override suspend fun updateProfile(
        firstName: String,
        lastName: String?,
        description: String?,
        photoToken: String?,
    ) = Unit

    override suspend fun getAudioUrl(
        chatId: Long,
        messageId: Long,
        audioId: Long,
        token: String?,
    ): String? = null

    override suspend fun uploadVideo(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Video = OutAttach.Video(1L, "vt")

    override suspend fun uploadVideoNote(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.VideoNote = OutAttach.VideoNote("vnt", durationSeconds)

    override suspend fun uploadVoice(
        content: MediaContent,
        durationSeconds: Int,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.Voice = OutAttach.Voice("vot", durationSeconds)

    override suspend fun uploadFile(
        content: MediaContent,
        fileName: String,
        mime: String,
        onProgress: ((Float) -> Unit)?,
    ): OutAttach.File = OutAttach.File(1L)

    override suspend fun markRead(
        chatId: Long,
        messageId: String,
        mark: Long,
    ) = Unit

    override suspend fun reportHostReachability() = Unit

    override suspend fun setReaction(
        chatId: Long,
        messageId: String,
        emoji: String?,
    ) = Unit

    override suspend fun deleteChat(
        chatId: Long,
        lastEventTime: Long,
        forAll: Boolean,
    ) = Unit

    override suspend fun joinByLink(link: String): Chat? = null

    override suspend fun leaveGroup(chatId: Long) = Unit

    override suspend fun approveQrLogin(qrLink: String) = Unit

    override suspend fun getChatMembers(chatId: Long): List<UserInfo> = contactsList

    override suspend fun getReadMarks(chatId: Long): Map<Long, Long> = emptyMap()

    override suspend fun addMembers(
        chatId: Long,
        userIds: List<Long>,
    ) = Unit

    override suspend fun removeMember(
        chatId: Long,
        userId: Long,
    ) = Unit

    override suspend fun setAdmin(
        chatId: Long,
        userId: Long,
        admin: Boolean,
    ) = Unit

    override suspend fun createGroup(
        title: String,
        memberIds: List<Long>,
        photoToken: String?,
    ): Long = 777L

    override suspend fun findByPhone(phone: String): FoundUser = FoundUser(200L, "Алиса")

    override suspend fun addContact(
        userId: Long,
        firstName: String,
    ) = Unit

    override fun dialogChatId(
        myId: Long,
        otherId: Long,
    ): Long = myId xor otherId

    override suspend fun fetchUser(userId: Long): UserInfo? = contactsList.firstOrNull { it.id == userId }

    override suspend fun searchChats(
        query: String,
        marker: Long?,
    ): SearchPage = SearchPage(searchResults)

    override suspend fun fetchContactName(userId: Long): String? = contactsList.firstOrNull { it.id == userId }?.name

    override suspend fun getVideoUrl(
        chatId: Long,
        messageId: Long,
        videoId: Long,
    ): String? = null

    override suspend fun getFileUrl(
        chatId: Long,
        messageId: Long,
        fileId: Long,
    ): String? = null
}

internal fun dummyPicked(
    name: String,
    kind: PickedKind,
): PickedMedia =
    PickedMedia(
        content =
            object : MediaContent {
                override val size: Long = 16L
                override val previewModel: Any? = null

                override fun openChannel(): ByteReadChannel = ByteReadChannel(byteArrayOf(1, 2, 3))
            },
        mime = "application/octet-stream",
        fileName = name,
        kind = kind,
    )

internal fun silentVm(
    api: UiFakeMaxApi,
    signedIn: Boolean = true,
): AppViewModel {
    val storage = InMemoryStorage()
    val prefs = Prefs(storage)
    if (signedIn) {
        prefs.token = "tok"
        prefs.userId = api.account.userId
    }
    val dummyEngine =
        object : CallEngine {
            override val events = MutableSharedFlow<CallEngineEvent>()

            override suspend fun createOffer(): String = "v=0"

            override suspend fun setRemoteDescription(
                type: String,
                sdp: String,
            ) = Unit

            override suspend fun createAnswer(): String = "v=0"

            override fun addRemoteCandidate(
                candidate: String,
                sdpMid: String?,
                sdpMLineIndex: Int?,
            ) = Unit

            override fun setMicEnabled(enabled: Boolean) = Unit

            override fun setCameraEnabled(enabled: Boolean) = Unit

            override fun switchCamera() = Unit

            override fun close() = Unit
        }
    val dummySignaling =
        object : CallSignalingClient {
            override val remoteSdp = MutableSharedFlow<CallSignaling.RemoteSdp>()
            override val remoteCandidate = MutableSharedFlow<CallSignaling.RemoteCandidate>()
            override val events = MutableSharedFlow<CallSignaling.SignalingEvent>()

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
    val silentAudio =
        object : VoicePlayback {
            override fun play(
                url: String,
                durationHintMs: Long,
                onStarted: () -> Unit,
                onProgress: (Float) -> Unit,
                onFinished: () -> Unit,
            ) = Unit

            override fun pause() = Unit

            override fun resume() = Unit

            override fun seekTo(fraction: Float) = Unit

            override fun stop() = Unit
        }
    @OptIn(ExperimentalCoroutinesApi::class)
    return AppViewModel(
        prefs = prefs,
        realClient = api,
        voiceSendRetryDelayMs = 0L,
        voicePlayer = silentAudio,
        callSession = CallSession(api, ::nowMillis, engineFactory = { _, _ -> dummyEngine }, signalingFactory = { _, _ -> dummySignaling }),
        ioDispatcher = UnconfinedTestDispatcher(),
    )
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MainAndChatScreensUiTest {
    @BeforeTest
    fun setUp() = ensureBuildFingerprint()

    @Test
    fun mainScreenChatsTabAndNewChatDialog(): Unit =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val dialogId = api.dialogChatId(100L, 200L)
            val contacts =
                listOf(
                    UserInfo(200L, "Алиса Иванова", description = "В сети сейчас"),
                    UserInfo(300L, "Борис", description = ""),
                )
            val chats =
                listOf(
                    Chat(dialogId, "Алиса Иванова", "Привет!", 1_700_000_000_000L, unreadCount = 3, isDialog = true),
                    Chat(501L, "Рабочая группа", "Отчёт", 1_700_000_000_100L, unreadCount = 1120, isDialog = false, muted = true),
                    Chat(502L, "Новости", "Пост", 1_700_000_000_200L, unreadCount = 0, isDialog = false, isChannel = true, favIndex = 1L),
                )
            api.contactsList = contacts
            api.chats = chats
            api.searchResults = listOf(SearchResult(502L, "Новости", null, isDialog = false, subtitle = "@news"))
            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("chats-vm", vm) }

            var customState by mutableStateOf(
                AppState(
                    screen = Screen.CHATS,
                    tab = Tab.CHATS,
                    account = api.account,
                    chats = chats,
                    contacts = contacts.associate { it.id to it.name },
                    contactsList = contacts,
                    onlineUsers = setOf(200L),
                    showRatePrompt = true,
                    drafts = mapOf(502L to "Неотправленный текст"),
                    typing = mapOf(501L to mapOf(200L to nowMillis() + 60_000L)),
                ),
            )
            val noopUri =
                object : UriHandler {
                    override fun openUri(uri: String) = Unit
                }

            setContent {
                CompositionLocalProvider(LocalUriHandler provides noopUri) {
                    AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                        MainScreen(state = customState, vm = vm)
                    }
                }
            }

            onNodeWithText("Оцените Авенариус").assertIsDisplayed()
            onNodeWithText("Позже").performClick()
            onNodeWithText("999+").assertIsDisplayed()

            onNodeWithText("Личные").performClick()
            onNodeWithText("Группы").performClick()
            onNodeWithText("Каналы").performClick()
            onNodeWithText("Новые").performClick()
            onNodeWithText("Все").performClick()

            onNodeWithText("Алиса Иванова").performTouchInput { longClick() }
            onNodeWithText("Закрепить").performClick()
            mainClock.advanceTimeBy(100)

            onNodeWithText("Поиск").performClick()
            onNode(hasSetTextAction()).performTextInput("НесуществующийЧат")
            onNodeWithText("Ничего не найдено").assertIsDisplayed()
            onNodeWithContentDescription("Закрыть поиск").performClick()

            customState = customState.copy(chats = emptyList())
            onNodeWithText("Чатов пока нет").assertIsDisplayed()

            onNodeWithContentDescription("Новый чат").performClick()
            onNodeWithText("Имя или номер телефона").performTextInput("+79991112233")
            onNodeWithText("Открыть по номеру").assertIsDisplayed()
            onNodeWithText("Группа").performClick()
            onNodeWithText("Название группы").performTextInput("Тестовая группа")
            onNodeWithText("Алиса Иванова").performClick()
            onNodeWithText("Создать группу").assertIsDisplayed()
            store.clear()
        }

    @Test
    fun mainScreenContactsAndSettingsTabs(): Unit =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val contacts =
                listOf(
                    UserInfo(200L, "Алиса Иванова", description = "В сети сейчас"),
                    UserInfo(300L, "Борис", description = ""),
                )
            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("settings-vm", vm) }

            var customState by mutableStateOf(
                AppState(
                    screen = Screen.CHATS,
                    tab = Tab.CONTACTS,
                    account = api.account,
                    contactsList = emptyList(),
                ),
            )

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    MainScreen(state = customState, vm = vm)
                }
            }

            onNodeWithText("Контактов нет").assertIsDisplayed()
            onNodeWithContentDescription("Действия с контактами").performClick()
            onNodeWithText("Добавить контакт").assertIsDisplayed()
            onNodeWithText("Создать группу").assertIsDisplayed()
            onNodeWithText("Создать канал").assertIsDisplayed()
            onNodeWithText("Создать групповой звонок").assertIsDisplayed()
            onNodeWithText("Найти по номеру").assertIsDisplayed()
            onNodeWithText("Пригласить по ссылке").performClick()
            onNodeWithText("Скопировать приглашение").performClick()

            onNodeWithContentDescription("Действия с контактами").performClick()
            onNodeWithText("Добавить контакт").performClick()
            onNodeWithText("Номер телефона").performTextInput("+79991234567")
            onNodeWithText("Отмена").performClick()

            customState = customState.copy(contactsList = contacts, onlineUsers = setOf(200L))
            onNodeWithText("в сети").assertIsDisplayed()

            customState =
                customState.copy(
                    tab = Tab.SETTINGS,
                    dataCacheBytes = 512L * 1024L,
                    imageCacheBytes = 2L * 1024L * 1024L,
                    privacy = Privacy(),
                )
            mainClock.advanceTimeBy(200)
            onNodeWithText("Тёмная").performScrollTo().performClick()
            onNodeWithContentDescription("Бирюзовый").performScrollTo().performClick()
            onNodeWithText("Поиск по номеру").performScrollTo().performClick()
            onAllNodesWithText("Контакты").onLast().performClick()
            onNodeWithText("Скрывать «в сети»").performScrollTo().performClick()

            onNodeWithText("Очистить кэш").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithText("Очистить кэш?").assertIsDisplayed()
            onNodeWithText("Очистить").performClick()

            onNodeWithText("Выйти из аккаунта").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithText("Выйти из аккаунта?").assertIsDisplayed()
            onNodeWithText("Отмена").performClick()
            store.clear()
        }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.awaitCondition(
        description: String,
        timeoutMs: Long = 5_000L,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) {
                throw AssertionError("Timed out after ${timeoutMs}ms waiting for $description")
            }
            mainClock.advanceTimeBy(20)
            Thread.sleep(10)
        }
    }

    @Test
    fun appRootScreensAndOverlays(): Unit =
        runSupportedComposeUiTest {
            SingletonImageLoader.reset()
            val api = UiFakeMaxApi()
            val initialGate = CompletableDeferred<Unit>()
            api.syncGate = initialGate
            val dialogId = api.dialogChatId(100L, 200L)
            api.contactsList =
                listOf(
                    UserInfo(100L, "Иван Петров", description = "О себе"),
                    UserInfo(200L, "Алиса Иванова"),
                )
            api.chats =
                listOf(
                    Chat(dialogId, "Алиса Иванова", "Привет!", 1_700_000_000_000L, unreadCount = 0, isDialog = true),
                    Chat(501L, "Рабочая группа", "Отчёт", 1_700_000_000_100L, unreadCount = 0, isDialog = false),
                )
            val vm = silentVm(api, signedIn = true)
            val store = ViewModelStore().apply { put("app-vm", vm) }
            try {
                val openedUris = mutableListOf<String>()
                val noopUri =
                    object : UriHandler {
                        override fun openUri(uri: String) {
                            openedUris += uri
                        }
                    }
                val lifecycleOwner =
                    object : LifecycleOwner {
                        override val lifecycle =
                            LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
                    }

                mainClock.autoAdvance = false
                setContent {
                    CompositionLocalProvider(
                        LocalUriHandler provides noopUri,
                        LocalLifecycleOwner provides lifecycleOwner,
                    ) {
                        App(viewModel = vm)
                    }
                }
                // LoadingScreen(reconnecting = true)
                awaitCondition("initial reconnecting") { vm.state.value.reconnecting }
                mainClock.advanceTimeBy(50)
                onAllNodesWithText("Переподключение…").onFirst().assertIsDisplayed()

                api.syncGate = null
                initialGate.complete(Unit)
                awaitCondition("Screen.CHATS") { vm.state.value.screen == Screen.CHATS && !vm.state.value.reconnecting }
                mainClock.advanceTimeBy(50)

                // ReconnectingBar on Screen.CHATS
                val dropGate = CompletableDeferred<Unit>()
                api.syncGate = dropGate
                api.dropsFlow.tryEmit(Unit)
                awaitCondition("drop reconnecting") { vm.state.value.reconnecting }
                mainClock.advanceTimeBy(50)
                onNode(hasText("Переподключение…") and hasClickAction()).assertIsDisplayed()
                api.syncGate = null
                dropGate.complete(Unit)
                awaitCondition("drop recovered") { !vm.state.value.reconnecting }
                mainClock.advanceTimeBy(50)

                // External link LaunchedEffect
                vm.openLink("https://max.ru/join/abc")
                awaitCondition("external uri opened") { openedUris.contains("https://max.ru/join/abc") }

                vm.openAbout()
                mainClock.advanceTimeBy(50)
                onNodeWithText("О программе").assertIsDisplayed()
                vm.onBack()
                mainClock.advanceTimeBy(50)

                vm.openUser(100L)
                awaitCondition("user loaded") { vm.state.value.viewingUser != null }
                mainClock.advanceTimeBy(200)
                onNodeWithText("Иван Петров").assertExists()
                vm.openEditProfile()
                awaitCondition("edit profile screen") { vm.state.value.screen == Screen.EDIT_PROFILE && vm.state.value.viewingUser != null }
                mainClock.advanceTimeBy(200)
                onNodeWithText("Изменить фото").assertIsDisplayed()
                vm.onBack()
                vm.onBack()
                mainClock.advanceTimeBy(200)

                vm.openChatById(501L)
                awaitCondition("chat loaded") { !vm.state.value.busy }
                mainClock.advanceTimeBy(200)
                onAllNodesWithText("Рабочая группа").onLast().assertIsDisplayed()
                vm.openGroup(api.chats.first { it.id == 501L })
                awaitCondition("group loaded") { !vm.state.value.groupMembersLoading }
                mainClock.advanceTimeBy(200)
                onNodeWithText("0 участников").assertExists()
                vm.closeGroup()
                vm.backToChats()
                mainClock.advanceTimeBy(50)

                vm.openTwoFa()
                mainClock.advanceTimeBy(50)
                onNodeWithText("Пароль для входа").assertIsDisplayed()
                vm.closeTwoFa()
                mainClock.advanceTimeBy(50)

                vm.beginShare(listOf(dummyPicked("shared.jpg", PickedKind.PHOTO)))
                mainClock.advanceTimeBy(50)
                onNodeWithText("Отправить в…").assertIsDisplayed()
                vm.cancelShare()
                mainClock.advanceTimeBy(50)

                vm.openImage("test://photo.jpg")
                mainClock.advanceTimeBy(50)
                onNodeWithContentDescription("Закрыть").performClick()
                mainClock.advanceTimeBy(50)

                // IncomingCallOverlay -> accept -> CallScreen -> hangup -> dismiss
                api.incomingCallsFlow.tryEmit(IncomingCall("inc-ui", 200L, dialogId, CallKind.AUDIO, callerName = "Алиса"))
                awaitCondition("incoming call ringing") { vm.state.value.call != null }
                mainClock.advanceTimeBy(50)
                onNodeWithContentDescription("Принять").performClick()
                awaitCondition("call accepted") {
                    vm.state.value.call
                        ?.status != com.avenarius.app.model.CallStatus.RINGING
                }
                mainClock.advanceTimeBy(50)
                vm.hangupCall()
                awaitCondition("call ended") {
                    vm.state.value.call == null ||
                        vm.state.value.call
                            ?.status == com.avenarius.app.model.CallStatus.ENDED
                }
                vm.dismissCall()
                mainClock.advanceTimeBy(50)

                // Auth screens in App: LOGIN -> CODE -> PASSWORD -> PASSWORD_RESTORE -> LOGIN_RESTRICTED -> REGISTER
                vm.logout()
                mainClock.advanceTimeBy(50)
                onNodeWithText("Получить код").assertIsDisplayed()

                api.checkCodeResult = CodeResult.NeedPassword("tr-ui", "подсказка", "u@m.ru")
                vm.requestCode("+79991112233")
                awaitCondition("Screen.CODE") { vm.state.value.screen == Screen.CODE }
                mainClock.advanceTimeBy(50)
                onNodeWithText("Подтверждение").assertIsDisplayed()
                vm.submitCode("123456")
                awaitCondition("Screen.PASSWORD") { vm.state.value.screen == Screen.PASSWORD }
                mainClock.advanceTimeBy(50)
                vm.startPasswordRestore()
                awaitCondition("Screen.PASSWORD_RESTORE") { vm.state.value.screen == Screen.PASSWORD_RESTORE }
                mainClock.advanceTimeBy(50)
                vm.restartLogin()
                mainClock.advanceTimeBy(50)

                api.checkCodeResult = CodeResult.PasswordRequiredNotSet
                vm.requestCode("+79991112233")
                awaitCondition("Screen.CODE 2") { vm.state.value.screen == Screen.CODE }
                vm.submitCode("123456")
                awaitCondition("Screen.LOGIN_RESTRICTED") { vm.state.value.screen == Screen.LOGIN_RESTRICTED }
                mainClock.advanceTimeBy(50)
                vm.restartLogin()

                api.checkCodeResult = CodeResult.NeedRegister
                vm.requestCode("+79991112233")
                awaitCondition("Screen.CODE 3") { vm.state.value.screen == Screen.CODE }
                vm.submitCode("123456")
                awaitCondition("Screen.REGISTER") { vm.state.value.screen == Screen.REGISTER }
                mainClock.advanceTimeBy(50)
                onNodeWithText("Регистрация").assertIsDisplayed()
            } finally {
                store.clear()
            }
        }
}
