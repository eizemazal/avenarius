package com.avenarius.app.net

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.model.Account
import com.avenarius.app.model.CallDirection
import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallMediaState
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.CallState
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.Chat
import com.avenarius.app.model.IceServer
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.UserInfo
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.BaseAppViewModelTest
import com.avenarius.app.ui.runSupportedComposeUiTest
import com.avenarius.app.ui.screens.CallScreen
import com.avenarius.app.ui.startDemo
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.websocket.Frame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class RecordingCallEngine(
    private val offerSdp: String = "v=0\r\na=ice-ufrag:callerUfrag\r\n",
    private val answerSdp: String = "v=0\r\na=ice-ufrag:calleeUfrag\r\n",
) : CallEngine {
    override val events = MutableSharedFlow<CallEngineEvent>(replay = 4, extraBufferCapacity = 32)
    val remoteDescriptions = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    val remoteCandidates = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String?, Int?>>()
    val micHistory = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
    val camHistory = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
    val speakerHistory = java.util.concurrent.CopyOnWriteArrayList<Boolean>()

    @Volatile var switchCameraCount = 0

    @Volatile var closed = false

    override suspend fun createOffer(): String = offerSdp

    override suspend fun setRemoteDescription(
        type: String,
        sdp: String,
    ) {
        remoteDescriptions += type to sdp
    }

    override suspend fun createAnswer(): String = answerSdp

    override fun addRemoteCandidate(
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
    ) {
        remoteCandidates += Triple(candidate, sdpMid, sdpMLineIndex)
    }

    override fun setMicEnabled(enabled: Boolean) {
        micHistory += enabled
    }

    override fun setCameraEnabled(enabled: Boolean) {
        camHistory += enabled
    }

    override fun setSpeakerEnabled(enabled: Boolean) {
        speakerHistory += enabled
    }

    override fun switchCamera() {
        switchCameraCount++
    }

    override fun close() {
        closed = true
    }
}

private class RecordingSignalingClient : CallSignalingClient {
    override val remoteSdp = MutableSharedFlow<CallSignaling.RemoteSdp>(replay = 4, extraBufferCapacity = 16)
    override val remoteCandidate = MutableSharedFlow<CallSignaling.RemoteCandidate>(replay = 4, extraBufferCapacity = 32)
    override val events = MutableSharedFlow<CallSignaling.SignalingEvent>(replay = 4, extraBufferCapacity = 32)

    @Volatile var connected = false

    @Volatile var acceptedArgs: Pair<Boolean, Boolean>? = null
    val mediaUpdates = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
    val sentSdps = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, String>>()
    val sentCandidates = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, String>>()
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
        sentCandidates += participantId to candidate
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

private class RecordingCallTransport(
    override val host: String = "api.oneme.ru",
) : PacketTransport {
    override val events = MutableSharedFlow<Pair<Int, JsonObject>>(extraBufferCapacity = 32)
    override val drops = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    override var isConnected: Boolean = true
    val requests = mutableListOf<Pair<Int, JsonObject>>()

    override suspend fun connect() {
        isConnected = true
    }

    override fun startPing(intervalMs: Long) = Unit

    override fun disconnect() {
        isConnected = false
    }

    override suspend fun request(
        opcode: Int,
        payload: JsonObject,
        timeoutMs: Long,
    ): JsonObject {
        requests += opcode to payload
        return buildJsonObject {}
    }

    override suspend fun requestRaw(
        opcode: Int,
        ver: Int,
        flag: Int,
        payload: ByteArray,
        timeoutMs: Long,
    ): JsonObject = buildJsonObject {}

    override suspend fun notify(
        opcode: Int,
        payload: JsonObject,
    ) = Unit
}

private suspend fun awaitUntil(
    timeoutMs: Long = 3_000,
    predicate: () -> Boolean,
) {
    withTimeout(timeoutMs) {
        while (!predicate()) {
            delay(10)
        }
    }
}

class CallComprehensiveTest : BaseAppViewModelTest() {
    private val baseSetup =
        CallSetup(
            conversationId = "conv-test",
            internalId = 100L,
            externalId = "10",
            wsEndpoint = "wss://sfu.example/ws2?token=t1",
            iceServers =
                listOf(
                    IceServer(listOf("turn:turn.example:3478"), username = "u", credential = "p"),
                    IceServer(listOf("stun:stun.example:3478")),
                ),
        )

    @Test
    fun preMediaTogglesAreAppliedWhenEngineInstallsAndSignalingTargetMatchesRole(): Unit =
        runBlocking {
            val setupGate = CompletableDeferred<CallSetup>()
            val engine = RecordingCallEngine()
            val signaling = RecordingSignalingClient()
            val observedTargets = mutableListOf<String>()

            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = setupGate.await()

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) = Unit
                }

            val session =
                CallSession(
                    api = api,
                    nowMs = { 12_345L },
                    engineFactory = { _, _ -> engine },
                    signalingFactory = { _, tgt ->
                        observedTargets += tgt
                        signaling
                    },
                )

