package com.avenarius.app.net

import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.IceServer
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.utils.io.ByteReadChannel
import io.ktor.websocket.Frame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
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
    val sent = mutableListOf<String>()
    var closed = false

    override suspend fun send(text: String) {
        sent += text
    }

    override suspend fun close() {
        closed = true
        frames.close()
    }
}

private class FakeCallEngine : CallEngine {
    override val events = MutableSharedFlow<CallEngineEvent>(replay = 4, extraBufferCapacity = 16)

    val remoteDescriptions = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    val remoteCandidates = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String?, Int?>>()

    @Volatile var failSetRemote = false

    @Volatile var micOn = true

    @Volatile var camOn = true

    @Volatile var switchCameraCount = 0

    @Volatile var closed = false

    override suspend fun createOffer(): String = "offer-sdp"

    override suspend fun setRemoteDescription(
        type: String,
        sdp: String,
    ) {
        if (failSetRemote) error("bad remote sdp")
        remoteDescriptions += type to sdp
    }

    override suspend fun createAnswer(): String = "answer-sdp"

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

    override fun switchCamera() {
        switchCameraCount++
    }

    override fun close() {
        closed = true
    }
}

private class FakeSignalingClient : CallSignalingClient {
    override val remoteSdp = MutableSharedFlow<CallSignaling.RemoteSdp>(replay = 4, extraBufferCapacity = 8)

    override val remoteCandidate = MutableSharedFlow<CallSignaling.RemoteCandidate>(replay = 4, extraBufferCapacity = 16)

    override val events = MutableSharedFlow<CallSignaling.SignalingEvent>(replay = 4, extraBufferCapacity = 16)

    @Volatile var connected = false

    @Volatile var acceptedArgs: Pair<Boolean, Boolean>? = null
    val mediaUpdates = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
    val sentSdps = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, String>>()
    val sentCandidates = java.util.concurrent.CopyOnWriteArrayList<String>()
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
        sentSdps += Triple(participantId, type, sdp)
    }

    override suspend fun sendCandidate(
        participantId: Long,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        usernameFragment: String?,
    ) {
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
            assertEquals(2, sync.chats.size)
            assertEquals(3, demo.fetchHistory(sync.chats.first().id, 0L).size)
            assertEquals(emptyList<Message>(), demo.fetchHistory(999999L, 0L))

            val sent = demo.sendMessage(3L, "hi", 10L)
            assertEquals("demo-10", sent.id)
            val fwd = demo.forwardMessage(3L, "1", 2L, 11L)
            assertEquals("demo-fwd-11", fwd.id)

            val content =
                object : MediaContent {
                    override val size: Long = 1L
                    override val previewModel: Any? = null

                    override fun openChannel(): ByteReadChannel = ByteReadChannel(byteArrayOf(1))
                }
            assertEquals(OutAttach.Photo("demo"), demo.uploadPhoto(content, "a.jpg", "image/jpeg"))
            assertEquals(OutAttach.Video(0L, "demo"), demo.uploadVideo(content, "v.mp4", "video/mp4"))
            assertEquals(OutAttach.VideoNote("demo", 3), demo.uploadVideoNote(content, 3))
            assertEquals(OutAttach.Voice("demo", 4), demo.uploadVoice(content, 4))
            assertEquals(OutAttach.File(0L), demo.uploadFile(content, "f.bin", "application/octet-stream"))

            demo.editMessage(3L, "1", "new")
            demo.deleteMessages(3L, listOf("1"), forAll = true)
            demo.updateProfile("N", null, null, null)
            demo.markRead(3L, "1", 100L)
            demo.reportHostReachability()
            demo.setReaction(3L, "1", "👍")
            demo.deleteChat(3L, 100L, false)
            assertNull(demo.joinByLink("https://max.ru/x"))
            demo.leaveGroup(-1000L)
            demo.approveQrLogin("qr")
            assertEquals(2, demo.getChatMembers(-1000L).size)
            assertEquals(emptyMap(), demo.getReadMarks(3L))
            assertTrue(demo.getReadMarks(-1000L).isNotEmpty())
            demo.addMembers(-1000L, listOf(2L))
            demo.removeMember(-1000L, 2L)
            demo.setAdmin(-1000L, 2L, true)
            assertNull(demo.createGroup("G", listOf(2L), null))
            assertEquals(2L, demo.findByPhone("+7").userId)
            demo.addContact(2L, "A")
            assertEquals(3L, demo.dialogChatId(1L, 2L))
            assertEquals("Алиса Демидова", demo.fetchUser(2L)?.name)
            assertEquals("Пользователь", demo.fetchUser(999L)?.name)
            assertEquals(emptyList(), demo.searchChats("q"))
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
            sig.sendCandidate(42L, "cand:2", null, null, null)
            sig.acceptCall(micEnabled = true, cameraEnabled = false)
            sig.changeMediaSettings(micEnabled = false, cameraEnabled = true)
            sig.hangup("HUNGUP")
            assertEquals(7, fakeSocket.sent.size)
            assertEquals(
                "transmit-data",
                Json
                    .parseToJsonElement(fakeSocket.sent[0])
                    .jsonObject["command"]
                    ?.jsonPrimitive
                    ?.content,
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
    fun callSessionOutgoingIncomingControlsAndEndReasons() =
        runBlocking {
            val hangupsOnApi = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String, Long?>>()
            var failStartCall = false
            val fakeApi =
                object : MaxApi by DemoMaxApi() {
                    override val incomingCalls = MutableSharedFlow<IncomingCall>(replay = 1, extraBufferCapacity = 4)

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
        }
}
