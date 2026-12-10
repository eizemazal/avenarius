package com.avenarius.app.ui

import com.avenarius.app.model.BotButton
import com.avenarius.app.model.Chat
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.MessageStatus
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.Poll
import com.avenarius.app.model.PollAnswer
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.AuthSessionExpiredException
import com.avenarius.app.net.CodeResult
import com.avenarius.app.net.MessageHit
import com.avenarius.app.net.Presence
import com.avenarius.app.net.ProfileSuspendedException
import com.avenarius.app.net.ReactionUpdate
import com.avenarius.app.net.ReadMark
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelMessagingTest : BaseAppViewModelTest() {
    // --- retrying a failed send ---

    @Test
    fun retryResendsOnlyTheItemsThatFailed() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.failingUploads = setOf("bad.jpg")

        vm.sendMedia(
            listOf(
                PickedMedia(CountingContent(), "image/jpeg", "good.jpg", PickedKind.PHOTO),
                PickedMedia(CountingContent(), "image/jpeg", "bad.jpg", PickedKind.PHOTO),
            ),
            "подпись",
        )

        // The good one went out; the failed one is left behind, retryable.
        val leftover =
            vm.state.value.visibleMessages
                .single { it.id == null }
        assertEquals(1, leftover.pending.size)
        assertEquals(UploadState.FAILED, leftover.pending.single().state)

        // Second attempt: the upload now succeeds.
        fake.failingUploads = emptySet()
        fake.uploaded.clear()
        vm.retrySend(leftover)

        assertEquals(listOf("bad.jpg"), fake.uploaded, "only the failed item should be uploaded again")
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "a successful retry retires the bubble",
        )
        assertEquals(
            2,
            vm.state.value.visibleMessages
                .count { it.id != null },
            "both messages should be delivered",
        )
    }

    @Test
    fun retryAfterAFailedSendDoesNotReuploadTheAttachments() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // Uploads fine, but the message won't go out.
        fake.sendFailure = RuntimeException("чат закрыт")
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")

        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }
        assertEquals(UploadState.FAILED, bubble.pending.single().state)

        fake.sendFailure = null
        fake.uploaded.clear()
        vm.retrySend(bubble)

        assertTrue(fake.uploaded.isEmpty(), "the attachment was already up; only the send should be retried")
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
        )
        assertEquals(
            1,
            vm.state.value.visibleMessages
                .count { it.id != null },
        )
    }

    @Test
    fun retryReusesTheOriginalCidSoTheServerCanDeduplicate() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendFailure = RuntimeException("нет сети")
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")
        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }
        val cid = bubble.cid!!

        fake.sendFailure = null
        vm.retrySend(bubble)

        assertEquals(
            "srv-$cid",
            vm.state.value.visibleMessages
                .single { it.id != null }
                .id,
        )
    }

    @Test
    fun retryIsIgnoredWhileTheSendIsStillRunning() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.uploadGate = CompletableDeferred()
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")
        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }

        vm.retrySend(bubble) // still in flight — must not start a second upload

        assertEquals(listOf("a.jpg"), fake.uploaded, "a retry must not double-send an in-flight item")
        fake.uploadGate?.complete(Unit)
    }

    @Test
    fun draftIsPublishedForTheChatListPreview() {
        val chat = Chat(id = 42, title = "Аня", lastMessageText = "привет", lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        vm.setDraft("недописанное")
        vm.onBack()

        assertEquals("недописанное", vm.state.value.drafts[42L], "the chat list needs the draft to preview it")
    }

    @Test
    fun draftsAreAvailableForThePreviewOnTheNextLaunch() {
        val chat = Chat(id = 42, title = "Аня", lastMessageText = "привет", lastEventTime = 1)
        val first = loggedIn(listOf(chat))
        first.openChat(chat)
        first.setDraft("недописанное")
        first.onBack()

        // A fresh ViewModel = the next launch: the preview must be there without
        // having to open the chat first.
        assertEquals("недописанное", viewModel().state.value.drafts[42L])
    }

    @Test
    fun sendingClearsTheDraft() {
        val chat = Chat(id = 42, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        vm.setDraft("почти готово")
        // The input reports the now-empty field after a send.
        vm.setDraft("")
        vm.onBack()

        vm.openChat(chat)
        assertEquals("", vm.state.value.draft)
    }

    @Test
    fun clearCacheDropsTheSnapshotButKeepsDrafts() {
        val chat = Chat(id = 42, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        vm.setDraft("черновик")
        vm.onBack()

        vm.clearCache()

        assertNull(cache().loadSession(100L))
        assertEquals("черновик", cache().drafts()[42L], "clearing the cache must not delete unsent text")
        assertEquals(listOf(chat), vm.state.value.chats, "the live session stays as it is")
    }

    @Test
    fun logoutDropsCachedSessionAndDrafts() {
        val chat = Chat(id = 42, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        vm.setDraft("черновик")
        vm.onBack()

        vm.logout()

        assertNull(cache().loadSession(100L))
        assertTrue(cache().drafts().isEmpty(), "the next user must not see the previous one's drafts")
    }

    @Test
    fun startsOnLoginWhenNoToken() {
        val vm = viewModel()
        assertEquals(Screen.LOGIN, vm.state.value.screen)
    }

    @Test
    fun autoLoginWithTokenSyncsToChats() {
        val chat = Chat(id = 7, title = "Чат", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        val s = vm.state.value
        assertEquals(Screen.CHATS, s.screen)
        assertEquals(listOf(chat), s.chats)
        assertEquals(100L, s.account?.userId)
        assertFalse(s.reconnecting)
        assertEquals(100L, prefs.userId)
    }

    @Test
    fun onlineUsersFromSyncArePublishedToState() {
        fake.online = setOf(200L, 300L)
        val vm = loggedIn()
        assertEquals(setOf(200L, 300L), vm.state.value.onlineUsers)
    }

    @Test
    fun submitCodeSuccessGoesToChats() {
        fake.codeResult = CodeResult.Success("fresh-token")
        val vm = viewModel()
        vm.submitCode("123456")
        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertEquals("fresh-token", prefs.token)
    }

    @Test
    fun forgottenPasswordRestoresViaEmailAndSignsIn() {
        fake.codeResult = CodeResult.NeedPassword(trackId = "track-1", hint = null, email = "a***@mail.ru")
        val vm = viewModel()
        vm.submitCode("123456")
        vm.startPasswordRestore()
        assertEquals(Screen.PASSWORD_RESTORE, vm.state.value.screen)
        assertEquals(
            RestoreStep.EMAIL_CODE,
            vm.state.value.restore
                ?.step,
        )
        assertEquals(
            "a***@mail.ru",
            vm.state.value.restore
                ?.email,
        )

        vm.restoreSubmitCode(" 424242 ")
        assertEquals(
            RestoreStep.NEW_PASSWORD,
            vm.state.value.restore
                ?.step,
        )

        vm.restoreSubmitPassword("new-secret", "typo")
        assertEquals(
            RestoreStep.NEW_PASSWORD,
            vm.state.value.restore
                ?.step,
        ) // mismatch: stays
        vm.restoreSubmitPassword("new-secret", "new-secret")
        assertEquals(
            RestoreStep.HINT,
            vm.state.value.restore
                ?.step,
        )

        vm.restoreSubmitHint("  ")
        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertEquals("restored-token", prefs.token)
        assertNull(vm.state.value.restore)
        // Same track throughout, a blank hint skipped (neither validated nor sent).
        assertEquals(
            listOf("send:track-1", "check:track-1:424242", "validatePassword:new-secret", "restore:track-1:new-secret:null"),
            fake.restoreCalls,
        )
    }

    @Test
    fun forgottenPasswordNeedsARecoveryEmail() {
        fake.codeResult = CodeResult.NeedPassword(trackId = "track-1", hint = null, email = null)
        val vm = viewModel()
        vm.submitCode("123456")
        vm.startPasswordRestore()
        assertEquals(Screen.PASSWORD, vm.state.value.screen)
        assertTrue(fake.restoreCalls.isEmpty())
    }

    @Test
    fun expiredRestoreTrackGoesBackToThePhoneStep() {
        fake.codeResult = CodeResult.NeedPassword(trackId = "track-1", hint = null, email = "a***@mail.ru")
        fake.restoreCodeFailure = AuthSessionExpiredException("Время на вход истекло, запросите код ещё раз")
        val vm = viewModel()
        vm.submitCode("123456")
        vm.startPasswordRestore()
        vm.restoreSubmitCode("111111")
        assertEquals(Screen.LOGIN, vm.state.value.screen)
        assertEquals("Время на вход истекло, запросите код ещё раз", vm.state.value.error)
    }

    @Test
    fun submitCodeNeedPasswordGoesToPasswordScreen() {
        fake.codeResult = CodeResult.NeedPassword(trackId = "track-1", hint = "подсказка")
        val vm = viewModel()
        vm.submitCode("123456")
        val s = vm.state.value
        assertEquals(Screen.PASSWORD, s.screen)
        assertEquals("подсказка", s.passwordHint)
        assertNull(prefs.token)
    }

    @Test
    fun submitCodeNeedRegisterGoesToRegisterScreen() {
        fake.codeResult = CodeResult.NeedRegister
        val vm = viewModel()
        vm.submitCode("123456")
        assertEquals(Screen.REGISTER, vm.state.value.screen)
    }

    @Test
    fun submitCodePasswordRequiredNotSetShowsRestrictedScreenAndRetryReturnsToLogin() {
        fake.codeResult = CodeResult.PasswordRequiredNotSet
        val vm = viewModel()
        vm.submitCode("123456")
        assertEquals(Screen.LOGIN_RESTRICTED, vm.state.value.screen)
        assertNull(prefs.token)
        vm.restartLogin()
        assertEquals(Screen.LOGIN, vm.state.value.screen)
        assertNull(vm.state.value.error)
    }

    @Test
    fun submitCodeSuspendedProfileShowsTheRecoveryFlavourOfRestrictedScreen() {
        fake.codeError = ProfileSuspendedException("Профиль заблокирован")
        val vm = viewModel()
        vm.submitCode("123456")

        val s = vm.state.value
        assertEquals(Screen.LOGIN_RESTRICTED, s.screen)
        assertTrue(s.loginSuspended, "the suspended flavour, not the password dead end")
        assertEquals("Профиль заблокирован", s.loginRestrictedDetail)
        assertEquals("https://go.max.ru/recovery", s.recoveryUrl)
        assertNull(prefs.token)

        vm.restartLogin()
        assertFalse(vm.state.value.loginSuspended, "the flavour resets with the screen")
    }

    @Test
    fun openChatThenBackReturnsToChats() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        assertEquals(Screen.CHAT, vm.state.value.screen)
        vm.onBack()
        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertNull(vm.state.value.currentChat)
    }

    @Test
    fun canGoBackReflectsNavigationDepth() {
        val vm = loggedIn()
        assertTrue(vm.canGoBack(Screen.CHAT, Tab.CHATS))
        assertTrue(vm.canGoBack(Screen.USER, Tab.CHATS))
        assertTrue(vm.canGoBack(Screen.CHATS, Tab.CONTACTS))
        assertFalse(vm.canGoBack(Screen.CHATS, Tab.CHATS))
        assertFalse(vm.canGoBack(Screen.LOGIN, Tab.CHATS))
    }

    @Test
    fun openUserFetchesProfileThenCloseReturnsToChats() {
        val vm = loggedIn()
        fake.userToReturn = UserInfo(id = 5, name = "Полное Имя", description = "био")
        vm.openUser(5)
        val s = vm.state.value
        assertEquals(Screen.USER, s.screen)
        assertEquals("Полное Имя", s.viewingUser?.name)
        vm.closeUser()
        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertNull(vm.state.value.viewingUser)
    }

    @Test
    fun selectTabThenBackResetsToChatsTab() {
        val vm = loggedIn()
        vm.selectTab(Tab.CONTACTS)
        assertEquals(Tab.CONTACTS, vm.state.value.tab)
        vm.onBack()
        assertEquals(Tab.CHATS, vm.state.value.tab)
    }

    @Test
    fun incomingMessageForOpenChatIsMarkedReadWhenTheEndIsVisible() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        fake.emitIncoming(
            Message(id = "m1", cid = null, chatId = 42, senderId = 200, text = "привет", time = 1000),
        )

        val msgs = vm.state.value.messages
        assertEquals(1, msgs.size)
        assertEquals("m1", msgs.first().id)
        assertTrue(fake.markReadCalls.isEmpty())
        vm.markChatReadAtEnd(42L, "m1")
        // The mark is the message's own time, not "now" (which would also cover newer messages).
        assertEquals(Triple(42L, "m1", 1000L), fake.markReadCalls.single())
    }

    @Test
    fun pinningShowsAtOnceAndARefusalPutsTheOldPinBack() {
        val old = Message(id = "p0", cid = null, chatId = -5, senderId = 200, text = "старый", time = 1)
        val chat = Chat(id = -5, title = "Группа", lastMessageText = null, lastEventTime = 1, pinnedMessage = old)
        val msg = Message(id = "p1", cid = null, chatId = -5, senderId = 200, text = "важно", time = 2)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.setPinned(msg, pin = true)
        assertEquals(
            "p1",
            vm.state.value.currentChat
                ?.pinnedMessage
                ?.id,
        )
        assertEquals(-5L to "p1", fake.pinCalls.last())

        fake.pinFailure = RuntimeException("chat.denied")
        vm.setPinned(msg, pin = false)

        assertEquals(-5L to null, fake.pinCalls.last(), "unpinning sends no message id")
        assertEquals(
            "p1",
            vm.state.value.currentChat
                ?.pinnedMessage
                ?.id,
            "refused: the pin stays",
        )
        assertEquals("chat.denied", vm.state.value.notice)
    }

    @Test
    fun aChatPushUpdatesTheOpenChatsPinnedBarAndKeepsItsMute() {
        val chat = Chat(id = -5, title = "Группа", lastMessageText = null, lastEventTime = 1, muted = true)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        val pinned = Message(id = "p1", cid = null, chatId = -5, senderId = 200, text = "важно", time = 2)
        fake.emitChatUpdate(chat.copy(muted = false, pinnedMessage = pinned))

        assertEquals(
            "p1",
            vm.state.value.currentChat
                ?.pinnedMessage
                ?.id,
        )
        assertTrue(
            vm.state.value.currentChat!!
                .muted,
        )
        assertTrue(
            vm.state.value.chats
                .single()
                .muted,
        )
    }

    private fun photoMessage(
        id: String,
        time: Long,
    ) = Message(
        id = id,
        cid = null,
        chatId = -5,
        senderId = 200,
        text = "",
        time = time,
        media = listOf(MediaAttach(MediaType.PHOTO, "u$id", 1, 1)),
    )

    @Test
    fun mediaTabPagesBackFromTheNewestMessageAndShowsNewestFirst() {
        fake.history = listOf(Message(id = "last", cid = null, chatId = -5, senderId = 200, text = "hi", time = 9))
        fake.chatMedia = listOf(photoMessage("a", 1), photoMessage("b", 5))
        val vm = loggedIn()

        vm.loadChatMedia(-5, MediaKind.MEDIA)

        assertEquals(listOf(-5L, listOf("PHOTO", "VIDEO"), "last", true), fake.chatMediaCalls.first())
        val media = vm.state.value.infoMedia!!
        assertEquals(listOf("b", "a"), media.items.map { it.id })
        assertFalse(media.loading)

        // A short page is the last one: scrolling on asks for nothing more.
        assertTrue(media.end)
        vm.loadChatMedia(-5, MediaKind.MEDIA, more = true)
        assertEquals(1, fake.chatMediaCalls.size)
    }

    @Test
    fun mediaTabFallsBackToTheLoadedMessagesWhenTheServerHasNone() {
        val chat = Chat(id = -5, title = "Г", lastMessageText = null, lastEventTime = 1)
        fake.history = listOf(photoMessage("p1", 3), Message(id = "t", cid = null, chatId = -5, senderId = 200, text = "текст", time = 4))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.loadChatMedia(-5, MediaKind.MEDIA)

        assertEquals(
            listOf("p1"),
            vm.state.value.infoMedia!!
                .items
                .map { it.id },
        )
    }

    @Test
    fun publicSearchShowsMoreWithTheMarkerAndFindsMessages() {
        val vm = loggedIn()
        fake.searchResultsToReturn = listOf(SearchResult(chatId = -9, title = "Канал", avatarUrl = null, isDialog = false))
        fake.searchMarker = 77L
        val hit = Message(id = "h1", cid = null, chatId = -9, senderId = 1, text = "отчёт готов", time = 3)
        fake.messageHits = listOf(MessageHit(hit, chat = null))

        vm.searchUsers("отчёт")
        assertTrue(fake.messageSearches.isEmpty(), "people search alone (the new-chat sheet) never searches messages")
        vm.searchAllMessages("отчёт")
        assertEquals(77L, vm.state.value.searchMarker)
        assertEquals(
            listOf(hit),
            vm.state.value.messageHits
                .map { it.message },
        )
        assertEquals(null to "отчёт", fake.messageSearches.single(), "the chat-list search looks through every chat")

        fake.searchResultsToReturn = listOf(SearchResult(chatId = -10, title = "Ещё канал", avatarUrl = null, isDialog = false))
        vm.searchMore()

        assertEquals(77L, fake.searchMarkersAsked.last())
        assertEquals(
            listOf(-9L, -10L),
            vm.state.value.searchResults
                .map { it.chatId },
        )
        assertNull(vm.state.value.searchMarker, "no marker back: nothing more to show")
    }

    @Test
    fun openingAMessageHitLoadsHistoryBackToItAndJumpsThere() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        // 120 messages: the first page holds the newest 50, the hit is the 10th oldest.
        fake.history = (1..120).map { Message(id = "m$it", cid = null, chatId = 42, senderId = 200, text = "t$it", time = it.toLong()) }
        val vm = loggedIn(listOf(chat))

        vm.openMessageHit(MessageHit(fake.history[9], chat = null))

        assertTrue(
            vm.state.value.messages
                .any { it.id == "m10" },
            "older pages were loaded down to the hit",
        )
        assertEquals("m10", vm.state.value.jumpTo)
        assertEquals(
            (1..120).map { "m$it" },
            vm.state.value.messages
                .map { it.id },
            "history stays contiguous",
        )
    }

    @Test
    fun blockingShowsAtOnceAndUnblockingFromTheListRevertsWhenRefused() {
        val vm = loggedIn()
        val user = UserInfo(300L, "Спамер")
        fake.userToReturn = user
        vm.openUser(300L)

        vm.setBlocked(user, true)
        assertTrue(
            vm.state.value.viewingUser!!
                .blocked,
        )
        assertEquals(300L to true, fake.blockCalls.single())

        fake.blockedToReturn = listOf(user.copy(blocked = true))
        vm.loadBlockedUsers()
        fake.blockFailure = RuntimeException("contact.not.found")
        vm.setBlocked(user, false)

        assertEquals(
            listOf(300L),
            vm.state.value.blockedUsers
                ?.map { it.id },
            "refused: still on the list",
        )
        assertTrue(
            vm.state.value.viewingUser!!
                .blocked,
        )
        assertEquals("contact.not.found", vm.state.value.notice)
    }

    @Test
    fun clearingHistoryEmptiesTheChatAtOnceAndARefusalBringsItBack() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = "привет", lastEventTime = 5)
        fake.history = listOf(Message(id = "m1", cid = null, chatId = 42, senderId = 200, text = "привет", time = 7))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        fake.clearFailure = RuntimeException("chat.denied")
        vm.clearHistory(chat)
        assertEquals(42L to 7L, fake.clearCalls.single(), "cleared up to the newest message we know of")
        assertEquals(
            listOf("m1"),
            vm.state.value.messages
                .map { it.id },
            "refused: the messages come back",
        )
        assertEquals(
            "привет",
            vm.state.value.chats
                .single()
                .lastMessageText,
        )
        assertEquals("chat.denied", vm.state.value.notice)

        fake.clearFailure = null
        vm.clearHistory(chat)
        assertTrue(
            vm.state.value.messages
                .isEmpty(),
        )
        assertNull(
            vm.state.value.chats
                .single()
                .lastMessageText,
        )
    }

    @Test
    fun markUnreadBadgesTheRowAndARefusalTakesTheBadgeOff() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = "a", lastEventTime = 9, lastMessageTime = 8)
        val vm = loggedIn(listOf(chat))

        vm.markUnread(chat)
        assertEquals(
            1,
            vm.state.value.chats
                .single()
                .unreadCount,
        )
        assertEquals(42L to 8L, fake.unreadMarks.single(), "the mark is the last message's time")

        fake.history = listOf(Message("read", null, 42, 200, "a", 8))
        vm.openChatById(chat.id)
        vm.markChatReadAtEnd(chat.id, "read")
        fake.unreadFailure = RuntimeException("chat.not.found")
        vm.markUnread(
            vm.state.value.chats
                .single(),
        )

        assertEquals(
            0,
            vm.state.value.chats
                .single()
                .unreadCount,
        )
        assertEquals("chat.not.found", vm.state.value.notice)
    }

    @Test
    fun aCallbackButtonIsBusyUntilTheServerHasThePress() {
        val vm = loggedIn()
        val button = BotButton("Да", type = "CALLBACK", payload = "yes", callbackId = "cb1")
        fake.pressGate = CompletableDeferred()

        vm.pressBotButton(button)
        vm.pressBotButton(button) // a second tap while busy is ignored
        assertEquals(setOf(button), vm.state.value.pressingButtons)

        fake.pressGate!!.complete(Unit)
        assertTrue(
            vm.state.value.pressingButtons
                .isEmpty(),
        )
        assertEquals(listOf(button), fake.pressed)

        vm.pressBotButton(BotButton("Сайт", "https://a.b", type = "LINK", callbackId = "cb1"))
        assertEquals(1, fake.pressed.size, "a link button is opened, not sent")
    }

    @Test
    fun reactionsSheetGroupsUsersByEmojiAndNamesStrangersInOneBatch() {
        val vm = loggedIn()
        fake.reactionUsers = listOf(301L to "❤️", 302L to "👍", 303L to "❤️")
        fake.usersToReturn = listOf(UserInfo(301L, "Аня"), UserInfo(303L, "Боря"))
        val msg =
            Message(id = "m1", cid = null, chatId = 42, senderId = 100, text = "x", time = 1, reactions = listOf(Reaction("❤️", 2, false)))

        vm.openReactions(msg)

        assertEquals(mapOf("❤️" to listOf(301L, 303L), "👍" to listOf(302L)), vm.state.value.reactedBy)
        assertEquals("Аня", vm.readerInfo(301L).name)
        assertEquals(listOf(listOf(301L, 302L, 303L)), fake.userBatches.takeLast(1))
    }

    @Test
    fun votingShowsAtOnceAndARefusalTakesTheVoteBack() {
        val chat = Chat(id = -5, title = "Г", lastMessageText = null, lastEventTime = 1)
        val poll = Poll(1, "Обед?", settings = 4, answers = listOf(PollAnswer(1, "Да"), PollAnswer(2, "Нет")))
        fake.history = listOf(Message(id = "p", cid = null, chatId = -5, senderId = 200, text = "", time = 3, poll = poll))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        fun live() =
            vm.state.value.messages
                .single()

        vm.vote(live(), setOf(2))
        assertEquals(listOf(false, true), live().poll!!.answers.map { it.mine })
        assertEquals(listOf(2), fake.votes.single())

        fake.voteFailure = RuntimeException("poll.denied")
        vm.vote(live(), live().poll!!.votesAfterTapping(2)!!)

        assertEquals(emptyList(), fake.votes.last(), "tapping our answer again retracts")
        assertEquals(listOf(false, true), live().poll!!.answers.map { it.mine }, "refused: the vote is back")
        assertEquals("poll.denied", vm.state.value.notice)
    }

    @Test
    fun aMultipleChoiceVoteGoesOutOnceAndTapsWhileItFliesAreIgnored() {
        val chat = Chat(id = -5, title = "Г", lastMessageText = null, lastEventTime = 1)
        val poll = Poll(1, "Что?", settings = 2, answers = listOf(PollAnswer(1, "А"), PollAnswer(2, "Б"), PollAnswer(3, "В")))
        fake.history = listOf(Message(id = "p", cid = null, chatId = -5, senderId = 200, text = "", time = 3, poll = poll))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        val gate = CompletableDeferred<Unit>()
        fake.voteGate = gate

        vm.vote(
            vm.state.value.messages
                .single(),
            setOf(1, 3),
        )
        vm.vote(
            vm.state.value.messages
                .single(),
            setOf(2),
        ) // in flight: ignored

        assertEquals(listOf(listOf(1, 3)), fake.votes.map { it.sorted() })
        gate.complete(Unit)
        assertEquals(
            listOf(true, false, true),
            vm.state.value.messages
                .single()
                .poll!!
                .answers
                .map { it.mine },
        )
        // Voted, no revote: nothing more goes out.
        vm.vote(
            vm.state.value.messages
                .single(),
            setOf(2),
        )
        assertEquals(1, fake.votes.size)
    }

    @Test
    fun ownSendAndDeleteUpdateTheChatRowAtOnce() {
        val other = Chat(id = 7, title = "Другой", lastMessageText = "позже", lastEventTime = 50)
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = "старое", lastEventTime = 10, lastMessageTime = 10)
        val old = Message(id = "m1", cid = null, chatId = 42, senderId = 200, text = "старое", time = 10)
        fake.history = listOf(old)
        val vm = loggedIn(listOf(other, chat))
        vm.openChat(chat)

        vm.sendMessage("новое")

        val row =
            vm.state.value.chats
                .first()
        assertEquals(42L, row.id, "the chat moves to the top")
        assertEquals("новое", row.lastMessageText)
        assertEquals(100L, row.lastSenderId)

        vm.deleteMessage(
            vm.state.value.messages
                .last(),
            forAll = true,
        )

        val after =
            vm.state.value.chats
                .first { it.id == 42L }
        assertEquals("старое", after.lastMessageText, "the row falls back to the message before")
        assertEquals(10L, after.lastMessageTime)
        assertEquals(10L, after.lastEventTime, "and so does its time")
        assertEquals(
            listOf(7L, 42L),
            vm.state.value.chats
                .map { it.id },
            "and its place in the list",
        )
    }

    @Test
    fun backFromTheProfileEditorOpenedInSettingsReturnsToSettings() {
        val vm = loggedIn()
        vm.selectTab(Tab.SETTINGS)
        fake.userToReturn = UserInfo(100L, "Тест", description = "о себе")

        vm.openEditProfile()
        assertEquals(
            "о себе",
            vm.state.value.viewingUser
                ?.description,
            "the bio is loaded, so saving won't wipe it",
        )
        vm.onBack()

        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertEquals(Tab.SETTINGS, vm.state.value.tab)
        assertNull(vm.state.value.viewingUser)
    }

    @Test
    fun groupLastSendersAreResolvedInOneBatch() {
        fake.usersToReturn = listOf(UserInfo(301L, "Лора Ш"), UserInfo(302L, "Иван"))
        val vm =
            loggedIn(
                listOf(
                    Chat(id = -1, title = "Г1", lastMessageText = "a", lastEventTime = 2, lastSenderId = 301),
                    Chat(id = -2, title = "Г2", lastMessageText = "b", lastEventTime = 1, lastSenderId = 302),
                ),
            )

        assertEquals(listOf(listOf(301L, 302L)), fake.userBatches)
        assertEquals(
            "Лора Ш",
            vm.state.value.groupMembers[301L]
                ?.name,
        )
    }

    @Test
    fun editKeepsTheFormattingItCanAndMarksTheBubbleEdited() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val bold = TextSpan("STRONG", from = 0, length = 5)
        val original = Message(id = "m1", cid = null, chatId = 42, senderId = 100, text = "Hello wrld", time = 5, spans = listOf(bold))
        fake.history = listOf(original)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.editMessage(original, "Hello world")

        val shown =
            vm.state.value.messages
                .single()
        assertTrue(shown.edited, "«изм.» shows at once, not after reopening the chat")
        assertEquals(listOf(bold), shown.spans)
        assertEquals(listOf(bold), fake.editedSpans.single())
    }

    @Test
    fun incomingMessageForOtherChatIsIgnored() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        fake.emitIncoming(
            Message(id = "x", cid = null, chatId = 999, senderId = 200, text = "другой чат", time = 1000),
        )
        assertTrue(
            vm.state.value.messages
                .none { it.id == "x" },
        )
    }

    @Test
    fun incomingMessageForBackgroundChatBumpsUnreadAndReorders() {
        val open = Chat(id = 42, title = "Открытый", lastMessageText = null, lastEventTime = 100)
        val other = Chat(id = 99, title = "Фоновый", lastMessageText = null, lastEventTime = 50)
        val vm = loggedIn(listOf(open, other))
        vm.openChat(open)

        fake.emitIncoming(
            Message(id = "b1", cid = null, chatId = 99, senderId = 200, text = "новое", time = 999),
        )

        val chats = vm.state.value.chats
        val bg = chats.first { it.id == 99L }
        assertEquals(1, bg.unreadCount)
        assertEquals("новое", bg.lastMessageText)
        assertEquals(99L, chats.first().id, "the chat with the newest message should sort first")
    }

    @Test
    fun incomingMessageForOpenChatKeepsItsUnreadBadgeUntilTheEndIsVisible() {
        val chat = Chat(id = 42, title = "Открытый", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        fake.emitIncoming(
            Message(id = "m1", cid = null, chatId = 42, senderId = 200, text = "привет", time = 1000),
        )
        assertEquals(
            1,
            vm.state.value.chats
                .first { it.id == 42L }
                .unreadCount,
        )
    }

    @Test
    fun unreadChatAfterFreshLoginLoadsBackToFirstUnreadWithoutMarkingTheTailRead() {
        val chat = Chat(42, "Группа", null, 80, unreadCount = 61, lastMessageTime = 80)
        val vm = loggedIn(listOf(chat))
        val myId = checkNotNull(vm.state.value.account).userId
        fake.history = (1L..80).map { time ->
            val sender = if (time == 70L) myId else myId + 1
            Message(time.toString(), null, 42, sender, "Сообщение $time", time)
        }

        vm.openChatById(42)

        val opened = vm.state.value
        assertEquals("19", opened.firstUnreadMessageId)
        assertEquals(80, opened.messages.size)
        assertEquals(61, opened.chats.single().unreadCount)
        assertTrue(fake.markReadCalls.isEmpty())

        vm.markChatReadAtEnd(42, "19")
        assertTrue(fake.markReadCalls.isEmpty())
        vm.markChatReadAtEnd(42, "80")
        vm.markChatReadAtEnd(42, "80")
        assertEquals(listOf(Triple(42L, "80", 80L)), fake.markReadCalls)
        assertEquals(0, vm.state.value.chats.single().unreadCount)
    }

    @Test
    fun livePresencePushTogglesOnlineUsers() {
        val vm = loggedIn()
        fake.emitPresence(Presence(userId = 200, online = true))
        assertTrue(200L in vm.state.value.onlineUsers)
        fake.emitPresence(Presence(userId = 200, online = false))
        assertFalse(200L in vm.state.value.onlineUsers)
    }

    @Test
    fun replySendsReplyToIdThenClearsBanner() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        val target = Message(id = "orig", cid = null, chatId = 42, senderId = 200, text = "вопрос", time = 5)
        vm.startReply(target)
        assertEquals(
            "orig",
            vm.state.value.replyingTo
                ?.id,
        )

        vm.sendMessage("ответ")
        assertEquals("orig", fake.lastReplyToId)
        assertNull(vm.state.value.replyingTo, "reply banner should clear after sending")
    }

    @Test
    fun toggleReactionAddsOptimisticallyAndCallsClient() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history = listOf(Message(id = "m1", cid = null, chatId = 42, senderId = 200, text = "hi", time = 5))
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.toggleReaction(
            vm.state.value.messages
                .first(),
            "❤️",
        )

        val r =
            vm.state.value.messages
                .first { it.id == "m1" }
                .reactions
                .first()
        assertEquals("❤️", r.emoji)
        assertEquals(1, r.count)
        assertTrue(r.mine)
        assertEquals(Triple(42L, "m1", "❤️"), fake.reactionCalls.last())
    }

    @Test
    fun toggleReactionRemovesWhenAlreadyMine() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history =
            listOf(
                Message(
                    id = "m1",
                    cid = null,
                    chatId = 42,
                    senderId = 200,
                    text = "hi",
                    time = 5,
                    reactions = listOf(Reaction("❤️", 1, mine = true)),
                ),
            )
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.toggleReaction(
            vm.state.value.messages
                .first(),
            "❤️",
        )

        assertTrue(
            vm.state.value.messages
                .first { it.id == "m1" }
                .reactions
                .isEmpty(),
        )
        // Cleared locally; the server is told via the dedicated remove (emoji = null).
        assertEquals(Triple(42L, "m1", null), fake.reactionCalls.last())
    }

    @Test
    fun reactionPushUpdatesCountsAndPreservesMyReaction() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history =
            listOf(
                Message(
                    id = "m1",
                    cid = null,
                    chatId = 42,
                    senderId = 200,
                    text = "hi",
                    time = 5,
                    reactions = listOf(Reaction("👍", 1, mine = true)),
                ),
            )
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        // Another party also reacts 👍 → count becomes 2; my reaction must stay highlighted.
        fake.emitReactionUpdate(ReactionUpdate(42, "m1", listOf(Reaction("👍", 2, mine = false))))

        val r =
            vm.state.value.messages
                .first { it.id == "m1" }
                .reactions
                .first()
        assertEquals(2, r.count)
        assertTrue(r.mine, "my own reaction flag must survive a count-only push")
    }

    @Test
    fun chatUpdatePushAddsNewChatToList() {
        val vm = loggedIn(emptyList())
        assertTrue(
            vm.state.value.chats
                .isEmpty(),
        )

        // e.g. another user starts a dialog, or we're added to a group.
        fake.emitChatUpdate(Chat(id = 77, title = "Новый чат", lastMessageText = "привет", lastEventTime = 9))

        val chats = vm.state.value.chats
        assertEquals(1, chats.size)
        assertEquals(77L, chats.first().id)
    }

    @Test
    fun chatUpdatePushReplacesExistingChat() {
        val chat = Chat(id = 5, title = "Чат", lastMessageText = "старое", lastEventTime = 1)
        val vm = loggedIn(listOf(chat))

        fake.emitChatUpdate(chat.copy(lastMessageText = "новое", lastEventTime = 50))

        assertEquals(1, vm.state.value.chats.size)
        assertEquals(
            "новое",
            vm.state.value.chats
                .first()
                .lastMessageText,
        )
    }

    @Test
    fun deleteCurrentChatRemovesItAndReturnsToList() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.deleteCurrentChat()

        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertTrue(
            vm.state.value.chats
                .none { it.id == 42L },
        )
        assertEquals(listOf(42L), fake.deletedChats)
        // Max can't delete a dialog for the other party, so we only delete our copy.
        assertEquals(false, fake.lastDeleteForAll)
    }

    @Test
    fun leaveCurrentGroupRemovesItAndReturnsToList() {
        val group = Chat(id = 7, title = "Группа", lastMessageText = null, lastEventTime = 1, isDialog = false)
        val vm = loggedIn(listOf(group))
        vm.openChat(group)

        vm.leaveCurrentGroup()

        assertEquals(Screen.CHATS, vm.state.value.screen)
        assertTrue(
            vm.state.value.chats
                .none { it.id == 7L },
        )
        assertEquals(listOf(7L), fake.leftGroups)
    }

    @Test
    fun readMarkFromOtherPartyFlipsOwnMessageToRead() {
        val chat = Chat(id = 42, title = "Диалог", lastMessageText = null, lastEventTime = 1)
        fake.history =
            listOf(
                Message(id = "mine", cid = 1, chatId = 42, senderId = 100, text = "моё", time = 500, status = MessageStatus.SENT),
            )
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        fake.emitReadMark(ReadMark(chatId = 42, userId = 200, mark = 1000))

        assertEquals(
            MessageStatus.READ,
            vm.state.value.messages
                .first { it.id == "mine" }
                .status,
        )
    }
}
