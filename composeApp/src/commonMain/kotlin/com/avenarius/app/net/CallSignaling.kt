package com.avenarius.app.net

import com.avenarius.app.model.CallSetup
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** PII-free diagnostic logger for call signaling and WebRTC state transitions. */
internal fun callLog(msg: String) {
    println("AVECALL: $msg")
}

/** Minimal WebSocket session abstraction so [CallSignaling] can be tested without live sockets. */
interface SignalingSocket {
    val incoming: ReceiveChannel<Frame>

    suspend fun send(text: String)

    suspend fun close()
}

/** Signaling client contract consumed by [CallSession]. */
interface CallSignalingClient {
    val remoteSdp: SharedFlow<CallSignaling.RemoteSdp>
    val remoteCandidate: SharedFlow<CallSignaling.RemoteCandidate>
    val events: SharedFlow<CallSignaling.SignalingEvent>

    suspend fun connect()

    suspend fun sendSdp(
        participantId: Long,
        type: String,
        sdp: String,
    )

    suspend fun sendSdp(
        participantId: Long,
        type: String,
        sdp: String,
        participantType: String?,
    ) = sendSdp(participantId, type, sdp)

    suspend fun sendCandidate(
        participantId: Long,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        usernameFragment: String? = null,
    )

    suspend fun sendCandidate(
        participantId: Long,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        usernameFragment: String? = null,
        participantType: String?,
    ) = sendCandidate(participantId, candidate, sdpMid, sdpMLineIndex, usernameFragment)

    suspend fun acceptCall(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    )

    suspend fun changeMediaSettings(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    )

    suspend fun allocateConferenceConsumer(): Unit = error("Conference signaling is unavailable")

    suspend fun acceptConferenceProducer(
        description: String,
        sessionId: JsonElement?,
        ssrcs: List<String>,
    ): Unit = error("Conference signaling is unavailable")

    suspend fun hangup(reason: String = "HUNGUP")

    fun close()
}

/** Default WebSocket factory backed by Ktor's [webSocketSession]. */
internal suspend fun defaultSignalingSocket(
    client: HttpClient,
    url: String,
): SignalingSocket {
    val ws = client.webSocketSession(urlString = url)
    return object : SignalingSocket {
        override val incoming: ReceiveChannel<Frame> get() = ws.incoming

        override suspend fun send(text: String) = ws.send(text)

        override suspend fun close() = ws.close()
    }
}

/**
 * STAGE 2 of a call: the WebRTC signaling channel to the SFU (videowebrtc.okcdn.ru).
 *
 * The official clients use WebTransport; we use the equivalent **ws2 WebSocket**
 * endpoint (same JSON command protocol) because Android has no WebTransport client.
 * Wire format (reverse-engineered — see the "max-calls-feasibility" note):
 *   client -> server: {"command": <name>, "sequence": <int>, ...params}
 *   server -> client: {"type":"notification", "notification": <kind>, ...}
 * SDP offer/answer and trickle ICE ride "transmit-data" / "transmitted-data".
 *
 * commonMain (Ktor WebSocket). The platform CallEngine drives it: it hands us SDP
 * and ICE to [sendSdp]/[sendCandidate] and consumes [remoteSdp]/[remoteCandidate].
 */
