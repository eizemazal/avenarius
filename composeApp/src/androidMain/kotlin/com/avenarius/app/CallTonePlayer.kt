package com.avenarius.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.avenarius.app.model.CallDirection
import com.avenarius.app.model.CallState
import com.avenarius.app.model.CallStatus
import com.avenarius.app.net.CallSession
import com.avenarius.app.net.CallToneSynth
import com.avenarius.app.net.DEFAULT_TONE_SAMPLE_RATE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Plays in-call progress tones (outgoing ringback "гудок", connect chime, busy / end tone)
 * via a PCM [AudioTrack] tagged with [AudioAttributes.USAGE_VOICE_COMMUNICATION] while
 * observing [CallSession.state].
 *
 * Unlike legacy `ToneGenerator` (which applies ~18 dB supervisory comfort attenuation and
 * lacks modern `USAGE_VOICE_COMMUNICATION` attributes for `setCommunicationDevice` routing),
 * a streaming voice-communication [AudioTrack] plays at full voice-call loudness, follows
 * earpiece / speakerphone / Bluetooth switches immediately, and avoids OEM HAL startup
 * fade-in ducking (`oplusAudioFade`) across consecutive ringback bursts.
 */
internal object CallTonePlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val trackLock = Any()

    private var attached = false
    private var activeTrack: AudioTrack? = null
    private var loopJob: Job? = null
    private var oneShotJob: Job? = null

    private var lastStatus: CallStatus? = null
    private var lastDirection: CallDirection? = null
    private var lastSpeakerOn: Boolean? = null
    private var ownedCommMode = false
    private var savedAudioMode = AudioManager.MODE_NORMAL

    fun attach(
        context: Context,
        callSession: CallSession,
    ) {
        synchronized(trackLock) {
            if (attached) return
            attached = true
        }
        val appCtx = context.applicationContext
        scope.launch {
            callSession.state.collect { call ->
                onCallStateChanged(appCtx, callSession, call)
            }
        }
    }

    private fun onCallStateChanged(
        context: Context,
        callSession: CallSession,
        call: CallState?,
    ) {
        if (call == null) {
            stopLoop()
            if (lastStatus != CallStatus.ENDED) {
                releaseTrack()
                restorePreEngineAudioIfOwned(context, callSession)
            }
            lastStatus = null
            lastDirection = null
            lastSpeakerOn = null
            return
        }

        val prevStatus = lastStatus
        val prevSpeaker = lastSpeakerOn
        lastStatus = call.status
        lastDirection = call.direction
        lastSpeakerOn = call.media.speakerOn

        // Keep audio routing aligned during pre-engine DIALING or if user toggles speaker early.
        if (call.direction == CallDirection.OUTGOING &&
            call.status == CallStatus.DIALING &&
            (callSession.engine == null || prevSpeaker != call.media.speakerOn)
        ) {
            ensureCommunicationAudioRoute(context, call.media.speakerOn)
        }

        when {
            call.direction == CallDirection.OUTGOING && call.status == CallStatus.DIALING -> {
                if (prevStatus != CallStatus.DIALING) {
                    startOutgoingRingbackLoop(context, callSession)
                }
            }

            call.status == CallStatus.CONNECTING -> {
                stopLoop()
                if (prevStatus == CallStatus.DIALING) {
                    playOneShot(CallToneSynth.connectingPipPcm(), releaseAfter = false)
                }
            }

            call.status == CallStatus.ACTIVE -> {
                stopLoop()
                if (prevStatus != null && prevStatus != CallStatus.ACTIVE) {
                    playOneShot(CallToneSynth.connectedChimePcm(), releaseAfter = true)
                } else {
                    releaseTrack()
                }
            }

            call.status == CallStatus.ENDED -> {
                stopLoop()
                if (prevStatus != null && prevStatus != CallStatus.ENDED && prevStatus != CallStatus.RINGING) {
                    playOneShot(
                        pcm = CallToneSynth.endTonePcm(call.endReason),
                        releaseAfter = true,
                        onDone = { restorePreEngineAudioIfOwned(context, callSession) },
                    )
                } else {
                    releaseTrack()
                    restorePreEngineAudioIfOwned(context, callSession)
                }
            }

            else -> {
                stopLoop()
            }
        }
    }

    private fun startOutgoingRingbackLoop(
        context: Context,
        callSession: CallSession,
    ) {
        stopLoop()
        oneShotJob?.cancel()
        oneShotJob = null
        loopJob =
            scope.launch {
                val initialSpeaker =
                    callSession.state.value
                        ?.media
                        ?.speakerOn == true
                ensureCommunicationAudioRoute(context, initialSpeaker)

                // Immediate dial confirmation pip with a short silent pre-roll so OEM audio fade
                // ramps open before the tone sounds.
                writePcmCancellable(CallToneSynth.dialPipPcm(useSpeaker = initialSpeaker))
                writeSilenceCancellable(100)

                // Wait briefly for STAGE-1 / SFU signaling to open (ringingPeer == true),
                // falling back after 800 ms on slow networks so the caller still hears ringback,
                // while feeding silence so the voice AudioTrack stays primed and unfaded.
                var waitedMs = 0L
                while (isActive && waitedMs < 800L) {
                    val cur = callSession.state.value
                    if (cur == null || cur.status != CallStatus.DIALING) return@launch
                    if (cur.ringingPeer) break
                    writeSilenceCancellable(80)
                    waitedMs += 80
                }

                // Standard ITU-T E.180 / RU ringback cadence: 1.0 s 425 Hz tone, 3.5 s pause.
                while (isActive) {
                    val cur = callSession.state.value
                    if (cur == null || cur.direction != CallDirection.OUTGOING || cur.status != CallStatus.DIALING) {
                        break
                    }
                    val useSpeaker = cur.media.speakerOn
                    writePcmCancellable(
                        CallToneSynth.ringbackBurstPcm(
                            useSpeaker = useSpeaker,
                            durationMs = RINGBACK_ON_MS.toInt(),
                        ),
                    )
                    var silentMs = 0L
                    while (isActive && silentMs < RINGBACK_OFF_MS) {
                        val next = callSession.state.value
                        if (next == null || next.direction != CallDirection.OUTGOING || next.status != CallStatus.DIALING) {
                            break
                        }
                        val step = minOf(SILENCE_SLICE_MS, RINGBACK_OFF_MS - silentMs)
                        writeSilenceCancellable(step.toInt())
                        silentMs += step
                    }
                }
            }
    }

    private fun playOneShot(
        pcm: ShortArray,
        releaseAfter: Boolean,
        onDone: (() -> Unit)? = null,
    ) {
        oneShotJob?.cancel()
        oneShotJob =
            scope.launch {
                try {
                    writePcmCancellable(pcm)
                    writeSilenceCancellable(60)
                } finally {
                    if (releaseAfter) {
                        releaseTrack()
                    }
                    onDone?.invoke()
                }
            }
    }

    private fun stopLoop() {
        loopJob?.cancel()
        loopJob = null
        flushTrack()
    }

    private fun getOrCreateTrack(): AudioTrack? =
        synchronized(trackLock) {
            activeTrack?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { track ->
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    runCatching { track.play() }
                }
                return@synchronized track
            }
            runCatching {
                val minBuf =
                    AudioTrack
                        .getMinBufferSize(
                            DEFAULT_TONE_SAMPLE_RATE,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                        ).coerceAtLeast(MIN_TRACK_BUFFER_BYTES)
                AudioTrack
                    .Builder()
                    .setAudioAttributes(
                        AudioAttributes
                            .Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    ).setAudioFormat(
                        AudioFormat
                            .Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(DEFAULT_TONE_SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    ).setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(minBuf)
                    .build()
                    .apply {
                        setVolume(1.0f)
                        play()
                    }
            }.getOrNull().also { activeTrack = it }
        }

    private suspend fun writeSilenceCancellable(durationMs: Int) {
        if (durationMs <= 0) return
        writePcmCancellable(CallToneSynth.silenceChunkPcm(durationMs))
    }

    private suspend fun writePcmCancellable(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        val track = getOrCreateTrack()
        if (track == null) {
            delay((pcm.size * 1_000L) / DEFAULT_TONE_SAMPLE_RATE)
            return
        }
        val sliceSamples = (DEFAULT_TONE_SAMPLE_RATE * WRITE_SLICE_MS) / 1_000
        var offset = 0
        while (offset < pcm.size && currentCoroutineContext().isActive) {
            val count = minOf(sliceSamples, pcm.size - offset)
            val written =
                runCatching {
                    track.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
                }.getOrDefault(-1)
            if (written <= 0) {
                delay(((count * 1_000L) / DEFAULT_TONE_SAMPLE_RATE).coerceAtLeast(10L))
                offset += count
            } else {
                offset += written
            }
        }
    }

    private fun flushTrack() {
        synchronized(trackLock) {
            val track = activeTrack ?: return
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                }
            }
        }
    }

    private fun releaseTrack() {
        synchronized(trackLock) {
            val track = activeTrack
            activeTrack = null
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
    }

    private fun ensureCommunicationAudioRoute(
        context: Context,
        useSpeaker: Boolean,
    ) {
        runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (!ownedCommMode && audio.mode != AudioManager.MODE_IN_COMMUNICATION) {
                savedAudioMode = audio.mode
                ownedCommMode = true
            }
            CallAudioRouter.applyCommunicationRoute(audio, useSpeaker)
        }
    }

    private fun restorePreEngineAudioIfOwned(
        context: Context,
        callSession: CallSession,
    ) {
        if (!ownedCommMode) return
        ownedCommMode = false
        if (callSession.engine != null) return
        runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            CallAudioRouter.restoreAudioRoute(audio, savedAudioMode)
        }
    }

    private const val RINGBACK_ON_MS = 1_000L
    private const val RINGBACK_OFF_MS = 3_500L
    private const val WRITE_SLICE_MS = 50
    private const val SILENCE_SLICE_MS = 100L
    private const val MIN_TRACK_BUFFER_BYTES = 4_800
}
