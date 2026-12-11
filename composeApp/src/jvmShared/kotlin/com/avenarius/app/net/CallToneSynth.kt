package com.avenarius.app.net

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val DEFAULT_TONE_SAMPLE_RATE = 24_000

internal data class TonePartial(
    val frequencyHz: Double,
    val weight: Double = 1.0,
)

internal data class ToneSegment(
    val durationMs: Int,
    val partials: List<TonePartial> = emptyList(),
    val amplitude: Float = 0.85f,
    val fadeMs: Int = 16,
)

/**
 * Synthesizes 16-bit mono PCM call-progress tones with raised-cosine attack/release
 * envelopes and warm telephone harmonics so ringback ("гудок") and call status cues
 * play at full voice-call loudness without clicks, clipping, or legacy `ToneGenerator`
 * supervisory attenuation (-18 dB).
 */
internal object CallToneSynth {
    private val ringbackPartials =
        listOf(
            // Standard ITU-T E.180 / RU 425 Hz ringback fundamental + subtle 2nd/3rd harmonics
            // so compact phone earpieces and loudspeakers reproduce the tone loud and clear.
            TonePartial(425.0, 1.0),
            TonePartial(850.0, 0.22),
            TonePartial(1275.0, 0.06),
        )

    fun dialPipPcm(
        useSpeaker: Boolean,
        sampleRate: Int = DEFAULT_TONE_SAMPLE_RATE,
    ): ShortArray =
        renderSegments(
            segments =
                listOf(
                    // Short 40 ms silent pre-roll prevents OEM audio HAL fade-in from ducking the pip.
                    ToneSegment(durationMs = 40),
                    ToneSegment(
                        durationMs = 75,
                        partials = listOf(TonePartial(425.0, 1.0), TonePartial(850.0, 0.18)),
                        amplitude = if (useSpeaker) 0.78f else 0.72f,
                        fadeMs = 12,
                    ),
                ),
            sampleRate = sampleRate,
        )

    fun ringbackBurstPcm(
        useSpeaker: Boolean,
        durationMs: Int = 1_000,
        sampleRate: Int = DEFAULT_TONE_SAMPLE_RATE,
    ): ShortArray =
        renderSegments(
            segments =
                listOf(
                    ToneSegment(
                        durationMs = durationMs,
                        partials = ringbackPartials,
                        amplitude = if (useSpeaker) 0.94f else 0.88f,
                        fadeMs = 20,
                    ),
                ),
            sampleRate = sampleRate,
        )

    fun connectingPipPcm(sampleRate: Int = DEFAULT_TONE_SAMPLE_RATE): ShortArray =
        renderSegments(
            segments =
                listOf(
                    ToneSegment(durationMs = 25),
                    ToneSegment(
                        durationMs = 75,
                        partials = listOf(TonePartial(523.25, 1.0), TonePartial(1046.5, 0.15)),
                        amplitude = 0.68f,
                        fadeMs = 12,
                    ),
                ),
            sampleRate = sampleRate,
        )

    fun connectedChimePcm(sampleRate: Int = DEFAULT_TONE_SAMPLE_RATE): ShortArray =
        renderSegments(
            segments =
                listOf(
                    ToneSegment(durationMs = 25),
                    ToneSegment(
                        durationMs = 70,
                        partials = listOf(TonePartial(523.25, 1.0), TonePartial(1046.5, 0.12)),
                        amplitude = 0.65f,
                        fadeMs = 10,
                    ),
                    ToneSegment(durationMs = 20),
                    ToneSegment(
                        durationMs = 95,
                        partials = listOf(TonePartial(659.25, 1.0), TonePartial(1318.5, 0.12)),
                        amplitude = 0.68f,
                        fadeMs = 14,
                    ),
                ),
            sampleRate = sampleRate,
        )

