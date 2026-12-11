package com.avenarius.app.net

import android.content.Context
import android.media.AudioManager
import com.avenarius.app.CallAudioRouter
import com.avenarius.app.Session
import com.avenarius.app.model.IceServer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal actual val supportsGroupCalls: Boolean = true

/**
 * Adds `?transport=tcp` fallback entries for bare `turn:` URLs so restrictive Wi-Fi or
 * roaming cellular networks can relay media over TCP when UDP TURN forwarding is blocked.
 */
internal fun expandIceServerUrls(urls: List<String>): List<String> =
    buildList {
        for (url in urls) {
            add(url)
            if (url.startsWith("turn:", ignoreCase = true) && !url.contains('?')) {
                add("$url?transport=tcp")
            }
        }
    }.distinct()

/**
 * Adds `?transport=tcp` fallback entries for bare `turn:` URLs so restrictive Wi-Fi or
 * roaming cellular networks can relay media over TCP when UDP TURN forwarding is blocked.
 */
internal fun expandIceServerUrls(urls: List<String>): List<String> =
    buildList {
        for (url in urls) {
            add(url)
            if (url.startsWith("turn:", ignoreCase = true) && !url.contains('?')) {
                add("$url?transport=tcp")
            }
        }
    }.distinct()

/**
 * Android WebRTC media engine, backed by the standard Google WebRTC library
 * (io.getstream:stream-webrtc-android — BSD, not VK's binaries). Owns a single
 * PeerConnection with our mic (+ camera) tracks, and surfaces the remote tracks
 * for [CallVideoRenderer].
 */
