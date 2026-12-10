package com.avenarius.app.ui

import androidx.lifecycle.ViewModelStore
import com.avenarius.app.model.Account
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.Message
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.FoldersUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelOrderingAndMergeTest {
    private class ScriptableOrderApi : UiFakeMaxApi() {
        override val incoming = MutableSharedFlow<Message>(extraBufferCapacity = 16)
        var historyPage: List<Message> = emptyList()
        var deleteFailure: Throwable? = null
        var clearFailure: Throwable? = null
        var foldersUpdate: FoldersUpdate? = null
        var folderFailure: Throwable? = null
        var userById: Map<Long, UserInfo> = emptyMap()

        override suspend fun fetchHistory(
            chatId: Long,
            fromTime: Long,
            count: Int,
        ): List<Message> = historyPage.filter { it.time <= fromTime }.takeLast(count)

        override suspend fun deleteMessages(
            chatId: Long,
            messageIds: List<String>,
            forAll: Boolean,
        ) {
            deleteFailure?.let { throw it }
        }

        override suspend fun clearHistory(
            chatId: Long,
            lastEventTime: Long,
        ) {
            clearFailure?.let { throw it }
        }

        override suspend fun getFolders(): FoldersUpdate? = foldersUpdate

        override suspend fun reorderFolders(order: List<String>) {
            folderFailure?.let { throw it }
        }

        override suspend fun fetchUser(userId: Long): UserInfo? = userById[userId]
    }

    private val vmStore = ViewModelStore()
    private var vmSeq = 0

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        vmStore.clear()
        Dispatchers.resetMain()
    }

    private fun createVm(api: ScriptableOrderApi): AppViewModel =
        silentVm(api, signedIn = true).also { vmStore.put("order-vm-${++vmSeq}", it) }

    @Test
    fun incomingMessagesMaintainStableChatOrderAndInsertUnknownChatsInSortedSlot() {
        val api =
            ScriptableOrderApi().apply {
                account = Account(100L, "Иван", "Петров")
                contactsList = listOf(UserInfo(250L, "Пётр"))
                chats =
                    listOf(
                        Chat(id = 10L, title = "Топ", lastMessageText = "a", lastEventTime = 500L, lastMessageTime = 500L),
                        Chat(id = 20L, title = "Ничья-1", lastMessageText = "b", lastEventTime = 300L, lastMessageTime = 300L),
                        Chat(id = 30L, title = "Ничья-2", lastMessageText = "c", lastEventTime = 300L, lastMessageTime = 300L),
                        Chat(id = 40L, title = "Низ", lastMessageText = "d", lastEventTime = 100L, lastMessageTime = 100L),
                    )
            }
        val vm = createVm(api)

        // 1) In-place update at identical lastEventTime preserves tie order (20L stays ahead of 30L)
        api.incoming.tryEmit(Message("m-tie", null, 30L, 200L, "новое в ничьей", 300L))
        assertEquals(
            listOf(10L, 20L, 30L, 40L),
            vm.state.value.chats
                .map { it.id },
        )
        assertEquals(
            "новое в ничьей",
            vm.state.value.chats
                .first { it.id == 30L }
                .lastMessageText,
        )
        assertEquals(
            1,
            vm.state.value.chats
                .first { it.id == 30L }
                .unreadCount,
        )

        // 2) Older message (msg.time < lastMessageTime) leaves preview and position untouched while bumping unread
        api.incoming.tryEmit(Message("m-old", null, 30L, 200L, "опоздавшее", 200L))
        assertEquals(
            listOf(10L, 20L, 30L, 40L),
            vm.state.value.chats
                .map { it.id },
        )
        assertEquals(
            "новое в ничьей",
            vm.state.value.chats
                .first { it.id == 30L }
                .lastMessageText,
        )
        assertEquals(
            2,
            vm.state.value.chats
                .first { it.id == 30L }
                .unreadCount,
        )

        // 3) Moving 40L up to timestamp 300L places it after existing 300L rows (stable sort order)
        api.incoming.tryEmit(Message("m-up-tie", null, 40L, 200L, "догнал", 300L))
        assertEquals(
            listOf(10L, 20L, 30L, 40L),
            vm.state.value.chats
                .map { it.id },
        )

        // 4) Moving 40L to 600L promotes it to index 0
        api.incoming.tryEmit(Message("m-top", null, 40L, 200L, "лидер", 600L))
        assertEquals(
            listOf(40L, 10L, 20L, 30L),
            vm.state.value.chats
                .map { it.id },
        )

        // 5) Revived unknown 1:1 dialog & unknown group insert directly at their timestamp slots
        val revivedDialogId = 100L xor 250L
        api.incoming.tryEmit(Message("m-revived", null, revivedDialogId, 250L, "снова тут", 400L))
        api.incoming.tryEmit(Message("m-group", null, -900L, 100L, "мой эхо", 450L))
        assertEquals(
            listOf(40L, 10L, -900L, revivedDialogId, 20L, 30L),
            vm.state.value.chats
                .map { it.id },
        )
        assertEquals(
            "Пётр",
            vm.state.value.chats
                .first { it.id == revivedDialogId }
                .title,
        )
        assertEquals(
            0,
            vm.state.value.chats
                .first { it.id == -900L }
                .unreadCount,
        )

        // 6) Unsorted initial snapshot falls back to full descending sort on incoming message
        val unsortedApi =
            ScriptableOrderApi().apply {
                chats =
                    listOf(
                        Chat(id = 40L, title = "Низ", lastMessageText = "d", lastEventTime = 100L, lastMessageTime = 100L),
                        Chat(id = 10L, title = "Топ", lastMessageText = "a", lastEventTime = 500L, lastMessageTime = 500L),
                    )
            }
        val vmUnsorted = createVm(unsortedApi)
        unsortedApi.incoming.tryEmit(Message("m-fix", null, 40L, 200L, "апдейт", 250L))
        assertEquals(
            listOf(10L, 40L),
            vmUnsorted.state.value.chats
                .map { it.id },
        )
    }

    @Test
    fun visibleMessagesOlderPagingAndRevertMergesPreserveOrderAndDeduplicate() {
        val chat = Chat(id = 77L, title = "Чат", lastMessageText = null, lastEventTime = 300L)

        // 1) AppState.visibleMessages merges unsorted server and pending lists stably by timestamp
        val directState =
            AppState(
                currentChat = chat,
                messages =
                    listOf(
                        Message("s3", null, 77L, 200L, "три", 300L),
                        Message("s1", null, 77L, 200L, "один", 100L),
                    ),
                pendingSends =
                    mapOf(
                        77L to
                            listOf(
                                Message(null, 250L, 77L, 100L, "пендинг-2", 250L),
                                Message(null, 100L, 77L, 100L, "пендинг-1", 100L),
                            ),
                    ),
            )
        assertEquals(
            listOf("один", "пендинг-1", "пендинг-2", "три"),
            directState.visibleMessages.map { it.text },
        )

        // 2) fetchOlderPage merges out-of-order older history, skips duplicate IDs, and tracks noMoreOlder
        val m200 = Message("m200", null, 77L, 200L, "двести", 200L)
        val m300 = Message("m300", null, 77L, 200L, "триста", 300L)
        val api =
            ScriptableOrderApi().apply {
                chats = listOf(chat)
                historyPage = listOf(m200, m300)
            }
        val vm = createVm(api)
        vm.openChat(chat)
        assertEquals(
            listOf("m200", "m300"),
            vm.state.value.messages
                .map { it.id },
        )

        val m150 = Message("m150", null, 77L, 200L, "сто пятьдесят", 150L)
        val m100 = Message("m100", null, 77L, 200L, "сто", 100L)
        api.historyPage = listOf(m150, m100, m300.copy(time = 120L), m200, m300)
        vm.loadOlder()
        assertEquals(
            listOf("m100", "m150", "m200", "m300"),
            vm.state.value.messages
                .map { it.id },
        )
        assertFalse(vm.state.value.noMoreOlder)

        // Page with older timestamps whose IDs are already present keeps noMoreOlder = false
        api.historyPage = listOf(m200.copy(time = 50L), m100)
        vm.loadOlder()
        assertEquals(
            listOf("m100", "m150", "m200", "m300"),
            vm.state.value.messages
                .map { it.id },
        )
        assertFalse(vm.state.value.noMoreOlder)

        // Page with nothing older than m100 (100L) marks noMoreOlder = true
        api.historyPage = listOf(m100)
        vm.loadOlder()
        assertTrue(vm.state.value.noMoreOlder)

        // 3) Refused deleteMessages restores deleted items in sorted order without duplicates
        api.deleteFailure = RuntimeException("delete.denied")
        vm.deleteMessages(listOf(m150, m300), forAll = false)
        assertEquals(
            listOf("m100", "m150", "m200", "m300"),
            vm.state.value.messages
                .map { it.id },
        )
        assertEquals("delete.denied", vm.state.value.notice)
        api.deleteFailure = null

        // 4) Refused clearHistory restores previous messages merged cleanly
        api.clearFailure = RuntimeException("clear.denied")
        vm.clearHistory(chat)
        assertEquals(
            listOf("m100", "m150", "m200", "m300"),
            vm.state.value.messages
                .map { it.id },
        )
        assertEquals("clear.denied", vm.state.value.notice)
        api.clearFailure = null
    }

    @Test
    fun refusedMoveFolderRestoresOrderAndSearchRanksExistingDialogsFirst() {
        val fAll = ChatFolder(id = ChatFolder.ALL_ID, title = "Все")
        val fWork = ChatFolder(id = "work", title = "Работа", include = listOf(1L))
        val fNews = ChatFolder(id = "news", title = "Новости", include = listOf(2L))
        val api =
            ScriptableOrderApi().apply {
                account = Account(100L, "Тест")
                foldersUpdate =
                    FoldersUpdate(
                        folders = listOf(fAll, fWork, fNews),
                        order = listOf(ChatFolder.ALL_ID, "work", "news"),
                    )
                contactsList =
                    listOf(
                        UserInfo(id = 201L, name = "Алексей БезЧата"),
                        UserInfo(id = 202L, name = "Алексей СЧатом"),
                    )
                chats =
                    listOf(
                        Chat(
                            id = dialogChatId(100L, 202L),
                            title = "Алексей СЧатом",
                            lastMessageText = "hi",
                            lastEventTime = 10L,
                        ),
                    )
                userById = mapOf(100L to UserInfo(id = 100L, name = "Тест", link = "https://max.ru/u/me"))
            }
        val vm = createVm(api)
        assertEquals(
            listOf(ChatFolder.ALL_ID, "work", "news"),
            vm.state.value.folders
                .map { it.id },
        )

        // Refused moveFolder reverts folder list and server folderOrder via positions map
        api.folderFailure = RuntimeException("reorder.denied")
        vm.moveFolder("news", by = -1)
        assertEquals(
            listOf(ChatFolder.ALL_ID, "work", "news"),
            vm.state.value.folders
                .map { it.id },
        )
        assertEquals(listOf(ChatFolder.ALL_ID, "work", "news"), vm.state.value.folderOrder)
        assertEquals("reorder.denied", vm.state.value.notice)

        // searchUsers partitions matching contacts so existing chats rank ahead of new dialogs
        vm.searchUsers("Алексей")
        val localDialogs =
            vm.state.value.searchResults
                .filter { it.isDialog }
        assertEquals(listOf("Алексей СЧатом", "Алексей БезЧата"), localDialogs.map { it.title })

        // ensureAccountLink populates blank account.link once, then short-circuits when already present
        assertNull(
            vm.state.value.account
                ?.link,
        )
        vm.ensureAccountLink()
        assertEquals(
            "https://max.ru/u/me",
            vm.state.value.account
                ?.link,
        )
        api.userById = mapOf(100L to UserInfo(id = 100L, name = "Тест", link = "https://max.ru/u/other"))
        vm.ensureAccountLink()
        assertEquals(
            "https://max.ru/u/me",
            vm.state.value.account
                ?.link,
        )
    }
}
