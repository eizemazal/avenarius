package com.avenarius.app.net

import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.IceServer
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MaxLink
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.utils.io.ByteReadChannel
import io.ktor.websocket.Frame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeSignalingSocket : SignalingSocket {
    val frames = Channel<Frame>(Channel.UNLIMITED)
    override val incoming: ReceiveChannel<Frame> get() = frames
    val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
    var closed = false

    override suspend fun send(text: String) {
        sent += text
    }

    override suspend fun close() {
        closed = true
        frames.close()
    }
}

private class FakeCallEngine(
    private val offer: suspend () -> String = { "offer-sdp" },
    private val answer: String = "answer-sdp",
) : CallEngine {
    override val events = MutableSharedFlow<CallEngineEvent>(replay = 4, extraBufferCapacity = 16)

    val remoteDescriptions = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    val remoteCandidates = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String?, Int?>>()

    @Volatile var failSetRemote = false

    @Volatile var micOn = true

    @Volatile var camOn = true

    @Volatile var speakerOn: Boolean? = null

    @Volatile var switchCameraCount = 0

    @Volatile var closed = false

    override suspend fun createOffer(): String = offer()

    override suspend fun setRemoteDescription(
        type: String,
        sdp: String,
    ) {
        if (failSetRemote) error("bad remote sdp")
        remoteDescriptions += type to sdp
    }

    override suspend fun createAnswer(): String = answer

    override fun addRemoteCandidate(
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
    ) {
        remoteCandidates += Triple(candidate, sdpMid, sdpMLineIndex)
    }

    override fun setMicEnabled(enabled: Boolean) {
        micOn = enabled
    }

    override fun setCameraEnabled(enabled: Boolean) {
        camOn = enabled
    }

    override fun setSpeakerEnabled(enabled: Boolean) {
        speakerOn = enabled
    }

    override fun switchCamera() {
        switchCameraCount++
    }

    override fun close() {
        closed = true
    }
}

private class FakeSignalingClient(
    override val remoteSdp: MutableSharedFlow<CallSignaling.RemoteSdp> = MutableSharedFlow(replay = 4, extraBufferCapacity = 8),
    private val beforeMediaUpdate: suspend (Boolean, Boolean) -> Unit = { _, _ -> },
    private val beforeCandidate: suspend (String) -> Unit = {},
) : CallSignalingClient {
    override val remoteCandidate = MutableSharedFlow<CallSignaling.RemoteCandidate>(replay = 4, extraBufferCapacity = 16)

    override val events = MutableSharedFlow<CallSignaling.SignalingEvent>(replay = 4, extraBufferCapacity = 16)

    @Volatile var connected = false

    @Volatile var acceptedArgs: Pair<Boolean, Boolean>? = null
    val mediaUpdates = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
    val sentSdps = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, String>>()
    val sentCandidates = java.util.concurrent.CopyOnWriteArrayList<String>()
    val sentNegotiation = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, String>>()
    val hangups = java.util.concurrent.CopyOnWriteArrayList<String>()

    @Volatile var closed = false

    override suspend fun connect() {
        connected = true
    }

    override suspend fun sendSdp(
        participantId: Long,
        type: String,
        sdp: String,
    ) {
        sentNegotiation += participantId to type
        sentSdps += Triple(participantId, type, sdp)
    }

    override suspend fun sendCandidate(
        participantId: Long,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        usernameFragment: String?,
    ) {
        beforeCandidate(candidate)
        sentNegotiation += participantId to candidate
        sentCandidates += candidate
    }

    override suspend fun acceptCall(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    ) {
        acceptedArgs = micEnabled to cameraEnabled
    }

    override suspend fun changeMediaSettings(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    ) {
        beforeMediaUpdate(micEnabled, cameraEnabled)
        mediaUpdates += micEnabled to cameraEnabled
    }

    override suspend fun hangup(reason: String) {
        hangups += reason
    }

    override fun close() {
        closed = true
    }
}

private suspend fun awaitCondition(
    timeoutMs: Long = 3_000,
    predicate: () -> Boolean,
) {
    withTimeout(timeoutMs) {
        while (!predicate()) {
            delay(10)
        }
    }
}

class CallSessionAndSignalingTest {
    private val sampleSetup =
        CallSetup(
            conversationId = "conv-1",
            internalId = 100L,
            externalId = "1",
            wsEndpoint = "wss://sfu.example/ws2?token=abc",
            iceServers = listOf(IceServer(listOf("stun:stun.example:3478"))),
        )