internal class AndroidCallEngine(
    iceServers: List<IceServer>,
    private val video: Boolean,
) : CallEngine {
    private val _events = MutableSharedFlow<CallEngineEvent>(extraBufferCapacity = 128)
    override val events: SharedFlow<CallEngineEvent> = _events

    private val factory = sharedFactory()
    private var pc: PeerConnection? = null
    private val iceGatheringComplete = MutableStateFlow(false)

    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var capturer: CameraVideoCapturer? = null
    private var surfaceHelper: SurfaceTextureHelper? = null

    /** Exposed for [CallVideoRenderer] to bind SurfaceViewRenderers. */
    var localVideoTrack: VideoTrack? = null
        private set
    var remoteVideoTrack: VideoTrack? = null
        private set

    val eglBaseContext: EglBase.Context get() = sharedEgl.eglBaseContext

    private val observer =
        object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                _events.tryEmit(CallEngineEvent.LocalCandidate(c.sdp, c.sdpMid, c.sdpMLineIndex))
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                callLog("pc iceConnectionState=$state")
                when (state) {
                    PeerConnection.IceConnectionState.CHECKING -> _events.tryEmit(CallEngineEvent.Checking)
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED,
                    -> _events.tryEmit(CallEngineEvent.Connected)
                    PeerConnection.IceConnectionState.DISCONNECTED -> _events.tryEmit(CallEngineEvent.Disconnected)
                    PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.CLOSED,
                    -> _events.tryEmit(CallEngineEvent.Failed)
                    else -> Unit
                }
            }

            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver?.track()
                callLog("pc onTrack kind=${track?.kind()}")
                (track as? VideoTrack)?.let {
                    remoteVideoTrack = it
                    _events.tryEmit(CallEngineEvent.RemoteVideo(true))
                }
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

            override fun onSignalingChange(state: PeerConnection.SignalingState?) {
                callLog("pc signalingState=$state")
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                callLog("pc iceGatheringState=$state")
            }

            override fun onAddStream(stream: org.webrtc.MediaStream?) = Unit

            override fun onRemoveStream(stream: org.webrtc.MediaStream?) = Unit

            override fun onDataChannel(dc: org.webrtc.DataChannel?) = Unit

            override fun onRenegotiationNeeded() = Unit
        }

    init {
        val rtc =
            PeerConnection
                .RTCConfiguration(
                    iceServers.map { s ->
                        val b = PeerConnection.IceServer.builder(expandIceServerUrls(s.urls))
                        if (s.username != null) b.setUsername(s.username)
                        if (s.credential != null) b.setPassword(s.credential)
                        b.createIceServer()
                    },
                ).apply {
                    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                    enableImplicitRollback = true
                    continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                    bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                    rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
                    // Keep ICE candidate pairs alive across the full 60s outgoing ring window:
                    // the SFU sends its SDP offer + host candidates immediately while the callee
                    // is still ringing (DIALING), and WebRTC's default 15s unwritable timeout
                    // would otherwise prune all pairs and emit FAILED mid-ring.
                    iceUnwritableTimeMs = ICE_RING_UNWRITABLE_TIME_MS
                    iceUnwritableMinChecks = ICE_RING_UNWRITABLE_MIN_CHECKS
                }
        pc = factory.createPeerConnection(rtc, observer)
        if (pc == null) callLog("pc createPeerConnection returned null")
        addLocalTracks()
        setupAudioRouting()
    }

    private fun rtcConfiguration(iceServers: List<IceServer>): PeerConnection.RTCConfiguration =
        PeerConnection
            .RTCConfiguration(
                iceServers.map { s ->
                    val b = PeerConnection.IceServer.builder(expandIceServerUrls(s.urls))
                    if (s.username != null) b.setUsername(s.username)
                    if (s.credential != null) b.setPassword(s.credential)
                    b.createIceServer()
                },
            ).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                enableImplicitRollback = true
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
                // Keep ICE candidate pairs alive across the full 60s outgoing ring window:
                // the SFU sends its SDP offer + host candidates immediately while the callee
                // is still ringing (DIALING), and WebRTC's default 15s unwritable timeout
                // would otherwise prune all pairs and emit FAILED mid-ring.
                iceUnwritableTimeMs = ICE_RING_UNWRITABLE_TIME_MS
                iceUnwritableMinChecks = ICE_RING_UNWRITABLE_MIN_CHECKS
            }

    override fun updateIceServers(iceServers: List<IceServer>) {
        check(pc?.setConfiguration(rtcConfiguration(iceServers)) == true) { "Could not configure conference ICE servers" }
    }

    private val audioManager by lazy { Session.appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var prevAudioMode = AudioManager.MODE_NORMAL
    private var speakerEnabled: Boolean = video

    /** Route call audio: voice-comm mode + speaker for video calls or earpiece/headset for audio calls. */
    private fun setupAudioRouting() {
        runCatching {
            prevAudioMode = audioManager.mode
            applyAudioRoute(speakerEnabled)
        }
    }

    private fun applyAudioRoute(useSpeaker: Boolean) {
        CallAudioRouter.applyCommunicationRoute(audioManager, useSpeaker)
    }

    private fun addLocalTracks() {
        val streamIds = listOf("ARDAMS")
        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("ARDAMSa0", audioSource).also { pc?.addTrack(it, streamIds) }

        // Always create the video track + m-line, even for an "audio" call, so video can
        // be switched on mid-call without renegotiation (matching the official client).
        // The camera hardware itself is only started on demand in [startCamera].
        runCatching {
            val src = factory.createVideoSource(false)
            videoSource = src
            localVideoTrack =
                factory.createVideoTrack("ARDAMSv0", src).also {
                    it.setEnabled(video)
                    pc?.addTrack(it, streamIds)
                }
        }

        // Starting the camera can throw if the CAMERA permission isn't granted yet — the
        // call proceeds audio-only and video can be enabled later.
        if (video) runCatching { startCamera() }
    }

    /** Lazily opens the front camera and feeds [videoSource]. Safe to call repeatedly. */
    private fun startCamera() {
        val src = videoSource ?: return
        capturer?.let {
            runCatching { it.startCapture(1280, 720, 30) }
            return
        }
        val ctx = Session.appContext
        val enumerator = Camera2Enumerator(ctx)
        val front =
            enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
                ?: enumerator.deviceNames.firstOrNull() ?: return
        val cap = enumerator.createCapturer(front, null)
        capturer = cap
        val helper = SurfaceTextureHelper.create("CaptureThread", sharedEgl.eglBaseContext)
        surfaceHelper = helper
        cap.initialize(helper, ctx, src.capturerObserver)
        cap.startCapture(1280, 720, 30)
    }

    override suspend fun createOffer(): String {
        val pc = pc ?: return ""
        val sdp = pc.awaitSdp("createOffer") { obs -> pc.createOffer(obs, offerConstraints()) }
        pc.awaitSetLocal(sdp)
        callLog("pc createOffer+setLocal ok len=${sdp.description.length}")
        return sdp.description
    }

    override suspend fun createAnswer(): String {
        val pc = pc ?: return ""
        val sdp = pc.awaitSdp("createAnswer") { obs -> pc.createAnswer(obs, MediaConstraints()) }
        pc.awaitSetLocal(sdp)
        callLog("pc createAnswer+setLocal ok len=${sdp.description.length}")
        return sdp.description
    }

    override suspend fun createConferenceAnswer(): String {
        val connection = checkNotNull(pc)
        val answer = createAnswer()
        if (connection.iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE) {
            withTimeoutOrNull(5_000) { iceGatheringComplete.first { it } }
        }
        return connection.localDescription?.description ?: answer
    }

    // ICE candidates must NOT be added before the remote description is set — doing so
    // dereferences null on WebRTC's worker thread and crashes the process (SIGSEGV). The
    // offer and its trickle candidates arrive on separate coroutines, so we buffer any
    // candidate that lands early and flush once the remote description is applied.
    private val candidateLock = Any()
    private var remoteDescriptionSet = false
    private val pendingRemoteCandidates = ArrayList<IceCandidate>()

    override suspend fun setRemoteDescription(
        type: String,
        sdp: String,
    ) {
        val pc = pc ?: return
        val t = if (type.equals("offer", true)) SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
        pc.awaitSetRemote(SessionDescription(t, sdp))
        val flush =
            synchronized(candidateLock) {
                remoteDescriptionSet = true
                ArrayList(pendingRemoteCandidates).also { pendingRemoteCandidates.clear() }
            }
        callLog("pc setRemoteDescription type=$t len=${sdp.length} flushingBuffered=${flush.size}")
        flush.forEach { ice ->
            runCatching { pc.addIceCandidate(ice) }
                .onFailure { err -> callLog("pc addBufferedIceCandidate failed (${err.message})") }
        }
    }

    override fun addRemoteCandidate(
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int?,
    ) {
        val clean = candidate.trim().removePrefix("a=").trim()
        if (clean.isEmpty()) return
        val ice = IceCandidate(sdpMid ?: "", sdpMLineIndex ?: 0, clean)
        val addNow =
            synchronized(candidateLock) {
                if (remoteDescriptionSet) {
                    true
                } else {
                    pendingRemoteCandidates.add(ice)
                    false
                }
            }
        if (addNow) {
            runCatching { pc?.addIceCandidate(ice) }
                .onFailure { err -> callLog("pc addIceCandidate failed (${err.message})") }
        }
    }

    override fun setMicEnabled(enabled: Boolean) {
        audioTrack?.setEnabled(enabled)
    }

    override fun setCameraEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
        // Start the camera lazily the first time video is turned on (e.g. switching an
        // audio call to video); stop it when turned off.
        runCatching { if (enabled) startCamera() else capturer?.stopCapture() }
    }

    override fun setSpeakerEnabled(enabled: Boolean) {
        speakerEnabled = enabled
        applyAudioRoute(enabled)
    }

    override fun switchCamera() {
        capturer?.switchCamera(null)
    }

    override fun close() {
        runCatching { CallAudioRouter.restoreAudioRoute(audioManager, prevAudioMode) }
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        runCatching { surfaceHelper?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching { pc?.dispose() }
        pc = null
        localVideoTrack = null
        remoteVideoTrack = null
    }

    private fun offerConstraints() =
        MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }

    private companion object {
        private const val ICE_RING_UNWRITABLE_TIME_MS = 65_000
        private const val ICE_RING_UNWRITABLE_MIN_CHECKS = 30
        private var factoryRef: PeerConnectionFactory? = null
        private val sharedEgl: EglBase by lazy { EglBase.create() }

        fun sharedFactory(): PeerConnectionFactory =
            factoryRef ?: run {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions
                        .builder(Session.appContext)
                        .createInitializationOptions(),
                )
                // Route native WebRTC logs (ICE/DTLS) to logcat for call debugging.
                runCatching {
                    org.webrtc.Logging.enableLogToDebugOutput(org.webrtc.Logging.Severity.LS_INFO)
                }
                PeerConnectionFactory
                    .builder()
                    // Software VP8/VP9 codecs: the device's hardware codecs SIGSEGV inside
                    // libjingle on media start (a known Xiaomi/MIUI issue). SW is fine for 1:1.
                    .setVideoEncoderFactory(SoftwareVideoEncoderFactory())
                    .setVideoDecoderFactory(SoftwareVideoDecoderFactory())
                    .createPeerConnectionFactory()
                    .also { factoryRef = it }
            }
    }
}

