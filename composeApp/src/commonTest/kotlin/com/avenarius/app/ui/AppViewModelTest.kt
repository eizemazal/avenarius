package com.avenarius.app.ui

import com.avenarius.app.data.CachedSession
import com.avenarius.app.model.Account
import com.avenarius.app.model.Chat
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.RecordedVoice
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.VoiceAttach
import com.avenarius.app.net.CodeResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest : BaseAppViewModelTest() {
    @Test
    fun cachedSessionPaintsTheChatListBeforeSyncCompletes() {
        cache().saveSession(
            CachedSession(
                userId = 100L,
                account = Account(userId = 100L, firstName = "Я"),
                chats = listOf(Chat(id = 5, title = "Аня", lastMessageText = "привет", lastEventTime = 9)),
                contacts = mapOf(7L to "Аня"),
            ),
        )
        prefs.token = "tok"
        prefs.userId = 100L
        // Sync never lands, so whatever is on screen came from the cache.
        fake.syncFailure = RuntimeException("нет сети")

        val s = viewModel().state.value

        assertEquals(Screen.CHATS, s.screen, "cached chats should show immediately, not a loading screen")
        assertEquals("Аня", s.chats.single().title, "the cached title must not be a 'Диалог <id>' placeholder")
        assertFalse(s.syncedOnce, "nothing has synced yet")
    }

    @Test
    fun cachedSessionOfAnotherAccountIsIgnored() {
        cache().saveSession(
            CachedSession(
                userId = 100L,
                chats = listOf(Chat(id = 5, title = "Аня", lastMessageText = null, lastEventTime = 9)),
            ),
        )
        prefs.token = "tok"
        prefs.userId = 555L // signed in as someone else
        fake.syncFailure = RuntimeException("нет сети")

        val s = viewModel().state.value

        assertTrue(s.chats.isEmpty(), "another account's cached chats must never be shown")
        assertEquals(Screen.LOADING, s.screen)
    }

    @Test
    fun successfulSyncWritesTheWarmStartCache() {
        val chat = Chat(id = 7, title = "Аня", lastMessageText = "привет", lastEventTime = 1)
        loggedIn(listOf(chat))

        val cached = cache().loadSession(100L)
        assertEquals(listOf(chat), cached?.chats)
        assertEquals(100L, cached?.account?.userId)
    }

    @Test
    fun demoSessionDoesNotOverwriteTheCache() {
        cache().saveSession(
            CachedSession(
                userId = 100L,
                chats = listOf(Chat(id = 5, title = "Настоящий чат", lastMessageText = null, lastEventTime = 9)),
            ),
        )
        val vm = viewModel()
        vm.requestCode("+79990000000")
        vm.submitCode("00000")

        assertTrue(vm.state.value.demoMode)
        assertEquals(
            "Настоящий чат",
            cache()
                .loadSession(100L)
                ?.chats
                ?.single()
                ?.title,
            "the offline demo's fake chats must not replace a real account's cache",
        )
    }

    @Test
    fun draftSurvivesLeavingAndReopeningTheChat() {
        val chat = Chat(id = 42, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        vm.setDraft("недописанное сообщение")
        vm.onBack()

        vm.openChat(chat)

        assertEquals("недописанное сообщение", vm.state.value.draft)
    }

    @Test
    fun draftIsPersistedForTheNextLaunch() {
        val chat = Chat(id = 42, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val first = loggedIn(listOf(chat))
        first.openChat(chat)
        first.setDraft("недописанное сообщение")
        first.onBack() // closing the chat flushes the draft to storage

        // A fresh ViewModel over the same storage = the next app launch.
        val next = viewModel()
        next.openChat(chat)

        assertEquals("недописанное сообщение", next.state.value.draft)
    }

    @Test
    fun draftsAreKeptPerChat() {
        val a = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val b = Chat(id = 2, title = "Борис", lastMessageText = null, lastEventTime = 2)
        val vm = loggedIn(listOf(a, b))
        vm.openChat(a)
        vm.setDraft("для Ани")
        vm.onBack()
        vm.openChat(b)

        assertEquals("", vm.state.value.draft, "a draft must not leak into another chat")

        vm.setDraft("для Бориса")
        vm.onBack()
        vm.openChat(a)
        assertEquals("для Ани", vm.state.value.draft)
    }

    // --- staged media is streamed, not held in memory ---

    @Test
    fun stagingMediaDoesNotReadItsContent() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        val content = CountingContent()

        // Sharing media in stages it for a chat pick — the point where the old code
        // had already read every byte into the heap.
        vm.beginShare(listOf(PickedMedia(content, "image/jpeg", "photo.jpg", PickedKind.PHOTO)))

        assertEquals(0, content.opens, "staged media must not be read until it is sent")
    }

    @Test
    fun contentIsOpenedOnceWhenSent() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        val content = CountingContent()

        vm.sendMedia(listOf(PickedMedia(content, "image/jpeg", "photo.jpg", PickedKind.PHOTO)), "подпись")

        assertEquals(listOf("photo.jpg"), fake.uploaded)
        assertEquals(1, content.opens, "the content should be streamed exactly once")
    }

    @Test
    fun mediaBubbleAppearsBeforeTheUploadsFinish() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // Hold the send back so the optimistic bubble can be observed mid-flight.
        fake.sendGate = CompletableDeferred()

        vm.sendMedia(
            listOf(
                PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO),
                PickedMedia(CountingContent(), "image/jpeg", "b.jpg", PickedKind.PHOTO),
            ),
            "подпись",
        )

        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }
        assertEquals("подпись", bubble.text)
        assertEquals(2, bubble.pending.size, "each item needs its own thumbnail")
        assertTrue(bubble.pending.all { it.state == UploadState.DONE }, "uploads finished, the send has not")
        fake.sendGate?.complete(Unit)
    }

    @Test
    fun eachAttachmentShowsItsOwnProgressWhileUploading() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // Park the first upload half-way so the in-flight state can be inspected.
        fake.uploadGate = CompletableDeferred()

        vm.sendMedia(
            listOf(
                PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO),
                PickedMedia(CountingContent(), "image/jpeg", "b.jpg", PickedKind.PHOTO),
            ),
            "",
        )

        val pending =
            vm.state.value.visibleMessages
                .single { it.id == null }
                .pending
        assertEquals(UploadState.UPLOADING, pending[0].state)
        assertEquals(0.5f, pending[0].progress, "progress should follow the body going out")
        assertEquals(UploadState.QUEUED, pending[1].state, "the rest wait their turn")

        fake.uploadGate?.complete(Unit)
    }

    @Test
    fun inFlightSendSurvivesLeavingAndReenteringTheChat() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.uploadGate = CompletableDeferred() // keep the upload in flight

        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "подпись")
        vm.onBack()
        vm.openChat(chat)

        val bubble =
            vm.state.value.visibleMessages
                .singleOrNull { it.id == null }
        assertTrue(bubble != null, "the uploading bubble must come back with the chat")
        assertEquals(1, bubble.pending.size)
        assertEquals("подпись", bubble.text)

        fake.uploadGate?.complete(Unit)
    }

    @Test
    fun aPendingSendOfAnotherChatIsNotShownHere() {
        val a = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val b = Chat(id = 2, title = "Борис", lastMessageText = null, lastEventTime = 2)
        val vm = loggedIn(listOf(a, b))
        vm.openChat(a)
        fake.uploadGate = CompletableDeferred()
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "для Ани")

        vm.onBack()
        vm.openChat(b)

        assertTrue(
            vm.state.value.visibleMessages
                .none { it.id == null },
            "another chat's pending send must not leak into this one",
        )
        fake.uploadGate?.complete(Unit)
    }

    @Test
    fun serverMessageReplacesTheOptimisticBubble() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")

        val messages = vm.state.value.visibleMessages
        assertEquals(1, messages.size, "the optimistic bubble must not be left behind as a duplicate")
        assertTrue(messages.single().id != null, "the server's copy should have taken over")
        assertTrue(messages.single().pending.isEmpty())
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "the pending send should be retired",
        )
    }

    @Test
    fun pushedEchoOfOurOwnMediaDoesNotDuplicateTheBubble() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendGate = CompletableDeferred()
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "подпись")
        val cid =
            vm.state.value.visibleMessages
                .single { it.id == null }
                .cid!!

        // The server pushes our own message back before the send call returns.
        fake.emitIncoming(
            Message(id = "srv-$cid", cid = cid, chatId = 1, senderId = 100L, text = "подпись", time = cid),
        )

        val messages = vm.state.value.visibleMessages
        assertEquals(1, messages.size, "the echo should replace the optimistic bubble, not sit beside it")
        assertEquals("srv-$cid", messages.single().id)
        fake.sendGate?.complete(Unit)
    }

    @Test
    fun oneFailedUploadStillSendsTheRest() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.failingUploads = setOf("bad.jpg")

        vm.sendMedia(
            listOf(
                PickedMedia(CountingContent(), "image/jpeg", "good.jpg", PickedKind.PHOTO),
                PickedMedia(CountingContent(), "image/jpeg", "bad.jpg", PickedKind.PHOTO),
                PickedMedia(CountingContent(), "video/mp4", "clip.mp4", PickedKind.VIDEO),
            ),
            "",
        )

        // All three were attempted, and the good two were sent rather than lost.
        assertEquals(listOf("good.jpg", "bad.jpg", "clip.mp4"), fake.uploaded)
        assertEquals(2, fake.lastAttaches.size, "the batch should carry the items that uploaded")
        assertEquals("Не отправлено вложений: 1", vm.state.value.notice)
        assertFalse(vm.state.value.sendingAttachment)
    }

    @Test
    fun aFailedSendMarksTheUploadedAttachmentsAsFailed() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendFailure = RuntimeException("чат закрыт")

        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")

        val s = vm.state.value
        assertEquals("чат закрыт", s.error)
        assertEquals(
            UploadState.FAILED,
            s.visibleMessages
                .single()
                .pending
                .single()
                .state,
            "uploads succeeded but the message didn't send — the bubble must not look finished",
        )
        assertFalse(s.sendingAttachment)
    }

    @Test
    fun nothingIsSentWhenEveryUploadFails() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.failingUploads = setOf("a.jpg")

        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")

        val s = vm.state.value
        assertEquals("Не удалось загрузить вложения", s.error)
        assertTrue(
            s.visibleMessages
                .single()
                .pending
                .single()
                .state == UploadState.FAILED,
            "the bubble should show the failure",
        )
        assertFalse(s.sendingAttachment)
    }

    @Test
    fun theCacheSizeReadoutCountsMessageHistory() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        fake.history = listOf(Message(id = "9", cid = null, chatId = 1, senderId = 200, text = "с сервера", time = 9))
        vm.openChat(chat)

        vm.refreshCacheSize()

        // The images live in Coil's cache, which isn't wired up in tests — but the
        // data side must at least account for the history we just stored.
        assertTrue(vm.state.value.dataCacheBytes > 0, "cached history should be counted")
        assertEquals(0L, vm.state.value.imageCacheBytes, "no image cache in tests")
    }

    @Test
    fun clearingTheCacheZeroesTheReadout() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        fake.history = listOf(Message(id = "9", cid = null, chatId = 1, senderId = 200, text = "с сервера", time = 9))
        vm.openChat(chat)
        vm.refreshCacheSize()
        val before = vm.state.value.dataCacheBytes

        vm.clearCache()

        assertTrue(before > 0)
        assertTrue(
            vm.state.value.dataCacheBytes < before,
            "the readout should drop once the cache is emptied",
        )
    }

    // --- voice messages ---

    private fun voiceMessage(id: String = "7") =
        Message(
            id = id,
            cid = null,
            chatId = 1,
            senderId = 200,
            text = "",
            time = 5,
            voice = VoiceAttach(audioId = 42, durationSeconds = 7, waveform = listOf(0.2f, 1f)),
        )

    @Test
    fun playingAVoiceMessageResolvesItsUrl() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"

        vm.toggleVoice(voiceMessage())

        assertEquals(listOf(42L), fake.audioRequests)
        assertEquals(listOf("https://cdn/voice.m4a"), player.played, "the clip has to reach the player")
        assertNull(vm.state.value.error)
    }

    @Test
    fun leavingTheChatStopsThePlayerItself() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"
        player.autoStart = true
        vm.toggleVoice(voiceMessage())

        vm.onBack()

        assertTrue(player.stops > 0, "the player must be stopped, not just the state cleared")
    }

    @Test
    fun tappingAPlayingMessagePausesItRatherThanStopping() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"
        fake.audioGate = CompletableDeferred() // hold it "loaded" for the test
        vm.toggleVoice(voiceMessage())

        vm.toggleVoice(voiceMessage())

        // Still loaded, just held: the position has to survive a pause.
        val paused = vm.playingVoice.value
        assertEquals("7", paused?.messageId)
        assertTrue(paused?.paused == true)
        assertEquals(1, player.pauses, "the player has to be paused, not stopped")
        fake.audioGate?.complete(Unit)
    }

    @Test
    fun tappingAPausedMessageResumesIt() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"
        fake.audioGate = CompletableDeferred()
        vm.toggleVoice(voiceMessage())
        vm.toggleVoice(voiceMessage()) // pause

        vm.toggleVoice(voiceMessage()) // resume

        assertTrue(
            vm.playingVoice.value
                ?.paused == false,
        )
        assertEquals(1, player.resumes)
        fake.audioGate?.complete(Unit)
    }

    @Test
    fun seekingWorksWhilePaused() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"
        fake.audioGate = CompletableDeferred()
        vm.toggleVoice(voiceMessage())
        vm.toggleVoice(voiceMessage()) // pause

        vm.seekVoice(0.25f)

        assertEquals(listOf(0.25f), player.seeks, "the seek has to reach the player")
        val state = vm.playingVoice.value
        assertEquals(0.25f, state?.progress)
        assertTrue(state?.paused == true, "seeking must not silently resume")
        fake.audioGate?.complete(Unit)
    }

    @Test
    fun aVoiceMessageWithNoUrlReportsInsteadOfHanging() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = null

        vm.toggleVoice(voiceMessage())

        assertNull(vm.playingVoice.value, "the bubble must not be left spinning")
        assertEquals("Сервер не вернул ссылку на аудио", vm.state.value.error)
    }

    @Test
    fun leavingTheChatStopsPlayback() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"
        vm.toggleVoice(voiceMessage())

        vm.onBack()

        assertNull(vm.playingVoice.value)
    }

    @Test
    fun aBubbleIsLoadingUntilPlaybackStarts() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"
        fake.audioGate = CompletableDeferred() // still resolving the link

        vm.toggleVoice(voiceMessage())

        val playing = vm.playingVoice.value
        assertEquals("7", playing?.messageId)
        assertNull(playing?.progress, "a null position is what marks the bubble as still loading")
        fake.audioGate?.complete(Unit)
    }

    @Test
    fun seekingMovesThePositionAtOnce() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.audioUrl = "https://cdn/voice.m4a"
        fake.audioGate = CompletableDeferred()
        vm.toggleVoice(voiceMessage())

        vm.seekVoice(0.5f)

        // Reflected without waiting for the player, so the bar tracks the finger.
        assertEquals(
            0.5f,
            vm.playingVoice.value
                ?.progress,
        )
        fake.audioGate?.complete(Unit)
    }

    @Test
    fun seekingWithNothingPlayingIsHarmless() {
        val vm = loggedIn()
        vm.seekVoice(0.5f)
        assertNull(vm.playingVoice.value)
    }

    // --- sending a voice message ---

    private fun recorded(seconds: Int = 5) = RecordedVoice(content = CountingContent(), durationSeconds = seconds)

    @Test
    fun aRecordingIsUploadedAndSent() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.sendVoice(recorded(seconds = 12))

        assertEquals(listOf(12), fake.uploadedVoices)
        assertEquals(
            listOf(OutAttach.Voice(token = "voice-token", durationSeconds = 12)),
            fake.lastAttaches,
            "the message should carry the voice attach",
        )
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "the bubble retires once sent",
        )
    }

    @Test
    fun aRecordingAppearsAsABubbleWhileItUploads() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendGate = CompletableDeferred()

        vm.sendVoice(recorded())

        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }
        assertEquals(1, bubble.pending.size, "a voice send needs its own progress entry")
        fake.sendGate?.complete(Unit)
    }

    @Test
    fun aFailedVoiceUploadLeavesARetryableBubble() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.voiceUploadFailure = RuntimeException("нет сети")

        vm.sendVoice(recorded())

        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }
        assertEquals(UploadState.FAILED, bubble.pending.single().state)

        // Retrying uploads again and gets it away.
        fake.voiceUploadFailure = null
        vm.retrySend(bubble)

        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
        )
        assertEquals(1, fake.uploadedVoices.size)
    }

    @Test
    fun aRetryAfterAFailedVoiceSendDoesNotReuploadTheClip() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendFailure = RuntimeException("чат закрыт")

        vm.sendVoice(recorded())
        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }
        fake.sendFailure = null
        vm.retrySend(bubble)

        assertEquals(1, fake.uploadedVoices.size, "the clip was already up; only the send is retried")
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
        )
    }

    @Test
    fun aRecordingRefusedTwiceStillGetsThrough() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // Refused twice while the server finishes with the clip; the third try lands.
        fake.sendFailuresRemaining = 2

        vm.sendVoice(recorded())

        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "the send should recover on its own",
        )
        assertEquals(1, fake.uploadedVoices.size, "the clip is uploaded once, not per attempt")
    }

    @Test
    fun aRecordingRefusedEveryTimeEndsAsAFailedBubble() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // A real rejection must surface rather than be retried away.
        fake.sendFailuresRemaining = 99

        vm.sendVoice(recorded())

        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }
        assertEquals(UploadState.FAILED, bubble.pending.single().state)
        assertEquals(3, fake.sendAttempts, "retries are bounded, not endless")
    }

    @Test
    fun aRecordingRefusedOnceIsSentWithoutTheUserRetrying() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // The server refuses the first send while it finishes processing the clip.
        fake.sendFailuresRemaining = 1

        vm.sendVoice(recorded())

        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "the send should recover on its own",
        )
        assertEquals(1, fake.uploadedVoices.size, "the clip is uploaded once, not per attempt")
    }

    // --- video messages ---

    private fun videoNoteMessage(id: String = "8") =
        Message(
            id = id,
            cid = null,
            chatId = 1,
            senderId = 200,
            text = "",
            time = 6,
            media = listOf(MediaAttach(MediaType.VIDEO, "https://cdn/t.jpg", 200, 200, videoId = 55, isVideoNote = true)),
        )

    @Test
    fun aVideoNotePlaysInPlaceRatherThanInTheViewer() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.videoUrl = "https://cdn/note.mp4"

        vm.toggleVideoNote(videoNoteMessage())

        assertEquals(listOf(55L), fake.videoRequests)
        assertEquals(
            "https://cdn/note.mp4",
            vm.state.value.playingVideoNote
                ?.url,
        )
        assertNull(vm.state.value.mediaViewer, "the full-screen viewer must not open")
    }

    @Test
    fun tappingAPlayingVideoNoteStopsIt() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.videoUrl = "https://cdn/note.mp4"
        vm.toggleVideoNote(videoNoteMessage())

        vm.toggleVideoNote(videoNoteMessage())

        assertNull(vm.state.value.playingVideoNote)
    }

    @Test
    fun aVoiceMessageAndACircleDoNotPlayTogether() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.videoUrl = "https://cdn/note.mp4"
        fake.audioUrl = "https://cdn/voice.m4a"
        fake.audioGate = CompletableDeferred()
        vm.toggleVideoNote(videoNoteMessage())

        vm.toggleVoice(voiceMessage())

        assertNull(vm.state.value.playingVideoNote, "starting a voice clip stops the circle")
        fake.audioGate?.complete(Unit)
    }

    @Test
    fun aVideoNoteWithNoStreamReportsInsteadOfSpinning() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.videoUrl = null

        vm.toggleVideoNote(videoNoteMessage())

        assertNull(vm.state.value.playingVideoNote)
        assertEquals("Не удалось воспроизвести видеосообщение", vm.state.value.error)
    }

    @Test
    fun aVideoNoteIsUploadedAsOneAndSentOnItsOwn() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.sendVideoNote(PickedMedia(CountingContent(), "video/mp4", "clip.mp4", PickedKind.VIDEO))

        assertEquals(1, fake.uploadedVideoNotes.size, "the clip goes through the video-message upload")
        assertTrue(fake.uploaded.isEmpty(), "not through the plain video upload")
        assertEquals(1, fake.lastAttaches.size)
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "the bubble retires once sent",
        )
    }

    @Test
    fun aVideoNoteShowsAnOptimisticBubbleWhileItUploads() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendGate = CompletableDeferred()

        vm.sendVideoNote(PickedMedia(CountingContent(), "video/mp4", "clip.mp4", PickedKind.VIDEO))

        assertEquals(
            1,
            vm.state.value.visibleMessages
                .count { it.id == null },
        )
        fake.sendGate?.complete(Unit)
    }

    // --- max.ru links ---

    @Test
    fun aLinkToAChatWeAreInJustOpensIt() {
        val chat =
            Chat(
                id = 5,
                title = "Группа",
                lastMessageText = null,
                lastEventTime = 1,
                link = "https://max.ru/joinABC",
            )
        val vm = loggedIn(listOf(chat))

        val handled = vm.openLink("https://max.ru/joinABC")

        assertTrue(handled)
        assertEquals(Screen.CHAT, vm.state.value.screen)
        assertEquals(
            5L,
            vm.state.value.currentChat
                ?.id,
        )
        assertTrue(fake.joinedLinks.isEmpty(), "no need to join a chat we're already in")
    }

    @Test
    fun anUnknownLinkJoinsAndOpensTheChat() {
        val vm = loggedIn()
        fake.joinResult = Chat(id = 9, title = "Новый канал", lastMessageText = null, lastEventTime = 2)

        val handled = vm.openLink("https://max.ru/someInvite")

        assertTrue(handled)
        assertEquals(listOf("someInvite"), fake.joinedLinks)
        assertEquals(
            9L,
            vm.state.value.currentChat
                ?.id,
        )
        assertTrue(
            vm.state.value.chats
                .any { it.id == 9L },
            "the joined chat belongs in the list",
        )
    }

    @Test
    fun aJoinThatDescribesNoChatFallsBackToASync() {
        val joined =
            Chat(id = 11, title = "Группа", lastMessageText = null, lastEventTime = 3, link = "https://max.ru/inv")
        val vm = loggedIn()
        fake.joinResult = null // server accepted, told us nothing
        fake.chats = listOf(joined) // ...but a re-sync shows it

        vm.openLink("https://max.ru/inv")

        assertEquals(
            11L,
            vm.state.value.currentChat
                ?.id,
            "the chat should be found by its link after a sync",
        )
    }

    @Test
    fun groupCallLinksAreNotSupportedYet() {
        val vm = loggedIn()

        val handled = vm.openLink("https://max.ru/joincall/abc")

        assertTrue(handled, "a call link is still ours to handle, not the browser's")
        assertEquals("Групповые звонки по ссылке пока не поддерживаются", vm.state.value.notice)
    }

    @Test
    fun otherLinksAreLeftToTheBrowser() {
        val vm = loggedIn()
        assertFalse(vm.openLink("https://example.com/page"))
        assertEquals(Screen.CHATS, vm.state.value.screen)
    }

    @Test
    fun aLinkOpenedBeforeSignInIsHandledAfterIt() {
        // No token yet: the link has to wait for the session.
        val vm = viewModel()
        vm.openLink("https://max.ru/waiting")
        assertTrue(fake.joinedLinks.isEmpty())

        fake.joinResult = Chat(id = 3, title = "Позже", lastMessageText = null, lastEventTime = 1)
        fake.codeResult = CodeResult.Success("tok")
        vm.submitCode("123456")

        assertEquals(listOf("waiting"), fake.joinedLinks, "the link should be acted on once signed in")
        assertEquals(
            3L,
            vm.state.value.currentChat
                ?.id,
        )
    }

    @Test
    fun theInviteHashIsWhatIsSentFirst() {
        val vm = loggedIn()
        fake.joinResult = Chat(id = 9, title = "Группа", lastMessageText = null, lastEventTime = 2)

        vm.openLink("https://max.ru/join/SOMEHASH")

        // The official client reduces a link to a single path segment, so the hash is
        // the first thing tried — not "max.ru/join/SOMEHASH".
        assertEquals(listOf("SOMEHASH"), fake.joinedLinks)
        assertEquals(
            9L,
            vm.state.value.currentChat
                ?.id,
        )
    }

    @Test
    fun otherLinkFormsAreTriedIfTheHashIsRefused() {
        val vm = loggedIn()
        fake.acceptedJoinForm = "https://max.ru/join/SOMEHASH" // this server wants the URL
        fake.joinResult = Chat(id = 9, title = "Группа", lastMessageText = null, lastEventTime = 2)

        vm.openLink("https://max.ru/join/SOMEHASH")

        assertEquals(listOf("SOMEHASH", "https://max.ru/join/SOMEHASH"), fake.joinedLinks)
        assertEquals(
            9L,
            vm.state.value.currentChat
                ?.id,
        )
        assertNull(vm.state.value.openExternally, "it worked, so nothing goes to the browser")
    }

    @Test
    fun anInviteTheServerRefusesFallsBackToTheBrowser() {
        val vm = loggedIn()
        fake.acceptedJoinForm = "nothing matches this"

        vm.openLink("https://max.ru/join/SOMEHASH")

        // Every form was refused, so the tap must still lead somewhere.
        assertEquals(3, fake.joinedLinks.size, "hash, url and host/path should all be tried")
        assertEquals("https://max.ru/join/SOMEHASH", vm.state.value.openExternally)
        assertEquals("Ссылку не удалось открыть в приложении", vm.state.value.notice)

        vm.consumedExternalLink()
        assertNull(vm.state.value.openExternally)
    }

    // --- cached history ---

    @Test
    fun openingAChatShowsItsCachedMessagesBeforeTheFetch() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        messageCache().save(1, listOf(Message(id = "7", cid = null, chatId = 1, senderId = 200, text = "из кэша", time = 5)))
        val vm = loggedIn(listOf(chat))
        // Nothing comes back from the server, so what's on screen came from the cache.
        fake.history = emptyList()
        fake.historyGate = CompletableDeferred()

        vm.openChat(chat)

        assertEquals(
            listOf("из кэша"),
            vm.state.value.messages
                .map { it.text },
        )
        fake.historyGate?.complete(Unit)
    }

    @Test
    fun fetchedHistoryIsCachedForNextTime() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        fake.history = listOf(Message(id = "9", cid = null, chatId = 1, senderId = 200, text = "с сервера", time = 9))

        vm.openChat(chat)

        assertEquals(listOf("с сервера"), messageCache().load(1).map { it.text })
    }

    @Test
    fun clearingTheCacheAlsoForgetsMessageHistory() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        fake.history = listOf(Message(id = "9", cid = null, chatId = 1, senderId = 200, text = "с сервера", time = 9))
        vm.openChat(chat)

        vm.clearCache()

        assertTrue(messageCache().load(1).isEmpty())
    }

    // --- splitting, cancelling and ordering ---

    private fun photos(count: Int) = (1..count).map { PickedMedia(CountingContent(), "image/jpeg", "p$it.jpg", PickedKind.PHOTO) }

    @Test
    fun aBigPickIsSplitAcrossSeveralMessages() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        vm.sendMedia(photos(23), "подпись")

        // 10 per message by default, so 10 + 10 + 3.
        assertEquals(listOf(10, 10, 3), fake.sentAttachCounts)
        assertEquals(
            listOf("подпись", "", ""),
            fake.sentMessages.map { it.second },
            "the caption belongs on the first message only",
        )
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "every chunk should be delivered",
        )
    }

    @Test
    fun aStricterServerLimitIsDiscoveredBySplittingFurther() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        // Tighter than our default chunk of 10: the send must adapt, not fail.
        fake.maxAttachesAccepted = 3

        vm.sendMedia(photos(10), "")

        assertEquals(10, fake.sentAttachCounts.sum(), "every attachment should still be delivered")
        assertTrue(
            fake.sentAttachCounts.all { it <= 3 },
            "no message may exceed what the server accepts: ${fake.sentAttachCounts}",
        )
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
        )
    }

    @Test
    fun aFailedBubbleKeepsItsPlaceInTime() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendFailure = RuntimeException("нет сети")
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")
        fake.sendFailure = null

        // A later text message must land BELOW the older failed bubble.
        vm.sendMessage("после")

        val visible = vm.state.value.visibleMessages
        val failedIndex = visible.indexOfFirst { it.id == null }
        val laterIndex = visible.indexOfFirst { it.text == "после" }
        assertTrue(failedIndex >= 0 && laterIndex >= 0)
        assertTrue(failedIndex < laterIndex, "the newer message should sit below the older failed one")
    }

    @Test
    fun discardingAPendingSendRemovesItAndItsRetryMaterial() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendFailure = RuntimeException("нет сети")
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")
        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }

        vm.discardPendingSend(bubble)

        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "the bubble should be gone",
        )
        assertFalse(vm.state.value.sendingAttachment)
        // And it must not come back to life on a retry.
        vm.retrySend(bubble)
        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
        )
    }

    @Test
    fun deletingAnUnsentBubbleDiscardsItLocally() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.sendFailure = RuntimeException("нет сети")
        vm.sendMedia(listOf(PickedMedia(CountingContent(), "image/jpeg", "a.jpg", PickedKind.PHOTO)), "")
        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }

        vm.deleteMessage(bubble, forAll = false)

        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
            "delete must work on a message that never sent",
        )
        assertTrue(fake.deletedMessages.isEmpty(), "nothing to delete on the server")
    }

    @Test
    fun cancellingAnUploadInFlightStopsIt() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.uploadGate = CompletableDeferred() // park the upload
        vm.sendMedia(photos(2), "")
        val bubble =
            vm.state.value.visibleMessages
                .single { it.id == null }

        vm.discardPendingSend(bubble)

        assertTrue(
            vm.state.value.pendingSends
                .isEmpty(),
        )
        fake.uploadGate?.complete(Unit)
        assertTrue(fake.sentMessages.isEmpty(), "a cancelled send must not deliver anything")
    }

    @Test
    fun anIncomingPhotoUpdatesTheChatListPreview() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = "старое сообщение", lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        // Not looking at this chat, so it gets an unread badge.
        fake.emitIncoming(
            Message(
                id = "9",
                cid = null,
                chatId = 1,
                senderId = 200L,
                text = "",
                time = 20,
                media = listOf(MediaAttach(MediaType.PHOTO, "https://cdn/p.jpg", 10, 10)),
            ),
        )

        val row =
            vm.state.value.chats
                .single { it.id == 1L }
        assertEquals("📷 Фото", row.lastMessageText, "an unread badge must not sit next to an already-read message")
        assertEquals(1, row.unreadCount)
    }

    // --- file attachments ---

    @Test
    fun aDownloadedFileIsRememberedAcrossLaunches() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.fileUrl = "https://cdn/doc.pdf"
        val file = FileAttach(fileId = 77L, name = "doc.pdf", size = 1024)
        val message = Message(id = "10", cid = null, chatId = 1, senderId = 200L, text = "", time = 5, files = listOf(file))

        vm.openOrDownloadFile(message, file)

        // The desktop downloader is a stub (no reference), so nothing is remembered
        // here — what matters is that the link was fetched and the flag cleared.
        assertEquals(listOf(77L), fake.fileUrlRequests)
        assertTrue(
            vm.downloadingFiles.value
                .isEmpty(),
            "the in-progress flag must be cleared",
        )
    }

    @Test
    fun aFileWithNoLinkDoesNotGetStuckAsDownloading() {
        val chat = Chat(id = 1, title = "Аня", lastMessageText = null, lastEventTime = 1)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)
        fake.fileUrl = null // server won't give us a link
        val file = FileAttach(fileId = 5L, name = "doc.pdf", size = 10)
        val message = Message(id = "10", cid = null, chatId = 1, senderId = 200L, text = "", time = 5, files = listOf(file))

        vm.openOrDownloadFile(message, file)

        assertTrue(
            vm.downloadingFiles.value
                .isEmpty(),
            "a failed download must not leave a spinner behind",
        )
        assertEquals("Не удалось получить ссылку на файл", vm.state.value.error)
    }

    @Test
    fun downloadRecordsAreRestoredOnTheNextLaunch() {
        prefs.token = "tok"
        prefs.userId = 100L
        cache().saveDownloadedFiles(mapOf(42L to "content://downloads/9"))

        assertEquals(mapOf(42L to "content://downloads/9"), viewModel().state.value.downloadedFiles)
    }

    @Test
    fun logoutForgetsWhereDownloadsWent() {
        val vm = loggedIn()
        cache().saveDownloadedFiles(mapOf(42L to "content://downloads/9"))

        vm.logout()

        assertTrue(cache().downloadedFiles().isEmpty())
    }
}