class CallSignaling(
    private val setup: CallSetup,
    /** `start` for the caller, `accept` for the callee — appended to the ws2 URL. */
    private val tgt: String = "start",
    private val http: HttpClient = createHttpClient(),
    private val socketFactory: suspend (HttpClient, String) -> SignalingSocket = ::defaultSignalingSocket,
) : CallSignalingClient {
    private val scope = CoroutineScope(SupervisorJob())
    private var session: SignalingSocket? = null
    private var receiveJob: Job? = null
    private val sendLock = Mutex()
    private var sequence = 0

    private val _remoteSdp = MutableSharedFlow<RemoteSdp>(extraBufferCapacity = 16)
    override val remoteSdp: SharedFlow<RemoteSdp> = _remoteSdp

    private val _remoteCandidate = MutableSharedFlow<RemoteCandidate>(extraBufferCapacity = 128)
    override val remoteCandidate: SharedFlow<RemoteCandidate> = _remoteCandidate

    private val _events = MutableSharedFlow<SignalingEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<SignalingEvent> = _events

    /** SDP offer/answer relayed by the SFU. */
    data class RemoteSdp(
        val type: String,
        val sdp: String,
        val participantId: Long,
        val participantType: String? = null,
    )

    /** A trickle ICE candidate relayed by the SFU. */
    data class RemoteCandidate(
        val candidate: String,
        val sdpMid: String?,
        val sdpMLineIndex: Int?,
        val participantId: Long,
    )

    /** High-level signaling notifications the call session reacts to. */
    sealed interface SignalingEvent {
        /** Join acknowledged; may carry refreshed ICE servers. */
        data class Connected(
            val raw: JsonObject,
        ) : SignalingEvent

        /** The remote peer accepted the call. */
        data class Accepted(
            val participantId: Long,
        ) : SignalingEvent

        /** A peer registered/joined the conversation. */
        data class PeerRegistered(
            val participantId: Long,
        ) : SignalingEvent

        /** The remote peer's mic/camera state changed. */
        data class MediaSettingsChanged(
            val participantId: Long,
            val raw: JsonObject,
        ) : SignalingEvent

        /** The call ended on the SFU side. */
        data class Hungup(
            val reason: String?,
            val participantId: Long = 0,
        ) : SignalingEvent

        /** Any other notification, exposed raw for diagnostics. */
        data class Other(
            val kind: String,
            val raw: JsonObject,
        ) : SignalingEvent
    }

    /** Opens the ws2 WebSocket and starts the receive loop. */
    override suspend fun connect() {
        callLog("ws2 connecting tgt=$tgt internalId=${setup.internalId} iceServers=${setup.iceServers.size}")
        val s = socketFactory(http, withRequiredParams(setup.wsEndpoint, tgt))
        session = s
        callLog("ws2 connected tgt=$tgt")
        receiveJob =
            scope.launch {
                try {
                    s.incoming.consumeEach { frame ->
                        val text =
                            when (frame) {
                                is Frame.Text -> frame.readText()
                                is Frame.Binary -> frame.data.decodeToString()
                                else -> return@consumeEach
                            }
                        val trimmed = text.trim()
                        // Heartbeat: the SFU sends a bare `ping`; we MUST reply `pong` or the
                        // server's connection "doctor" tears the socket down within seconds.
                        if (trimmed == "ping") {
                            runCatching { s.send("pong") }
                            return@consumeEach
                        }
                        if (!trimmed.startsWith("{")) return@consumeEach
                        runCatching {
                            val parsed = Json.parseToJsonElement(trimmed).asJsonObjectOrNull()
                            if (parsed != null) route(parsed)
                        }.onFailure { err ->
                            callLog("ws2 route error (${err::class.simpleName}: ${err.message})")
                        }
                    }
                    // A clean server-side close completes the channel without throwing;
                    // that is still the end of the call (otherwise the UI waits for ICE to notice).
                    if (!closing) {
                        callLog("ws2 incoming channel closed cleanly")
                        _events.tryEmit(SignalingEvent.Hungup("connection closed"))
                    }
                } catch (t: Throwable) {
                    // socket closed / errored -> treat as hangup
                    if (!closing) {
                        callLog("ws2 incoming failed (${t::class.simpleName}: ${t.message})")
                        _events.tryEmit(SignalingEvent.Hungup("connection lost"))
                    }
                }
            }
    }

    /** Set by [close] so our own teardown isn't reported as a remote hangup. */
    @Volatile private var closing = false

    private suspend fun route(msg: JsonObject) {
        val kind = msg["notification"].asStringOrNull() ?: msg["type"].asStringOrNull()
        val participantId = extractParticipantId(msg)
        when (kind) {
            "transmitted-data" -> {
                val sdp = parseTransmittedSdp(msg)
                val candidates = parseTransmittedCandidates(msg)
                if (sdp != null) {
                    callLog("rx sdp type=${sdp.type} from=${sdp.participantId} len=${sdp.sdp.length}")
                    _remoteSdp.emit(sdp)
                }
                if (candidates.isNotEmpty()) {
                    callLog("rx candidates count=${candidates.size} from=$participantId")
                    for (candidate in candidates) {
                        _remoteCandidate.emit(candidate)
                    }
                }
                if (sdp == null && candidates.isEmpty()) {
                    callLog("rx transmitted-data empty keys=${msg["data"].asJsonObjectOrNull()?.keys}")
                }
            }
            "connection" -> {
                val connectedPeers = extractConnectedConversationPeers(msg, excludeId = setup.internalId)
                callLog("rx connection peers=$connectedPeers keys=${msg.keys}")
                _events.emit(SignalingEvent.Connected(msg))
                for (peer in connectedPeers) {
                    _events.emit(SignalingEvent.PeerRegistered(peer))
                }
            }
            "accepted-call" -> {
                callLog("rx accepted-call from=$participantId")
                _events.emit(SignalingEvent.Accepted(participantId))
            }
            "registered-peer", "participant-added", "participant-joined", "participants-added" -> {
                val ids = extractParticipantIds(msg, excludeId = setup.internalId)
                callLog("rx $kind participantId=$participantId ids=$ids")
                for (id in ids) {
                    _events.emit(SignalingEvent.PeerRegistered(id))
                }
            }
            "media-settings-changed" -> {
                callLog("rx media-settings-changed from=$participantId")
                _events.emit(SignalingEvent.MediaSettingsChanged(participantId, msg))
            }
            "hungup", "closed-conversation" -> {
                val reason = msg["reason"].asStringOrNull()
                callLog("rx $kind reason=$reason")
                _events.emit(SignalingEvent.Hungup(reason, if (kind == "hungup") participantId else 0))
            }
            "response" -> {
                // The accept-call / join response carries the remote participant id(s).
                val resp = msg["response"].asStringOrNull()
                val ids = extractParticipantIds(msg, excludeId = setup.internalId)
                callLog("rx response=$resp ids=$ids")
                if (resp == "accept-call" || resp == "join") {
                    for (id in ids) _events.emit(SignalingEvent.PeerRegistered(id))
                }
            }
            "error" -> {
                callLog("rx error code=${msg["error"].asStringOrNull()} msg=${msg["message"].asStringOrNull()}")
                _events.emit(SignalingEvent.Other(kind, msg))
            }
            else -> {
                if (kind != null) {
                    callLog("rx other kind=$kind")
                    _events.emit(SignalingEvent.Other(kind, msg))
                }
            }
        }
    }

    /** Sends our local SDP (offer or answer) to [participantId] via `transmit-data`. */
    override suspend fun sendSdp(
        participantId: Long,
        type: String,
        sdp: String,
    ) = sendSdp(participantId, type, sdp, participantType = null)

    override suspend fun sendSdp(
        participantId: Long,
        type: String,
        sdp: String,
        participantType: String?,
    ) {
        val resolvedType = participantType ?: "USER"
        callLog("tx sdp type=$type to=$participantId pType=${if (participantId != 0L) resolvedType else "none"} len=${sdp.length}")
        sendCommand(CMD_TRANSMIT_DATA, required = true, fatalOnSendFailure = true) {
            if (participantId != 0L) {
                put("participantId", participantId)
                put("participantType", resolvedType)
            }
            putJsonObject("data") {
                putJsonObject("sdp") {
                    put("type", type)
                    put("sdp", sdp)
                }
            }
        }
    }

    /** Sends a local trickle ICE candidate to [participantId] via `transmit-data`. */
    override suspend fun sendCandidate(
        participantId: Long,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        usernameFragment: String?,
    ) = sendCandidate(participantId, candidate, sdpMid, sdpMLineIndex, usernameFragment, participantType = null)

    override suspend fun sendCandidate(
        participantId: Long,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        usernameFragment: String?,
        participantType: String?,
    ) = sendCommand(CMD_TRANSMIT_DATA, required = true, fatalOnSendFailure = false) {
        if (participantId != 0L) {
            put("participantId", participantId)
            put("participantType", participantType ?: "USER")
        }
        val resolvedUfrag = usernameFragment ?: extractIceUfrag(candidate)
        putJsonObject("data") {
            putJsonObject("candidate") {
                put("candidate", candidate)
                sdpMid?.let { put("sdpMid", it) }
                sdpMLineIndex?.let { put("sdpMLineIndex", it) }
                resolvedUfrag?.let { put("usernameFragment", it) }
            }
        }
    }

    /** Accepts an inbound call (callee side), then announces our media state. */
    override suspend fun acceptCall(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    ) {
        callLog("tx accept-call mic=$micEnabled cam=$cameraEnabled")
        sendCommand(CMD_ACCEPT_CALL, required = true, fatalOnSendFailure = true) {
            putMediaSettings(micEnabled, cameraEnabled)
        }
        changeMediaSettings(micEnabled, cameraEnabled)
    }

    /** Tells the SFU our mic/camera changed. */
    override suspend fun changeMediaSettings(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    ) = sendCommand(CMD_CHANGE_MEDIA_SETTINGS, required = true, fatalOnSendFailure = false) {
        putMediaSettings(micEnabled, cameraEnabled)
    }

    override suspend fun allocateConferenceConsumer() =
        sendCommand("allocate-consumer", required = true, fatalOnSendFailure = true) {
            putJsonObject("capabilities") {
                put("audioMix", true)
                put("singleSession", true)
                put("unifiedPlan", true)
                put("videoTracksCount", 0)
            }
        }

    override suspend fun acceptConferenceProducer(
        description: String,
        sessionId: JsonElement?,
        ssrcs: List<String>,
    ) = sendCommand("accept-producer", required = true, fatalOnSendFailure = true) {
        put("description", description)
        if (sessionId != null) put("sessionId", sessionId)
        if (ssrcs.isNotEmpty()) put("ssrcs", JsonArray(ssrcs.map(::JsonPrimitive)))
    }

    /** Ends the call on the SFU. */
    override suspend fun hangup(reason: String) {
        callLog("tx hangup reason=$reason")
        sendCommand(CMD_HANGUP) { put("reason", reason) }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putMediaSettings(
        micEnabled: Boolean,
        cameraEnabled: Boolean,
    ) {
        putJsonObject("mediaSettings") {
            put("isAudioEnabled", micEnabled)
            put("isVideoEnabled", cameraEnabled)
            put("isScreenSharingEnabled", false)
            put("isFastScreenSharingEnabled", false)
            put("isAudioSharingEnabled", false)
            put("isAnimojiEnabled", false)
        }
    }

    private suspend fun sendCommand(
        command: String,
        required: Boolean = false,
        fatalOnSendFailure: Boolean = false,
        params: JsonObjectBuilderScope = {},
    ) {
        val s = session
        if (s == null) {
            check(!required) { "Call signaling is not connected" }
            return
        }
        sendLock.withLock {
            val msg =
                buildJsonObject {
                    put("command", command)
                    put("sequence", ++sequence)
                    params()
                }
            if (fatalOnSendFailure) {
                s.send(msg.toString())
            } else {
                val callerActive = currentCoroutineContext().isActive
                runCatching { s.send(msg.toString()) }.onFailure { err ->
                    if (err is CancellationException && !callerActive) throw err
                    callLog("tx $command non-fatal send error (${err::class.simpleName}: ${err.message})")
                }
            }
        }
    }

    override fun close() {
        closing = true
        receiveJob?.cancel()
        val s = session
        session = null
        scope.launch {
            runCatching { s?.close() }
            // Each call gets its own HttpClient (OkHttp thread pool + dispatcher); it
            // is only released by close(), otherwise every call leaks the threads.
            runCatching { http.close() }
        }
    }

    private companion object {
        const val CMD_TRANSMIT_DATA = "transmit-data"
        const val CMD_ACCEPT_CALL = "accept-call"
        const val CMD_CHANGE_MEDIA_SETTINGS = "change-media-settings"
        const val CMD_HANGUP = "hangup"
    }
}

private typealias JsonObjectBuilderScope = kotlinx.serialization.json.JsonObjectBuilder.() -> Unit

private fun JsonElement?.asJsonObjectOrNull(): JsonObject? =
    when (this) {
        is JsonObject -> this
        is JsonPrimitive ->
            if (isString && content.trimStart().startsWith("{")) {
                runCatching { Json.parseToJsonElement(content) as? JsonObject }.getOrNull()
            } else {
                null
            }
        else -> null
    }

private fun JsonElement?.asJsonArrayOrNull(): JsonArray? = this as? JsonArray

private fun JsonElement?.asStringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

private fun JsonElement?.asLongOrNull(): Long? = asStringOrNull()?.toLongOrNull()

private fun JsonElement?.asIntOrNull(): Int? = (this as? JsonPrimitive)?.intOrNull ?: asStringOrNull()?.toIntOrNull()

/**
 * Ensures the ws2 URL carries the query params the SFU requires. The endpoint from
 * STAGE 1 has only userId/entityType/conversationId/token; the server rejects the
 * connection ("Parameter appVersion is required") without platform/appVersion/version/
 * device/capabilities/clientType/tgt — so we append any that are missing.
 */
internal fun withRequiredParams(
    endpoint: String,
    tgt: String,
): String {
    val extra =
        linkedMapOf(
            "platform" to "ANDROID",
            "appVersion" to "1.1",
            "version" to "5",
            "device" to "android",
            "capabilities" to "3c03f",
            "clientType" to "one_me",
            "deviceIdx" to "0",
            "tgt" to tgt,
        )
    val sb = StringBuilder(endpoint)
    var sep = if (endpoint.contains('?')) '&' else '?'
    for ((k, v) in extra) {
        if (!endpoint.contains("$k=")) {
            sb
                .append(sep)
                .append(k)
                .append('=')
                .append(v)
            sep = '&'
        }
    }
    return sb.toString()
}

private val UFRAG_REGEX = Regex("""\bufrag\s+(\S+)""")

internal fun extractIceUfrag(candidate: String): String? =
    UFRAG_REGEX
        .find(candidate)
        ?.groupValues
        ?.getOrNull(1)

internal fun extractParticipantId(msg: JsonObject): Long =
    msg["participantId"].asLongOrNull()
        ?: msg["peerId"].asLongOrNull()
        ?: msg["senderId"].asLongOrNull()
        ?: msg["participant"].asJsonObjectOrNull()?.get("id").asLongOrNull()
        ?: 0L

internal fun extractParticipantIds(
    msg: JsonObject,
    excludeId: Long = 0L,
): List<Long> =
    buildList {
        msg["participantIds"].asJsonArrayOrNull()?.forEach { elem ->
            elem.asLongOrNull()?.let(::add)
        }
        msg["participants"].asJsonArrayOrNull()?.forEach { elem ->
            val id =
                elem.asLongOrNull()
                    ?: elem.asJsonObjectOrNull()?.let { obj ->
                        if (isParticipantExplicitlyUnconnected(obj)) {
                            null
                        } else {
                            obj["id"].asLongOrNull()
                                ?: obj["participantId"].asLongOrNull()
                                ?: obj["userId"].asLongOrNull()
                        }
                    }
            if (id != null) add(id)
        }
        val singleObj = msg["participant"].asJsonObjectOrNull()
        if (singleObj == null || !isParticipantExplicitlyUnconnected(singleObj)) {
            extractParticipantId(msg).takeIf { it != 0L }?.let(::add)
        }
    }.filter { it != 0L && it != excludeId }.distinct()

private fun isParticipantExplicitlyUnconnected(obj: JsonObject): Boolean {
    val connectedFlag = obj["connected"].asStringOrNull()?.toBooleanStrictOrNull()
    val acceptedFlag = obj["accepted"].asStringOrNull()?.toBooleanStrictOrNull()
    if (connectedFlag == false || acceptedFlag == false) return true
    val state = (obj["state"].asStringOrNull() ?: obj["status"].asStringOrNull())?.uppercase()
    return state != null && state !in CONNECTED_PARTICIPANT_STATES
}

internal fun extractConnectedConversationPeers(
    msg: JsonObject,
    excludeId: Long = 0L,
): List<Long> {
    val participants =
        msg["conversation"].asJsonObjectOrNull()?.get("participants").asJsonArrayOrNull()
            ?: msg["participants"].asJsonArrayOrNull()
            ?: return emptyList()
    return participants
        .mapNotNull { elem ->
            val obj = elem.asJsonObjectOrNull() ?: return@mapNotNull null
            val id =
                obj["id"].asLongOrNull()
                    ?: obj["participantId"].asLongOrNull()
                    ?: obj["userId"].asLongOrNull()
                    ?: return@mapNotNull null
            if (id == 0L || id == excludeId) return@mapNotNull null
            val state = (obj["state"].asStringOrNull() ?: obj["status"].asStringOrNull())?.uppercase()
            val isConnected =
                state in CONNECTED_PARTICIPANT_STATES ||
                    obj["connected"].asStringOrNull()?.toBooleanStrictOrNull() == true ||
                    obj["accepted"].asStringOrNull()?.toBooleanStrictOrNull() == true
            id.takeIf { isConnected }
        }.distinct()
}

private val CONNECTED_PARTICIPANT_STATES = setOf("CONNECTED", "ACCEPTED", "ACTIVE")

/** Extracts a remote SDP from a `transmitted-data` notification, or null. Unit-testable. */
internal fun parseTransmittedSdp(msg: JsonObject): CallSignaling.RemoteSdp? {
    val data = msg["data"].asJsonObjectOrNull() ?: return null
    val sdp =
        data["sdp"].asJsonObjectOrNull()
            ?: data.takeIf { (it["sdp"] as? JsonPrimitive)?.isString == true }
            ?: return null
    val body = sdp["sdp"].asStringOrNull()?.takeIf { it.isNotBlank() } ?: return null
    return CallSignaling.RemoteSdp(
        type = sdp["type"].asStringOrNull() ?: "offer",
        sdp = body,
        participantId = extractParticipantId(msg),
        participantType = msg["participantType"].asStringOrNull(),
    )
}

/**
 * Extracts all remote ICE candidates from a `transmitted-data` notification.
 * Official Android/iOS clients (`ru.ok.android.webrtc`) batch trickle ICE in
 * `data.candidates: [...]`, whereas Web clients send `data.candidate: {...}`.
 */
internal fun parseTransmittedCandidates(msg: JsonObject): List<CallSignaling.RemoteCandidate> {
    val data = msg["data"].asJsonObjectOrNull() ?: return emptyList()
    val defaultParticipantId = extractParticipantId(msg)
    val rawCandidates =
        buildList {
            data["candidate"].asJsonObjectOrNull()?.let(::add)
            data["candidates"].asJsonArrayOrNull()?.forEach { elem ->
                elem.asJsonObjectOrNull()?.let(::add)
            }
            if (isEmpty() && (data["candidate"] as? JsonPrimitive)?.isString == true) {
                add(data)
            }
        }
    if (rawCandidates.isEmpty()) return emptyList()
    return rawCandidates.mapNotNull { c ->
        val cand =
            (c["candidate"].asStringOrNull() ?: c["sdp"].asStringOrNull())
                ?.trim()
                ?.removePrefix("a=")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
        CallSignaling.RemoteCandidate(
            candidate = cand,
            sdpMid = c["sdpMid"].asStringOrNull(),
            sdpMLineIndex = c["sdpMLineIndex"].asIntOrNull(),
            participantId = c["participantId"].asLongOrNull()?.takeIf { it != 0L } ?: defaultParticipantId,
        )
    }
}

/** Extracts the first remote ICE candidate from a `transmitted-data` notification, or null. Unit-testable. */
internal fun parseTransmittedCandidate(msg: JsonObject): CallSignaling.RemoteCandidate? = parseTransmittedCandidates(msg).firstOrNull()