    fun endTonePcm(
        reason: String?,
        sampleRate: Int = DEFAULT_TONE_SAMPLE_RATE,
    ): ShortArray {
        val segments =
            when (reason) {
                "Абонент занят",
                "Вызов отклонён",
                ->
                    listOf(
                        ToneSegment(durationMs = 25),
                        ToneSegment(durationMs = 320, partials = ringbackPartials, amplitude = 0.80f, fadeMs = 15),
                        ToneSegment(durationMs = 240),
                        ToneSegment(durationMs = 320, partials = ringbackPartials, amplitude = 0.80f, fadeMs = 15),
                    )
                "Сбой соединения",
                "Не удалось начать звонок",
                "Не удалось соединиться",
                "Не удалось подключиться",
                "Нет ответа",
                ->
                    listOf(
                        ToneSegment(durationMs = 25),
                        ToneSegment(durationMs = 190, partials = ringbackPartials, amplitude = 0.80f, fadeMs = 12),
                        ToneSegment(durationMs = 140),
                        ToneSegment(durationMs = 190, partials = ringbackPartials, amplitude = 0.80f, fadeMs = 12),
                        ToneSegment(durationMs = 140),
                        ToneSegment(durationMs = 190, partials = ringbackPartials, amplitude = 0.80f, fadeMs = 12),
                    )
                else ->
                    listOf(
                        ToneSegment(durationMs = 25),
                        ToneSegment(
                            durationMs = 70,
                            partials = listOf(TonePartial(659.25, 1.0)),
                            amplitude = 0.62f,
                            fadeMs = 10,
                        ),
                        ToneSegment(durationMs = 20),
                        ToneSegment(
                            durationMs = 95,
                            partials = listOf(TonePartial(440.0, 1.0)),
                            amplitude = 0.62f,
                            fadeMs = 14,
                        ),
                    )
            }
        return renderSegments(segments, sampleRate)
    }

    fun silenceChunkPcm(
        durationMs: Int,
        sampleRate: Int = DEFAULT_TONE_SAMPLE_RATE,
    ): ShortArray = ShortArray(((sampleRate.toLong() * durationMs.coerceAtLeast(0)) / 1_000L).toInt())

    internal fun renderSegments(
        segments: List<ToneSegment>,
        sampleRate: Int = DEFAULT_TONE_SAMPLE_RATE,
    ): ShortArray {
        require(sampleRate > 0) { "sampleRate must be positive" }
        val counts = segments.map { ((sampleRate.toLong() * it.durationMs.coerceAtLeast(0)) / 1_000L).toInt() }
        val totalSamples = counts.sum()
        val out = ShortArray(totalSamples)
        var offset = 0
        for (idx in segments.indices) {
            val seg = segments[idx]
            val n = counts[idx]
            if (n <= 0 || seg.partials.isEmpty() || seg.amplitude <= 0f) {
                offset += n
                continue
            }
            val clampedAmp = seg.amplitude.coerceIn(0f, 1f).toDouble()
            val fadeSamples =
                ((sampleRate.toLong() * seg.fadeMs.coerceAtLeast(0)) / 1_000L)
                    .toInt()
                    .coerceAtMost(n / 2)
            val raw = DoubleArray(n)
            var rawPeak = 0.0
            for (i in 0 until n) {
                var mixed = 0.0
                val t = i.toDouble() / sampleRate.toDouble()
                for (p in seg.partials) {
                    mixed += p.weight * sin(2.0 * PI * p.frequencyHz * t)
                }
                raw[i] = mixed
                val absVal = kotlin.math.abs(mixed)
                if (absVal > rawPeak) rawPeak = absVal
            }
            val normScale = if (rawPeak > 1e-9) (clampedAmp * Short.MAX_VALUE) / rawPeak else 0.0
            for (i in 0 until n) {
                val env =
                    when {
                        fadeSamples <= 0 -> 1.0
                        i < fadeSamples -> 0.5 * (1.0 - cos(PI * i.toDouble() / fadeSamples.toDouble()))
                        i >= n - fadeSamples -> {
                            val rem = (n - 1 - i).toDouble()
                            0.5 * (1.0 - cos(PI * rem / fadeSamples.toDouble()))
                        }
                        else -> 1.0
                    }
                val sample = (raw[i] * env * normScale).roundToInt()
                out[offset + i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            offset += n
        }
        return out
    }
}
