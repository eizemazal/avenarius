package com.avenarius.app.net

import com.avenarius.app.model.CallDirection
import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallMediaState
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.CallState
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.IceServer
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MaxLink
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Duration.Companion.milliseconds

/** Owns the lifetime of one outgoing or incoming call and its SDP/ICE negotiation. */
class CallSession(
    private val api: MaxApi,
    private val nowMs: () -> Long,
    private val httpFactory: () -> HttpClient = ::createHttpClient,
    private val engineFactory: (List<IceServer>, Boolean) -> CallEngine = ::createCallEngine,
    private val signalingFactory: (CallSetup, String) -> CallSignalingClient = { s, tgt ->
        CallSignaling(s, tgt, httpFactory())
    },
    private val ringTimeoutMs: Long = RING_TIMEOUT_MS,
    private val outgoingRingTimeoutMs: Long = RING_TIMEOUT_MS,
    private val offerGlareDelayMs: Long = OFFER_GLARE_DELAY_MS,
) {
    private val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, _ -> })

    // Public controls update state synchronously. Guard ownership changes without holding the
    // monitor across network calls, native resource creation, or asynchronous cleanup.
    private val lock = Any()
    private var activeAttempt: Attempt? = null
    private var mediaCleanup: Job? = null
    private val peerInfo = HashMap<String, Pair<String?, String?>>()

    private val _state = MutableStateFlow<CallState?>(null)
    val state: StateFlow<CallState?> = _state.asStateFlow()

    val engine: CallEngine?
        get() = synchronized(lock) { activeAttempt?.engine }

    private inner class Attempt(
        val peerId: Long,
        var incoming: IncomingCall? = null,
        val group: Boolean = false,
    ) {
        val job = SupervisorJob(scope.coroutineContext[Job])
        val calls = CoroutineScope(scope.coroutineContext + job)
        val mediaChanges = Channel<Unit>(Channel.CONFLATED)
        var ringTimeout: Job? = null
        var engine: CallEngine? = null
        var signaling: CallSignalingClient? = null
        var stopReason = "CANCELED"
    }

    init {
        // The session owns inbound calls even when the Activity and its ViewModel are gone.
        scope.launch { api.incomingCalls.collect { onIncomingCall(it) } }
    }

    fun placeCall(
        peerId: Long,
        chatId: Long,
        isVideo: Boolean,
        peerName: String? = null,
        peerAvatarUrl: String? = null,
    ) {
        val attempt =
            synchronized(lock) {
                if (_state.value != null) return
                val next = Attempt(peerId)
                activeAttempt = next
                _state.value =
                    CallState(
                        conversationId = "",
                        peerId = peerId,
                        chatId = chatId,
                        kind = if (isVideo) CallKind.VIDEO else CallKind.AUDIO,
                        direction = CallDirection.OUTGOING,
                        status = CallStatus.DIALING,
                        peerName = peerName,
                        peerAvatarUrl = peerAvatarUrl,
                        media = CallMediaState(cameraEnabled = isVideo, speakerOn = isVideo),
                        progressText = "Набор номера…",
                    )
                next.ringTimeout =
                    next.calls.launch {
                        delay(outgoingRingTimeoutMs)
                        finish(next, "Нет ответа", notifyReason = "MISSED", expectedStatus = CallStatus.DIALING)
                    }
                next
            }
        callLog("placeCall isVideo=$isVideo")
        requestSetup(attempt, isVideo, caller = true) { api.startCall(peerId, isVideo) }
    }

    internal fun enterGroupCall(invite: MaxLink.JoinCall? = null) {
        val attempt =
            synchronized(lock) {
                if (_state.value != null) return
                val next = Attempt(peerId = 0, group = true)
                activeAttempt = next
                _state.value =
                    CallState(
                        conversationId = "",
                        peerId = 0,
                        chatId = 0,
                        kind = CallKind.AUDIO,
                        direction = CallDirection.OUTGOING,
                        status = CallStatus.CONNECTING,
                        peerName = "Групповой звонок",
                        media = CallMediaState(micEnabled = false, cameraEnabled = false, speakerOn = true),
                        isGroup = true,
                        inviteUrl = invite?.url,
                    )
                next.ringTimeout =
                    next.calls.launch {
                        delay(outgoingRingTimeoutMs)
                        finish(
                            next,
                            "Не удалось подключиться к конференции",
                            notifyReason = "FAILED",
                            expectedStatus = CallStatus.CONNECTING,
                        )
                    }
                next
            }
        requestSetup(attempt, isVideo = false, caller = false) {
            val link = invite ?: api.createGroupCall()
            updateAttempt(attempt) { it.copy(inviteUrl = link.url) }
            api.joinGroupCall(link)
        }
    }

    fun onIncomingCall(
        call: IncomingCall,
        peerName: String? = null,
        peerAvatarUrl: String? = null,
    ) {
        synchronized(lock) {
            if (_state.value != null) return
            val attempt = Attempt(call.callerId, incoming = call)
            activeAttempt = attempt
            val isVideo = call.kind == CallKind.VIDEO
            val known = peerInfo.remove(call.conversationId)
            _state.value =
                CallState(
                    conversationId = call.conversationId,
                    peerId = call.callerId,
                    chatId = call.chatId,
                    kind = call.kind,
                    direction = CallDirection.INCOMING,
                    status = CallStatus.RINGING,
                    peerName = peerName ?: known?.first ?: call.callerName,
                    peerAvatarUrl = peerAvatarUrl ?: known?.second ?: call.callerAvatarUrl,
                    media = CallMediaState(cameraEnabled = isVideo, speakerOn = isVideo),
                )
            attempt.ringTimeout =
                attempt.calls.launch {
                    delay(ringTimeoutMs.milliseconds)
                    finish(attempt, "Пропущенный звонок", expectedStatus = CallStatus.RINGING)
                }
        }
        callLog("onIncomingCall kind=${call.kind} hasVcp=${call.setup != null}")
    }

    fun setPeerInfo(
        conversationId: String,
        peerName: String?,
        peerAvatarUrl: String?,
    ) {
        synchronized(lock) {
            val current = _state.value
            if (current != null && current.conversationId == conversationId) {
                _state.value =
                    current.copy(
                        peerName = peerName ?: current.peerName,
                        peerAvatarUrl = peerAvatarUrl ?: current.peerAvatarUrl,
                    )
            } else {
                peerInfo[conversationId] = peerName to peerAvatarUrl
            }
        }
    }

    fun accept() {
        val (attempt, call) =
            synchronized(lock) {
                val current = _state.value ?: return
                val attempt = activeAttempt ?: return
                val call = attempt.incoming ?: return
                attempt.incoming = null
                attempt.ringTimeout?.cancel()
                attempt.ringTimeout = null
                _state.value = current.copy(status = CallStatus.CONNECTING, progressText = "Принятие вызова…")
                attempt to call
            }
        val isVideo = call.kind == CallKind.VIDEO
        callLog("accept incoming isVideo=$isVideo hasVcp=${call.setup != null}")
        requestSetup(attempt, isVideo, caller = false) {
            // The push already supplies SFU setup for most incoming calls.
            call.setup ?: api.acceptCall(call.conversationId, call.callerId, isVideo)
        }
    }

    fun decline() {
        synchronized(lock) {
            val attempt = activeAttempt ?: return
            finish(attempt, "Отклонён", notifyReason = "REJECTED", expectedStatus = CallStatus.RINGING)
        }
    }

    private fun requestSetup(
        attempt: Attempt,
        isVideo: Boolean,
        caller: Boolean,
        fetch: suspend () -> CallSetup,
    ) {
        // Let the server request return its conversation ID even if the UI has already ended
        // this attempt. That ID lets us cancel a call which the server created late.
        scope.launch {
            if (!synchronized(lock) { activeAttempt === attempt }) return@launch
            val outerContext = currentCoroutineContext()
            val failureMessage = if (caller) "Не удалось начать звонок" else "Не удалось подключиться"
            val setup =
                try {
                    fetch()
                } catch (e: CancellationException) {
                    if (!outerContext.isActive) throw e
                    callLog("fetch setup canceled (${e.message})")
                    finish(attempt, failureMessage)
                    return@launch
                } catch (e: Exception) {
                    callLog("fetch setup failed (${e::class.simpleName}: ${e.message})")
                    finish(attempt, failureMessage)
                    return@launch
                }

            val lateReason =
                synchronized(lock) {
                    val current = _state.value
                    if (activeAttempt !== attempt || current == null) {
                        attempt.stopReason.takeUnless {
                            activeAttempt != null && current?.conversationId == setup.conversationId
                        }
                    } else {
                        _state.value =
                            current.copy(
                                conversationId = setup.conversationId,
                                progressText = if (caller) "Подключение к серверу…" else "Установка соединения…",
                            )
                        val priorCleanup = mediaCleanup
                        attempt.calls.launch {
                            val mediaContext = currentCoroutineContext()
                            try {
                                priorCleanup?.join()
                                beginMedia(attempt, setup, isVideo, caller)
                            } catch (e: CancellationException) {
                                if (!mediaContext.isActive) throw e
                                callLog("beginMedia canceled (${e.message})")
                                finish(attempt, failureMessage)
                            } catch (e: Exception) {
                                callLog("beginMedia failed (${e::class.simpleName}: ${e.message})")
                                finish(attempt, failureMessage)
                            }
                        }
                        null
                    }
                }
            if (lateReason != null && setup.conversationId.isNotEmpty() && !attempt.group) {
                runCatching { api.hangupCall(setup.conversationId, lateReason, attempt.peerId) }
            }
        }
    }

    private suspend fun beginMedia(
        attempt: Attempt,
        setup: CallSetup,
        isVideo: Boolean,
        caller: Boolean,
    ) {
        currentCoroutineContext().ensureActive()
        val eng = engineFactory(setup.iceServers, isVideo)
        val sig =
            try {
                signalingFactory(setup, if (caller || attempt.group) "start" else "accept")
            } catch (failure: Throwable) {
                runCatching { eng.close() }
                throw failure
            }
        val installed =
            synchronized(lock) {
                if (activeAttempt !== attempt) {
                    false
                } else {
                    attempt.engine = eng
                    attempt.signaling = sig
                    _state.value?.media?.let { media ->
                        eng.setSpeakerEnabled(media.speakerOn)
                        if (!media.micEnabled) eng.setMicEnabled(false)
                        if (media.cameraEnabled != isVideo) eng.setCameraEnabled(media.cameraEnabled)
                    }
                    true
                }
            }
        if (!installed) {
            runCatching { sig.close() }
            runCatching { eng.close() }
            return
        }
        val negotiation = Negotiation(attempt, setup, eng, sig, caller)
        negotiation.subscribe()
        sig.connect()
        if (!attempt.group) {
            negotiation.enqueue(if (caller) "announce media settings" else "accept call") {
                if (caller) signalingConnected()
                sendMediaSettings(accept = !caller)
            }
        }
        attempt.calls.launch {
            for (change in attempt.mediaChanges) {
                negotiation.enqueue("update media settings") { sendMediaSettings() }
            }
        }
    }

    private fun updateAttempt(
        attempt: Attempt,
        transform: (CallState) -> CallState,
    ) {
        synchronized(lock) {
            val current = _state.value ?: return
            if (activeAttempt === attempt) _state.value = transform(current)
        }
    }

    private fun mediaFor(attempt: Attempt): CallMediaState? =
        synchronized(lock) {
            if (activeAttempt === attempt) _state.value?.media else null
        }

    private inner class Negotiation(
        private val attempt: Attempt,
        private val setup: CallSetup,
        private val eng: CallEngine,
        private val sig: CallSignalingClient,
        private val caller: Boolean,
    ) {
        // Exactly one coroutine owns the negotiation and sends its signaling commands.
        private val events = Channel<suspend Negotiation.() -> Unit>(Channel.BUFFERED)
        private val gatheredCandidates = ArrayList<CallEngineEvent.LocalCandidate>()
        private val sentCandidateKeys = HashSet<String>()

        // Observe an offer even while the consumer is suspended creating the fallback offer.
        private val remoteOfferObserved = MutableStateFlow(false)
        private var conferenceJoined = false
        private var conferenceConsumerAllocated = false
        private var remoteParticipantId = 0L
        private var offerSent = false
        private var offerTimer: Job? = null
        private var awaitingRemoteAnswer = false
        private var lastLocalOffer: String? = null
        private var offerSentBeforeAccept = false
        private var resentOnPostAcceptRegister = false
        private var localSdpParticipantId: Long? = null
        private var localSdpParticipantType: String? = null
        private var localIceUfrags = emptySet<String>()
        private var lastMediaSettings: Pair<Boolean, Boolean>? = null
        private var peerAccepted = !caller
        private var iceConnected = false

        suspend fun enqueue(
            operation: String,
            action: suspend Negotiation.() -> Unit,
        ) = events.send {
            val activeContext = currentCoroutineContext()
            try {
                action(this)
            } catch (e: CancellationException) {
                if (!activeContext.isActive) throw e
                callLog("$operation canceled unexpectedly (${e.message})")
                throw IllegalStateException("$operation canceled: ${e.message}", e)
            } catch (e: Exception) {
                callLog("$operation failed (${e::class.simpleName}: ${e.message})")
                throw e
            }
        }

        fun subscribe() {
            attempt.calls.launch(start = CoroutineStart.UNDISPATCHED) {
                val loopContext = currentCoroutineContext()
                try {
                    for (event in events) {
                        loopContext.ensureActive()
                        event(this@Negotiation)
                    }
                } catch (e: CancellationException) {
                    if (!loopContext.isActive) throw e
                    callLog("negotiation loop unexpected cancellation (${e.message})")
                    finish(attempt, "Сбой соединения", notifyReason = "FAILED")
                } catch (e: Exception) {
                    callLog("negotiation loop failed (${e::class.simpleName}: ${e.message})")
                    finish(attempt, "Сбой соединения", notifyReason = "FAILED")
                } finally {
                    events.cancel()
                }
            }
            attempt.calls.launch(start = CoroutineStart.UNDISPATCHED) {
                eng.events.collect { event -> enqueue("process WebRTC event") { onEngineEvent(event) } }
            }
            attempt.calls.launch(start = CoroutineStart.UNDISPATCHED) {
                sig.remoteSdp.collect { sdp ->
                    if (sdp.type.equals("offer", ignoreCase = true)) remoteOfferObserved.value = true
                    enqueue("apply remote SDP") { onRemoteSdp(sdp) }
                }
            }
            attempt.calls.launch(start = CoroutineStart.UNDISPATCHED) {
                sig.remoteCandidate.collect { candidate -> enqueue("process remote ICE candidate") { onRemoteCandidate(candidate) } }
            }
            attempt.calls.launch(start = CoroutineStart.UNDISPATCHED) {
                sig.events.collect { event -> enqueue("process signaling event") { onSignalingEvent(event) } }
            }
        }

        private fun learnParticipant(participantId: Long) {
            if (remoteParticipantId == 0L && participantId != 0L && participantId != setup.internalId) {
                remoteParticipantId = participantId
                callLog("learned remoteParticipantId=$participantId")
            }
        }

        private fun scheduleCallerOffer() {
            if (attempt.group && (!conferenceJoined || conferenceConsumerAllocated)) return
            if ((!caller && !attempt.group) || offerSent || remoteParticipantId == 0L || offerTimer != null) return
            offerTimer =
                attempt.calls.launch {
                    delay(offerGlareDelayMs)
                    enqueue("send caller offer") {
                        if (!offerSent && !remoteOfferObserved.value) {
                            offerSent = true
                            val offer = eng.createOffer()
                            if (!remoteOfferObserved.value) sendLocalSdp(remoteParticipantId, "offer", offer)
                        }
                    }
                }
        }

        private suspend fun sendLocalSdp(
            participantId: Long,
            type: String,
            sdp: String,
            participantType: String? = null,
        ) {
            currentCoroutineContext().ensureActive()
            sig.sendSdp(participantId, type, sdp, participantType = participantType)
            val isOffer = type.equals("offer", ignoreCase = true)
            awaitingRemoteAnswer = isOffer
            if (isOffer) {
                lastLocalOffer = sdp
                offerSentBeforeAccept = !peerAccepted
            } else {
                lastLocalOffer = null
                offerSentBeforeAccept = false
            }
            localSdpParticipantId = participantId
            localSdpParticipantType = participantType
            localIceUfrags =
                sdp
                    .lineSequence()
                    .filter { it.startsWith("a=ice-ufrag:") }
                    .map { it.substringAfter(':').trim() }
                    .toSet()
            sentCandidateKeys.clear()
            if (localIceUfrags.isNotEmpty()) {
                gatheredCandidates.removeAll { c ->
                    val ufrag = extractIceUfrag(c.candidate)
                    ufrag != null && ufrag !in localIceUfrags
                }
            }
            flushCandidates()
        }

        private suspend fun flushCandidates() {
            val target = localSdpParticipantId ?: return
            val targetType = localSdpParticipantType
            var sentNow = 0
            for (candidate in gatheredCandidates) {
                currentCoroutineContext().ensureActive()
                val ufrag = extractIceUfrag(candidate.candidate)
                if (ufrag == null || localIceUfrags.isEmpty() || ufrag in localIceUfrags) {
                    val key = "$target|${candidate.sdpMid}|${candidate.sdpMLineIndex}|${candidate.candidate}"
                    if (sentCandidateKeys.add(key)) {
                        sig.sendCandidate(
                            participantId = target,
                            candidate = candidate.candidate,
                            sdpMid = candidate.sdpMid,
                            sdpMLineIndex = candidate.sdpMLineIndex,
                            participantType = targetType,
                        )
                        sentNow++
                    }
                }
            }
            if (sentNow > 0) {
                callLog("tx candidates count=$sentNow to=$target retained=${gatheredCandidates.size}")
            }
        }

        /**
         * If an early `participant-added` / `registered-peer` caused the caller to transmit an
         * offer while the callee was still ringing (not yet connected to `ws2`), re-send the
         * active local offer and all gathered ICE candidates once the callee accepts/registers.
         */
        private suspend fun resendOfferToNewlyConnectedPeer(onPostAcceptRegister: Boolean = false) {
            if (!caller || !peerAccepted || iceConnected || !awaitingRemoteAnswer || remoteOfferObserved.value) return
            val offer = lastLocalOffer ?: return
            val target = remoteParticipantId.takeIf { it != 0L } ?: return
            val shouldResend =
                if (onPostAcceptRegister) {
                    !resentOnPostAcceptRegister && !offerSentBeforeAccept
                } else {
                    offerSentBeforeAccept
                }
            if (!shouldResend) return
            if (onPostAcceptRegister) resentOnPostAcceptRegister = true
            offerSentBeforeAccept = false
            callLog("re-sending caller offer to connected peer=$target postAcceptReg=$onPostAcceptRegister")
            sendLocalSdp(target, "offer", offer)
        }

        private suspend fun onRemoteSdp(sdp: CallSignaling.RemoteSdp) {
            if (conferenceConsumerAllocated) return
            val isOffer = sdp.type.equals("offer", ignoreCase = true)
            val peerFromSdp = sdp.participantId.takeIf { it != 0L && it != setup.internalId }
            if (isOffer) {
                offerSent = true
                offerTimer?.cancel()
                awaitingRemoteAnswer = false
                lastLocalOffer = null
                offerSentBeforeAccept = false
                localSdpParticipantId = null
                localSdpParticipantType = null
                if (peerFromSdp != null) remoteParticipantId = peerFromSdp
            } else {
                if (!awaitingRemoteAnswer) {
                    callLog("ignoring unexpected remote answer from=${sdp.participantId}")
                    return
                }
                learnParticipant(sdp.participantId)
            }
            eng.setRemoteDescription(sdp.type, sdp.sdp)
            if (isOffer) {
                // SFU offers arrive with participantId == 0L and MUST be answered to 0L (along
                // with local ICE candidates), whereas DIRECT peer offers carry the peer's USER id.
                val answerTarget = peerFromSdp ?: 0L
                sendLocalSdp(
                    participantId = answerTarget,
                    type = "answer",
                    sdp = eng.createAnswer(),
                    participantType = sdp.participantType,
                )
            } else {
                awaitingRemoteAnswer = false
                offerSentBeforeAccept = false
                flushCandidates()
            }
        }

        private suspend fun onRemoteCandidate(candidate: CallSignaling.RemoteCandidate) {
            if (conferenceConsumerAllocated) return
            learnParticipant(candidate.participantId)
            runCatching { eng.addRemoteCandidate(candidate.candidate, candidate.sdpMid, candidate.sdpMLineIndex) }
                .onFailure { err -> callLog("addRemoteCandidate error (${err::class.simpleName}: ${err.message})") }
            flushCandidates()
        }

        suspend fun sendMediaSettings(accept: Boolean = false) {
            if (attempt.group && !conferenceJoined && !accept) return
            val media = mediaFor(attempt) ?: return
            val settings = media.micEnabled to media.cameraEnabled
            if (accept) {
                sig.acceptCall(media.micEnabled, media.cameraEnabled)
            } else {
                if (settings == lastMediaSettings) return
                sig.changeMediaSettings(media.micEnabled, media.cameraEnabled)
            }
            lastMediaSettings = settings
        }

        private fun peerAccepted(): Boolean {
            if (peerAccepted) return false
            peerAccepted = true
            callLog("peerAccepted iceConnected=$iceConnected")
            synchronized(lock) {
                if (activeAttempt !== attempt) return true
                attempt.ringTimeout?.cancel()
                attempt.ringTimeout = null
                updateAttempt(attempt) { current ->
                    if (iceConnected) {
                        connected(current)
                    } else {
                        current.copy(
                            status = CallStatus.CONNECTING,
                            ringingPeer = false,
                            progressText = "Собеседник ответил · установка связи…",
                        )
                    }
                }
            }
            return true
        }

        fun signalingConnected() {
            if (caller && !peerAccepted) {
                updateAttempt(attempt) { current ->
                    if (current.status == CallStatus.DIALING) ringing(current) else current
                }
            }
        }

        private suspend fun onSignalingEvent(event: CallSignaling.SignalingEvent) {
            when (event) {
                is CallSignaling.SignalingEvent.Connected -> {
                    if (attempt.group) connectConference(event.raw) else signalingConnected()
                }
                is CallSignaling.SignalingEvent.PeerRegistered -> {
                    learnParticipant(event.participantId)
                    if (event.participantId != 0L && event.participantId != setup.internalId) {
                        resendOfferToNewlyConnectedPeer(onPostAcceptRegister = true)
                    }
                    flushCandidates()
                    scheduleCallerOffer()
                }
                is CallSignaling.SignalingEvent.Accepted -> {
                    learnParticipant(event.participantId)
                    peerAccepted()
                    resendOfferToNewlyConnectedPeer()
                    flushCandidates()
                    scheduleCallerOffer()
                }
                is CallSignaling.SignalingEvent.MediaSettingsChanged -> {
                    if (event.participantId != 0L && event.participantId != setup.internalId) {
                        learnParticipant(event.participantId)
                        if (caller) {
                            peerAccepted()
                            resendOfferToNewlyConnectedPeer()
                        }
                        flushCandidates()
                    }
                }
                is CallSignaling.SignalingEvent.Hungup -> {
                    if (attempt.group && event.participantId != 0L && event.participantId != setup.internalId) return
                    synchronized(lock) {
                        if (activeAttempt === attempt) finish(attempt, peerEndReason(event.reason))
                    }
                }
                is CallSignaling.SignalingEvent.Other -> if (attempt.group) onConferenceEvent(event)
            }
        }

        private suspend fun connectConference(raw: JsonObject) {
            if (conferenceJoined) return
            val params = raw["conversationParams"] as? JsonObject
            val ice = params?.let(::parseCallIceServers).orEmpty()
            if (ice.isNotEmpty()) eng.updateIceServers(ice)
            sendMediaSettings(accept = true)
            conferenceJoined = true
            val conversation = raw["conversation"] as? JsonObject
            val topology = (conversation?.get("topology") as? JsonPrimitive)?.contentOrNull
            if (topology != "P2P" && topology != "DIRECT") allocateConferenceConsumer()
        }

        private suspend fun allocateConferenceConsumer() {
            if (conferenceConsumerAllocated) return
            conferenceConsumerAllocated = true
            offerTimer?.cancel()
            localSdpParticipantId = null
            gatheredCandidates.clear()
            sig.allocateConferenceConsumer()
        }

        private suspend fun onConferenceEvent(event: CallSignaling.SignalingEvent.Other) {
            val raw = event.raw
            when (event.kind) {
                "topology-changed" -> if ((raw["topology"] as? JsonPrimitive)?.contentOrNull == "SERVER") allocateConferenceConsumer()
                "producer-updated" -> {
                    val description = raw["description"]
                    val sdp =
                        when (description) {
                            is JsonPrimitive -> description.contentOrNull
                            is JsonObject -> ((description["sdp"] ?: description["description"]) as? JsonPrimitive)?.contentOrNull
                            else -> null
                        } ?: error("Conference producer did not include an SDP offer")
                    eng.setRemoteDescription("offer", sdp)
                    val ssrcs =
                        CONFERENCE_SSRC
                            .findAll(sdp)
                            .map { it.groupValues[1] }
                            .distinct()
                            .toList()
                    sig.acceptConferenceProducer(eng.createConferenceAnswer(), raw["sessionId"], ssrcs)
                }
                "error" ->
                    if ((raw["error"] as? JsonPrimitive)?.contentOrNull == "conversation-ended") {
                        finish(attempt, "Звонок завершён")
                    }
            }
        }

        private suspend fun onEngineEvent(event: CallEngineEvent) {
            when (event) {
                is CallEngineEvent.LocalCandidate -> {
                    if (conferenceConsumerAllocated) return
                    gatheredCandidates.add(event)
                    flushCandidates()
                }
                CallEngineEvent.Checking -> {
                    callLog("engine ICE checking")
                    updateAttempt(attempt) { current ->
                        when {
                            current.status == CallStatus.CONNECTING -> current.copy(progressText = "Проверка медиаканала…")
                            current.status == CallStatus.DIALING && !current.ringingPeer ->
                                current.copy(progressText = "Подготовка медиаканала…")
                            else -> current
                        }
                    }
                }
                CallEngineEvent.Connected -> {
                    callLog("engine ICE connected peerAccepted=$peerAccepted")
                    iceConnected = true
                    if (attempt.group) attempt.ringTimeout?.cancel()
                    updateAttempt(attempt) { if (peerAccepted) connected(it) else ringing(it) }
                }
                CallEngineEvent.Disconnected -> {
                    callLog("engine ICE disconnected")
                    updateAttempt(attempt) { current ->
                        if (current.status == CallStatus.ACTIVE) {
                            current.copy(progressText = "Переподключение сети…")
                        } else {
                            current
                        }
                    }
                }
                is CallEngineEvent.RemoteVideo ->
                    updateAttempt(attempt) { current ->
                        current.copy(media = current.media.copy(remoteVideoActive = event.active))
                    }
                CallEngineEvent.Failed -> {
                    callLog("engine WebRTC reported ICE failure or closure")
                    finish(attempt, "Сбой соединения", notifyReason = "FAILED")
                }
            }
        }

        private fun connected(current: CallState) =
            current.copy(
                status = CallStatus.ACTIVE,
                ringingPeer = false,
                progressText = null,
                connectedAtMs = current.connectedAtMs ?: nowMs(),
            )

        private fun ringing(current: CallState) =
            current.copy(status = CallStatus.DIALING, ringingPeer = true, progressText = "Гудок · ожидание ответа…")
    }

    fun toggleMic() {
        synchronized(lock) {
            val attempt = activeAttempt ?: return
            val current = _state.value ?: return
            val media = current.media.copy(micEnabled = !current.media.micEnabled)
            attempt.engine?.setMicEnabled(media.micEnabled)
            _state.value = current.copy(media = media)
            attempt.mediaChanges.trySend(Unit)
        }
    }

    fun toggleCamera() {
        synchronized(lock) {
            val attempt = activeAttempt ?: return
            val current = _state.value ?: return
            val media = current.media.copy(cameraEnabled = !current.media.cameraEnabled)
            attempt.engine?.setCameraEnabled(media.cameraEnabled)
            _state.value = current.copy(media = media)
            attempt.mediaChanges.trySend(Unit)
        }
    }

    fun switchCamera() {
        synchronized(lock) { activeAttempt?.engine?.switchCamera() }
    }

    fun toggleSpeaker() {
        synchronized(lock) { setSpeaker(_state.value?.media?.speakerOn != true) }
    }

    fun setSpeaker(on: Boolean) {
        synchronized(lock) {
            val attempt = activeAttempt ?: return
            val current = _state.value ?: return
            attempt.engine?.setSpeakerEnabled(on)
            _state.value = current.copy(media = current.media.copy(speakerOn = on))
        }
    }

    private fun peerEndReason(raw: String?): String {
        val current = _state.value
        return when (raw?.uppercase()) {
            "FAILED" -> "Не удалось соединиться"
            "REJECTED", "DECLINED" -> "Вызов отклонён"
            "BUSY" -> "Абонент занят"
            "MISSED", "TIMEOUT", "NO_ANSWER" -> "Нет ответа"
            "CANCELED", "CANCELLED" -> "Звонок отменён"
            else ->
                when {
                    current?.status == CallStatus.ACTIVE -> "Звонок завершён"
                    current?.direction == CallDirection.OUTGOING -> "Вызов отклонён"
                    else -> "Звонок отменён"
                }
        }
    }

    fun hangup() {
        synchronized(lock) {
            val attempt = activeAttempt ?: return
            val reason = if (attempt.group || _state.value?.status == CallStatus.ACTIVE) "HUNGUP" else "CANCELED"
            finish(attempt, null, notifyReason = reason)
        }
    }

    private fun finish(
        attempt: Attempt,
        reason: String?,
        notifyReason: String? = null,
        expectedStatus: CallStatus? = null,
    ) {
        synchronized(lock) {
            val current = _state.value ?: return
            if (activeAttempt !== attempt || (expectedStatus != null && current.status != expectedStatus)) return
            activeAttempt = null
            if (notifyReason != null) attempt.stopReason = notifyReason
            callLog("finish status=${current.status} reason=$reason notifyReason=$notifyReason")
            attempt.job.cancel()
            attempt.mediaChanges.cancel()

            val sig = attempt.signaling
            val eng = attempt.engine
            val priorCleanup = mediaCleanup
            mediaCleanup =
                scope.launch {
                    priorCleanup?.join()
                    // Let native operations finish before disposing their PeerConnection.
                    attempt.job.join()
                    if (notifyReason != null && sig != null) {
                        withTimeoutOrNull(SIGNALING_HANGUP_TIMEOUT_MS.milliseconds) {
                            runCatching { sig.hangup(notifyReason) }
                        }
                    }
                    runCatching { sig?.close() }
                    runCatching { eng?.close() }
                }
            if (notifyReason != null && current.conversationId.isNotEmpty() && !attempt.group) {
                scope.launch { runCatching { api.hangupCall(current.conversationId, notifyReason, attempt.peerId) } }
            }
            _state.value = current.copy(status = CallStatus.ENDED, ringingPeer = false, progressText = null, endReason = reason)
        }
    }

    /** Clears an ended call after the UI has shown the reason. */
    fun clear() {
        synchronized(lock) {
            if (_state.value?.status == CallStatus.ENDED) _state.value = null
        }
    }

    private companion object {
        val CONFERENCE_SSRC = Regex("(?m)^a=ssrc:(\\d+)")
        const val RING_TIMEOUT_MS = 60_000L
        const val OFFER_GLARE_DELAY_MS = 650L
        const val SIGNALING_HANGUP_TIMEOUT_MS = 1_000L
    }
}
