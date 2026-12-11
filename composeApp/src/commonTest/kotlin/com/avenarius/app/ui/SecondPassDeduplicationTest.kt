package com.avenarius.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.CachedSession
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.readJsonBlobOrDelete
import com.avenarius.app.data.readLongStringMap
import com.avenarius.app.data.writeJsonBlob
import com.avenarius.app.data.writeLongStringMap
import com.avenarius.app.model.Chat
import com.avenarius.app.model.DeviceContact
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.dialogPeerId
import com.avenarius.app.ui.components.SelectionCircle
import com.avenarius.app.ui.screens.ChatAvatar
import com.avenarius.app.ui.screens.EmailVerificationCodeForm
import com.avenarius.app.ui.screens.ExistingPasswordCheckForm
import com.avenarius.app.ui.screens.MemberPickerList
import com.avenarius.app.ui.screens.NewPasswordFieldsForm
import com.avenarius.app.ui.screens.PasswordHintForm
import com.avenarius.app.ui.screens.PhotoPicker
import com.avenarius.app.ui.screens.chatAvatar
import com.avenarius.app.ui.screens.filterPickableContacts
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import com.avenarius.app.util.sanitizeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class SecondPassDeduplicationTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun jsonStorageHelpersRoundTripIgnoreUnknownKeysAndDeleteCorruptBlobs() {
        val storage = InMemoryStorage()
        assertNull(storage.readJsonBlobOrDelete<CachedSession>("missing_blob"))

        val session = CachedSession(userId = 77L, contacts = mapOf(1L to "Alice"))
        storage.writeJsonBlob("session_blob", session)
        assertEquals(session, storage.readJsonBlobOrDelete<CachedSession>("session_blob"))

        // Unknown fields from newer/older schema versions are ignored cleanly
        storage.writeBlob("forward_compat", """{"userId":88,"futureFlag":true}""")
        assertEquals(88L, storage.readJsonBlobOrDelete<CachedSession>("forward_compat")?.userId)

        // Corrupt JSON is deleted automatically so subsequent reads don't keep failing
        storage.writeBlob("corrupt_blob", "{not-valid-json")
        assertNull(storage.readJsonBlobOrDelete<CachedSession>("corrupt_blob"))
        assertNull(storage.readBlob("corrupt_blob"))

        // Long -> String map preferences
        assertEquals(emptyMap(), storage.readLongStringMap("map_key"))
        storage.writeLongStringMap("map_key", mapOf(10L to "draft A", 20L to "draft B"))
        assertEquals(mapOf(10L to "draft A", 20L to "draft B"), storage.readLongStringMap("map_key"))

        storage.putString("corrupt_map", "invalid")
        assertEquals(emptyMap(), storage.readLongStringMap("corrupt_map"))

        // Empty map removes the underlying key
        storage.writeLongStringMap("map_key", emptyMap())
        assertNull(storage.getString("map_key"))
    }

    @Test
    fun dialogPeerIdAndChatAvatarHandleDialogsSavedMessagesGroupsAndSignedOutState() {
        val myId = 100L
        val peerId = 42L
        val dialog = Chat(id = myId xor peerId, title = "Peer", lastMessageText = null, lastEventTime = 0L, isDialog = true)
        val saved = Chat(id = 0L, title = "Избранное", lastMessageText = null, lastEventTime = 0L, isDialog = true)
        val group =
            Chat(
                id = 999L,
                title = "Team",
                lastMessageText = null,
                lastEventTime = 0L,
                isDialog = false,
                avatarUrl = "https://example.org/group.png",
            )

        assertEquals(peerId, dialog.dialogPeerId(myId))
        assertEquals(peerId, dialog.dialogPeerId(myId, excludeSavedMessages = true))
        assertNull(dialog.dialogPeerId(-1L))

        assertEquals(myId, saved.dialogPeerId(myId, excludeSavedMessages = false))
        assertNull(saved.dialogPeerId(myId, excludeSavedMessages = true))

        assertNull(group.dialogPeerId(myId))
        assertNull(group.dialogPeerId(myId, excludeSavedMessages = true))

        val contacts = listOf(UserInfo(id = peerId, name = "Peer", avatarUrl = "https://example.org/contact.png"))
        val peers = mapOf(peerId to UserInfo(id = peerId, name = "Peer", avatarUrl = "https://example.org/peer.png"))

        assertEquals("https://example.org/contact.png", chatAvatar(dialog, myId, contacts, peers))
        assertEquals("https://example.org/peer.png", chatAvatar(dialog, myId, emptyList(), peers))
        assertEquals("https://example.org/group.png", chatAvatar(group, myId, contacts, peers))
    }

    @Test
    fun sanitizeFileNameStripsQuotesSlashesControlCharsAndFallsBackToFile() {
        assertEquals("report.pdf", sanitizeFileName("  \"report.pdf\"  "))
        assertEquals("folder_sub_archive.zip", sanitizeFileName("folder/sub\\archive.zip"))
        assertEquals("cleanname.txt", sanitizeFileName("clean\u0000\n\rname.txt"))
        assertEquals("file", sanitizeFileName("   \"   \"   "))
        assertEquals("file", sanitizeFileName("\u0000\u0007"))
    }

    @Test
    fun passwordMismatchAndOptionalHintTrackValidationAreSharedBetweenTwoFaAndRestore() =
        runTest(testDispatcher) {
            val storage = InMemoryStorage()
            val api = FakeMaxClient()
            val vm = AppViewModel(prefs = Prefs(storage), realClient = api, ioDispatcher = testDispatcher)

            // Restore password mismatch sets PASSWORD_MISMATCH_ERROR on root state
            vm.restoreSubmitPassword("secret1", "secret2")
            assertEquals(PASSWORD_MISMATCH_ERROR, vm.state.value.error)

            // 2FA password mismatch sets PASSWORD_MISMATCH_ERROR on twoFa flow notice
            vm._state.value = vm.state.value.copy(twoFa = TwoFaFlow(step = TwoFaStep.PASSWORD, enabled = false))
            vm.twoFaSubmitPassword("secret1", "secret2")
            assertEquals(
                PASSWORD_MISMATCH_ERROR,
                vm.state.value.twoFa
                    ?.notice,
            )

            // validateOptionalHintOnTrack skips blank hints and trims non-blank hints
            assertEquals(ValidatedHint(null), vm.validateOptionalHintOnTrack("track-1", "   "))
            assertTrue(api.restoreCalls.isEmpty())
            assertEquals(ValidatedHint("Pet name"), vm.validateOptionalHintOnTrack("track-1", "  Pet name  "))
            assertEquals(listOf("validateHint:Pet name"), api.restoreCalls)

            // Media viewer helpers format names and safely ignore missing/loading viewer
            vm.downloadCurrentMedia()
            vm.shareCurrentMedia()
            assertTrue(vm.suggestedMediaName(MediaViewer.Image("https://example.org/a.jpg")).endsWith(".jpg"))
            assertTrue(vm.suggestedMediaName(MediaViewer.Video("https://example.org/a.mp4")).endsWith(".mp4"))
        }

    @Test
    fun filterPickableContactsDeduplicatesServerNamesAndBookPhones() {
        val server =
            listOf(
                UserInfo(id = 1L, name = "Alice Carter"),
                UserInfo(id = 2L, name = "Boris Stone"),
            )
        val device =
            listOf(
                // Case-insensitive duplicate of server contact -> excluded
                DeviceContact(name = "alice carter", phone = "+10000000001"),
                // Duplicate phone numbers in device address book -> first kept
                DeviceContact(name = "Clara West", phone = "+10000000002"),
                DeviceContact(name = "Clara Duplicate", phone = "+10000000002"),
                DeviceContact(name = "Daniel Park", phone = "+10000000003"),
            )

        val all = filterPickableContacts(server, device, "")
        assertEquals(listOf(1L, 2L), all.serverContacts.map { it.id })
        assertEquals(listOf("Clara West", "Daniel Park"), all.bookContacts.map { it.name })

        val claraOnly = filterPickableContacts(server, device, "  clara ")
        assertTrue(claraOnly.serverContacts.isEmpty())
        assertEquals(listOf("Clara West"), claraOnly.bookContacts.map { it.name })

        val none = filterPickableContacts(server, device, "nonexistent")
        assertTrue(none.isEmpty)
    }

    @Test
    fun passwordFormStepsValidateAndSubmitAcrossAllSharedWizards() =
        runSupportedComposeUiTest {
            var submittedPair: Pair<String, String>? = null
            var submittedHint: String? = null
            var submittedCode: String? = null
            var submittedCheck: String? = null
            var step by mutableStateOf(0)

            setContent {
                AvenariusTheme(dark = false, accent = Accent.VIOLET, fontScale = 1f, uiScale = 1f) {
                    Column {
                        when (step) {
                            0 ->
                                NewPasswordFieldsForm(
                                    heading = "Придумайте пароль",
                                    headingStyle = MaterialTheme.typography.headlineSmall,
                                    busy = false,
                                    error = null,
                                    onSubmit = { p, r -> submittedPair = p to r },
                                )
                            1 ->
                                PasswordHintForm(
                                    headingStyle = MaterialTheme.typography.headlineSmall,
                                    blankButtonLabel = "Пропустить",
                                    filledButtonLabel = "Сохранить",
                                    busy = false,
                                    error = null,
                                    onSubmit = { submittedHint = it },
                                )
                            2 ->
                                EmailVerificationCodeForm(
                                    email = "user@example.org",
                                    headingStyle = MaterialTheme.typography.titleMedium,
                                    busy = false,
                                    error = null,
                                    maxLength = 4,
                                    onSubmit = { submittedCode = it },
                                )
                            else ->
                                ExistingPasswordCheckForm(
                                    hint = "Любимый цвет",
                                    submitLabel = "Подтвердить",
                                    busy = false,
                                    error = null,
                                    onSubmit = { submittedCheck = it },
                                )
                        }
                    }
                }
            }

            // Step 0: NewPasswordFieldsForm
            onNodeWithText("Продолжить").assertIsNotEnabled()
            onNodeWithText("Пароль").performTextInput("pass123")
            onNodeWithText("Продолжить").assertIsNotEnabled()
            onNodeWithText("Повторите пароль").performTextInput("pass123")
            onNodeWithText("Продолжить").assertIsEnabled().performClick()
            assertEquals("pass123" to "pass123", submittedPair)

            // Step 1: PasswordHintForm
            step = 1
            onNodeWithText("Пропустить").assertIsDisplayed()
            onNodeWithText("Введите подсказку").performTextInput("Синий")
            onNodeWithText("Сохранить").assertIsDisplayed().performClick()
            assertEquals("Синий", submittedHint)

            // Step 2: EmailVerificationCodeForm (filters symbols and enforces maxLength = 4)
            step = 2
            onNodeWithText("Проверьте почту user@example.org").assertIsDisplayed()
            onNodeWithText("Продолжить").assertIsNotEnabled()
            onNodeWithText("Код").performTextInput("12-ab-99")
            onNodeWithText("Продолжить").assertIsEnabled().performClick()
            assertEquals("12ab", submittedCode)

            // Step 3: ExistingPasswordCheckForm
            step = 3
            onNodeWithText("Подсказка: Любимый цвет").assertIsDisplayed()
            onNodeWithText("Подтвердить").assertIsNotEnabled()
            onNodeWithText("Пароль").performTextInput("currentPass")
            onNodeWithText("Подтвердить").assertIsEnabled().performClick()
            assertEquals("currentPass", submittedCheck)
        }

    @Test
    fun memberPickerListPhotoPickerSelectionCircleAndChatAvatarRenderAndInteract() =
        runSupportedComposeUiTest {
            var selectedIds by mutableStateOf(setOf<Long>())
            var selectedPhones by mutableStateOf(setOf<String>())
            var photoPickClicks = 0

            val contacts = listOf(UserInfo(id = 10L, name = "Elena Frost"))
            val book = listOf(DeviceContact(name = "Mark Weber", phone = "+10000000099"))

            setContent {
                AvenariusTheme(dark = false, accent = Accent.VIOLET, fontScale = 1f, uiScale = 1f) {
                    Column {
                        PhotoPicker(
                            picked = null,
                            currentUrl = null,
                            name = "Группа",
                            size = 48.dp,
                            onPick = { photoPickClicks++ },
                        )
                        PhotoPicker(
                            picked = null,
                            currentUrl = null,
                            name = "Профиль",
                            size = 48.dp,
                            onPick = { photoPickClicks++ },
                            showInitialsFallback = true,
                        )
                        SelectionCircle(checked = true, checkedContentDescription = "Отмечено")
                        ChatAvatar(isSavedMessages = true, title = "Избранное", avatarUrl = null, size = 40.dp)
                        ChatAvatar(isSavedMessages = false, title = "Чат", avatarUrl = null, size = 40.dp)
                        MemberPickerList(
                            contacts = contacts,
                            deviceContacts = book,
                            selectedIds = selectedIds,
                            selectedPhones = selectedPhones,
                            searchPlaceholder = "Поиск участников",
                            maxListHeight = 240.dp,
                            onToggleId = { id, on -> selectedIds = if (on) selectedIds + id else selectedIds - id },
                            onTogglePhone = { p, on -> selectedPhones = if (on) selectedPhones + p else selectedPhones - p },
                            showEmptyText = true,
                        )
                    }
                }
            }

            onNodeWithContentDescription("Добавить фото").performClick()
            assertEquals(1, photoPickClicks)
            onNodeWithContentDescription("Отмечено").assertIsDisplayed()

            onNodeWithText("Elena Frost").assertIsDisplayed().performClick()
            assertEquals(setOf(10L), selectedIds)

            onNodeWithText("Mark Weber").assertIsDisplayed().performClick()
            assertEquals(setOf("+10000000099"), selectedPhones)

            onNodeWithText("Поиск участников").performTextInput("zzz")
            onNodeWithText("Ничего не найдено").assertIsDisplayed()

            onNodeWithText("zzz").performTextClearance()
            assertNotNull(onNodeWithText("Elena Frost").assertIsDisplayed())
        }
}