// --- SdpObserver / setter coroutine bridges ---

private suspend fun PeerConnection.awaitSdp(
    opName: String,
    create: (SdpObserver) -> Unit,
): SessionDescription =
    suspendCancellableCoroutine { cont ->
        create(
            object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription) = cont.resume(desc)

                override fun onCreateFailure(error: String?) {
                    callLog("pc $opName failed: $error")
                    cont.resumeWithException(IllegalStateException("$opName failed: $error"))
                }

                override fun onSetSuccess() = Unit

                override fun onSetFailure(error: String?) = Unit
            },
        )
    }

private suspend fun PeerConnection.awaitSetLocal(desc: SessionDescription) =
    suspendCancellableCoroutine { cont ->
        setLocalDescription(setObserver("setLocalDescription(${desc.type})", cont), desc)
    }

private suspend fun PeerConnection.awaitSetRemote(desc: SessionDescription) =
    suspendCancellableCoroutine { cont ->
        setRemoteDescription(setObserver("setRemoteDescription(${desc.type})", cont), desc)
    }

private fun setObserver(
    opName: String,
    cont: kotlinx.coroutines.CancellableContinuation<Unit>,
) = object : SdpObserver {
    override fun onCreateSuccess(desc: SessionDescription?) = Unit

    override fun onCreateFailure(error: String?) = Unit

    override fun onSetSuccess() {
        if (cont.isActive) cont.resume(Unit)
    }

    override fun onSetFailure(error: String?) {
        callLog("pc $opName failed: $error")
        if (cont.isActive) cont.resumeWithException(IllegalStateException("$opName failed: $error"))
    }
}

@Suppress("unused")
private fun MediaStreamTrack.isVideoKind() = kind() == MediaStreamTrack.VIDEO_TRACK_KIND

actual fun createCallEngine(
    iceServers: List<IceServer>,
    video: Boolean,
): CallEngine = AndroidCallEngine(iceServers, video)
