package com.vislupus.omnichat.voice

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Energy-based end-of-utterance detector for 16-bit PCM frames. Pure and testable.
 * Calibrates to the room's noise floor, waits for speech, then ends after [silenceMs]
 * of quiet. Thresholds are intentionally lenient so quiet speech is not cut off.
 */
class VoiceActivityDetector(
    private val frameMs: Int,
    private val silenceMs: Int,
    private val startTimeoutMs: Int,
    private val maxMs: Int,
) {
    enum class State { CALIBRATING, WAITING, SPEAKING, DONE_SPEECH, DONE_NO_SPEECH }

    var state = State.CALIBRATING
        private set
    var lastLevel = 0f
        private set

    private var elapsed = 0
    private var calibrationSum = 0.0
    private var calibrationFrames = 0
    private var threshold = -50.0
    private var loudRun = 0
    private var quietMs = 0

    /** Feeds one frame; returns the state after it. */
    fun accept(samples: ShortArray, count: Int = samples.size): State {
        if (state == State.DONE_SPEECH || state == State.DONE_NO_SPEECH) return state
        val db = dbfs(samples, count)
        lastLevel = ((db + 60.0) / 50.0).coerceIn(0.0, 1.0).toFloat()
        elapsed += frameMs
        when (state) {
            State.CALIBRATING -> {
                calibrationSum += db
                calibrationFrames++
                if (calibrationFrames * frameMs >= CALIBRATION_MS) {
                    val floor = (calibrationSum / calibrationFrames).coerceIn(-75.0, -38.0)
                    threshold = maxOf(floor + 9.0, -52.0)
                    state = State.WAITING
                }
                // Speaking right away counts too.
                if (db > -30.0) {
                    loudRun++
                    if (loudRun >= START_FRAMES) { state = State.SPEAKING; quietMs = 0 }
                }
            }
            State.WAITING -> {
                if (db > threshold) loudRun++ else loudRun = 0
                if (loudRun >= START_FRAMES) {
                    state = State.SPEAKING
                    quietMs = 0
                } else if (elapsed >= startTimeoutMs) {
                    state = State.DONE_NO_SPEECH
                }
            }
            State.SPEAKING -> {
                if (db < threshold - 3.0) quietMs += frameMs else quietMs = 0
                if (quietMs >= silenceMs) state = State.DONE_SPEECH
            }
            else -> Unit
        }
        if (elapsed >= maxMs && state != State.DONE_NO_SPEECH) {
            state = if (state == State.SPEAKING || state == State.DONE_SPEECH) State.DONE_SPEECH else State.DONE_NO_SPEECH
        }
        return state
    }

    companion object {
        const val CALIBRATION_MS = 300
        const val START_FRAMES = 3

        fun dbfs(samples: ShortArray, count: Int): Double {
            if (count <= 0) return -96.0
            var sum = 0.0
            for (i in 0 until count) {
                val v = samples[i].toDouble()
                sum += v * v
            }
            val rms = sqrt(sum / count)
            return if (rms < 1.0) -96.0 else 20.0 * log10(rms / 32768.0)
        }
    }
}
