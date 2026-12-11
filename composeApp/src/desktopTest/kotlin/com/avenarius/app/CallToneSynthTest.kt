package com.avenarius.app

import com.avenarius.app.net.CallToneSynth
import com.avenarius.app.net.DEFAULT_TONE_SAMPLE_RATE
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CallToneSynthTest {
    @Test
    fun ringbackBurstHasFullVoiceCallLoudnessAndZeroClickEnvelopes() {
        val earpiece = CallToneSynth.ringbackBurstPcm(useSpeaker = false)
        val speaker = CallToneSynth.ringbackBurstPcm(useSpeaker = true)

        assertEquals(DEFAULT_TONE_SAMPLE_RATE, earpiece.size)
        assertEquals(DEFAULT_TONE_SAMPLE_RATE, speaker.size)

        // Raised-cosine envelope starts and ends cleanly at zero to avoid clicks/pops.
        assertEquals(0, earpiece.first().toInt())
        assertEquals(0, speaker.first().toInt())
        assertTrue(abs(earpiece.last().toInt()) <= 10)
        assertTrue(abs(speaker.last().toInt()) <= 10)

        val earpiecePeak = earpiece.maxOf { abs(it.toInt()) }
        val speakerPeak = speaker.maxOf { abs(it.toInt()) }

        // Loud, clear signal (> 75% full-scale PCM, vs ~10% in legacy ToneGenerator).
        assertTrue(earpiecePeak > 24_500, "Expected strong earpiece ringback peak, got $earpiecePeak")
        assertTrue(speakerPeak >= earpiecePeak, "Speaker peak ($speakerPeak) should be >= earpiece ($earpiecePeak)")
        assertTrue(speakerPeak <= Short.MAX_VALUE.toInt())
    }

    @Test
    fun dialConnectingConnectedAndEndTonesRenderNonSilentWaveforms() {
        val dialPip = CallToneSynth.dialPipPcm(useSpeaker = false)
        val connecting = CallToneSynth.connectingPipPcm()
        val connected = CallToneSynth.connectedChimePcm()
        val busy = CallToneSynth.endTonePcm("Вызов отклонён")
        val congestion = CallToneSynth.endTonePcm("Сбой соединения")
        val normalEnd = CallToneSynth.endTonePcm(null)
        val silence = CallToneSynth.silenceChunkPcm(100)

        // 40 ms pre-roll is silent so OEM audio HAL fade-in finishes before the pip starts.
        val preRollSamples = (DEFAULT_TONE_SAMPLE_RATE * 40) / 1_000
        assertTrue(dialPip.take(preRollSamples).all { it.toInt() == 0 })
        assertTrue(dialPip.drop(preRollSamples).maxOf { abs(it.toInt()) } > 18_000)

        for (tone in listOf(connecting, connected, busy, congestion, normalEnd)) {
            assertTrue(tone.isNotEmpty())
            assertTrue(tone.maxOf { abs(it.toInt()) } > 15_000)
        }

        // Busy (25 + 320 + 240 + 320 = 905 ms) and congestion (25 + 3*190 + 2*140 = 875 ms) have distinct cadences.
        assertTrue(busy.size > normalEnd.size)
        assertTrue(congestion.size > normalEnd.size)
        assertEquals((DEFAULT_TONE_SAMPLE_RATE * 100) / 1_000, silence.size)
        assertTrue(silence.all { it.toInt() == 0 })
    }
}