            try {
                // Start an audio call (mic=true, camera=false, speaker=false)
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false, peerName = "Алиса")
                val initial = assertNotNull(session.state.value)
                assertEquals(CallStatus.DIALING, initial.status)
                assertEquals("Набор номера…", initial.progressText)
                assertFalse(initial.media.speakerOn)
                assertFalse(initial.media.cameraEnabled)
                assertTrue(initial.media.micEnabled)

                // User toggles mic OFF, camera ON, speaker ON *before* STAGE-1 setup returns!
                session.toggleMic()
                session.toggleCamera()
                session.toggleSpeaker()
                assertNull(session.engine)
                assertEquals(
                    CallMediaState(micEnabled = false, cameraEnabled = true, speakerOn = true),
                    session.state.value?.media,
                )

                setupGate.complete(baseSetup)
                awaitUntil { signaling.connected && signaling.mediaUpdates.isNotEmpty() }

                assertEquals(listOf("start"), observedTargets)
                assertEquals(listOf(true), engine.speakerHistory.toList())
                assertEquals(listOf(false), engine.micHistory.toList())
                assertEquals(listOf(true), engine.camHistory.toList())
                assertEquals(listOf(false to true), signaling.mediaUpdates.toList())
                assertTrue(session.state.value?.ringingPeer == true)
                assertEquals("Гудок · ожидание ответа…", session.state.value?.progressText)
            } finally {
                session.hangup()
                setupGate.complete(baseSetup)
            }
        }

    @Test
    fun incomingCallWithEmbeddedVcpSkipsAcceptCallRpcWhileNullSetupFallsBackAndHandlesFailure(): Unit =
        runBlocking {
            var acceptRpcCalls = 0
            var failAcceptRpc = false
            val targets = java.util.concurrent.CopyOnWriteArrayList<String>()
            var currentEngine = RecordingCallEngine()
            var currentSig = RecordingSignalingClient()

            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun acceptCall(
                        conversationId: String,
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup {
                        acceptRpcCalls++
                        if (failAcceptRpc) error("accept failed")
                        return baseSetup.copy(conversationId = conversationId)
                    }

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) = Unit
                }

            val session =
                CallSession(
                    api = api,
                    nowMs = { 99_000L },
                    engineFactory = { _, _ ->
                        currentEngine = RecordingCallEngine()
                        currentEngine
                    },
                    signalingFactory = { _, tgt ->
                        targets += tgt
                        currentSig = RecordingSignalingClient()
                        currentSig
                    },
                )

            // 1) Embedded setup (`vcp` present) -> must NOT invoke api.acceptCall (avoids server error 1114)
            session.onIncomingCall(
                IncomingCall(
                    conversationId = "vcp-call",
                    callerId = 50L,
                    chatId = 60L,
                    kind = CallKind.VIDEO,
                    callerName = "Мария",
                    setup = baseSetup.copy(conversationId = "vcp-call"),
                ),
            )
            assertEquals(CallStatus.RINGING, session.state.value?.status)
            assertTrue(
                session.state.value
                    ?.media
                    ?.speakerOn == true,
            )
            session.accept()
            awaitUntil { currentSig.connected && currentSig.acceptedArgs != null }
            assertEquals(0, acceptRpcCalls)
            assertEquals(listOf("accept"), targets.toList())
            assertEquals(true to true, currentSig.acceptedArgs)

            // Callee receives offer from peer -> answers -> ICE checking -> ICE connected -> ACTIVE
            currentEngine.events.emit(CallEngineEvent.Checking)
            awaitUntil { session.state.value?.progressText == "Проверка медиаканала…" }
            currentSig.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "v=0\r\n", 808L))
            awaitUntil { currentSig.sentSdps.size == 1 }
            assertEquals(Triple(808L, "answer", "v=0\r\na=ice-ufrag:calleeUfrag\r\n"), currentSig.sentSdps.single())
            currentEngine.events.emit(CallEngineEvent.Connected)
            awaitUntil { session.state.value?.status == CallStatus.ACTIVE }
            assertEquals(99_000L, session.state.value?.connectedAtMs)
            assertNull(session.state.value?.progressText)

            // clear() while ACTIVE must be a no-op
            session.clear()
            assertNotNull(session.state.value)
            session.hangup()
            awaitUntil { currentEngine.closed && currentSig.closed }
            session.clear()
            assertNull(session.state.value)

            // 2) Null setup -> falls back to api.acceptCall; when it fails -> ENDED with "Не удалось подключиться"
            failAcceptRpc = true
            session.onIncomingCall(
                IncomingCall(
                    conversationId = "fallback-fail",
                    callerId = 51L,
                    chatId = 61L,
                    kind = CallKind.AUDIO,
                    setup = null,
                ),
            )
            session.accept()
            awaitUntil { session.state.value?.status == CallStatus.ENDED }
            assertEquals(1, acceptRpcCalls)
            assertEquals("Не удалось подключиться", session.state.value?.endReason)
            session.clear()

            // 3) signalingFactory throws during beginMedia -> closes created CallEngine and finishes cleanly
            failAcceptRpc = false
            val throwingSession =
                CallSession(
                    api = api,
                    nowMs = { 1_000L },
                    engineFactory = { _, _ ->
                        currentEngine = RecordingCallEngine()
                        currentEngine
                    },
                    signalingFactory = { _, _ -> error("ws init failed") },
                )
            throwingSession.onIncomingCall(
                IncomingCall(
                    conversationId = "sig-throw",
                    callerId = 52L,
                    chatId = 62L,
                    kind = CallKind.AUDIO,
                    setup = baseSetup.copy(conversationId = "sig-throw"),
                ),
            )
            throwingSession.accept()
            awaitUntil { throwingSession.state.value?.status == CallStatus.ENDED }
            assertTrue(currentEngine.closed)
            assertEquals("Не удалось подключиться", throwingSession.state.value?.endReason)
            throwingSession.clear()
        }

    @Test
    fun peerAcceptedBeforeIceShowsConnectingStageAndIgnoresOwnInternalIdEvents(): Unit =
        runBlocking {
            val engine = RecordingCallEngine()
            val signaling = RecordingSignalingClient()
            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = baseSetup

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) = Unit
                }
            val session =
                CallSession(
                    api = api,
                    nowMs = { 77_777L },
                    engineFactory = { _, _ -> engine },
                    signalingFactory = { _, _ -> signaling },
                )

            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitUntil { signaling.connected }

                // Events carrying our own internalId (100L) or 0L must NOT trigger peerAccepted or offer
                signaling.events.emit(
                    CallSignaling.SignalingEvent.MediaSettingsChanged(
                        100L,
                        buildJsonObject { put("notification", "media-settings-changed") },
                    ),
                )
                signaling.events.emit(CallSignaling.SignalingEvent.PeerRegistered(100L))
                delay(40)
                assertEquals(CallStatus.DIALING, session.state.value?.status)
                assertTrue(signaling.sentSdps.isEmpty())

                // Real peer accepts BEFORE ICE connects -> transitions DIALING -> CONNECTING
                signaling.events.emit(CallSignaling.SignalingEvent.Accepted(999L))
                awaitUntil { session.state.value?.status == CallStatus.CONNECTING }
                assertFalse(session.state.value?.ringingPeer == true)
                assertEquals("Собеседник ответил · установка связи…", session.state.value?.progressText)

                // Now ICE connects -> transitions CONNECTING -> ACTIVE
                engine.events.emit(CallEngineEvent.Connected)
                awaitUntil { session.state.value?.status == CallStatus.ACTIVE }
                assertEquals(77_777L, session.state.value?.connectedAtMs)
                assertNull(session.state.value?.progressText)
            } finally {
                session.hangup()
            }
        }

    @Test
    fun callSignalingRequiredCommandsFailWhenDisconnectedAndBroadcastWhenParticipantZero(): Unit =
        runBlocking {
            var failSend = false
            val socket =
                object : SignalingSocket {
                    val frames = Channel<Frame>(Channel.UNLIMITED)
                    override val incoming = frames
                    val sent = mutableListOf<String>()

                    override suspend fun send(text: String) {
                        if (failSend) error("socket closing")
                        sent += text
                    }

                    override suspend fun close() {
                        frames.close()
                    }
                }
            val sig =
                CallSignaling(
                    setup = baseSetup,
                    tgt = "start",
                    http = HttpClient(MockEngine { respondOk() }),
                    socketFactory = { _, _ -> socket },
                )

            // Required commands throw IllegalStateException before connect()
            assertFailsWith<IllegalStateException> { sig.sendSdp(1L, "offer", "v=0") }
            assertFailsWith<IllegalStateException> { sig.sendCandidate(1L, "cand", "0", 0) }
            assertFailsWith<IllegalStateException> { sig.acceptCall(micEnabled = true, cameraEnabled = false) }
            assertFailsWith<IllegalStateException> { sig.changeMediaSettings(micEnabled = true, cameraEnabled = false) }

            val collected = Channel<CallSignaling.SignalingEvent>(Channel.UNLIMITED)
            val job = launch(start = CoroutineStart.UNDISPATCHED) { sig.events.collect { collected.send(it) } }

            sig.connect()
            // participantId == 0L omits participantId & participantType (SFU room broadcast)
            sig.sendSdp(0L, "offer", "v=0")
            sig.sendCandidate(0L, "cand-no-ufrag", null, null, null)
            assertEquals(2, socket.sent.size)

            // Transient socket failure on candidate/media updates after connect() must NOT throw
            failSend = true
            sig.sendCandidate(0L, "cand-during-close", "0", 0)
            sig.changeMediaSettings(micEnabled = false, cameraEnabled = false)
            assertFailsWith<IllegalStateException> { sig.sendSdp(0L, "offer", "v=0") }
            failSend = false

            val sdpCmd = Json.parseToJsonElement(socket.sent[0]).jsonObject
            assertEquals(1, sdpCmd["sequence"]?.jsonPrimitive?.content?.toInt())
            assertNull(sdpCmd["participantId"])
            assertNull(sdpCmd["participantType"])

            val candCmd = Json.parseToJsonElement(socket.sent[1]).jsonObject
            assertEquals(2, candCmd["sequence"]?.jsonPrimitive?.content?.toInt())
            assertNull(candCmd["participantId"])
            val candObj =
                candCmd["data"]
                    ?.jsonObject
                    ?.get("candidate")
                    ?.jsonObject
            assertEquals("cand-no-ufrag", candObj?.get("candidate")?.jsonPrimitive?.content)
            assertNull(candObj?.get("usernameFragment"))

            // Additional notification aliases: participant-added, participant-joined, closed-conversation
            socket.frames.send(Frame.Text("""{"notification":"participant-added","participantId":301}"""))
            socket.frames.send(Frame.Text("""{"notification":"participant-joined","participantId":302}"""))
            socket.frames.send(Frame.Text("""{"notification":"closed-conversation","reason":"DECLINED"}"""))

            assertEquals(CallSignaling.SignalingEvent.PeerRegistered(301L), withTimeout(3_000) { collected.receive() })
            assertEquals(CallSignaling.SignalingEvent.PeerRegistered(302L), withTimeout(3_000) { collected.receive() })
            assertEquals(CallSignaling.SignalingEvent.Hungup("DECLINED"), withTimeout(3_000) { collected.receive() })

            sig.close()
            job.cancel()
        }

    @Test
    fun batchedIceCandidatesJsonNullSdpAndConnectedPeersInSignaling(): Unit =
        runBlocking {
            val socket =
                object : SignalingSocket {
                    val frames = Channel<Frame>(Channel.UNLIMITED)
                    override val incoming = frames

                    override suspend fun send(text: String) = Unit

                    override suspend fun close() {
                        frames.close()
                    }
                }
            val sig =
                CallSignaling(
                    setup = baseSetup,
                    tgt = "start",
                    http = HttpClient(MockEngine { respondOk() }),
                    socketFactory = { _, _ -> socket },
                )

            val events = Channel<CallSignaling.SignalingEvent>(Channel.UNLIMITED)
            val candidates = Channel<CallSignaling.RemoteCandidate>(Channel.UNLIMITED)
            val sdps = Channel<CallSignaling.RemoteSdp>(Channel.UNLIMITED)
            val j1 = launch(start = CoroutineStart.UNDISPATCHED) { sig.events.collect { events.send(it) } }
            val j2 = launch(start = CoroutineStart.UNDISPATCHED) { sig.remoteCandidate.collect { candidates.send(it) } }
            val j3 = launch(start = CoroutineStart.UNDISPATCHED) { sig.remoteSdp.collect { sdps.send(it) } }

            sig.connect()

            // 1) Official Android/iOS Max (`ru.ok.android.webrtc`) batched `candidates` array with `"sdp": null`
            socket.frames.send(
                Frame.Text(
                    """
                    {
                      "type": "notification",
                      "notification": "transmitted-data",
                      "participantId": 910186980129,
                      "data": {
                        "sdp": null,
                        "candidate": null,
                        "candidates": [
                          {"candidate": "a=candidate:1 1 udp 2122260223 192.168.1.10 51000 typ host", "sdpMid": "0", "sdpMLineIndex": 0},
                          {"sdp": "candidate:2 1 udp 1686052607 155.212.207.8 60123 typ relay", "sdpMid": "0", "sdpMLineIndex": 0},
                          {"candidate": "", "sdpMid": "0", "sdpMLineIndex": 0}
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val c1 = withTimeout(3_000) { candidates.receive() }
            val c2 = withTimeout(3_000) { candidates.receive() }
            assertEquals("candidate:1 1 udp 2122260223 192.168.1.10 51000 typ host", c1.candidate)
            assertEquals(910186980129L, c1.participantId)
            assertEquals("candidate:2 1 udp 1686052607 155.212.207.8 60123 typ relay", c2.candidate)
            assertTrue(sdps.tryReceive().isFailure)

            // 2) `connection` notification with self (100), RINGING peer (401), and CONNECTED peer (402)
            socket.frames.send(
                Frame.Text(
                    """
                    {
                      "notification": "connection",
                      "conversation": {
                        "participants": [
                          {"id": 100, "state": "CONNECTED"},
                          {"id": 401, "state": "RINGING"},
                          {"id": "402", "state": "CONNECTED"}
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            assertTrue(withTimeout(3_000) { events.receive() } is CallSignaling.SignalingEvent.Connected)
            assertEquals(CallSignaling.SignalingEvent.PeerRegistered(402L), withTimeout(3_000) { events.receive() })

            // 3) `participants-added` plural array notification filtering out self (100)
            socket.frames.send(
                Frame.Text(
                    """{"notification":"participants-added","participants":[{"id":100},{"id":405}]}""",
                ),
            )
            assertEquals(CallSignaling.SignalingEvent.PeerRegistered(405L), withTimeout(3_000) { events.receive() })

            sig.close()
            j1.cancel()
            j2.cancel()
            j3.cancel()
        }

    @Test
    fun sfuZeroParticipantOfferRoutesAnswerAndLocalCandidatesToZero(): Unit =
        runBlocking {
            val engine = RecordingCallEngine()
            val signaling = RecordingSignalingClient()
            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = baseSetup

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) = Unit
                }
            val session =
                CallSession(
                    api = api,
                    nowMs = { 42_000L },
                    engineFactory = { _, _ -> engine },
                    signalingFactory = { _, _ -> signaling },
                    offerGlareDelayMs = 200L,
                )

            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitUntil { signaling.connected }

                // Local candidate gathered early + peer participant ID learned before SFU sends offer (0L)
                engine.events.emit(CallEngineEvent.LocalCandidate("candidate:early ufrag calleeUfrag", "0", 0))
                signaling.events.emit(CallSignaling.SignalingEvent.PeerRegistered(555L))
                signaling.remoteSdp.emit(CallSignaling.RemoteSdp("offer", "v=0\r\na=group:BUNDLE 0 1\r\n", 0L))

                awaitUntil { signaling.sentSdps.size == 1 && signaling.sentCandidates.size == 1 }
                // Both the SDP answer and local trickle candidates MUST target 0L (the SFU), NOT USER 555L!
                assertEquals(Triple(0L, "answer", "v=0\r\na=ice-ufrag:calleeUfrag\r\n"), signaling.sentSdps.single())
                assertEquals(listOf(0L to "candidate:early ufrag calleeUfrag"), signaling.sentCandidates.toList())

                // Post-answer trickle candidate also targets 0L
                engine.events.emit(CallEngineEvent.LocalCandidate("candidate:relay ufrag calleeUfrag", "0", 0))
                awaitUntil { signaling.sentCandidates.size == 2 }
                assertEquals(0L to "candidate:relay ufrag calleeUfrag", signaling.sentCandidates[1])
            } finally {
                session.hangup()
            }
        }

    @Test
    fun callerResendsOfferAndRetainedCandidatesWhenCalleeAcceptsAfterRingingRegistration(): Unit =
        runBlocking {
            val engine = RecordingCallEngine(offerSdp = "v=0\r\na=ice-ufrag:u1\r\n")
            val signaling = RecordingSignalingClient()
            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = baseSetup

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) = Unit
                }
            val session =
                CallSession(
                    api = api,
                    nowMs = { 88_000L },
                    engineFactory = { _, _ -> engine },
                    signalingFactory = { _, _ -> signaling },
                    offerGlareDelayMs = 40L,
                )

            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitUntil { signaling.connected }

                // 1) SFU reports `participant-added` while callee is still ringing (!peerAccepted)
                engine.events.emit(CallEngineEvent.LocalCandidate("candidate:host ufrag u1", "0", 0))
                engine.events.emit(CallEngineEvent.LocalCandidate("candidate:relay ufrag u1", "0", 0))
                signaling.events.emit(CallSignaling.SignalingEvent.PeerRegistered(777L))

                awaitUntil { signaling.sentSdps.size == 1 && signaling.sentCandidates.size == 2 }
                assertEquals(CallStatus.DIALING, session.state.value?.status)

                // 2) Seconds later, callee taps Accept and joins ws2 -> caller re-sends offer + retained candidates!
                signaling.events.emit(CallSignaling.SignalingEvent.Accepted(777L))
                awaitUntil { signaling.sentSdps.size == 2 && signaling.sentCandidates.size == 4 }
                assertEquals(
                    listOf(
                        Triple(777L, "offer", "v=0\r\na=ice-ufrag:u1\r\n"),
                        Triple(777L, "offer", "v=0\r\na=ice-ufrag:u1\r\n"),
                    ),
                    signaling.sentSdps.toList(),
                )
                assertEquals(
                    listOf(
                        777L to "candidate:host ufrag u1",
                        777L to "candidate:relay ufrag u1",
                        777L to "candidate:host ufrag u1",
                        777L to "candidate:relay ufrag u1",
                    ),
                    signaling.sentCandidates.toList(),
                )

                // 3) Callee answers and ICE connects -> ACTIVE
                signaling.remoteSdp.emit(CallSignaling.RemoteSdp("answer", "v=0\r\n", 777L))
                engine.events.emit(CallEngineEvent.Connected)
                awaitUntil { session.state.value?.status == CallStatus.ACTIVE }
            } finally {
                session.hangup()
            }
        }

    @Test
    fun maxClientIncomingCallPushParsingAndHangupPayload(): Unit =
        runBlocking {
            val transport = RecordingCallTransport()
            val client =
                MaxClient(
                    transport = transport,
                    httpFactory = { HttpClient(MockEngine { respondOk() }) },
                )
            val received = Channel<IncomingCall>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) { client.incomingCalls.collect { received.send(it) } }

            withTimeout(3_000) { transport.events.subscriptionCount.first { it > 0 } }

            // Push 1: audio call using fallback field names (`callId`, `initiatorId`)
            transport.events.emit(
                MaxClient.OP_NOTIF_CALL_START to
                    buildJsonObject {
                        put("callId", "call-fallback-1")
                        put("initiatorId", 701L)
                        put("chatId", 801L)
                        put("isVideo", false)
                    },
            )
            val audioPush = withTimeout(3_000) { received.receive() }
            assertEquals("call-fallback-1", audioPush.conversationId)
            assertEquals(701L, audioPush.callerId)
            assertEquals(801L, audioPush.chatId)
            assertEquals(CallKind.AUDIO, audioPush.kind)
            assertNull(audioPush.setup)

            // Push 2: video call via `callType: "VIDEO"`
            transport.events.emit(
                MaxClient.OP_NOTIF_CALL_START to
                    buildJsonObject {
                        put("conversationId", "call-video-2")
                        put("callerId", 702L)
                        put("callType", "VIDEO")
                    },
            )
            val videoPush = withTimeout(3_000) { received.receive() }
            assertEquals("call-video-2", videoPush.conversationId)
            assertEquals(702L, videoPush.callerId)
            assertEquals(CallKind.VIDEO, videoPush.kind)

            // hangupCall includes conversationId, reason, peerId string, and internalParams JSON
            client.hangupCall("call-video-2", "REJECTED", 702L)
            val (_, hangupPayload) = transport.requests.single()
            assertEquals("call-video-2", hangupPayload["conversationId"]?.jsonPrimitive?.content)
            assertEquals("REJECTED", hangupPayload["reason"]?.jsonPrimitive?.content)
            assertEquals("702", hangupPayload["peerId"]?.jsonPrimitive?.content)
            val internalParams =
                Json
                    .parseToJsonElement(
                        assertNotNull(hangupPayload["internalParams"]?.jsonPrimitive?.content),
                    ).jsonObject
            assertEquals("ANDROID", internalParams["platform"]?.jsonPrimitive?.content)

            collector.cancel()
        }

    @Test
    fun appViewModelBlocksDemoCallsResolvesPeerMetadataAndSuppressesRatePrompt(): Unit =
        runBlocking {
            val inboundFlow = MutableSharedFlow<IncomingCall>(extraBufferCapacity = 8)
            val api =
                object : MaxApi by DemoMaxApi() {
                    override val incomingCalls = inboundFlow

                    override suspend fun sync(token: String): SyncResult =
                        SyncResult(
                            account = Account(userId = 1L, firstName = "Я"),
                            chats =
                                listOf(
                                    Chat(
                                        id = 201L,
                                        title = "Алиса Чат",
                                        avatarUrl = null,
                                        lastMessageTime = 1_000L,
                                        lastEventTime = 1_000L,
                                        lastMessageText = "Привет",
                                        isDialog = true,
                                    ),
                                ),
                            contacts = mapOf(200L to "Алиса Контакт"),
                            contactsList =
                                listOf(
                                    UserInfo(
                                        id = 200L,
                                        name = "Алиса Контакт",
                                        avatarUrl = "https://img.example/alice.jpg",
                                    ),
                                ),
                            online = emptySet(),
                            refreshedToken = null,
                        )

                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = baseSetup

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) = Unit
                }

            // 1) Demo mode blocks startCall with a clear notice
            val demoPrefs = Prefs(InMemoryStorage())
            val demoSession =
                CallSession(
                    api = api,
                    nowMs = { 10_000L },
                    engineFactory = { _, _ -> RecordingCallEngine() },
                    signalingFactory = { _, _ -> RecordingSignalingClient() },
                )
            val demoVm =
                AppViewModel(
                    prefs = demoPrefs,
                    realClient = api,
                    callSession = demoSession,
                    ioDispatcher = Dispatchers.Main.immediate,
                )
            demoVm.startDemo()
            awaitUntil { demoVm.state.value.demoMode && !demoVm.state.value.busy }
            demoVm.startCall(userId = 200L, isVideo = false)
            assertEquals("Звонки недоступны в демо-режиме", demoVm.state.value.notice)
            assertNull(demoVm.state.value.call)

            // 2) Authenticated mode resolves contact name + avatar for both outbound and inbound calls
            val prefs = Prefs(InMemoryStorage()).apply { token = "real-tok" }
            val session =
                CallSession(
                    api = api,
                    nowMs = { 20_000L },
                    engineFactory = { _, _ -> RecordingCallEngine() },
                    signalingFactory = { _, _ -> RecordingSignalingClient() },
                )
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = api,
                    callSession = session,
                    ioDispatcher = Dispatchers.Main.immediate,
                )
            awaitUntil { vm.state.value.account != null }

            vm.startCall(userId = 200L, isVideo = false)
            awaitUntil { vm.state.value.call != null }
            val outbound = assertNotNull(vm.state.value.call)
            assertEquals("Алиса Контакт", outbound.peerName)
            assertEquals("https://img.example/alice.jpg", outbound.peerAvatarUrl)
            assertFalse(vm.state.value.showRatePrompt)

            vm.hangupCall()
            awaitUntil {
                vm.state.value.call
                    ?.status == CallStatus.ENDED
            }
            vm.dismissCall()
            awaitUntil { vm.state.value.call == null }

            // Inbound call without callerName gets enriched from contacts + contactsList
            inboundFlow.emit(
                IncomingCall(
                    conversationId = "in-enrich",
                    callerId = 200L,
                    chatId = 201L,
                    kind = CallKind.VIDEO,
                    callerName = null,
                    callerAvatarUrl = null,
                ),
            )
            awaitUntil {
                vm.state.value.call
                    ?.peerName == "Алиса Контакт"
            }
            assertEquals(
                "https://img.example/alice.jpg",
                vm.state.value.call
                    ?.peerAvatarUrl,
            )
            vm.declineCall()
            vm.dismissCall()
        }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun callScreenInteractiveControlsTimerAndCloseButton() =
        runSupportedComposeUiTest {
            var hungUp = 0
            var micToggled = 0
            var camToggled = 0
            var camSwitched = 0
            var speakerToggled = 0
            var dismissed = 0

            var state by
                mutableStateOf(
                    CallState(
                        conversationId = "ui-call",
                        peerId = 7L,
                        chatId = 8L,
                        kind = CallKind.VIDEO,
                        direction = CallDirection.OUTGOING,
                        status = CallStatus.ACTIVE,
                        peerName = "Елена",
                        media = CallMediaState(micEnabled = true, cameraEnabled = true, speakerOn = true),
                        connectedAtMs = 1_000L,
                    ),
                )

            mainClock.autoAdvance = false
            setContent {
                AvenariusTheme(dark = true, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    CallScreen(
                        call = state,
                        engine = null,
                        onHangup = { hungUp++ },
                        onToggleMic = { micToggled++ },
                        onToggleCamera = { camToggled++ },
                        onSwitchCamera = { camSwitched++ },
                        onDismiss = { dismissed++ },
                        onToggleSpeaker = { speakerToggled++ },
                        nowMs = { 126_000L + mainClock.currentTime },
                    )
                }
            }
            mainClock.advanceTimeBy(100)

            onNodeWithText("Елена").assertIsDisplayed()
            onNodeWithText("02:05").assertIsDisplayed()
            mainClock.advanceTimeBy(1_000)
            onNodeWithText("02:06").assertIsDisplayed()

            // Click all 5 active video-call buttons
            onNodeWithContentDescription("Динамик").performClick()
            onNodeWithContentDescription("Микрофон").performClick()
            onNodeWithContentDescription("Камера").performClick()
            onNodeWithContentDescription("Сменить камеру").performClick()
            onNodeWithContentDescription("Завершить").performClick()
            mainClock.advanceTimeBy(50)

            assertEquals(1, speakerToggled)
            assertEquals(1, micToggled)
            assertEquals(1, camToggled)
            assertEquals(1, camSwitched)
            assertEquals(1, hungUp)

            // Turning camera off hides "Сменить камеру" (4-button layout)
            state = state.copy(media = state.media.copy(cameraEnabled = false))
            mainClock.advanceTimeBy(50)
            onNodeWithContentDescription("Сменить камеру").assertDoesNotExist()

            // Ended state renders explicit "Закрыть" button and default "Звонок завершён" when endReason is null
            state = state.copy(status = CallStatus.ENDED, endReason = null)
            mainClock.advanceTimeBy(50)
            onNodeWithText("Звонок завершён").assertIsDisplayed()
            onNodeWithContentDescription("Закрыть").performClick()
            mainClock.advanceTimeBy(50)
            assertEquals(1, dismissed)
            mainClock.autoAdvance = true
        }

    @Test
    fun participantsAddedSkipsWaitingAndRingingPeersUntilConnected(): Unit =
        runBlocking {
            val socket =
                object : SignalingSocket {
                    val frames = Channel<Frame>(Channel.UNLIMITED)
                    override val incoming = frames

                    override suspend fun send(text: String) = Unit

                    override suspend fun close() {
                        frames.close()
                    }
                }
            val sig =
                CallSignaling(
                    setup = baseSetup,
                    tgt = "start",
                    http = HttpClient(MockEngine { respondOk() }),
                    socketFactory = { _, _ -> socket },
                )
            val events = Channel<CallSignaling.SignalingEvent>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) { sig.events.collect { events.send(it) } }

            sig.connect()

            // Invited / ringing peers in `participants-added` and `participant-added` must NOT trigger early caller offer glare
            socket.frames.send(
                Frame.Text(
                    """
                    {
                      "notification": "participants-added",
                      "participants": [
                        {"id": 100, "state": "CONNECTED"},
                        {"id": 401, "state": "WAIT"},
                        {"id": 402, "state": "RINGING"},
                        {"id": 403, "connected": false},
                        {"id": 404, "accepted": false}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            socket.frames.send(
                Frame.Text(
                    """{"notification":"participant-added","participant":{"id":405,"status":"CALLING"}}""",
                ),
            )
            // Follow with a known connected peer so we deterministically prove the earlier notifications emitted nothing
            socket.frames.send(
                Frame.Text(
                    """{"notification":"participants-added","participants":[{"id":401,"state":"CONNECTED"}]}""",
                ),
            )

            assertEquals(CallSignaling.SignalingEvent.PeerRegistered(401L), withTimeout(3_000) { events.receive() })
            assertTrue(events.tryReceive().isFailure)

            sig.close()
            collector.cancel()
        }

    @Test
    fun serverParticipantTypeIsEchoedOnAnswerAndCandidatesAndEngineFailureNotifiesRemoteHangup(): Unit =
        runBlocking {
            val sentFrames = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
            val socket =
                object : SignalingSocket {
                    val frames = Channel<Frame>(Channel.UNLIMITED)
                    override val incoming = frames

                    override suspend fun send(text: String) {
                        if (text.startsWith("{")) {
                            sentFrames += Json.parseToJsonElement(text).jsonObject
                        }
                    }

                    override suspend fun close() {
                        frames.close()
                    }
                }
            val engine = RecordingCallEngine()
            val apiHangups = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String, Long?>>()
            val api =
                object : MaxApi by DemoMaxApi() {
                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = baseSetup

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
                    nowMs = { 77_000L },
                    engineFactory = { _, _ -> engine },
                    signalingFactory = { setup, tgt ->
                        CallSignaling(
                            setup = setup,
                            tgt = tgt,
                            http = HttpClient(MockEngine { respondOk() }),
                            socketFactory = { _, _ -> socket },
                        )
                    },
                )

            try {
                session.placeCall(peerId = 2L, chatId = 3L, isVideo = false)
                awaitUntil { sentFrames.any { it["command"]?.jsonPrimitive?.content == "change-media-settings" } }

                socket.frames.send(
                    Frame.Text(
                        """
                        {
                          "type": "notification",
                          "notification": "transmitted-data",
                          "participantId": 999,
                          "participantType": "SERVER",
                          "data": {
                            "sdp": {
                              "type": "offer",
                              "sdp": "v=0\r\na=group:BUNDLE 0\r\n"
                            }
                          }
                        }
                        """.trimIndent(),
                    ),
                )
                engine.events.emit(
                    CallEngineEvent.LocalCandidate(
                        candidate = "candidate:1 1 udp 2122260223 10.0.0.2 51000 typ host ufrag calleeUfrag",
                        sdpMid = "0",
                        sdpMLineIndex = 0,
                    ),
                )

                awaitUntil {
                    sentFrames.count { it["command"]?.jsonPrimitive?.content == "transmit-data" } >= 2
                }
                val transmitFrames = sentFrames.filter { it["command"]?.jsonPrimitive?.content == "transmit-data" }
                val sdpFrame = transmitFrames.first { it["data"]?.jsonObject?.containsKey("sdp") == true }
                val candidateFrame = transmitFrames.first { it["data"]?.jsonObject?.containsKey("candidate") == true }
                assertEquals("999", sdpFrame["participantId"]?.jsonPrimitive?.content)
                assertEquals("SERVER", sdpFrame["participantType"]?.jsonPrimitive?.content)
                assertEquals(
                    "answer",
                    sdpFrame["data"]
                        ?.jsonObject
                        ?.get("sdp")
                        ?.jsonObject
                        ?.get("type")
                        ?.jsonPrimitive
                        ?.content,
                )
                assertEquals("999", candidateFrame["participantId"]?.jsonPrimitive?.content)
                assertEquals("SERVER", candidateFrame["participantType"]?.jsonPrimitive?.content)

                // Engine failure must notify both ws2 hangup and STAGE-1 API hangup so callee does not keep ringing
                engine.events.emit(CallEngineEvent.Failed)
                awaitUntil {
                    session.state.value?.status == CallStatus.ENDED &&
                        apiHangups.isNotEmpty() &&
                        sentFrames.any { it["command"]?.jsonPrimitive?.content == "hangup" }
                }
                assertEquals("Сбой соединения", session.state.value?.endReason)
                assertEquals(Triple("conv-test", "FAILED", 2L), apiHangups.single())
                val wsHangup = sentFrames.first { it["command"]?.jsonPrimitive?.content == "hangup" }
                assertEquals("FAILED", wsHangup["reason"]?.jsonPrimitive?.content)
            } finally {
                session.hangup()
            }
        }
}
