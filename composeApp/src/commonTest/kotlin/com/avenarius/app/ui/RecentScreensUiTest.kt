package com.avenarius.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.avenarius.app.data.SparseCellList
import com.avenarius.app.data.SpreadsheetMatch
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.ContactCard
import com.avenarius.app.model.Message
import com.avenarius.app.model.ReplyInfo
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.MessageHit
import com.avenarius.app.net.Presence
import com.avenarius.app.ui.screens.ChatScreen
import com.avenarius.app.ui.screens.ContactsTab
import com.avenarius.app.ui.screens.FolderEditorSheet
import com.avenarius.app.ui.screens.GroupScreen
import com.avenarius.app.ui.screens.MainScreen
import com.avenarius.app.ui.screens.SharePickScreen
import com.avenarius.app.ui.screens.SpreadsheetSheet
import com.avenarius.app.ui.screens.UserScreen
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class UiSparseRow(
    override val size: Int,
    override val populatedCells: Map<Int, String>,
) : AbstractList<String>(),
    SparseCellList,
    RandomAccess {
    override fun get(index: Int): String {
        if (index !in indices) throw IndexOutOfBoundsException("Index $index, size $size")
        return populatedCells[index].orEmpty()
    }
}

private val NoopUriHandler =
    object : UriHandler {
        override fun openUri(uri: String) = Unit
    }

@OptIn(ExperimentalTestApi::class)
class RecentScreensUiTest {
    @BeforeTest
    fun setUp() = ensureBuildFingerprint()