    @Test
    fun conferenceCreatesAndJoinsMutedAndHandlesSfuOfferAndParticipantDeparture(): Unit =
        runBlocking {
            val invite = MaxLink.JoinCall("invite-token")
            val created = CompletableDeferred<Unit>()
            val joined = CompletableDeferred<MaxLink.JoinCall>()
            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun createGroupCall(): MaxLink.JoinCall {
                        created.complete(Unit)
                        return invite
                    }

                    override suspend fun joinGroupCall(invite: MaxLink.JoinCall): CallSetup {
                        joined.complete(invite)
                        return sampleSetup
                    }
                }
            val engine = FakeCallEngine()
            val socket = FakeSignalingSocket()
            val url = CompletableDeferred<String>()
            val http = HttpClient(MockEngine { respondOk() })
            val session =
                CallSession(
                    api = api,
                    nowMs = { 123L },
                    engineFactory = { _, video ->
                        assertFalse(video)
                        engine
                    },
                    signalingFactory = { setup, target ->
                        CallSignaling(setup, target, http) { _, endpoint ->
                            url.complete(endpoint)
                            socket
                        }
                    },
                )
            try {
                session.enterGroupCall()
                withTimeout(3_000) { created.await() }
                assertEquals(invite, withTimeout(3_000) { joined.await() })
                assertTrue("tgt=start" in withTimeout(3_000) { url.await() })
                assertFalse(engine.micOn)
                assertEquals(invite.url, session.state.value?.inviteUrl)

                socket.frames.send(Frame.Text("""{"notification":"connection","conversation":{"topology":"SERVER"}}"""))
                val offer = "v=0\r\na=ssrc:17 cname:a\r\na=ssrc:17 msid:a\r\na=ssrc:23 cname:b\r\n"
                val frame =
                    """{"notification":"producer-updated","sessionId":42,"description":{"sdp":${JsonPrimitive(offer)}}}"""
                socket.frames.send(Frame.Text(frame))
                awaitCondition { socket.sent.any { "accept-producer" in it } }
                assertEquals(listOf("offer" to offer), engine.remoteDescriptions)
                val commands = socket.sent.map { Json.parseToJsonElement(it).jsonObject }
                assertEquals(
                    listOf("accept-call", "change-media-settings", "allocate-consumer", "accept-producer"),
                    commands.map { it["command"]?.jsonPrimitive?.content },
                )
                val media = commands.first()["mediaSettings"]!!.jsonObject
                assertEquals(JsonPrimitive(false), media["isAudioEnabled"])
                assertEquals(JsonPrimitive(42), commands.last()["sessionId"])
                assertEquals(listOf("17", "23"), commands.last()["ssrcs"]?.jsonArray?.map { it.jsonPrimitive.content })

                engine.events.emit(CallEngineEvent.Connected)
                awaitCondition { session.state.value?.status == CallStatus.ACTIVE }
                socket.frames.send(Frame.Text("""{"notification":"hungup","participantId":35,"reason":"HUNGUP"}"""))
                socket.frames.send(Frame.Text("ping"))
                awaitCondition { "pong" in socket.sent }
                socket.frames.send(Frame.Text(frame))
                awaitCondition { socket.sent.count { "accept-producer" in it } == 2 }
                assertEquals(CallStatus.ACTIVE, session.state.value?.status)
                socket.frames.send(Frame.Text("""{"notification":"closed-conversation"}"""))
                awaitCondition { session.state.value?.status == CallStatus.ENDED }
            } finally {
                session.hangup()
                http.close()
            }
        }

    @Test
    fun demoMaxApiAndMaxApiDefaultsCoverage() =
        runBlocking {
            val demo = DemoMaxApi()
            assertTrue(demo.isConnected)
            assertNull(demo.recoveryUrl)
            assertNotNull(demo.typing)
            assertNotNull(demo.incoming)
            assertNotNull(demo.readMarks)
            assertNotNull(demo.presence)
            assertNotNull(demo.reactionUpdates)
            assertNotNull(demo.chatUpdates)
            assertNotNull(demo.deletions)
            assertNotNull(demo.incomingCalls)
            assertNotNull(demo.drops)

            demo.connect("d", "m")
            demo.sendTyping(1L)
            val p = Privacy(hideOnline = true)
            assertEquals(p, demo.updatePrivacy(p))
            demo.setChatMuted(1L, true)
            assertEquals(5, demo.startAuth("+7999"))
            assertEquals(CodeResult.Success("demo"), demo.checkCode("12345"))
            assertEquals("demo", demo.register("A", "B"))
            assertEquals("demo", demo.checkPassword("pw", "tr"))

            val sync = demo.sync("demo")
            assertTrue(sync.chats.any { it.id == DemoFixtures.WORK })
            assertTrue(demo.fetchHistory(DemoFixtures.WORK, Long.MAX_VALUE).isNotEmpty())
            assertEquals(emptyList<Message>(), demo.fetchHistory(999999L, 0L))

            val sent = demo.sendMessage(3L, "hi", 10L)
            assertEquals(10L, sent.cid)
            val fwd = assertNotNull(demo.forwardMessage(3L, assertNotNull(sent.id), 3L, 11L))
            assertEquals(11L, fwd.cid)
            assertEquals(sent.text, fwd.text)

            val content =
                object : MediaContent {
                    override val size: Long = 1L
                    override val previewModel: Any? = null

                    override fun openChannel(): ByteReadChannel = ByteReadChannel(byteArrayOf(1))
                }
            assertEquals(OutAttach.Photo(""), demo.uploadPhoto(content, "a.jpg", "image/jpeg"))
            assertTrue(demo.uploadVideo(content, "v.mp4", "video/mp4").videoId > 0L)
            assertEquals(OutAttach.VideoNote("", 3), demo.uploadVideoNote(content, 3))
            assertEquals(OutAttach.Voice("", 4), demo.uploadVoice(content, 4))
            assertTrue(demo.uploadFile(content, "f.bin", "application/octet-stream").fileId > 0L)

            demo.editMessage(3L, "1", "new")
            demo.deleteMessages(3L, listOf("1"), forAll = true)
            demo.updateProfile("N", null, null, null)
            demo.markRead(3L, "1", 100L)
            demo.reportHostReachability()
            demo.setReaction(3L, "1", "👍")
            demo.deleteChat(3L, 100L, false)
            assertNull(demo.joinByLink("https://max.ru/x"))
            demo.approveQrLogin("qr")
            assertTrue(demo.getChatMembers(DemoFixtures.WORK).any { it.id == DemoFixtures.ALICE })
            assertEquals(emptyMap(), demo.getReadMarks(3L))
            assertTrue(demo.getReadMarks(DemoFixtures.WORK).isNotEmpty())
            val newGroup = demo.createGroup("G", listOf(2L), null)
            demo.addMembers(newGroup, listOf(3L))
            demo.setAdmin(newGroup, 3L, true)
            demo.removeMember(newGroup, 3L)
            demo.leaveGroup(newGroup)
            assertTrue(demo.getChatMembers(newGroup).isEmpty())
            assertEquals(2L, demo.findByPhone("+7").userId)
            demo.addContact(2L, "A")
            assertEquals(3L, demo.dialogChatId(1L, 2L))
            assertEquals("Алиса Демидова", demo.fetchUser(2L)?.name)
            assertEquals("Пользователь", demo.fetchUser(999L)?.name)
            assertTrue(demo.searchChats("q").results.isEmpty())
            assertEquals("Алиса Демидова", demo.fetchContactName(2L))
            assertNull(demo.fetchContactName(999L))
            assertNull(demo.getVideoUrl(1L, 1L, 1L))
            assertNull(demo.getAudioUrl(1L, 1L, 1L, null))
            assertNull(demo.getFileUrl(1L, 1L, 1L))
            demo.hangupCall("c", "HUNGUP", 2L)
            demo.disconnect()

            assertFailsWith<IllegalStateException> { demo.startCall(2L, false) }
            assertFailsWith<IllegalStateException> { demo.acceptCall("c", 2L, false) }

            // MaxApi default throws
            assertFailsWith<IllegalStateException> { demo.twoFaCreateTrack() }
            assertFailsWith<IllegalStateException> { demo.twoFaDetails(null) }
            assertFailsWith<IllegalStateException> { demo.twoFaValidatePassword("t", "p") }
            assertFailsWith<IllegalStateException> { demo.twoFaValidateHint("t", "h") }
            assertFailsWith<IllegalStateException> { demo.twoFaVerifyEmail("t", "e") }
            assertFailsWith<IllegalStateException> { demo.twoFaCheckEmail("t", "1") }
            assertFailsWith<IllegalStateException> { demo.twoFaCheckPassword("t", "p") }
            assertFailsWith<IllegalStateException> { demo.twoFaSet("t", "p", null, false, false) }
            assertFailsWith<IllegalStateException> { demo.twoFaRemove("t") }
            assertFailsWith<IllegalStateException> { demo.restoreSendEmailCode("t") }
            assertFailsWith<IllegalStateException> { demo.restoreCheckEmailCode("t", "1") }
            assertFailsWith<IllegalStateException> { demo.restorePassword("t", "p", null) }

            // Also invoke MaxApi.getReadMarks default implementation on a minimal MaxApi
            val minimalApi =
                object : MaxApi by demo {
                    override suspend fun getReadMarks(chatId: Long): Map<Long, Long> = emptyMap()
                }
            assertEquals(emptyMap(), minimalApi.getReadMarks(1L))
        }

    @Test
    fun callSignalingRoutesAllFramesAndSendsCommands() =
        runBlocking {
            // Test withRequiredParams both with and without existing query params
            val urlNoQuery = withRequiredParams("wss://sfu.example/ws2", "start")
            assertTrue(urlNoQuery.startsWith("wss://sfu.example/ws2?platform=ANDROID"))
            assertTrue(urlNoQuery.contains("&tgt=start"))
            val urlPreset = withRequiredParams("wss://sfu.example/ws2?platform=IOS", "accept")
            assertTrue(urlPreset.contains("platform=IOS"))
            assertFalse(urlPreset.contains("platform=ANDROID"))

            val fakeSocket = FakeSignalingSocket()
            var connectedUrl = ""
            val sig =
                CallSignaling(
                    setup = sampleSetup,
                    tgt = "accept",
                    http = HttpClient(MockEngine { respondOk() }),
                    socketFactory = { _, url ->
                        connectedUrl = url
                        fakeSocket
                    },
                )

            // Sending before connect is a safe no-op
            sig.hangup("BEFORE_CONNECT")
            assertTrue(fakeSocket.sent.isEmpty())

            val events = Channel<CallSignaling.SignalingEvent>(Channel.UNLIMITED)
            val sdps = Channel<CallSignaling.RemoteSdp>(Channel.UNLIMITED)
            val cands = Channel<CallSignaling.RemoteCandidate>(Channel.UNLIMITED)
            val c1 = launch(start = CoroutineStart.UNDISPATCHED) { sig.events.collect { events.send(it) } }
            val c2 = launch(start = CoroutineStart.UNDISPATCHED) { sig.remoteSdp.collect { sdps.send(it) } }
            val c3 = launch(start = CoroutineStart.UNDISPATCHED) { sig.remoteCandidate.collect { cands.send(it) } }

            sig.connect()
            assertTrue(connectedUrl.contains("tgt=accept"))

            // Outgoing commands
            sig.sendSdp(42L, "offer", "v=0")
            sig.sendCandidate(42L, "cand:1", "0", 0, "ufrag")
            sig.sendCandidate(42L, "candidate:2 1 udp 2122252543 10.0.0.1 5000 typ host ufrag autoUfrag", null, null, null)
            sig.acceptCall(micEnabled = true, cameraEnabled = false)
            sig.changeMediaSettings(micEnabled = false, cameraEnabled = true)
            sig.hangup("HUNGUP")
            assertEquals(7, fakeSocket.sent.size)
            val firstSentJson = Json.parseToJsonElement(fakeSocket.sent[0]).jsonObject
            assertEquals("transmit-data", firstSentJson["command"]?.jsonPrimitive?.content)
            assertEquals("USER", firstSentJson["participantType"]?.jsonPrimitive?.content)
            val autoUfragJson =
                Json
                    .parseToJsonElement(fakeSocket.sent[2])
                    .jsonObject["data"]
                    ?.jsonObject
                    ?.get("candidate")
                    ?.jsonObject
            assertEquals("autoUfrag", autoUfragJson?.get("usernameFragment")?.jsonPrimitive?.content)
            assertEquals(
                88L,
                extractParticipantId(Json.parseToJsonElement("""{"peerId":"88"}""").jsonObject),
            )
            assertEquals(
                99L,
                extractParticipantId(Json.parseToJsonElement("""{"participant":{"id":99}}""").jsonObject),
            )

            // Inbound frames: ping -> pong, non-JSON ignored, binary frame, and every notification kind
            fakeSocket.frames.send(Frame.Text("ping"))
            fakeSocket.frames.send(Frame.Text("not-json"))
            fakeSocket.frames.send(
                Frame.Binary(
                    true,
                    """{"notification":"connection"}""".encodeToByteArray(),
                ),
            )
            fakeSocket.frames.send(
                Frame.Text(
                    """{"notification":"transmitted-data","participantId":"55","data":{"sdp":{"type":"offer","sdp":"v=0"},"candidate":{"candidate":"ice:1","sdpMid":"0","sdpMLineIndex":1}}}""",
                ),
            )
            fakeSocket.frames.send(Frame.Text("""{"notification":"accepted-call","participantId":55}"""))
            fakeSocket.frames.send(Frame.Text("""{"notification":"registered-peer","participantId":56}"""))
            fakeSocket.frames.send(Frame.Text("""{"notification":"media-settings-changed","participantId":55}"""))
            fakeSocket.frames.send(Frame.Text("""{"type":"response","response":"accept-call","participantIds":["77"]}"""))
            fakeSocket.frames.send(Frame.Text("""{"notification":"custom-kind"}"""))
            fakeSocket.frames.send(Frame.Text("""{"notification":"hungup","reason":"BUSY"}"""))

            awaitCondition { fakeSocket.sent.contains("pong") }
            assertEquals("v=0", withTimeout(3_000) { sdps.receive() }.sdp)
            assertEquals("ice:1", withTimeout(3_000) { cands.receive() }.candidate)

            val collected = mutableListOf<CallSignaling.SignalingEvent>()
            repeat(7) { collected += withTimeout(3_000) { events.receive() } }
            assertTrue(collected.any { it is CallSignaling.SignalingEvent.Connected })
            assertTrue(collected.any { it == CallSignaling.SignalingEvent.Accepted(55L) })
            assertTrue(collected.any { it == CallSignaling.SignalingEvent.PeerRegistered(56L) })
            assertTrue(collected.any { it is CallSignaling.SignalingEvent.MediaSettingsChanged })
            assertTrue(collected.any { it == CallSignaling.SignalingEvent.PeerRegistered(77L) })
            assertTrue(collected.any { it is CallSignaling.SignalingEvent.Other && it.kind == "custom-kind" })
            assertTrue(collected.any { it == CallSignaling.SignalingEvent.Hungup("BUSY") })

            // Clean server close emits Hungup("connection closed")
            fakeSocket.frames.close()
            assertEquals(CallSignaling.SignalingEvent.Hungup("connection closed"), withTimeout(3_000) { events.receive() })

            sig.close()
            c1.cancel()
            c2.cancel()
            c3.cancel()

            // Exception during receive emits Hungup("connection lost")
            val errSocket = FakeSignalingSocket()
            val errSig =
                CallSignaling(
                    setup = sampleSetup,
                    http = HttpClient(MockEngine { respondOk() }),
                    socketFactory = { _, _ -> errSocket },
                )
            val errEvents = Channel<CallSignaling.SignalingEvent>(Channel.UNLIMITED)
            val errCollector = launch(start = CoroutineStart.UNDISPATCHED) { errSig.events.collect { errEvents.send(it) } }
            errSig.connect()
            errSocket.frames.close(RuntimeException("boom"))
            assertEquals(CallSignaling.SignalingEvent.Hungup("connection lost"), withTimeout(3_000) { errEvents.receive() })
            errSig.close()
            errCollector.cancel()
        }

    @Test
    fun lateOutgoingSetupIsCanceledWithoutCreatingMediaOrChangingTheNextCall() =
        runBlocking {
            val requested = Channel<Long>(Channel.UNLIMITED)
            val lateSetup = CompletableDeferred<CallSetup>()
            val hangups = Channel<Triple<String, String, Long?>>(Channel.UNLIMITED)
            val connectedSetups = Channel<String>(Channel.UNLIMITED)
            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup {
                        requested.send(peerId)
                        return if (peerId == 2L) lateSetup.await() else sampleSetup.copy(conversationId = "next")
                    }

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) {
                        hangups.send(Triple(conversationId, reason, peerId))
                    }
                }
            val session =
                CallSession(
                    api = api,
                    nowMs = { 0 },
                    engineFactory = { _, _ -> FakeCallEngine() },
                    signalingFactory = { setup, _ ->
                        check(connectedSetups.trySend(setup.conversationId).isSuccess)
                        FakeSignalingClient()
                    },
                )
            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                assertEquals(2L, withTimeout(3_000) { requested.receive() })
                session.hangup()
                assertEquals(CallStatus.ENDED, session.state.value?.status)
                assertNull(session.engine)
                session.clear()

                session.placeCall(peerId = 4L, chatId = 5L, isVideo = false)
                assertEquals(4L, withTimeout(3_000) { requested.receive() })
                assertEquals("next", withTimeout(3_000) { connectedSetups.receive() })
                lateSetup.complete(sampleSetup.copy(conversationId = "late"))

                assertEquals(Triple<String, String, Long?>("late", "CANCELED", 2L), withTimeout(3_000) { hangups.receive() })
                assertTrue(connectedSetups.tryReceive().isFailure)
                val current = assertNotNull(session.state.value)
                assertEquals("next", current.conversationId)
                assertEquals(4L, current.peerId)
                assertEquals(CallStatus.DIALING, current.status)
            } finally {
                session.hangup()
                lateSetup.complete(sampleSetup)
            }
        }

    @Test
    fun callerFlushesBufferedIceOnlyAfterSendingLocalSdp() =
        runBlocking {
            val firstSendStarted = CompletableDeferred<Unit>()
            val releaseFirstSend = CompletableDeferred<Unit>()
            val call =
                OutgoingCallFixture(
                    signaling =
                        FakeSignalingClient { candidate ->
                            if (candidate == "early-ice") {
                                firstSendStarted.complete(Unit)
                                releaseFirstSend.await()
                            }
                        },
                )
            val session = call.session
            val engine = call.engine
            val signaling = call.signaling
            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitCondition { signaling.connected }

                engine.events.emit(CallEngineEvent.LocalCandidate("early-ice", "0", 0))
                engine.events.emit(CallEngineEvent.LocalCandidate("queued-ice", "0", 0))
                engine.events.emit(CallEngineEvent.RemoteVideo(true))
                awaitCondition {
                    session.state.value
                        ?.media
                        ?.remoteVideoActive == true
                }
                assertTrue(signaling.sentNegotiation.isEmpty())

                signaling.events.emit(CallSignaling.SignalingEvent.PeerRegistered(500L))
                withTimeout(3_000) { firstSendStarted.await() }
                engine.events.emit(CallEngineEvent.LocalCandidate("late-ice", "0", 0))
                releaseFirstSend.complete(Unit)
                awaitCondition { signaling.sentCandidates.size == 3 }

                assertEquals(
                    listOf(500L to "offer", 500L to "early-ice", 500L to "queued-ice", 500L to "late-ice"),
                    signaling.sentNegotiation,
                )
                signaling.remoteSdp.emit(CallSignaling.RemoteSdp("answer", "peer-answer", 500L))
                awaitCondition { engine.remoteDescriptions == listOf("answer" to "peer-answer") }
            } finally {
                session.hangup()
                releaseFirstSend.complete(Unit)
            }
        }

    @Test
    fun remoteOfferDuringFallbackUsesItsParticipantAndDiscardsOldIceCredentials() =
        runBlocking {
            val offerStarted = CompletableDeferred<Unit>()
            val releaseOffer = CompletableDeferred<Unit>()
            val answer = "v=0\r\na=ice-ufrag:new\r\n"
            val call =
                OutgoingCallFixture(
                    signaling = FakeSignalingClient(remoteSdp = MutableSharedFlow()),
                    engine =
                        FakeCallEngine(
                            offer = {
                                offerStarted.complete(Unit)
                                releaseOffer.await()
                                "v=0\r\na=ice-ufrag:old\r\n"
                            },
                            answer = answer,
                        ),
                )
            val signaling = call.signaling
            val session = call.session
            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitCondition { signaling.connected }
                signaling.events.emit(CallSignaling.SignalingEvent.PeerRegistered(500L))
                withTimeout(3_000) { offerStarted.await() }

                call.engine.events.emit(CallEngineEvent.LocalCandidate("candidate:old ufrag old", "0", 0))
                // The second rendezvous proves the collector has already handed off the first offer.
                withTimeout(3_000) {
                    signaling.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "server-offer", 777L))
                    signaling.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "server-reoffer", 777L))
                }
                releaseOffer.complete(Unit)
                awaitCondition { signaling.sentSdps.size >= 2 }
                call.engine.events.emit(CallEngineEvent.LocalCandidate("candidate:new ufrag new", "0", 0))
                awaitCondition { signaling.sentCandidates.contains("candidate:new ufrag new") }
                assertEquals(List(2) { Triple(777L, "answer", answer) }, signaling.sentSdps.toList())
                assertEquals(listOf("candidate:new ufrag new"), signaling.sentCandidates.toList())
                assertEquals(777L to "candidate:new ufrag new", signaling.sentNegotiation.last())
            } finally {
                session.hangup()
                releaseOffer.complete(Unit)
            }
        }

    @Test
    fun answerToASupersededOfferIsIgnored() =
        runBlocking {
            val call = OutgoingCallFixture()
            val session = call.session
            val signaling = call.signaling
            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitCondition { signaling.connected }
                signaling.events.emit(CallSignaling.SignalingEvent.PeerRegistered(500L))
                awaitCondition { signaling.sentSdps.size == 1 }
                assertEquals(Triple(500L, "offer", "offer-sdp"), signaling.sentSdps.single())

                signaling.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "replacement", 777L))
                awaitCondition { signaling.sentSdps.size == 2 }
                signaling.remoteSdp.emit(CallSignaling.RemoteSdp("answer", "stale-answer", 500L))
                signaling.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "reoffer", 777L))
                awaitCondition { signaling.sentSdps.size == 3 }

                assertEquals(listOf("offer" to "replacement", "offer" to "reoffer"), call.engine.remoteDescriptions.toList())
                assertEquals(List(2) { Triple(777L, "answer", "answer-sdp") }, signaling.sentSdps.drop(1))
            } finally {
                session.hangup()
            }
        }

    @Test
    fun mediaSettingsSendTheNewestToggleAfterAnInFlightUpdate() =
        runBlocking {
            val mutedSendStarted = CompletableDeferred<Unit>()
            val releaseMutedSend = CompletableDeferred<Unit>()
            val call =
                OutgoingCallFixture(
                    signaling =
                        FakeSignalingClient(beforeMediaUpdate = { mic, camera ->
                            if (!mic && !camera) {
                                mutedSendStarted.complete(Unit)
                                releaseMutedSend.await()
                            }
                        }),
                )
            val signaling = call.signaling
            val session = call.session
            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitCondition { signaling.mediaUpdates == listOf(true to false) }
                session.toggleMic()
                withTimeout(3_000) { mutedSendStarted.await() }
                session.toggleCamera()
                session.toggleMic()
                releaseMutedSend.complete(Unit)

                awaitCondition { signaling.mediaUpdates.lastOrNull() == (true to true) }
                assertEquals(listOf(true to false, false to false, true to true), signaling.mediaUpdates.toList())
            } finally {
                session.hangup()
                releaseMutedSend.complete(Unit)
            }
        }

    @Test
    fun iceConnectedWhileDialingKeepsRingingUntilPeerAccepts() =
        runBlocking {
            val call = OutgoingCallFixture()
            val session = call.session
            val engine = call.engine
            val signaling = call.signaling
            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = true)
                awaitCondition { signaling.connected }
                assertEquals(true, engine.speakerOn)
                session.toggleSpeaker()
                assertEquals(false, engine.speakerOn)
                assertEquals(
                    false,
                    session.state.value
                        ?.media
                        ?.speakerOn,
                )
                session.toggleSpeaker()
                assertEquals(true, engine.speakerOn)

                engine.events.emit(CallEngineEvent.Connected)
                engine.events.emit(CallEngineEvent.RemoteVideo(true))
                awaitCondition {
                    session.state.value
                        ?.media
                        ?.remoteVideoActive == true
                }
                val ringing = assertNotNull(session.state.value)
                assertEquals(CallStatus.DIALING, ringing.status)
                assertTrue(ringing.ringingPeer)
                assertNull(ringing.connectedAtMs)

                signaling.events.emit(CallSignaling.SignalingEvent.Accepted(500L))
                awaitCondition { session.state.value?.status == CallStatus.ACTIVE }
                val active = assertNotNull(session.state.value)
                assertFalse(active.ringingPeer)
                assertEquals(50_000L, active.connectedAtMs)

                engine.events.emit(CallEngineEvent.Disconnected)
                awaitCondition { session.state.value?.progressText == "Переподключение сети…" }
                call.nowMs = 60_000
                engine.events.emit(CallEngineEvent.Connected)
                awaitCondition { session.state.value?.progressText == null }
                assertEquals(active.connectedAtMs, session.state.value?.connectedAtMs)
            } finally {
                session.hangup()
            }
        }

    @Test
    fun unansweredOutgoingCallReportsMissedOnBothChannelsAndClosesMedia() =
        runBlocking {
            val call = OutgoingCallFixture(outgoingRingTimeoutMs = 1_000)
            val session = call.session
            val engine = call.engine
            val signaling = call.signaling
            session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
            try {
                awaitCondition { session.state.value?.status == CallStatus.ENDED && engine.closed && signaling.closed }
                awaitCondition { signaling.hangups.isNotEmpty() && call.apiHangups.isNotEmpty() }
                val ended = assertNotNull(session.state.value)
                assertEquals("Нет ответа", ended.endReason)
                assertFalse(ended.ringingPeer)
                assertNull(ended.connectedAtMs)
                assertEquals(listOf("MISSED"), signaling.hangups)
                assertEquals(Triple<String, String, Long?>(sampleSetup.conversationId, "MISSED", 2L), call.apiHangups.single())
            } finally {
                if (session.state.value?.status != CallStatus.ENDED) session.hangup()
            }
        }

    private inner class OutgoingCallFixture(
        outgoingRingTimeoutMs: Long = 60_000,
        val signaling: FakeSignalingClient = FakeSignalingClient(),
        val engine: FakeCallEngine = FakeCallEngine(),
    ) {
        val apiHangups = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String, Long?>>()

        @Volatile var nowMs = 50_000L

        private val api =
            object : MaxApi by DemoMaxApi() {
                override suspend fun startCall(
                    peerId: Long,
                    isVideo: Boolean,
                ): CallSetup = sampleSetup

                override suspend fun hangupCall(
                    conversationId: String,
                    reason: String,
                    peerId: Long?,
                ) {
                    apiHangups += Triple(conversationId, reason, peerId)
                }
            }
        val session =
            CallSession(
                api = api,
                nowMs = { nowMs },
                engineFactory = { _, _ -> engine },
                signalingFactory = { _, _ -> signaling },
                outgoingRingTimeoutMs = outgoingRingTimeoutMs,
            )
    }

    @Test
    fun callSessionOutgoingIncomingControlsAndEndReasons() =
        runBlocking {
            val hangupsOnApi = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String, Long?>>()
            var failStartCall = false
            val fakeApi =
                object : MaxApi by DemoMaxApi() {
                    override val incomingCalls = MutableSharedFlow<IncomingCall>()

                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup {
                        if (failStartCall) error("network down")
                        return sampleSetup
                    }

                    override suspend fun acceptCall(
                        conversationId: String,
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = sampleSetup.copy(conversationId = conversationId)

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) {
                        hangupsOnApi += Triple(conversationId, reason, peerId)
                    }
                }

            var currentEngine = FakeCallEngine()
            var currentSig = FakeSignalingClient()
            var sigGenerations = 0
            val session =
                CallSession(
                    api = fakeApi,
                    nowMs = { 50_000L },
                    httpFactory = { HttpClient(MockEngine { respondOk() }) },
                    engineFactory = { _, _ ->
                        currentEngine = FakeCallEngine()
                        currentEngine
                    },
                    signalingFactory = { _, _ ->
                        currentSig = FakeSignalingClient()
                        sigGenerations++
                        currentSig
                    },
                    ringTimeoutMs = 200L,
                )

            // 1) Outgoing video call full lifecycle: PeerRegistered -> offer -> remote offer -> answer -> ICE -> Connected -> controls -> hangup
            var prevGen = sigGenerations
            session.placeCall(peerId = 2L, chatId = 3L, isVideo = true, peerName = "Алиса")
            session.placeCall(peerId = 99L, chatId = 99L, isVideo = false) // ignored while active
            awaitCondition { sigGenerations > prevGen && currentSig.connected }

            currentSig.events.emit(CallSignaling.SignalingEvent.PeerRegistered(500L))
            currentSig.events.emit(CallSignaling.SignalingEvent.Accepted(500L)) // offer sent only once
            awaitCondition { currentSig.sentSdps.size == 1 }
            assertEquals(Triple(500L, "offer", "offer-sdp"), currentSig.sentSdps.single())

            currentSig.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "remote-offer", 500L))
            awaitCondition { currentSig.sentSdps.size == 2 }
            assertEquals(Triple(500L, "answer", "answer-sdp"), currentSig.sentSdps[1])

            currentSig.remoteCandidate.emit(CallSignaling.RemoteCandidate("rcand", "0", 0, 500L))
            awaitCondition { currentEngine.remoteCandidates.size == 1 }

            currentEngine.events.emit(CallEngineEvent.LocalCandidate("lcand", "0", 0))
            awaitCondition { currentSig.sentCandidates == listOf("lcand") }

            currentEngine.events.emit(CallEngineEvent.Connected)
            currentEngine.events.emit(CallEngineEvent.RemoteVideo(true))
            awaitCondition {
                session.state.value?.status == CallStatus.ACTIVE &&
                    session.state.value
                        ?.media
                        ?.remoteVideoActive == true
            }
            assertEquals(50_000L, session.state.value?.connectedAtMs)

            // Controls while active
            session.toggleMic()
            assertFalse(
                session.state.value!!
                    .media.micEnabled,
            )
            session.toggleCamera()
            assertFalse(
                session.state.value!!
                    .media.cameraEnabled,
            )
            session.switchCamera()
            assertEquals(1, currentEngine.switchCameraCount)
            session.setSpeaker(true)
            assertTrue(
                session.state.value!!
                    .media.speakerOn,
            )

            session.hangup()
            assertEquals(CallStatus.ENDED, session.state.value?.status)
            awaitCondition { hangupsOnApi.any { it.second == "HUNGUP" } }
            session.clear()
            assertNull(session.state.value)

            // 2) Outgoing startCall failure
            failStartCall = true
            session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
            awaitCondition { session.state.value?.status == CallStatus.ENDED }
            assertEquals("Не удалось начать звонок", session.state.value?.endReason)
            session.clear()
            failStartCall = false

            // 3) Incoming call: setPeerInfo beforehand + live update + accept + peer Hungup reasons
            session.setPeerInfo("inc-1", "Борис", "https://av")
            session.onIncomingCall(
                IncomingCall(conversationId = "inc-1", callerId = 3L, chatId = 4L, kind = CallKind.AUDIO, setup = sampleSetup),
            )
            assertEquals("Борис", session.state.value?.peerName)
            session.setPeerInfo("inc-1", "Борис Петров", null)
            assertEquals("Борис Петров", session.state.value?.peerName)

            prevGen = sigGenerations
            session.accept()
            awaitCondition { sigGenerations > prevGen && currentSig.acceptedArgs == (true to false) }
            delay(50)
            currentSig.events.emit(CallSignaling.SignalingEvent.Hungup("BUSY"))
            awaitCondition { session.state.value?.status == CallStatus.ENDED && currentEngine.closed }
            assertEquals("Абонент занят", session.state.value?.endReason)
            session.clear()

            // 4) Incoming call decline
            session.onIncomingCall(IncomingCall("inc-2", 3L, 4L, CallKind.VIDEO, setup = null))
            session.decline()
            assertEquals("Отклонён", session.state.value?.endReason)
            awaitCondition { hangupsOnApi.any { it.first == "inc-2" && it.second == "REJECTED" } }
            session.clear()

            // 5) Incoming call ring timeout
            fakeApi.incomingCalls.subscriptionCount.first { it > 0 }
            fakeApi.incomingCalls.emit(IncomingCall("inc-timeout", 3L, 4L, CallKind.AUDIO))
            awaitCondition { session.state.value?.status == CallStatus.ENDED }
            assertEquals("Пропущенный звонок", session.state.value?.endReason)
            session.clear()

            // 6) Engine Failed event + remote SDP failure + remaining peerEndReason branches
            for ((raw, expected) in listOf(
                "FAILED" to "Не удалось соединиться",
                "REJECTED" to "Вызов отклонён",
                "MISSED" to "Нет ответа",
                "CANCELED" to "Звонок отменён",
                null to "Вызов отклонён", // outgoing not yet active
            )) {
                prevGen = sigGenerations
                session.placeCall(2L, 3L, false)
                awaitCondition { sigGenerations > prevGen && currentSig.connected }
                currentSig.events.emit(CallSignaling.SignalingEvent.Hungup(raw))
                awaitCondition { session.state.value?.status == CallStatus.ENDED && currentEngine.closed }
                assertEquals(expected, session.state.value?.endReason)
                session.clear()
            }

            // Connected peer hangup with null reason -> "Звонок завершён"
            prevGen = sigGenerations
            session.onIncomingCall(IncomingCall("inc-ok", 3L, 4L, CallKind.AUDIO))
            session.accept()
            awaitCondition { sigGenerations > prevGen && currentSig.connected }
            currentEngine.events.emit(CallEngineEvent.Connected)
            awaitCondition { session.state.value?.status == CallStatus.ACTIVE }
            currentSig.events.emit(CallSignaling.SignalingEvent.Hungup(null))
            awaitCondition { session.state.value?.status == CallStatus.ENDED && currentEngine.closed }
            assertEquals("Звонок завершён", session.state.value?.endReason)
            session.clear()

            // Incoming connecting peer hangup with null reason -> "Звонок отменён", plus Engine Failed
            prevGen = sigGenerations
            session.onIncomingCall(IncomingCall("inc-cancel", 3L, 4L, CallKind.AUDIO))
            session.accept()
            awaitCondition { sigGenerations > prevGen && currentSig.connected }
            currentSig.events.emit(CallSignaling.SignalingEvent.Hungup(null))
            awaitCondition { session.state.value?.status == CallStatus.ENDED && currentEngine.closed }
            assertEquals("Звонок отменён", session.state.value?.endReason)
            session.clear()

            prevGen = sigGenerations
            session.placeCall(2L, 3L, false)
            awaitCondition { sigGenerations > prevGen && currentSig.connected }
            currentEngine.failSetRemote = true
            currentSig.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "bad", 9L))
            awaitCondition { session.state.value?.status == CallStatus.ENDED && currentEngine.closed }
            assertEquals("Сбой соединения", session.state.value?.endReason)
            session.clear()

            // Engine Failed event
            prevGen = sigGenerations
            session.placeCall(2L, 3L, false)
            awaitCondition { sigGenerations > prevGen && currentSig.connected }
            currentEngine.events.emit(CallEngineEvent.Failed)
            awaitCondition { session.state.value?.status == CallStatus.ENDED && currentEngine.closed }
            assertEquals("Сбой соединения", session.state.value?.endReason)
            session.clear()

            // 7) SFU glare-free answer flow + early ICE pre-connect stays DIALING (ringback) until peer accepts
            prevGen = sigGenerations
            session.placeCall(peerId = 2L, chatId = 3L, isVideo = false, peerName = "Алиса")
            awaitCondition {
                sigGenerations > prevGen &&
                    currentSig.connected &&
                    session.state.value?.ringingPeer == true
            }
            assertEquals(CallStatus.DIALING, session.state.value?.status)
            assertFalse(
                session.state.value!!
                    .media.speakerOn,
            )
            // Early local candidate before remote SDP/participantId is buffered
            currentEngine.events.emit(CallEngineEvent.LocalCandidate("buffered-cand", "0", 0))
            currentEngine.events.emit(CallEngineEvent.Checking)
            assertTrue(currentSig.sentCandidates.isEmpty())

            // PeerRegistered arrives followed immediately by SFU remote offer -> cancels caller offer (no glare!)
            currentSig.events.emit(CallSignaling.SignalingEvent.PeerRegistered(777L))
            currentSig.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "sfu-offer", 777L))
            awaitCondition { currentSig.sentSdps.size == 1 && currentSig.sentCandidates == listOf("buffered-cand") }
            assertEquals(Triple(777L, "answer", "answer-sdp"), currentSig.sentSdps.single())

            // SFU ICE leg connects BEFORE peer answers -> must remain DIALING with ringingPeer = true
            currentEngine.events.emit(CallEngineEvent.Connected)
            delay(50)
            assertEquals(CallStatus.DIALING, session.state.value?.status)
            assertTrue(session.state.value?.ringingPeer == true)

            // Peer joins/accepts -> transitions immediately to ACTIVE since ICE is already connected
            currentSig.events.emit(
                CallSignaling.SignalingEvent.MediaSettingsChanged(
                    777L,
                    Json.parseToJsonElement("""{"notification":"media-settings-changed"}""").jsonObject,
                ),
            )
            awaitCondition { session.state.value?.status == CallStatus.ACTIVE }
            assertFalse(session.state.value?.ringingPeer == true)

            // Temporary ICE Disconnected updates progressText, Speaker toggle updates engine
            currentEngine.events.emit(CallEngineEvent.Disconnected)
            awaitCondition { session.state.value?.progressText == "Переподключение сети…" }
            session.toggleSpeaker()
            assertEquals(true, currentEngine.speakerOn)
            session.hangup()
            session.clear()

            // 8) Outgoing unanswered ring timeout -> "Нет ответа" + MISSED hangup
            val fastTimeoutSession =
                CallSession(
                    api = fakeApi,
                    nowMs = { 60_000L },
                    httpFactory = { HttpClient(MockEngine { respondOk() }) },
                    engineFactory = { _, _ -> FakeCallEngine() },
                    signalingFactory = { _, _ -> FakeSignalingClient() },
                    outgoingRingTimeoutMs = 120L,
                )
            fastTimeoutSession.placeCall(2L, 3L, false)
            awaitCondition { fastTimeoutSession.state.value?.status == CallStatus.ENDED }
            assertEquals("Нет ответа", fastTimeoutSession.state.value?.endReason)
            awaitCondition { hangupsOnApi.any { it.first == sampleSetup.conversationId && it.second == "MISSED" } }
            fastTimeoutSession.clear()
        }
}
