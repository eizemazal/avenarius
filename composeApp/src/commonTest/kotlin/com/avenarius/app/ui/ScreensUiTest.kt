package com.avenarius.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.avenarius.app.model.CallDirection
import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallMediaState
import com.avenarius.app.model.CallState
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.Chat
import com.avenarius.app.model.UserInfo
import com.avenarius.app.ui.screens.AboutScreen
import com.avenarius.app.ui.screens.CallScreen
import com.avenarius.app.ui.screens.CodeScreen
import com.avenarius.app.ui.screens.EditProfileScreen
import com.avenarius.app.ui.screens.GroupScreen
import com.avenarius.app.ui.screens.IncomingCallOverlay
import com.avenarius.app.ui.screens.LoginScreen
import com.avenarius.app.ui.screens.PasswordScreen
import com.avenarius.app.ui.screens.RegisterScreen
import com.avenarius.app.ui.screens.RestorePasswordScreen
import com.avenarius.app.ui.screens.RestrictedLoginScreen
import com.avenarius.app.ui.screens.SharePickScreen
import com.avenarius.app.ui.screens.TwoFaScreen
import com.avenarius.app.ui.screens.UserScreen
import com.avenarius.app.ui.screens.participantsLabel
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ScreensUiTest {
    @BeforeTest
    fun setUp() = ensureBuildFingerprint()

    private class RecordingUriHandler : UriHandler {
        val opened = mutableListOf<String>()

        override fun openUri(uri: String) {
            opened += uri
        }
    }

    @Test
    fun aboutEditProfileSharePickAndUserScreens(): Unit =
        runSupportedComposeUiTest {
            val uriHandler = RecordingUriHandler()
            var backCount = 0
            var savedProfile: Triple<String, String, String>? = null
            var pickedChat: Chat? = null
            var shareCancelled = 0
            var mode by mutableStateOf("about")

            val sampleChats =
                listOf(
                    Chat(id = 100L xor 200L, title = "Алиса", lastMessageText = "Привет!", lastEventTime = 10L, isDialog = true),
                    Chat(
                        id = 500L,
                        title = "Команда",
                        lastMessageText = null,
                        lastEventTime = 20L,
                        isDialog = false,
                        avatarUrl = "test://ava/g",
                    ),
                )
            val contacts = listOf(UserInfo(id = 200L, name = "Алиса", avatarUrl = "test://ava/200"))
            val ownProfile =
                UserInfo(
                    id = 100L,
                    name = "Иван Петров",
                    avatarUrl = "test://ava/me",
                    description = "Сайт https://example.com",
                    phone = "79991112233",
                    link = "https://max.ru/u/ivan",
                    registrationTime = 1_700_000_000_000L,
                )
            val otherProfile = UserInfo(id = 200L, name = "Анна")
            val api =
                UiFakeMaxApi().apply {
                    chats = sampleChats
                    contactsList = listOf(ownProfile, otherProfile)
                }
            val vm = silentVm(api)
            val store = ViewModelStore().apply { put("profile-vm", vm) }

            setContent {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                        when (mode) {
                            "about" -> AboutScreen(onBack = { backCount++ })
                            "edit" ->
                                EditProfileScreen(
                                    initialFirstName = "Иван",
                                    initialLastName = "Петров",
                                    initialDescription = "О себе",
                                    currentAvatarUrl = null,
                                    busy = false,
                                    onBack = { backCount++ },
                                    onSave = { f, l, d, _ -> savedProfile = Triple(f, l, d) },
                                )
                            "edit_busy" ->
                                EditProfileScreen(
                                    initialFirstName = "",
                                    initialLastName = "",
                                    initialDescription = "",
                                    currentAvatarUrl = "test://ava/me",
                                    busy = true,
                                    onBack = {},
                                    onSave = { _, _, _, _ -> },
                                )
                            "share_single" ->
                                SharePickScreen(
                                    chats = sampleChats,
                                    contacts = contacts,
                                    myId = 100L,
                                    count = 1,
                                    onPick = { pickedChat = it },
                                    onCancel = { shareCancelled++ },
                                )
                            "share_multi" ->
                                SharePickScreen(
                                    chats = sampleChats,
                                    contacts = contacts,
                                    myId = 100L,
                                    count = 3,
                                    onPick = { pickedChat = it },
                                    onCancel = { shareCancelled++ },
                                )
                            "user_me", "user_other", "user_null" -> {
                                val profile =
                                    when (mode) {
                                        "user_me" -> ownProfile
                                        "user_other" -> otherProfile
                                        else -> null
                                    }
                                val state by vm.state.collectAsState()
                                Box(Modifier.width(360.dp)) {
                                    UserScreen(state = state.copy(viewingUser = profile), vm = vm)
                                }
                            }
                        }
                    }
                }
            }

            // AboutScreen
            onNodeWithText("О программе").assertIsDisplayed()
            onNodeWithText("Поставить звезду на GitHub").performClick()
            assertTrue(uriHandler.opened.contains(AppLinks.GITHUB))
            onNodeWithContentDescription("Назад").performClick()
            assertEquals(1, backCount)

            // EditProfileScreen
            mode = "edit"
            onNodeWithText("Имя").performTextClearance()
            onNodeWithText("Имя").performTextInput("Павел")
            onNodeWithText("Фамилия").performTextClearance()
            onNodeWithText("Фамилия").performTextInput("Сидоров")
            onNodeWithText("О себе").performTextClearance()
            onNodeWithText("О себе").performTextInput("Разработчик")
            onNodeWithText("Сохранить").performClick()
            assertEquals(Triple("Павел", "Сидоров", "Разработчик"), savedProfile)
            onNodeWithContentDescription("Назад").performClick()
            assertEquals(2, backCount)

            // SharePickScreen (single & multi)
            mode = "share_single"
            onNodeWithText("Отправить в…").assertIsDisplayed()
            onNodeWithText("Алиса").performClick()
            onNodeWithText("Отправить?").assertIsDisplayed()
            onAllNodesWithText("Отмена")[0].performClick()
            onNodeWithContentDescription("Отмена").performClick()
            assertEquals(1, shareCancelled)

            mode = "share_multi"
            onNodeWithText("Отправить (3) в…").assertIsDisplayed()
            onNodeWithText("Команда").performClick()
            onNodeWithText("Отправить").performClick()
            assertEquals(500L, pickedChat?.id)

            // UserScreen (me & other & null spinner)
            waitUntil { vm.state.value.account != null }
            mode = "user_me"
            onNodeWithText("это вы").assertIsDisplayed()
            onNodeWithText("+79991112233").assertIsDisplayed()
            onNodeWithContentDescription("Фото").performClick()
            val viewer = vm.state.value.mediaViewer
            assertEquals("test://ava/me", viewer?.url)
            onNodeWithText("Изменить").performClick()
            assertEquals(Screen.EDIT_PROFILE, vm.state.value.screen)

            mode = "user_other"
            onNodeWithText("Анна").assertIsDisplayed()
            onNodeWithText("Написать").performClick()
            val chat = vm.state.value.currentChat
            assertEquals(100L xor 200L, chat?.id)

            mainClock.autoAdvance = false
            mode = "edit_busy"
            mainClock.advanceTimeByFrame()
            mode = "user_null"
            mainClock.advanceTimeByFrame()
            mode = "about"
            mainClock.advanceTimeByFrame()
            mainClock.autoAdvance = true
            store.clear()
        }

    @Test
    fun incomingCallOverlayAndCallScreenStates(): Unit =
        runSupportedComposeUiTest {
            var accepted = 0
            var declined = 0
            var hungUp = 0
            var micToggled = 0
            var camToggled = 0
            var camSwitched = 0
            var speakerToggled = 0
            var dismissed = 0

            val baseCall =
                CallState(
                    conversationId = "c-1",
                    peerId = 42L,
                    chatId = 142L,
                    kind = CallKind.VIDEO,
                    direction = CallDirection.INCOMING,
                    status = CallStatus.RINGING,
                    peerName = "Олег",
                )
            var screen by mutableStateOf("incoming_video")
            var callState by mutableStateOf(baseCall)

            setContent {
                AvenariusTheme(dark = true, accent = Accent.VIOLET, uiScale = 1f, fontScale = 1f) {
                    if (screen.startsWith("incoming")) {
                        IncomingCallOverlay(
                            call = callState,
                            onAccept = { accepted++ },
                            onDecline = { declined++ },
                        )
                    } else {
                        CallScreen(
                            call = callState,
                            engine = null,
                            onHangup = { hungUp++ },
                            onToggleMic = { micToggled++ },
                            onToggleCamera = { camToggled++ },
                            onSwitchCamera = { camSwitched++ },
                            onDismiss = { dismissed++ },
                            onToggleSpeaker = { speakerToggled++ },
                        )
                    }
                }
            }

            onNodeWithText("Входящий видеозвонок").assertIsDisplayed()
            onNodeWithContentDescription("Принять").performClick()
            onNodeWithContentDescription("Отклонить").performClick()
            assertEquals(1, accepted)
            assertEquals(1, declined)

            callState = baseCall.copy(kind = CallKind.AUDIO, peerName = null)
            onNodeWithText("Неизвестный").assertIsDisplayed()
            onNodeWithText("Входящий звонок").assertIsDisplayed()

            // CallScreen non-looping statuses
            screen = "call"
            callState = baseCall.copy(status = CallStatus.DIALING, media = CallMediaState(micEnabled = true, cameraEnabled = true))
            onNodeWithText("Вызов…").assertIsDisplayed()
            onNodeWithContentDescription("Динамик").performClick()
            assertEquals(1, speakerToggled)

            callState =
                baseCall.copy(
                    status = CallStatus.DIALING,
                    ringingPeer = true,
                    progressText = "Гудок · ожидание ответа…",
                    media = CallMediaState(micEnabled = true, cameraEnabled = false, speakerOn = true),
                )
            onNodeWithText("Гудок…").assertIsDisplayed()
            onNodeWithText("Гудок · ожидание ответа…").assertIsDisplayed()

            callState = baseCall.copy(status = CallStatus.RINGING, media = CallMediaState(micEnabled = false, cameraEnabled = false))
            onNodeWithText("Входящий звонок").assertIsDisplayed()

            callState =
                baseCall.copy(
                    status = CallStatus.CONNECTING,
                    progressText = "Собеседник ответил · установка связи…",
                )
            onNodeWithText("Соединение…").assertIsDisplayed()
            onNodeWithText("Собеседник ответил · установка связи…").assertIsDisplayed()

            // ACTIVE has a 1s timer loop -> advance manually
            mainClock.autoAdvance = false
            callState =
                baseCall.copy(
                    status = CallStatus.ACTIVE,
                    connectedAtMs = nowMillis() - 65_000L,
                    media = CallMediaState(micEnabled = true, cameraEnabled = true, remoteVideoActive = false),
                )
            mainClock.advanceTimeBy(100)
            callState =
                callState.copy(
                    media = CallMediaState(micEnabled = false, cameraEnabled = true, remoteVideoActive = true),
                )
            mainClock.advanceTimeBy(100)

            // ENDED shows reason and auto-dismisses after 1500ms
            callState = baseCall.copy(status = CallStatus.ENDED, endReason = "Абонент занят", peerName = null)
            mainClock.advanceTimeBy(100)
            onNodeWithText("Абонент занят").assertIsDisplayed()
            mainClock.advanceTimeBy(1_600)
            assertTrue(dismissed >= 1)
            mainClock.autoAdvance = true
        }

    @Test
    fun authScreensAllStepsAndBranches(): Unit =
        runSupportedComposeUiTest {
            val uriHandler = RecordingUriHandler()
            var submittedPhone: String? = null
            var submittedCode: String? = null
            var submittedPassword: String? = null
            var forgotClicked = 0
            var restoreCode: String? = null
            var resendClicked = 0
            var restorePair: Pair<String, String>? = null
            var restoreHint: String? = null
            var retried = 0
            var registeredName: String? = null

            var step by mutableStateOf("login")
            var busy by mutableStateOf(false)
            var error by mutableStateOf<String?>("Ошибка теста")

            setContent {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    AvenariusTheme(dark = false, accent = Accent.ORANGE, uiScale = 1f, fontScale = 1f) {
                        when (step) {
                            "login" -> LoginScreen(busy = busy, error = error, onSubmit = { submittedPhone = it })
                            "code" -> CodeScreen(busy = busy, error = error, codeLength = 6, onSubmit = { submittedCode = it })
                            "pwd_email" ->
                                PasswordScreen(
                                    busy = busy,
                                    error = error,
                                    hint = "Кличка кота",
                                    email = "i***@mail.ru",
                                    onSubmit = { submittedPassword = it },
                                    onForgotPassword = { forgotClicked++ },
                                )
                            "pwd_no_email" ->
                                PasswordScreen(
                                    busy = busy,
                                    error = null,
                                    hint = null,
                                    email = null,
                                    onSubmit = { submittedPassword = it },
                                )
                            "restore_code" ->
                                RestorePasswordScreen(
                                    restore =
                                        PasswordRestore(
                                            RestoreStep.EMAIL_CODE,
                                            email = "i***@mail.ru",
                                            codeLength = 4,
                                            resendAtMs = 0L,
                                        ),
                                    busy = busy,
                                    error = error,
                                    onSubmitCode = { restoreCode = it },
                                    onResendCode = { resendClicked++ },
                                    onSubmitPassword = { _, _ -> },
                                    onSubmitHint = {},
                                )
                            "restore_pwd" ->
                                RestorePasswordScreen(
                                    restore = PasswordRestore(RestoreStep.NEW_PASSWORD, email = "i***@mail.ru"),
                                    busy = busy,
                                    error = null,
                                    onSubmitCode = {},
                                    onResendCode = {},
                                    onSubmitPassword = { p, r -> restorePair = p to r },
                                    onSubmitHint = {},
                                )
                            "restore_hint" ->
                                RestorePasswordScreen(
                                    restore = PasswordRestore(RestoreStep.HINT, email = "i***@mail.ru"),
                                    busy = busy,
                                    error = null,
                                    onSubmitCode = {},
                                    onResendCode = {},
                                    onSubmitPassword = { _, _ -> },
                                    onSubmitHint = { restoreHint = it },
                                )
                            "restricted", "suspended" ->
                                RestrictedLoginScreen(
                                    detail = "Требуется 2FA",
                                    recoveryUrl = "https://max.ru/recover",
                                    suspended = step == "suspended",
                                    onRetry = { retried++ },
                                )
                            "register" ->
                                RegisterScreen(
                                    busy = busy,
                                    error = error,
                                    onSubmit = { registeredName = it },
                                )
                        }
                    }
                }
            }

            // LoginScreen
            onNodeWithText("Исходный код на GitHub").performClick()
            onNodeWithText("Не получается войти? Подробнее").performClick()
            onNodeWithText("Номер телефона").performTextClearance()
            onNodeWithText("Номер телефона").performTextInput("+79991234567")
            onNodeWithText("Получить код").performClick()
            assertEquals("+79991234567", submittedPhone)

            // CodeScreen
            step = "code"
            onNodeWithText("Код").performTextInput("12ab3456")
            onNodeWithText("Войти").performClick()
            assertEquals("123456", submittedCode)

            // PasswordScreen with email & without email
            step = "pwd_email"
            onNodeWithText("Подсказка: Кличка кота").assertIsDisplayed()
            onNodeWithText("Пароль").performTextInput("secret123")
            onNodeWithText("Войти").performClick()
            assertEquals("secret123", submittedPassword)
            onAllNodesWithText("Забыли пароль?")[0].performClick()
            assertEquals(1, forgotClicked)

            step = "pwd_no_email"
            onNodeWithText("Забыли пароль?").performClick()

            // RestorePasswordScreen (EMAIL_CODE -> NEW_PASSWORD -> HINT)
            step = "restore_code"
            onNodeWithText("Получить новый код").performClick()
            assertEquals(1, resendClicked)
            onNodeWithText("Код").performTextInput("987654")
            onNodeWithText("Продолжить").performClick()
            assertEquals("9876", restoreCode)

            step = "restore_pwd"
            onNodeWithText("Пароль").performTextInput("newpass")
            onNodeWithText("Повторите пароль").performTextInput("mismatch")
            onNodeWithText("Повторите пароль").performTextClearance()
            onNodeWithText("Повторите пароль").performTextInput("newpass")
            onNodeWithText("Продолжить").performClick()
            assertEquals("newpass" to "newpass", restorePair)

            step = "restore_hint"
            onNodeWithText("Пропустить и войти").assertIsDisplayed()
            onNodeWithText("Введите подсказку").performTextInput("моя подсказка")
            onNodeWithText("Сохранить и войти").performClick()
            assertEquals("моя подсказка", restoreHint)

            // RestrictedLoginScreen
            step = "restricted"
            onNodeWithText("Сообщение Max: Требуется 2FA").assertIsDisplayed()
            onNodeWithText("Повторить вход").performClick()
            onNodeWithText("Нет доступа к устройству").performClick()
            onNodeWithText("Подробнее о входе").performClick()
            assertEquals(1, retried)
            assertTrue(uriHandler.opened.contains("https://max.ru/recover?action=reset-session"))

            step = "suspended"
            onNodeWithText("Профиль приостановлен").assertIsDisplayed()
            onNodeWithText("Восстановить профиль").performClick()
            assertTrue(uriHandler.opened.contains("https://max.ru/recover"))

            // RegisterScreen
            step = "register"
            onNodeWithText("Имя").performTextInput("Алексей")
            onNodeWithText("Создать аккаунт").performClick()
            assertEquals("Алексей", registeredName)
        }

    @Test
    fun twoFaScreenAllNineStepsAndDisableConfirmation(): Unit =
        runSupportedComposeUiTest {
            var started = 0
            var pwdSubmitted: Pair<String, String>? = null
            var hintSubmitted: String? = null
            var emailSubmitted: String? = null
            var emailSkipped = 0
            var codeSubmitted: String? = null
            var checkedPwd: String? = null
            var changeClicked = 0
            var disableClicked = 0
            var backClicked = 0

            var flow by mutableStateOf(TwoFaFlow(step = TwoFaStep.INTRO, enabled = false, notice = "Подсказка"))

            setContent {
                AvenariusTheme(dark = false, accent = Accent.PINK, uiScale = 1f, fontScale = 1f) {
                    TwoFaScreen(
                        flow = flow,
                        busy = false,
                        error = flow.notice,
                        onBack = { backClicked++ },
                        onStartSetup = { started++ },
                        onSubmitPassword = { p, r -> pwdSubmitted = p to r },
                        onSubmitHint = { hintSubmitted = it },
                        onSubmitEmail = { emailSubmitted = it },
                        onSkipEmail = { emailSkipped++ },
                        onSubmitEmailCode = { codeSubmitted = it },
                        onCheckPassword = { checkedPwd = it },
                        onChangePassword = { changeClicked++ },
                        onDisable = { disableClicked++ },
                    )
                }
            }

            // 1. INTRO (enabled = false & null)
            onNodeWithText("Отключён").assertIsDisplayed()
            onNodeWithText("Установить пароль").performClick()
            assertEquals(1, started)
            flow = TwoFaFlow(step = TwoFaStep.INTRO, enabled = null)
            onNodeWithText("Состояние уточняется…").assertIsDisplayed()

            // 2. PASSWORD (changing = false & true)
            flow = TwoFaFlow(step = TwoFaStep.PASSWORD, enabled = false, changing = true)
            onNodeWithText("Придумайте новый пароль").assertIsDisplayed()
            onNodeWithText("Пароль").performTextInput("pass1")
            onNodeWithText("Повторите пароль").performTextInput("pass1")
            onNodeWithText("Продолжить").performClick()
            assertEquals("pass1" to "pass1", pwdSubmitted)

            // 3. HINT
            flow = TwoFaFlow(step = TwoFaStep.HINT, enabled = false)
            onNodeWithText("Пропустить").assertIsDisplayed()
            onNodeWithText("Введите подсказку").performTextInput("кот")
            onNodeWithText("Продолжить").performClick()
            assertEquals("кот", hintSubmitted)

            // 4. EMAIL
            flow = TwoFaFlow(step = TwoFaStep.EMAIL, enabled = false)
            onNodeWithText("Пропустить").performClick()
            assertEquals(1, emailSkipped)
            onNodeWithText("Email").performTextInput("user@mail.ru")
            onNodeWithText("Указать почту").performClick()
            assertEquals("user@mail.ru", emailSubmitted)

            // 5. EMAIL_CODE
            flow = TwoFaFlow(step = TwoFaStep.EMAIL_CODE, enabled = false, pendingEmail = "u@m.ru")
            onNodeWithText("Код").performTextInput("5544")
            onNodeWithText("Продолжить").performClick()
            assertEquals("5544", codeSubmitted)

            // 6. DONE_SET
            flow = TwoFaFlow(step = TwoFaStep.DONE_SET, enabled = true, changing = false)
            onNodeWithText("Вы установили пароль").assertIsDisplayed()
            onNodeWithText("Готово").performClick()
            assertEquals(1, backClicked)

            // 7. CHECK
            flow = TwoFaFlow(step = TwoFaStep.CHECK, enabled = true, hint = "моя подсказка")
            onNodeWithText("Подсказка: моя подсказка").assertIsDisplayed()
            onNodeWithText("Пароль").performTextInput("curpass")
            onNodeWithText("Продолжить").performClick()
            assertEquals("curpass", checkedPwd)

            // 8. MANAGE + disable dialog
            flow = TwoFaFlow(step = TwoFaStep.MANAGE, enabled = true, email = "u***@m.ru")
            onNodeWithText("Почта для восстановления: u***@m.ru").assertIsDisplayed()
            onNodeWithText("Изменить пароль").performClick()
            assertEquals(1, changeClicked)
            onNodeWithText("Отключить пароль").performClick()
            onNodeWithText("Хотите отключить пароль для входа?").assertIsDisplayed()
            onNodeWithText("Оставить пароль").performClick()
            onNodeWithText("Отключить пароль").performClick()
            onAllNodesWithText("Отключить пароль").onLast().performClick()
            assertEquals(1, disableClicked)

            // 9. DONE_REMOVED
            flow = TwoFaFlow(step = TwoFaStep.DONE_REMOVED, enabled = false)
            onNodeWithText("Вы отключили пароль").assertIsDisplayed()
            onNodeWithText("Готово").performClick()
            assertEquals(2, backClicked)
        }

    @Test
    fun groupScreenPluralizationManagementAndAddMembersDialog(): Unit =
        runSupportedComposeUiTest {
            assertEquals("1 участник", participantsLabel(1, channel = false))
            assertEquals("2 участника", participantsLabel(2, channel = false))
            assertEquals("5 участников", participantsLabel(5, channel = false))
            assertEquals("11 участников", participantsLabel(11, channel = false))
            assertEquals("21 подписчик", participantsLabel(21, channel = true))
            assertEquals("243\u00A0783 подписчика", participantsLabel(243_783, channel = true))

            val group =
                Chat(
                    id = 900L,
                    title = "Разработка",
                    lastMessageText = null,
                    lastEventTime = 100L,
                    isDialog = false,
                    isChannel = false,
                    ownerId = 100L,
                    adminIds = setOf(200L),
                    memberIds = setOf(100L, 200L, 300L),
                    participantsCount = 3,
                    link = "https://max.ru/join/dev",
                    canAddMembers = true,
                )
            val members =
                listOf(
                    UserInfo(100L, "Я Владелец"),
                    UserInfo(200L, "Борис Админ"),
                    UserInfo(300L, "Вера Участник"),
                )
            val contacts =
                listOf(
                    UserInfo(200L, "Борис Админ"),
                    UserInfo(400L, "Глеб Новый"),
                )

            var addedIds: List<Long>? = null
            var removedId: Long? = null
            var adminChange: Pair<Long, Boolean>? = null
            var copiedLink: AnnotatedString? = null
            val clipboard =
                object : ClipboardManager {
                    override fun setText(annotatedString: AnnotatedString) {
                        copiedLink = annotatedString
                    }

                    override fun getText(): AnnotatedString? = copiedLink
                }
            val api =
                object : UiFakeMaxApi() {
                    override suspend fun getChatMembers(chatId: Long): List<UserInfo> = members

                    override suspend fun addMembers(
                        chatId: Long,
                        userIds: List<Long>,
                    ) {
                        addedIds = userIds
                    }

                    override suspend fun removeMember(
                        chatId: Long,
                        userId: Long,
                    ) {
                        removedId = userId
                    }

                    override suspend fun setAdmin(
                        chatId: Long,
                        userId: Long,
                        admin: Boolean,
                    ) {
                        adminChange = userId to admin
                    }
                }.apply {
                    chats = listOf(group)
                    contactsList = (contacts + members).distinctBy { it.id }
                }
            val vm = silentVm(api)
            val store = ViewModelStore().apply { put("group-vm", vm) }

            setContent {
                CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                    AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                        val state by vm.state.collectAsState()
                        Box(Modifier.width(360.dp)) {
                            GroupScreen(state = state, vm = vm)
                        }
                    }
                }
            }

            waitUntil { vm.state.value.account != null }
            runOnIdle { vm.openGroup(group) }
            onNodeWithText("Разработка").assertIsDisplayed()
            onNodeWithText("Владелец").assertIsDisplayed()
            onNodeWithText("Админ").assertIsDisplayed()

            // Copy invite link
            onNodeWithText("Ещё").performClick()
            onNodeWithText("Скопировать ссылку").performClick()
            assertEquals(group.link, copiedLink?.text)

            // Non-manageable row (self / owner) opens profile directly
            onNodeWithText("Я Владелец").performClick()
            val viewingUser = vm.state.value.viewingUser
            assertEquals(100L, viewingUser?.id)
            vm.closeUser()

            // Manageable admin row -> remove admin role
            onNodeWithText("Борис Админ").performClick()
            onNodeWithText("Снять роль администратора").performClick()
            waitUntil { adminChange == (200L to false) }
            assertEquals(200L to false, adminChange)

            // Manageable regular member -> promote & remove confirmation
            onNodeWithText("Вера Участник").performClick()
            onNodeWithText("Назначить администратором").performClick()
            waitUntil { adminChange == (300L to true) }
            assertEquals(300L to true, adminChange)

            onNodeWithText("Вера Участник").performClick()
            onNodeWithText("Исключить из группы").performClick()
            onNodeWithText("Исключить участника?").assertIsDisplayed()
            onNodeWithText("Исключить").performClick()
            waitUntil { removedId == 300L }
            assertEquals(300L, removedId)

            // AddMembersDialog: filter empty -> clear -> select Глеб Новый -> Добавить
            onNodeWithText("Добавить").performClick()
            onNodeWithText("Поиск по имени").performTextInput("Несуществующий")
            onNodeWithText("Ничего не найдено").assertIsDisplayed()
            onNodeWithText("Несуществующий").performTextReplacement("")
            onNodeWithText("Глеб Новый").performClick()
            onAllNodesWithText("Добавить").onLast().performClick()
            waitUntil { addedIds == listOf(400L) }
            assertEquals(listOf(400L), addedIds)

            // Channel header & null group spinner
            runOnIdle { vm.openGroup(group.copy(isChannel = true)) }
            onNodeWithText("Подписчики").assertIsDisplayed()

            mainClock.autoAdvance = false
            vm.closeGroup()
            mainClock.advanceTimeByFrame()
            vm.openGroup(group)
            mainClock.advanceTimeByFrame()
            mainClock.autoAdvance = true
            store.clear()
        }
}