    @Test
    fun contactsTabAlphabeticalBucketsStatusesAndSearchFilter(): Unit =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val contacts =
                listOf(
                    UserInfo(202L, "Борис Волков", description = "Инженер"),
                    UserInfo(204L, "*** ???"),
                    UserInfo(201L, "Алиса Смирнова"),
                    UserInfo(203L, "Антон Орлов"),
                )
            api.contactsList = contacts
            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("contacts-tab-vm", vm) }
            try {
                val state =
                    AppState(
                        screen = Screen.CHATS,
                        tab = Tab.CONTACTS,
                        account = api.account,
                        contacts = contacts.associate { it.id to it.name },
                        contactsList = contacts,
                        onlineUsers = setOf(201L),
                        presence = mapOf(203L to Presence(203L, online = false, status = 2)),
                    )
                setContent {
                    CompositionLocalProvider(LocalUriHandler provides NoopUriHandler) {
                        AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                            MainScreen(state = state, vm = vm)
                        }
                    }
                }

                assertEquals(1, onAllNodesWithText("А").fetchSemanticsNodes().size)
                onNodeWithText("Б").assertIsDisplayed()
                onNodeWithText("#").assertIsDisplayed()
                onNodeWithText("в сети").assertIsDisplayed()
                onNodeWithText("был(а) недавно").assertIsDisplayed()
                onNodeWithText("Инженер").assertIsDisplayed()

                val searchBox = onNode(hasSetTextAction())
                searchBox.performTextInput("Борис")
                onNodeWithText("Борис Волков").assertIsDisplayed()
                assertEquals(0, onAllNodesWithText("Алиса Смирнова").fetchSemanticsNodes().size)

                searchBox.performTextClearance()
                searchBox.performTextInput("НесуществующийКонтакт")
                onNodeWithText("Никого не нашлось").assertIsDisplayed()
            } finally {
                store.clear()
            }
        }

    @Test
    fun chatsTabSearchSectionsAndFolderEditorSetSelection(): Unit =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val dialogId = api.dialogChatId(100L, 200L)
            val aliceChat = Chat(dialogId, "Алиса Иванова", "Привет", 1_700_000_000_000L, isDialog = true)
            val hitMsg =
                Message(
                    id = "mh-1",
                    cid = null,
                    chatId = dialogId,
                    senderId = 200L,
                    text = "Первая строка\nАлиса вторая строка",
                    time = 1_700_000_000_500L,
                )
            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("chats-search-vm", vm) }
            try {
                var showFolderEditor by mutableStateOf(false)
                var savedFolder by mutableStateOf<Pair<String, List<Long>>?>(null)
                val state =
                    AppState(
                        screen = Screen.CHATS,
                        tab = Tab.CHATS,
                        account = api.account,
                        chats = listOf(aliceChat),
                        contacts = mapOf(200L to "Алиса Иванова"),
                        contactsList = listOf(UserInfo(200L, "Алиса Иванова")),
                        searchResults =
                            listOf(
                                // Already present in visibleChats -> filtered out of extraResults
                                SearchResult(dialogId, "Алиса Иванова", null, isDialog = true),
                                SearchResult(909L, "Алиса Канал", null, isDialog = false, subtitle = "@alice_news"),
                            ),
                        messageHits = listOf(MessageHit(hitMsg, aliceChat)),
                    )

                val editorChats =
                    listOf(
                        Chat(10L, "Разработка", null, 100L),
                        Chat(20L, "Дизайн", null, 200L),
                        Chat(30L, "Маркетинг", null, 300L),
                    )

                setContent {
                    CompositionLocalProvider(LocalUriHandler provides NoopUriHandler) {
                        AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                            if (!showFolderEditor) {
                                MainScreen(state = state, vm = vm)
                            } else {
                                FolderEditorSheet(
                                    folder = ChatFolder(id = "f-work", title = "Работа", include = listOf(10L)),
                                    chats = editorChats,
                                    avatarOf = { null },
                                    onSave = { title, ids -> savedFolder = title to ids },
                                    onDelete = {},
                                    onDismiss = {},
                                )
                            }
                        }
                    }
                }

                onNodeWithText("Поиск").performClick()
                onNode(hasSetTextAction()).performTextInput("Алиса")
                onNodeWithText("Глобальный поиск").assertIsDisplayed()
                onNodeWithText("Алиса Канал").assertIsDisplayed()
                onNodeWithText("Сообщения").assertIsDisplayed()
                // Multiline hit preview flattened to single line
                onNodeWithText("Первая строка Алиса вторая строка").assertIsDisplayed()
                // Alice appears once in visibleChats and once as header of the message hit, NOT duplicated in extraResults
                assertEquals(2, onAllNodesWithText("Алиса Иванова").fetchSemanticsNodes().size)

                // Switch to FolderEditorSheet to test Set-backed selection toggle and chat filter
                showFolderEditor = true
                waitForIdle()
                onNodeWithText("Чаты: 1 · поиск").assertIsDisplayed()
                onNodeWithText("Разработка").performClick() // remove 10L -> 0 selected
                onNodeWithText("Чаты: 0 · поиск").assertIsDisplayed()

                val filterField = onAllNodes(hasSetTextAction()).onLast()
                filterField.performTextInput("Диз")
                onNodeWithText("Дизайн").performClick() // add 20L -> 1 selected
                assertEquals(0, onAllNodesWithText("Маркетинг").fetchSemanticsNodes().size)

                onNodeWithText("Сохранить").performClick()
                assertEquals("Работа" to listOf(20L), savedFolder)
            } finally {
                store.clear()
            }
        }

    @Test
    fun chatScreenConsecutiveMessagesContactCardAndSpreadsheetSparseMatch(): Unit =
        runSupportedComposeUiTest {
            val chat = Chat(700L, "Рабочий чат", "Контакт", 1_700_000_020_000L, isDialog = false)
            val baseTime = 1_700_000_000_000L
            val messages =
                listOf(
                    Message(
                        id = "m-1",
                        cid = null,
                        chatId = 700L,
                        senderId = 200L,
                        text = "Первое сообщение дня",
                        time = baseTime,
                    ),
                    // Same day & unreadAtOpen = 0 -> exercises direct RenderMessageBody branch without outer Column
                    Message(
                        id = "m-2",
                        cid = null,
                        chatId = 700L,
                        senderId = 200L,
                        text = "",
                        time = baseTime + 10_000L,
                        replyTo = ReplyInfo(senderId = 200L, text = "Первое сообщение дня", messageId = "m-1"),
                        contact = ContactCard(userId = 301L, name = "Олег Новиков", phone = "+79990001122"),
                    ),
                    Message(
                        id = "m-3",
                        cid = null,
                        chatId = 700L,
                        senderId = 200L,
                        text = "",
                        time = baseTime + 20_000L,
                        contact = ContactCard(userId = 0L, name = "Курьер Склад", phone = "+79995554433"),
                    ),
                    Message(
                        id = "m-4",
                        cid = null,
                        chatId = 700L,
                        senderId = 200L,
                        text = "",
                        time = baseTime + 30_000L,
                        // Signed-in user's own card -> never offers "В контакты"
                        contact = ContactCard(userId = 100L, name = "Иван Петров", phone = "+79991110000"),
                    ),
                )

            var currentContacts by mutableStateOf(emptySet<Long>())
            var showSpreadsheet by mutableStateOf(false)
            val addedUsers = mutableListOf<Triple<Long, String, String>>()
            val addedByPhone = mutableListOf<Triple<String, String, String>>()
            val insertedDrafts = mutableListOf<String>()

            val sparseHeaders = UiSparseRow(60, mapOf(0 to "ФИО", 50 to "Статус"))
            val sparseValues = UiSparseRow(60, mapOf(0 to "Иванов И.И.", 50 to "VIP-50"))
            val sparseMatch =
                SpreadsheetMatch(
                    sheetName = "Клиенты",
                    rowNumber = 2,
                    headers = sparseHeaders,
                    cells = sparseValues,
                )

            setContent {
                CompositionLocalProvider(LocalUriHandler provides NoopUriHandler) {
                    AvenariusTheme(dark = false, accent = Accent.TEAL, uiScale = 1f, fontScale = 1f) {
                        if (!showSpreadsheet) {
                            ChatScreen(
                                chat = chat,
                                messages = messages,
                                myId = 100L,
                                contacts = mapOf(200L to "Алиса"),
                                senderAvatars = emptyMap(),
                                unreadAtOpen = 0,
                                busy = false,
                                error = null,
                                loadingOlder = false,
                                replyingTo = null,
                                sendingAttachment = false,
                                stagedMedia = emptyList(),
                                initialDraft = "",
                                onLoadOlder = {},
                                onBack = {},
                                onStartCall = { _, _ -> },
                                onToggleMute = {},
                                onDraftChange = {},
                                onSend = { _, _ -> },
                                onSendMedia = { _, _ -> },
                                onStagedConsumed = {},
                                onMediaClick = { _, _ -> },
                                onOpenUser = {},
                                onReact = { _, _ -> },
                                onReply = {},
                                onForward = {},
                                onEditMessage = { _, _ -> },
                                onRetrySend = {},
                                onDiscardSend = {},
                                onLinkClick = { false },
                                onSendVoice = {},
                                onSendVideoNote = {},
                                onVoiceClick = {},
                                onVoiceSeek = {},
                                playingVoice = null,
                                onVideoNoteClick = {},
                                playingVideoNote = null,
                                onFileClick = { _, _ -> },
                                downloadedFiles = emptySet(),
                                downloadingFiles = emptyMap(),
                                onCancelReply = {},
                                onDeleteChat = {},
                                onLeaveGroup = {},
                                onOpenGroup = {},
                                contactIds = currentContacts,
                                onAddContact = { user, first, last -> addedUsers += Triple(user.id, first, last) },
                                onAddContactByPhone = { phone, first, last -> addedByPhone += Triple(phone, first, last) },
                            )
                        } else {
                            SpreadsheetSheet(
                                spreadsheetUrl = "https://docs.google.com/spreadsheets/d/demo/edit",
                                spreadsheet = null,
                                loading = false,
                                error = null,
                                needsAuth = false,
                                showUrlEditorByDefault = false,
                                contextMatches = listOf(sparseMatch),
                                onSaveUrl = {},
                                onRefresh = {},
                                onInsertToDraft = { insertedDrafts += it },
                                onDismiss = {},
                            )
                        }
                    }
                }
            }

            // m-2 (301L) and m-3 (0L with phone) show "В контакты"; m-4 (myId = 100L) does not.
            assertEquals(2, onAllNodesWithText("В контакты").fetchSemanticsNodes().size)
            onAllNodesWithText("В контакты").onFirst().performClick()
            onNodeWithText("Добавить контакт").assertIsDisplayed()
            onNodeWithText("Добавить").performClick()
            assertTrue(addedUsers.any { it.first == 301L })

            // Once 301L is added to contactIds, only the phone-only card (m-3) still offers "В контакты".
            currentContacts = setOf(301L)
            waitForIdle()
            assertEquals(1, onAllNodesWithText("В контакты").fetchSemanticsNodes().size)
            onNodeWithText("В контакты").performClick()
            onNodeWithText("Добавить").performClick()
            assertEquals(listOf(Triple("+79995554433", "Курьер", "Склад")), addedByPhone)

            // Switch to SpreadsheetSheet to verify sparse match rendering & draft insertion
            showSpreadsheet = true
            waitForIdle()
            onNodeWithText("Клиенты · строка #2").assertIsDisplayed()
            onNodeWithText("ФИО: Иванов И.И.").assertIsDisplayed()
            onNodeWithText("Статус: VIP-50").assertIsDisplayed()
            onNodeWithText("В черновик").performClick()
            assertEquals(listOf("ФИО: Иванов И.И. · Статус: VIP-50"), insertedDrafts)
        }

    @Test
    fun sharePickUserContactMembershipAndGroupAdminFiltering(): Unit =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("aux-screens-vm", vm) }
            try {
                var stage by mutableStateOf(0)
                val maria = UserInfo(305L, "Мария Соколова")
                var userState by mutableStateOf(
                    AppState(
                        screen = Screen.USER,
                        account = api.account,
                        viewingUser = maria,
                        // Present in contactsList, but NOT in state.contacts map yet -> should offer "В контакты"
                        contacts = emptyMap(),
                        contactsList = listOf(maria),
                    ),
                )
                val group =
                    Chat(
                        id = 880L,
                        title = "Админская группа",
                        lastMessageText = null,
                        lastEventTime = 1_000L,
                        isDialog = false,
                        ownerId = 999L,
                        adminIds = setOf(100L),
                        memberIds = setOf(100L, 200L),
                        participantsCount = 2,
                        canAddMembers = true,
                    )
                val groupContacts =
                    listOf(
                        UserInfo(100L, "Иван Петров"),
                        UserInfo(200L, "Уже В Группе"),
                        UserInfo(300L, "Новый Участник"),
                    )
                val groupState =
                    AppState(
                        screen = Screen.GROUP,
                        account = api.account,
                        viewingGroup = group,
                        contacts = groupContacts.associate { it.id to it.name },
                        contactsList = groupContacts,
                        groupMemberList = groupContacts.take(2),
                    )

                setContent {
                    CompositionLocalProvider(LocalUriHandler provides NoopUriHandler) {
                        AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                            Box(Modifier.width(360.dp)) {
                                when (stage) {
                                    0 ->
                                        SharePickScreen(
                                            chats =
                                                listOf(
                                                    Chat(1L, "Отдел продаж", "Строка 1\nСтрока 2", 100L),
                                                    Chat(2L, "Техподдержка", "Тикет #42", 200L),
                                                ),
                                            contacts = emptyList(),
                                            myId = 100L,
                                            count = 2,
                                            onPick = {},
                                            onCancel = {},
                                        )
                                    1 -> UserScreen(state = userState, vm = vm)
                                    else -> GroupScreen(state = groupState, vm = vm)
                                }
                            }
                        }
                    }
                }

                // Stage 0: SharePickScreen newline flattening & search filtering
                onNodeWithText("Строка 1 Строка 2").assertIsDisplayed()
                onNode(hasSetTextAction()).performTextInput("Тех")
                onNodeWithText("Техподдержка").assertIsDisplayed()
                assertEquals(0, onAllNodesWithText("Отдел продаж").fetchSemanticsNodes().size)

                // Stage 1: UserScreen uses `user.id in state.contacts`
                stage = 1
                waitForIdle()
                onNodeWithText("В контакты").assertIsDisplayed()
                userState = userState.copy(contacts = mapOf(305L to "Мария Соколова"))
                waitForIdle()
                assertEquals(0, onAllNodesWithText("В контакты").fetchSemanticsNodes().size)

                // Stage 2: GroupScreen manager role via adminIdSet + AddMembersDialog filtering
                stage = 2
                waitForIdle()
                onNodeWithText("Добавить").performClick()
                onNodeWithText("Новый Участник").assertIsDisplayed()
                // Existing member (200L) appears once in background member list, NOT in AddMembersDialog
                assertEquals(1, onAllNodesWithText("Уже В Группе").fetchSemanticsNodes().size)
                onNodeWithText("Отмена").performClick()
                waitForIdle()

                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Изменить").assertIsDisplayed()
            } finally {
                store.clear()
            }
        }

    @Test
    fun contactsTabDisplaysDistrictBadgesAndFiltersByDistrictQuery() =
        runSupportedComposeUiTest {
            val contacts =
                listOf(
                    UserInfo(10L, "Анна Смирнова"),
                    UserInfo(20L, "Павел Кузнецов"),
                    UserInfo(30L, "Личный Контакт"),
                )
            val districts =
                mapOf(
                    10L to "Выборгский",
                    20L to "Всеволожский",
                )

            setContent {
                AvenariusTheme(dark = true, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    Box(Modifier.width(360.dp)) {
                        ContactsTab(
                            contacts = contacts,
                            online = setOf(10L),
                            presence = emptyMap(),
                            onOpenUser = {},
                            userDistricts = districts,
                        )
                    }
                }
            }

            onNodeWithText("Анна Смирнова").assertIsDisplayed()
            onNodeWithText("Выборгский").assertIsDisplayed()
            onNodeWithText("Всеволожский").assertIsDisplayed()
            onNodeWithText("Личный Контакт").assertIsDisplayed()

            onNode(hasSetTextAction()).performTextInput("Всеволож")
            waitForIdle()
            onNodeWithText("Павел Кузнецов").assertIsDisplayed()
            onNodeWithText("Всеволожский").assertIsDisplayed()
            assertEquals(0, onAllNodesWithText("Анна Смирнова").fetchSemanticsNodes().size)
            assertEquals(0, onAllNodesWithText("Личный Контакт").fetchSemanticsNodes().size)
        }
}
