package com.avenarius.app.ui

import com.avenarius.app.data.SpreadsheetContactEntry
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.Poll
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerSet
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.FoldersUpdate
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.Presence
import com.avenarius.app.net.ReadMark
import com.avenarius.app.net.SessionInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelFeaturesTest : BaseAppViewModelTest() {
    // --- "who read this message" (issue #50) ---

    private val groupChat = Chat(id = 7, title = "Группа", lastMessageText = null, lastEventTime = 1, isDialog = false)

    @Test
    fun readMarkPushRecordsWhoRead() {
        val chat = groupChat.copy(readMarks = mapOf(200L to 500L))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        fake.emitReadMark(ReadMark(chatId = 7, userId = 300, mark = 900))

        // Both readers are remembered — the old code kept only the highest mark.
        assertEquals(
            mapOf(200L to 500L, 300L to 900L),
            vm.state.value.currentChat
                ?.readMarks,
        )
    }

    @Test
    fun readMarkNeverMovesBackwards() {
        val chat = groupChat.copy(readMarks = mapOf(200L to 900L))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        // A late/duplicate push with an older mark must not un-read anything.
        fake.emitReadMark(ReadMark(chatId = 7, userId = 200, mark = 400))

        assertEquals(
            mapOf(200L to 900L),
            vm.state.value.currentChat
                ?.readMarks,
        )
    }

    @Test
    fun openReadByRefreshesMarksFromServer() {
        val chat = groupChat.copy(readMarks = mapOf(200L to 500L))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.readMarksToReturn = mapOf(200L to 500L, 300L to 900L)
        val message = Message(id = "m1", cid = 1, chatId = 7, senderId = 100, text = "привет", time = 700)

        vm.openReadBy(message)

        assertEquals("m1", vm.state.value.readingMessageId)
        assertEquals(listOf(7L), fake.readMarksRequested)
        // The fresh reply is merged in, so the newer reader appears.
        assertEquals(mapOf(200L to 500L, 300L to 900L), vm.state.value.readMarks)
        assertFalse(vm.state.value.readMarksLoading)
    }

    @Test
    fun closeReadByClearsTheSheet() {
        val vm = loggedIn(listOf(groupChat))
        vm.openChat(groupChat)
        vm.openReadBy(Message(id = "m1", cid = 1, chatId = 7, senderId = 100, text = "x", time = 700))

        vm.closeReadBy()

        assertNull(vm.state.value.readingMessageId)
        assertTrue(
            vm.state.value.readMarks
                .isEmpty(),
        )
    }

    @Test
    fun openReadBySurvivesAFailingRefresh() {
        val chat = groupChat.copy(readMarks = mapOf(200L to 500L))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // Server refuses (e.g. unsupported opcode): the seeded marks must still show.
        fake.readMarksToReturn = emptyMap()

        vm.openReadBy(Message(id = "m1", cid = 1, chatId = 7, senderId = 100, text = "x", time = 700))

        assertEquals(mapOf(200L to 500L), vm.state.value.readMarks)
        assertFalse(vm.state.value.readMarksLoading)
    }

    @Test
    fun sendMessageAppendsServerEcho() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.sendMessage("  hello  ")

        assertEquals(listOf(42L to "hello"), fake.sentMessages)
        assertTrue(
            vm.state.value.messages
                .any { it.text == "hello" },
        )
    }

    @Test
    fun logoutClearsTokenAndReturnsToLogin() {
        val vm = loggedIn()
        vm.logout()
        assertEquals(Screen.LOGIN, vm.state.value.screen)
        assertNull(prefs.token)
        assertTrue(fake.disconnectCount > 0)
    }

    // --- Избранное, forwarding, bulk delete, settings, sessions ---

    private fun msg(
        id: String?,
        chatId: Long = 42,
        time: Long = 1,
    ) = Message(id = id, cid = null, chatId = chatId, senderId = 200, text = "t$id", time = time)

    @Test
    fun openSavedMessagesOpensTheExistingChatWithIdZero() {
        val saved = Chat(id = 0, title = "Мои заметки", lastMessageText = "x", lastEventTime = 5, isDialog = true)
        val vm = loggedIn(listOf(Chat(id = 42, title = "Аня", lastMessageText = null, lastEventTime = 1), saved))

        vm.openSavedMessages()

        assertEquals(Screen.CHAT, vm.state.value.screen)
        assertEquals(saved, vm.state.value.currentChat)
    }

    @Test
    fun openSavedMessagesSynthesisesTheDialogWhenThereIsNone() {
        val vm = loggedIn(listOf(Chat(id = 42, title = "Аня", lastMessageText = null, lastEventTime = 1)))

        vm.openSavedMessages()

        val chat = vm.state.value.currentChat
        assertEquals(Screen.CHAT, vm.state.value.screen)
        assertEquals(0L, chat?.id)
        assertEquals("Избранное", chat?.title)
        assertEquals(true, chat?.isDialog)
    }

    @Test
    fun startForwardSkipsUnsentMessagesAndKeepsTheRest() {
        val vm = loggedIn()

        vm.startForward(listOf(msg("a"), msg(null), msg("b")))

        assertEquals(
            listOf("a", "b"),
            vm.state.value.forwarding
                .map { it.id },
        )
        assertEquals(Screen.SHARE_PICK, vm.state.value.screen)
    }

    @Test
    fun startForwardOfOnlyUnsentMessagesDoesNothing() {
        val vm = loggedIn()

        vm.startForward(listOf(msg(null)))

        assertTrue(
            vm.state.value.forwarding
                .isEmpty(),
        )
        assertTrue(vm.state.value.screen != Screen.SHARE_PICK)
    }

    @Test
    fun pickShareTargetForwardsEveryMessageInTimeOrderAndClearsForwarding() {
        val target = Chat(id = 77, title = "Куда", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(target))
        // Picked out of order (multi-select can be tapped in any order).
        vm.startForward(listOf(msg("late", time = 30), msg("early", time = 10), msg("mid", time = 20)))

        vm.pickShareTarget(target)

        assertEquals(listOf("early", "mid", "late"), fake.forwarded.map { it.second })
        assertTrue(fake.forwarded.all { it.first == 77L && it.third == 42L })
        assertTrue(
            vm.state.value.forwarding
                .isEmpty(),
        )
        assertEquals(target, vm.state.value.currentChat)
        assertEquals(
            3,
            vm.state.value.messages
                .count { it.id?.startsWith("fwd-") == true },
        )
    }

    @Test
    fun deleteMessagesRemovesThemFromStateInOneRequest() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history = listOf(msg("a"), msg("b"), msg("c"))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.deleteMessages(listOf(msg("a"), msg("c")))

        assertEquals(
            listOf("b"),
            vm.state.value.messages
                .map { it.id },
        )
        assertEquals(listOf(Triple(42L, listOf("a", "c"), false)), fake.deletedMessages, "one MSG_DELETE for the lot")
    }

    @Test
    fun aRefusedDeleteBringsTheMessagesBackWithANotice() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history = listOf(msg("a", time = 1), msg("b", time = 2), msg("c", time = 3))
        fake.deleteFailure = RuntimeException("message.not.found")
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.deleteMessages(listOf(fake.history[0], fake.history[2]))

        assertEquals(
            listOf("a", "b", "c"),
            vm.state.value.messages
                .map { it.id },
        )
        assertEquals("message.not.found", vm.state.value.notice)
        assertEquals(1, fake.deletedMessages.size)
    }

    @Test
    fun sendOnEnterUpdatesStateAndPrefs() {
        val vm = loggedIn()
        assertFalse(vm.state.value.sendOnEnter)

        vm.setSendOnEnter(true)

        assertTrue(vm.state.value.sendOnEnter)
        assertTrue(prefs.sendOnEnter)
    }

    @Test
    fun quickReactionUpdatesStateAndPrefsAndCanBeTurnedOff() {
        val vm = loggedIn()

        vm.setQuickReaction("🔥")
        assertEquals("🔥", vm.state.value.quickReaction)
        assertEquals("🔥", prefs.quickReaction)

        vm.setQuickReaction(null)
        assertNull(vm.state.value.quickReaction)
        assertNull(prefs.quickReaction)
    }

    @Test
    fun savedInputPreferencesAreRestoredOnStart() {
        prefs.sendOnEnter = true
        prefs.quickReaction = "👍"

        val s = loggedIn().state.value

        assertTrue(s.sendOnEnter)
        assertEquals("👍", s.quickReaction)
    }

    @Test
    fun toggleMuteAlsoUpdatesTheOpenGroupPage() {
        val group = Chat(id = -5, title = "Группа", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(group))
        vm.openGroup(group)

        vm.toggleMute(group)

        assertTrue(
            vm.state.value.viewingGroup
                ?.muted == true,
        )
        assertTrue(
            vm.state.value.chats
                .single()
                .muted,
        )
        assertEquals(setOf(-5L), fake.mutedChats)

        vm.toggleMute(vm.state.value.viewingGroup!!)
        assertFalse(
            vm.state.value.viewingGroup
                ?.muted == true,
        )
    }

    @Test
    fun toggleMuteLeavesADifferentOpenGroupPageAlone() {
        val a = Chat(id = -5, title = "A", lastMessageText = null, lastEventTime = 1)
        val b = Chat(id = -6, title = "B", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(a, b))
        vm.openGroup(a)

        vm.toggleMute(b)

        assertFalse(
            vm.state.value.viewingGroup
                ?.muted == true,
        )
    }

    @Test
    fun loadSessionsPutsTheClientsListInState() {
        val list = listOf(SessionInfo("MAX Android", "Pixel", "Москва", 5, current = true))
        fake.sessionsToReturn = list
        val vm = loggedIn()
        assertNull(vm.state.value.sessions)

        vm.loadSessions()

        assertEquals(list, vm.state.value.sessions)
    }

    @Test
    fun loadSessionsFailureGivesAnEmptyListAndANotice() {
        fake.sessionsFailure = RuntimeException("нет связи")
        val vm = loggedIn()

        vm.loadSessions()

        assertEquals(emptyList(), vm.state.value.sessions)
        assertEquals("нет связи", vm.state.value.notice)
    }

    @Test
    fun incomingMessageUpdatesTheChatRowsLastSenderAndTime() {
        val chat = Chat(id = 99, title = "Фоновый", lastMessageText = null, lastEventTime = 50)
        val vm = loggedIn(listOf(chat))

        fake.emitIncoming(Message(id = "n1", cid = null, chatId = 99, senderId = 321, text = "новое", time = 999))

        val row =
            vm.state.value.chats
                .single()
        assertEquals(321L, row.lastSenderId)
        assertEquals(999L, row.lastMessageTime)
    }

    // --- server folders ---

    private val allFolder = ChatFolder(ChatFolder.ALL_ID, "Все")
    private val work = ChatFolder("w", "Работа", include = listOf(7L))
    private val home = ChatFolder("h", "Дом")

    @Test
    fun foldersAreLoadedAfterSyncInTheServersOrder() {
        fake.foldersToReturn = FoldersUpdate(listOf(work, allFolder, home), listOf(ChatFolder.ALL_ID, "h", "w"))
        val vm = loggedIn()

        assertEquals(
            listOf(ChatFolder.ALL_ID, "h", "w"),
            vm.state.value.folders
                .map { it.id },
        )
    }

    @Test
    fun addingAChatSendsTheWholeFolderAndARefusalRevertsIt() {
        fake.foldersToReturn = FoldersUpdate(listOf(allFolder, work))
        val vm = loggedIn()

        vm.toggleChatInFolder("w", 9L)

        assertEquals(listOf(work.copy(include = listOf(7L, 9L))), fake.savedFolders)
        assertEquals(
            listOf(7L, 9L),
            vm.state.value.folders
                .single { it.id == "w" }
                .include,
        )

        fake.folderFailure = RuntimeException("folder.not.found")
        vm.toggleChatInFolder("w", 7L)

        assertEquals(listOf(9L), fake.savedFolders.last().include, "taking a chat out still sends the rest of the folder")
        assertEquals(
            listOf(7L, 9L),
            vm.state.value.folders
                .single { it.id == "w" }
                .include,
            "a refused change is undone",
        )
        assertEquals("folder.not.found", vm.state.value.notice)
    }

    @Test
    fun movingAFolderSendsEveryIdWithAllFirstAndNeverMovesAll() {
        fake.foldersToReturn = FoldersUpdate(listOf(allFolder, work, home))
        val vm = loggedIn()

        vm.moveFolder("w", -1) // would pass «Все»: nothing is sent
        vm.moveFolder("w", 1)

        assertEquals(listOf(listOf(ChatFolder.ALL_ID, "h", "w")), fake.folderOrders)
        assertEquals(
            listOf(ChatFolder.ALL_ID, "h", "w"),
            vm.state.value.folders
                .map { it.id },
        )
    }

    @Test
    fun reorderingSendsTheServersWholeOrderSystemFoldersIncluded() {
        // The server lists «Все» and «Каналы» in its order without folder objects for them.
        fake.foldersToReturn = FoldersUpdate(listOf(work, home), listOf(ChatFolder.ALL_ID, "w", ChatFolder.CHANNELS_ID, "h"))
        val vm = loggedIn()

        vm.moveFolder("w", -1) // the first shown folder: nothing above it
        vm.moveFolder("h", -1)

        assertEquals(listOf(listOf(ChatFolder.ALL_ID, "h", ChatFolder.CHANNELS_ID, "w")), fake.folderOrders)
        assertEquals(
            listOf("h", "w"),
            vm.state.value.folders
                .map { it.id },
        )

        fake.folderFailure = RuntimeException("нельзя")
        vm.moveFolder("w", -1)

        assertEquals(listOf(ChatFolder.ALL_ID, "w", ChatFolder.CHANNELS_ID, "h"), fake.folderOrders.last())
        assertEquals(listOf(ChatFolder.ALL_ID, "h", ChatFolder.CHANNELS_ID, "w"), vm.state.value.folderOrder, "a refusal puts it back")
        assertEquals(
            listOf("h", "w"),
            vm.state.value.folders
                .map { it.id },
        )
    }

    private fun AppViewModel.include(id: String) =
        state.value.folders
            .single { it.id == id }
            .include

    @Test
    fun folderSavesGoOneAtATimeAndARefusalRestoresTheStateBeforeIt() {
        fake.foldersToReturn = FoldersUpdate(listOf(allFolder, work))
        val vm = loggedIn()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        fake.folderGates += listOf(first, second)

        vm.toggleChatInFolder("w", 9L)
        vm.toggleChatInFolder("w", 5L)

        assertEquals(1, fake.savedFolders.size, "the second write waits for the first")
        assertEquals(listOf(7L, 9L, 5L), vm.include("w"))

        first.complete(Unit)
        assertEquals(listOf(7L, 9L, 5L), fake.savedFolders.last().include)
        second.completeExceptionally(RuntimeException("нельзя"))

        assertEquals(listOf(7L, 9L), vm.include("w"), "back to what the first write left, not to before both")
        assertEquals("нельзя", vm.state.value.notice)
    }

    @Test
    fun twoRefusedFolderSavesEndWhereTheServerIs() {
        fake.foldersToReturn = FoldersUpdate(listOf(allFolder, work))
        val vm = loggedIn()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        fake.folderGates += listOf(first, second)

        vm.toggleChatInFolder("w", 9L)
        vm.toggleChatInFolder("w", 5L)
        first.completeExceptionally(RuntimeException("нельзя"))

        assertEquals(listOf(7L, 9L, 5L), vm.include("w"), "the newer write still carries both changes")

        second.completeExceptionally(RuntimeException("нельзя"))
        assertEquals(listOf(7L), vm.include("w"))
    }

    @Test
    fun aRefusedDeleteBringsTheFolderBack() {
        fake.foldersToReturn = FoldersUpdate(listOf(allFolder, work))
        fake.folderFailure = RuntimeException("нельзя")
        val vm = loggedIn()

        vm.deleteFolder("w")

        assertEquals(listOf("w"), fake.deletedFolders)
        assertEquals(
            listOf(ChatFolder.ALL_ID, "w"),
            vm.state.value.folders
                .map { it.id },
        )
        assertEquals("нельзя", vm.state.value.notice)
    }

    @Test
    fun aCreatedFolderGetsAFreshIdAndItsChats() {
        val vm = loggedIn()

        vm.createFolder("  Новая ", listOf(5L))

        val sent = fake.savedFolders.single()
        assertEquals("Новая", sent.title)
        assertEquals(listOf(5L), sent.include)
        assertTrue(sent.id.length >= 16)
        assertEquals(listOf(sent), vm.state.value.folders)
    }

    // --- request budgets ---

    @Test
    fun aBlackListServerIgnoringFromIsAskedTwiceNotForever() {
        fake.blockedToReturn = (1L..40L).map { UserInfo(it, "U$it", blocked = true) }
        fake.blockedIgnoresFrom = true
        val vm = loggedIn()

        vm.loadBlockedUsers()

        assertEquals(listOf(0, 40), fake.blockedFroms, "the repeat brought nothing new, so it stopped")
        assertEquals(
            40,
            vm.state.value.blockedUsers
                ?.size,
        )
    }

    @Test
    fun theBlackListPagesByRawCountAndStopsAtTheCap() {
        fake.blockedToReturn = (1L..5000L).map { UserInfo(it, "U$it", blocked = true) }
        val vm = loggedIn()

        vm.loadBlockedUsers()

        assertEquals(AppViewModel.MAX_BLACKLIST_PAGES, fake.blockedFroms.size)
        assertEquals((0 until AppViewModel.MAX_BLACKLIST_PAGES).map { it * 40 }, fake.blockedFroms)
    }

    private fun media(
        id: Int,
        withLink: Boolean,
    ) = Message(
        id = "$id",
        cid = null,
        chatId = 42,
        senderId = 200,
        text = "",
        time = id.toLong(),
        linkPreview =
            if (withLink) {
                com.avenarius.app.model
                    .LinkPreview("https://a.b/$id", null, null, null)
            } else {
                null
            },
    )

    @Test
    fun mediaPagingAnchorsOnTheOldestReturnedMessageNotTheOldestShown() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history = listOf(msg("1000"))
        // Every page: 60 messages below the anchor, only the newest carries a link.
        fake.chatMediaPage = { anchor ->
            val top = anchor.toInt()
            (top - 60 until top).map { media(it, withLink = it == top - 1) }
        }
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.loadChatMedia(42, MediaKind.LINKS)
        vm.loadChatMedia(42, MediaKind.LINKS, more = true)

        assertEquals(listOf("1000", "940"), fake.chatMediaCalls.map { it[2] }, "the second page starts below everything returned")
        assertEquals(
            2,
            vm.state.value.infoMedia
                ?.items
                ?.size,
        )
    }

    @Test
    fun mediaPagingStopsOnAPageWithNothingNewAndAtTheCap() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history = listOf(msg("100000"))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        // A server that answers every anchor with the same page.
        fake.chatMediaPage = { _ -> (1..60).map { media(it, withLink = true) } }
        vm.loadChatMedia(42, MediaKind.LINKS)
        repeat(5) { vm.loadChatMedia(42, MediaKind.LINKS, more = true) }
        assertEquals(2, fake.chatMediaCalls.size, "the repeat brought nothing new")

        // A server with endless history: the cap ends it.
        vm.loadChatMedia(42, MediaKind.FILES) // another tab resets the visit
        fake.chatMediaCalls.clear()
        vm.loadChatMedia(42, MediaKind.LINKS)
        fake.chatMediaPage = { anchor -> (anchor.toInt() - 60 until anchor.toInt()).map { media(it, withLink = true) } }
        fake.chatMediaCalls.clear()
        repeat(40) { vm.loadChatMedia(42, MediaKind.LINKS, more = true) }
        assertTrue(fake.chatMediaCalls.size <= AppViewModel.MAX_MEDIA_PAGES, "at most ${AppViewModel.MAX_MEDIA_PAGES} pages")
    }

    @Test
    fun jumpingToAHitBlocksAParallelOlderPageAndKeepsHistoryOpen() {
        val chat = Chat(id = 42, title = "Г", lastMessageText = null, lastEventTime = 1)
        fake.history = (1..120).map { Message(id = "m$it", cid = null, chatId = 42, senderId = 200, text = "t$it", time = it.toLong()) }
        val vm = loggedIn(listOf(chat))
        var poked = false
        fake.historyHook = {
            // While the jump pages back, a scroll to the top asks for older history too.
            if (fake.historyCalls == 2 && !poked) {
                poked = true
                vm.loadOlder()
            }
        }

        vm.openChat(chat, jumpTo = fake.history[30])

        assertTrue(poked)
        assertEquals(2, fake.historyCalls, "the opening page and one page back; the parallel ask was refused")
        assertTrue(
            vm.state.value.messages
                .any { it.id == "m31" },
        )
        assertFalse(vm.state.value.noMoreOlder, "older history stays loadable")
        assertFalse(vm.state.value.loadingOlder)
    }

    // --- chat pins (kept on the device, also written to the server) ---

    private fun row(id: Long) = Chat(id = id, title = "Ч$id", lastMessageText = null, lastEventTime = id)

    private fun AppViewModel.favIndex(id: Long) =
        state.value.chats
            .single { it.id == id }
            .favIndex

    @Test
    fun pinningPutsTheChatAtTheHeadOfTheAllFoldersFavorites() {
        val all = ChatFolder(ChatFolder.ALL_ID, "Все")
        fake.foldersToReturn = FoldersUpdate(listOf(all), listOf(all.id))
        val vm = loggedIn(listOf(row(1), row(2)))

        vm.togglePin(2)

        assertEquals(listOf(2L), fake.savedFolders.single().favorites, "a pin is the folder's favorites list, newest first")
        assertTrue(vm.favIndex(2) > 0)
        assertEquals(setOf(2L), prefs.pinnedChats, "the device keeps its own copy as the fallback")

        vm.togglePin(2)

        assertEquals(emptyList<Long>(), fake.savedFolders.last().favorites, "unpinning removes it from the list")
        assertEquals(0L, vm.favIndex(2))
        assertEquals(emptySet(), prefs.pinnedChats)
    }

    @Test
    fun aRefusedFolderWriteKeepsTheDevicePinAndSaysSo() {
        fake.folderFailure = RuntimeException("folder.denied")
        val all = ChatFolder(ChatFolder.ALL_ID, "Все")
        fake.foldersToReturn = FoldersUpdate(listOf(all), listOf(all.id))
        val vm = loggedIn(listOf(row(1)))

        vm.togglePin(1)

        assertTrue(vm.favIndex(1) > 0, "the device's pin holds although the server refused")
        assertEquals(setOf(1L), prefs.pinnedChats)
        assertEquals("folder.denied", vm.state.value.notice)
    }

    @Test
    fun backFromAChatOpenedByTheInfoPagesFindReturnsToThePage() {
        val group = row(1).copy(isDialog = false)
        val vm = loggedIn(listOf(group))

        // From the list: the info page, «Найти», then back.
        vm.openGroup(group)
        vm.searchInChat(group)
        assertEquals(Screen.CHAT, vm.state.value.screen)
        vm.onBack()
        assertEquals(Screen.GROUP, vm.state.value.screen)
        assertNull(vm.state.value.currentChat, "the chat «Найти» opened is closed again")
        vm.onBack()
        assertEquals(Screen.CHATS, vm.state.value.screen)

        // From the open chat: chat, info page, «Найти», back to the page, back to the chat.
        vm.openChat(group)
        vm.openGroup(group)
        vm.searchInChat(group)
        vm.onBack()
        assertEquals(Screen.GROUP, vm.state.value.screen)
        vm.onBack()
        assertEquals(Screen.CHAT, vm.state.value.screen)
        vm.onBack()
        assertEquals(Screen.CHATS, vm.state.value.screen)
    }

    @Test
    fun theRefreshFlagEndsOnEveryPath() {
        val vm = loggedIn(listOf(row(1)))
        vm.refresh()
        assertFalse(vm.state.value.refreshing, "after a successful refresh")

        fake.syncFailure = RuntimeException("нет сети")
        vm.refresh()
        assertFalse(vm.state.value.refreshing, "after a failed refresh")

        prefs.token = null
        vm.refresh()
        assertFalse(vm.state.value.refreshing, "without a session")
    }

    @Test
    fun thePinSurvivesALogoutAndLoginBecauseTheServerHoldsIt() {
        val all = ChatFolder(ChatFolder.ALL_ID, "Все")
        fake.foldersToReturn = FoldersUpdate(listOf(all), listOf(all.id))
        val vm = loggedIn(listOf(row(1), row(2)))
        vm.togglePin(1)

        // What the server now holds: the folder with the pin, and a chat list that (as
        // measured) reports favIndex 0 no matter what was pinned.
        fake.chats = listOf(row(1), row(2))
        fake.foldersToReturn = FoldersUpdate(listOf(fake.savedFolders.last()), listOf(all.id))

        // A logout wipes the device's own pins and the session; a fresh login has only the
        // server's folder to go by.
        prefs.clear()
        prefs.token = "tok"
        val fresh = viewModel()

        assertTrue(fresh.favIndex(1) > 0, "the pin comes back from the server's folder")
        assertEquals(0L, fresh.favIndex(2))
    }

    @Test
    fun aPinRemovedOnAnotherDeviceLandsHereToo() {
        val all = ChatFolder(ChatFolder.ALL_ID, "Все", favorites = listOf(1L, 2L))
        fake.foldersToReturn = FoldersUpdate(listOf(all), listOf(all.id))
        val vm = loggedIn(listOf(row(1), row(2), row(3).copy(favIndex = 7)))
        assertEquals(
            setOf(1L, 2L),
            vm.state.value.chats
                .filter { it.favIndex > 0 }
                .map { it.id }
                .toSet(),
        )

        // The folder arrives again without the second pin — and with a chat the old sync
        // still reports as pinned.
        val shrunk = all.copy(favorites = listOf(1L))
        fake.foldersToReturn = FoldersUpdate(listOf(shrunk), listOf(all.id))
        fake.chats = listOf(row(1), row(2), row(3).copy(favIndex = 7))
        vm.refresh()

        assertEquals(
            setOf(1L),
            vm.state.value.chats
                .filter { it.favIndex > 0 }
                .map { it.id }
                .toSet(),
            "the folder's list is the pin truth: 2 unpinned there, 3 never in it",
        )
    }

    @Test
    fun withoutFolderDataAPinStaysADevicePin() {
        val vm = loggedIn(listOf(row(1), row(2).copy(favIndex = 5, muted = true)))
        assertEquals(5L, vm.favIndex(2))

        vm.togglePin(1)

        assertTrue(vm.favIndex(1) > 0)
        assertTrue(fake.savedFolders.isEmpty(), "nothing was sent anywhere")
        assertEquals(setOf(1L), prefs.pinnedChats)

        vm.refresh()

        assertEquals(5L, vm.favIndex(2), "the server's own pin is kept as sent")
        assertTrue(vm.favIndex(1) > 0, "the device's pin survives a refresh")
        assertTrue(
            vm.state.value.chats
                .single { it.id == 2L }
                .muted,
        )
    }

    @Test
    fun theServersPinLimitIsKeptWithoutAsking() {
        fake.pinLimit = 1
        val all = ChatFolder(ChatFolder.ALL_ID, "Все", favorites = listOf(1L))
        fake.foldersToReturn = FoldersUpdate(listOf(all), listOf(all.id))
        val vm = loggedIn(listOf(row(1), row(2)))

        vm.togglePin(2)

        assertTrue(fake.savedFolders.isEmpty())
        assertEquals(0L, vm.favIndex(2))
        assertEquals("Закрепить можно не больше 1 чата", vm.state.value.notice)
    }

    @Test
    fun devicePinsCountAsPinnedAndAreNeverCleared() {
        prefs.pinnedChats = setOf(1L, 3L, 99L)
        val vm = loggedIn(listOf(row(1), row(2), row(3)))

        assertEquals(
            setOf(1L, 3L),
            vm.state.value.chats
                .filter { it.favIndex > 0 }
                .map { it.id }
                .toSet(),
        )
        vm.refresh()
        assertEquals(setOf(1L, 3L, 99L), prefs.pinnedChats, "a chat not loaded yet keeps its pin too")
        assertTrue(fake.savedFolders.isEmpty(), "nothing is moved anywhere on its own")
    }

    @Test
    fun theLatestPinIsOnTopWhicheverSideHoldsIt() {
        prefs.pinnedAt = mapOf(1L to 100L, 2L to 300L, 4L to 50L)
        val vm = loggedIn(listOf(row(1), row(2), row(3).copy(favIndex = 200), row(4).copy(favIndex = 400)))

        assertEquals(
            listOf(4L, 2L, 3L, 1L),
            vm.state.value.chats
                .sortedByDescending { it.favIndex }
                .map { it.id },
        )
    }

    // --- stickers ---

    @Test
    fun theStickerShelfLoadsOnceAndASetsStickersOnceEach() {
        fake.shelf = StickerShelf(listOf(StickerSet(10, "Коты", null, listOf(1, 2, 3))), recent = listOf(2))
        val vm = loggedIn()

        vm.loadStickerShelf()
        vm.loadStickerShelf()
        vm.loadStickers(listOf(2))
        vm.loadStickers(listOf(1, 2, 3))
        vm.loadStickers(listOf(1, 2, 3))

        assertEquals(1, fake.shelfCalls)
        assertEquals(listOf(listOf(2L), listOf(1L, 3L)), fake.stickerAsks, "only stickers not asked for before")
        assertEquals(setOf(1L, 2L, 3L), vm.state.value.stickers.keys)
    }

    @Test
    fun aStickerIsSentAsItsIdAndBecomesTheFirstRecent() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.shelf = StickerShelf(emptyList(), recent = listOf(5, 6))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        vm.loadStickerShelf()

        vm.sendSticker(Sticker(6, "https://s/6"))

        assertEquals(listOf(OutAttach.Sticker(6)), fake.lastAttaches)
        assertEquals(listOf(42L to ""), fake.sentMessages)
        assertEquals(
            listOf(6L, 5L),
            vm.state.value.stickerShelf
                ?.recent,
        )
    }

    // --- polls ---

    @Test
    fun aNewPollGoesOutAsOnePollAttachWithBlankAnswersDropped() {
        val chat = Chat(id = -5, title = "Г", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.sendPoll("  Обед? ", listOf("Да", " ", "Нет "), settings = 4)
        vm.sendPoll("Один ответ", listOf("Да", ""), settings = 0)

        assertEquals(listOf(OutAttach.Poll("Обед?", listOf("Да", "Нет"), 4)), fake.lastAttaches)
        assertEquals(1, fake.sentMessages.size, "fewer than two answers sends nothing")
    }

    // --- group / channel editing ---

    @Test
    fun editingAGroupSendsOnlyWhatChangedAndARefusalRevertsIt() {
        val group =
            Chat(
                id = -5,
                title = "Старое",
                lastMessageText = null,
                lastEventTime = 1,
                description = "о нас",
                options = setOf("ALL_CAN_PIN_MESSAGE"),
            )
        val vm = loggedIn(listOf(group))
        vm.openGroup(group)

        vm.editChat(group, "Новое", "о нас", null, mapOf("ALL_CAN_PIN_MESSAGE" to true, "ONLY_ADMIN_CAN_ADD_MEMBER" to true))

        assertEquals(FakeMaxClient.ChatEdit(-5, "Новое", null, null, mapOf("ONLY_ADMIN_CAN_ADD_MEMBER" to true)), fake.chatEdits.single())
        assertEquals(
            "Новое",
            vm.state.value.chats
                .single()
                .title,
        )
        assertEquals(
            "Новое",
            vm.state.value.viewingGroup
                ?.title,
        )

        fake.chatEditFailure = RuntimeException("chat.denied")
        val shown = vm.state.value.viewingGroup!!
        vm.editChat(shown, "Третье", "", null, emptyMap())

        assertEquals("", fake.chatEdits.last().description, "a cleared description is sent as empty")
        assertEquals(
            "Новое",
            vm.state.value.viewingGroup
                ?.title,
            "refused: back to what it was",
        )
        assertEquals("chat.denied", vm.state.value.notice)
    }

    @Test
    fun aNewChannelGetsItsDescriptionRightAfter() {
        val vm = loggedIn()

        vm.createChannel(" Новости ", "Всё о нас", null)

        assertEquals(listOf("Новости"), fake.createdChannels)
        assertEquals(FakeMaxClient.ChatEdit(-77, null, "Всё о нас", null, emptyMap()), fake.chatEdits.single())
    }

    // --- contacts ---

    @Test
    fun renamingAContactShowsEverywhereAndSendsAnEmptyLastNameAsNull() {
        val anna = UserInfo(7, "Анна Петрова", firstName = "Анна", lastName = "Петрова")
        fake.contactsList = listOf(anna)
        fake.contacts = mapOf(7L to anna.name)
        fake.userToReturn = anna
        val dialog = Chat(id = 100L xor 7L, title = anna.name, lastMessageText = null, lastEventTime = 1, isDialog = true)
        val vm = loggedIn(listOf(dialog))
        vm.openUser(7)

        vm.renameContact(anna, " Аня ", "  ")

        assertEquals(Triple(7L, "Аня", null), fake.renames.single())
        assertEquals(
            "Аня",
            vm.state.value.viewingUser
                ?.name,
        )
        assertEquals("Аня", vm.state.value.contacts[7L])
        assertEquals(
            "Аня",
            vm.state.value.chats
                .single()
                .title,
        )

        fake.contactFailure = RuntimeException("contact.not.found")
        vm.renameContact(vm.state.value.viewingUser!!, "Нюра", "")
        assertEquals(
            "Аня",
            vm.state.value.viewingUser
                ?.name,
            "refused: the name is back",
        )
        assertEquals("contact.not.found", vm.state.value.notice)
    }

    @Test
    fun aRenameShowsInTheOpenDialogsHeaderAtOnce() {
        val anna = UserInfo(7, "Анна", firstName = "Анна")
        fake.contactsList = listOf(anna)
        fake.userToReturn = anna
        val dialog = Chat(id = 100L xor 7L, title = anna.name, lastMessageText = null, lastEventTime = 1, isDialog = true)
        val vm = loggedIn(listOf(dialog))
        vm.openChat(dialog)
        vm.openUser(7)

        vm.renameContact(anna, "Аня", "")
        vm.closeUser()

        assertEquals(Screen.CHAT, vm.state.value.screen)
        assertEquals(
            "Аня",
            vm.state.value.currentChat
                ?.title,
            "straight back from their page, the header has the new name",
        )
    }

    @Test
    fun aRefusedContactRemovalPutsThemBack() {
        val anna = UserInfo(7, "Анна")
        fake.contactsList = listOf(anna)
        fake.contactFailure = RuntimeException("нельзя")
        val vm = loggedIn()

        vm.removeContact(anna)

        assertEquals(listOf(7L), fake.removedContacts)
        assertEquals(listOf(anna), vm.state.value.contactsList)
        assertEquals("нельзя", vm.state.value.notice)
    }

    @Test
    fun addContactByPhoneAddsToContactsListAndSurvivesRefresh() {
        val vm = loggedIn()
        fake.userToReturn = UserInfo(1L, "Олег Серверный", firstName = "Олег", lastName = "Серверный")

        vm.addContactByPhone("   ", "", "")
        assertEquals("Введите номер телефона", vm.state.value.notice)

        vm.addContactByPhone("+7 (999) 555-44-33", " Олежа ", " Друг ")

        assertEquals(Triple(1L, "Олежа", "Друг"), fake.addedContacts.single())
        val afterAdd = vm.state.value
        assertEquals("Контакт добавлен", afterAdd.notice)
        val added = afterAdd.contactsList.single { it.id == 1L }
        assertEquals("Олежа Друг", added.name)
        assertEquals("79995554433", added.phone)

        // Even if the next sync doesn't list a dialog with them yet, they stay in contactsList.
        vm.refresh()
        val afterRefresh = vm.state.value
        assertEquals("Олежа Друг", afterRefresh.contactsList.single { it.id == 1L }.name)

        // Bulk spreadsheet import skips already-saved phone (+79995554433) without extra lookup
        // and adds new coordinator contacts.
        fake.addedContacts.clear()
        fake.foundByPhone = FoundUser(2L, "Елена Иванова")
        fake.userToReturn = UserInfo(2L, "Елена Иванова", firstName = "Елена", lastName = "Иванова")
        vm.importContactsFromSpreadsheet(
            entries =
                listOf(
                    SpreadsheetContactEntry("Олежа Друг", "Олежа", "Друг", "+79995554433", ""),
                    SpreadsheetContactEntry("Иванова Елена Петровна", "Елена Петровна", "Иванова", "+79211112233", "Гатчинский"),
                ),
            sheetLabel = "Координаторы",
        )
        testDispatcher.scheduler.advanceUntilIdle()
        val progress = vm.state.value.spreadsheetContactImport
        assertEquals(true, progress?.finished)
        assertEquals(1, progress?.added)
        assertEquals(1, progress?.alreadySaved)
        assertEquals(Triple(2L, "Елена Петровна", "Иванова"), fake.addedContacts.single())
    }

    @Test
    fun spreadsheetImportResolvesGroupMembersByFioAndPersistsLocallyWhenProfileIsLimited() {
        val olympiadGroup =
            Chat(
                id = -810L,
                title = "МЭ ВсОШ по информатике",
                lastMessageText = null,
                lastEventTime = 10L,
                isDialog = false,
                participantsCount = 94,
            )
        val vera =
            UserInfo(
                id = 13563200L,
                name = "Вера Григорьевна Коровина",
                firstName = "Вера Григорьевна",
                lastName = "Коровина",
                notContact = true,
            )
        val natalia =
            UserInfo(
                id = 24503352L,
                name = "Наталия Леко",
                firstName = "Наталия",
                lastName = "Леко",
                notContact = true,
            )
        fake.chatMembersByChat = mapOf(-810L to listOf(vera, natalia))
        fake.usersById =
            mapOf(
                13563200L to vera.copy(phone = "79214206575"),
                24503352L to natalia,
                777L to UserInfo(id = 777L, name = "Пётр Сидоров", firstName = "Пётр", lastName = "Сидоров"),
            )
        fake.foundByPhoneMap = mapOf("+79110001122" to FoundUser(777L, "Пётр Сидоров"))
        fake.peers = mapOf(13563200L to vera, 24503352L to natalia)
        fake.contactFailure = IllegalStateException("Сервер MAX временно ограничил добавление контактов для вашего профиля")

        val vm = loggedIn(listOf(olympiadGroup))
        vm.importContactsFromSpreadsheet(
            entries =
                listOf(
                    SpreadsheetContactEntry(
                        displayName = "Коровина Вера Григорьевна",
                        firstName = "Вера Григорьевна",
                        lastName = "Коровина",
                        phone = "+79214206575",
                        subtitle = "Выборгский",
                    ),
                    SpreadsheetContactEntry(
                        displayName = "Леко Наталья Ивановна",
                        firstName = "Наталья Ивановна",
                        lastName = "Леко",
                        phone = "+79218887766",
                        subtitle = "Всеволожский",
                    ),
                    SpreadsheetContactEntry(
                        displayName = "Сидоров Пётр",
                        firstName = "Сидоров",
                        lastName = "Пётр",
                        phone = "+79110001122",
                        subtitle = "Лужский",
                    ),
                ),
            sheetLabel = "Координаторы",
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val progress = vm.state.value.spreadsheetContactImport
        assertEquals(true, progress?.finished)
        assertEquals(3, progress?.added)
        assertEquals(3, progress?.savedLocallyOnly)
        assertEquals(0, progress?.failed)
        // Shared-group members resolved by FIO did not burn OP_CONTACT_BY_PHONE quota!
        assertEquals(listOf("+79110001122"), fake.phoneLookups)
        // Only a single server OP_CONTACT_UPDATE probe was needed once Profile-is-limited was detected.
        assertEquals(1, fake.addedContacts.size)

        // Locally pinned contacts survive server refresh even while server peers still mark them notContact=true.
        vm.refresh()
        val afterRefresh = vm.state.value
        val idsAfterRefresh = afterRefresh.contactsList.map { it.id }.toSet()
        assertEquals(setOf(13563200L, 24503352L, 777L), idsAfterRefresh)

        // Opening a locally pinned contact's profile keeps them in contactsList (notContact = false).
        vm.openUser(13563200L)
        val afterOpenUser = vm.state.value
        assertEquals(false, afterOpenUser.viewingUser?.notContact)
        assertTrue(afterOpenUser.contactsList.any { it.id == 13563200L })

        // And a fresh AppViewModel cold restart restores the pinned contacts from AppCache.
        val restarted = viewModel()
        restarted.refresh()
        val restartedContacts = restarted.state.value.contactsList
        assertEquals(setOf(13563200L, 24503352L, 777L), restartedContacts.map { it.id }.toSet())
    }

    @Test
    fun addUserToContactsUpdatesProfileAndRevertsOnRefusal() {
        val stranger = UserInfo(42L, "Незнакомец", firstName = "Иван")
        fake.userToReturn = stranger
        val vm = loggedIn()
        vm.openUser(42L)

        vm.addUserToContacts(stranger, "Ваня", "Сосед")
        assertEquals(Triple(42L, "Ваня", "Сосед"), fake.addedContacts.single())
        val afterAdd = vm.state.value
        assertEquals("Ваня Сосед", afterAdd.contactsList.single { it.id == 42L }.name)
        assertEquals("Контакт добавлен", afterAdd.notice)

        val second = UserInfo(43L, "Пётр")
        fake.contactFailure = RuntimeException("отказ")
        vm.addUserToContacts(second, "Петя", "")
        val afterFail = vm.state.value
        assertTrue(afterFail.contactsList.none { it.id == 43L })
        assertEquals("отказ", afterFail.notice)
    }

    @Test
    fun ensureAccountLinkLoadsOwnLinkFromServer() {
        val vm = loggedIn()
        val initialAccount = vm.state.value.account
        assertEquals(null, initialAccount?.link)
        fake.userToReturn = UserInfo(100L, "Я", link = "https://max.ru/u/me100")

        vm.ensureAccountLink()

        val updatedAccount = vm.state.value.account
        assertEquals("https://max.ru/u/me100", updatedAccount?.link)
    }

    // --- sessions ---

    @Test
    fun endingOtherSessionsStoresTheNewTokenAndTheNextSyncUsesIt() {
        val vm = loggedIn()
        assertEquals(listOf("tok"), fake.syncTokens)

        vm.closeOtherSessions()

        assertEquals(1, fake.closeSessionsCalls)
        assertEquals("new-token", prefs.token, "the reply's token replaces the stored one")
        assertEquals("Другие сеансы завершены", vm.state.value.notice)
        vm.refresh()
        assertEquals("new-token", fake.syncTokens.last(), "and the next sync signs in with it")
    }

    @Test
    fun aRefusedSessionCloseKeepsTheTokenAndSays() {
        fake.closeSessionsFailure = RuntimeException("session.denied")
        val vm = loggedIn()

        vm.closeOtherSessions()

        assertEquals("tok", prefs.token)
        assertEquals("session.denied", vm.state.value.notice)
    }

    @Test
    fun aReplyWithoutATokenLeavesTheStoredOneAndDoesNotClaimSuccess() {
        // Also what the client returns when the reply is lost after sending.
        fake.closeSessionsToken = null
        val vm = loggedIn()

        vm.closeOtherSessions()

        assertEquals("tok", prefs.token)
        val notice =
            vm.state.value.notice
                .orEmpty()
        assertTrue("войти заново" in notice, notice)
        assertFalse("Другие сеансы завершены" == notice)
    }

    // --- composer formatting ---

    @Test
    fun formattingGoesOutWithTheMessageAndFollowsTheTrim() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        // "  важно и срочно  ": «важно» bold (from 2), «срочно» italic (from 10).
        vm.sendMessage("  важно и срочно  ", listOf(TextSpan("STRONG", 2, 5), TextSpan("EMPHASIZED", 10, 6)))

        assertEquals(listOf(42L to "важно и срочно"), fake.sentMessages)
        assertEquals(listOf(TextSpan("STRONG", 0, 5), TextSpan("EMPHASIZED", 8, 6)), fake.lastSpans)
    }

    @Test
    fun theChatBackgroundIsKeptAndOutlivesALogout() {
        val vm = loggedIn()

        vm.setWallpaper(3)
        vm.logout()

        assertEquals(3, prefs.chatWallpaper)
        assertEquals(3, vm.state.value.wallpaper)
        assertEquals(3, viewModel().state.value.wallpaper, "a fresh start reads it back")
    }

    // --- refusals of the older requests ---

    @Test
    fun aRefusedMuteComesBackWithANotice() {
        val chat = Chat(id = 42, title = "Г", lastMessageText = null, lastEventTime = 1)
        fake.muteFailure = RuntimeException("chat.not.found")
        val vm = loggedIn(listOf(chat))

        vm.toggleMute(chat)

        assertFalse(
            vm.state.value.chats
                .single()
                .muted,
        )
        assertEquals("chat.not.found", vm.state.value.notice)
    }

    @Test
    fun aRefusedReactionIsTakenBack() {
        val chat = Chat(id = 42, title = "Г", lastMessageText = null, lastEventTime = 1)
        fake.history =
            listOf(
                Message(
                    id = "m",
                    cid = null,
                    chatId = 42,
                    senderId = 200,
                    text = "a",
                    time = 1,
                    reactions = listOf(Reaction("👍", 2, mine = false)),
                ),
            )
        fake.reactionFailure = RuntimeException("reaction.denied")
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.toggleReaction(
            vm.state.value.messages
                .single(),
            "❤️",
        )

        assertEquals(
            listOf(Reaction("👍", 2, mine = false)),
            vm.state.value.messages
                .single()
                .reactions,
        )
        assertEquals("reaction.denied", vm.state.value.notice)
    }

    @Test
    fun aRefusedLeaveKeepsTheChatAndSays() {
        val chat = Chat(id = -5, title = "Г", lastMessageText = null, lastEventTime = 1)
        fake.leaveFailure = RuntimeException("chat.owner.leave")
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.leaveGroup(chat)

        assertEquals(Screen.CHAT, vm.state.value.screen)
        assertEquals(
            listOf(chat.id),
            vm.state.value.chats
                .map { it.id },
        )
        assertEquals("chat.owner.leave", vm.state.value.notice)
    }

    @Test
    fun spreadsheetImportMatchesEmailInGroupChatEnrichesSingleNameAndPreservesPinnedFioAcrossDialogSync() {
        val olympiadGroup =
            Chat(
                id = -810L,
                title = "МЭ ВсОШ",
                lastMessageText = null,
                lastEventTime = 10L,
                isDialog = false,
                participantsCount = 95,
            )
        val olga =
            UserInfo(
                id = 35926756L,
                name = "Ольга",
                firstName = "Ольга",
                notContact = true,
            )
        val evgeniya =
            UserInfo(
                id = 66733196L,
                name = "Евгения",
                firstName = "Евгения",
                phone = "79148842862",
                notContact = false,
            )
        fake.contactsList = listOf(evgeniya)
        fake.peers = mapOf(35926756L to olga, 66733196L to evgeniya)
        fake.chatMembersByChat = mapOf(-810L to listOf(olga, evgeniya))
        fake.foundByPhoneMap = emptyMap()
        fake.history =
            listOf(
                Message(
                    id = "m-email",
                    cid = null,
                    chatId = -810L,
                    senderId = 35926756L,
                    text = "lelya_19_82@mail.ru Доступа пока нет.",
                    time = 5L,
                ),
            )
        fake.contactFailure = IllegalStateException("Profile is limited")
        fake.presenceToReturn =
            mapOf(
                35926756L to Presence(userId = 35926756L, online = true, seen = 1_700_000_000L),
            )

        val vm = loggedIn(listOf(olympiadGroup))
        vm.importContactsFromSpreadsheet(
            entries =
                listOf(
                    SpreadsheetContactEntry(
                        displayName = "Александрова Ольга Владимировна",
                        firstName = "Ольга Владимировна",
                        lastName = "Александрова",
                        phone = "+79633171397",
                        subtitle = "Волосовский",
                        email = "lelya_19_82@mail.ru",
                    ),
                    SpreadsheetContactEntry(
                        displayName = "Лесюкова Евгения Владимировна",
                        firstName = "Евгения Владимировна",
                        lastName = "Лесюкова",
                        phone = "+79148842862",
                        subtitle = "Ломоносовский",
                        email = "lev079@mail.ru",
                    ),
                ),
            sheetLabel = "Координаторы",
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val progress = vm.state.value.spreadsheetContactImport
        assertEquals(true, progress?.finished)
        assertEquals(1, progress?.added)
        assertEquals(1, progress?.alreadySaved)

        val contactsAfterImport =
            vm.state.value.contactsList
                .associateBy { it.id }
        assertEquals("Ольга Владимировна Александрова", contactsAfterImport[35926756L]?.name)
        assertEquals("79633171397", contactsAfterImport[35926756L]?.phone)
        assertEquals("Евгения Владимировна Лесюкова", contactsAfterImport[66733196L]?.name)

        // Simulate starting a 1:1 dialog with Ольга so server sync returns her raw profile
        // ("Ольга", phone = null) in contactsList, and check presence refresh as well.
        fake.contactsList =
            listOf(
                evgeniya.copy(avatarUrl = "https://avatar/e"),
                olga.copy(notContact = false, avatarUrl = "https://avatar/o"),
            )
        vm.refresh()
        testDispatcher.scheduler.advanceUntilIdle()

        val afterDialogSync = vm.state.value
        val olgaSynced = afterDialogSync.contactsList.single { it.id == 35926756L }
        assertEquals("Ольга Владимировна Александрова", olgaSynced.name)
        assertEquals("79633171397", olgaSynced.phone)
        assertEquals("https://avatar/o", olgaSynced.avatarUrl)
        assertTrue(35926756L in afterDialogSync.onlineUsers)
        assertEquals(1_700_000_000L, afterDialogSync.presence[35926756L]?.seen)
    }
}
