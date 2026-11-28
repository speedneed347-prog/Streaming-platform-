package com.example.mediaengine.synchronization

import kotlin.math.max

/**
 * Ensures strictly monotonic, gap-free video and audio presentation timestamps across
 * infinite single-video loops and multi-video playlist transitions.
 */
class LoopTimestampCoordinator(
    private val targetFps: Int = 30,
    private val audioSampleRate: Int = 44100
) {
    private val frameDurationUs: Long = 1_000_000L / targetFps.coerceIn(15, 60)

    private var videoBasePtsUs: Long = 0L
    private var lastEmittedVideoPtsUs: Long = -frameDurationUs
    private var currentClipMaxVideoPtsUs: Long = 0L
    private var totalAudioSamplesWritten: Long = 0L

    var loopIterations: Long = 0L
        private set

    @Synchronized
    fun reset() {
        videoBasePtsUs = 0L
        lastEmittedVideoPtsUs = -frameDurationUs
        currentClipMaxVideoPtsUs = 0L
        totalAudioSamplesWritten = 0L
        loopIterations = 0L
    }

    @Synchronized
    fun onClipTransition(isNewLoopCycle: Boolean) {
        val nextVideoStart = max(lastEmittedVideoPtsUs + frameDurationUs, currentAudioPtsUs())
        videoBasePtsUs = nextVideoStart
        currentClipMaxVideoPtsUs = 0L
        if (isNewLoopCycle) {
            loopIterations++
        }
    }

    @Synchronized
    fun mapVideoPtsUs(rawClipPtsUs: Long): Long {
        val normalizedClipPts = rawClipPtsUs.coerceAtLeast(0L)
        if (normalizedClipPts > currentClipMaxVideoPtsUs) {
            currentClipMaxVideoPtsUs = normalizedClipPts
        }
        val candidate = videoBasePtsUs + normalizedClipPts
        val monotonic = if (candidate <= lastEmittedVideoPtsUs) {
            lastEmittedVideoPtsUs + frameDurationUs
        } else {
            candidate
        }
        lastEmittedVideoPtsUs = monotonic
        return monotonic
    }

    @Synchronized
    fun advanceAudioSamples(sampleFrames: Int): Long {
        val ptsUs = currentAudioPtsUs()
        totalAudioSamplesWritten += sampleFrames.coerceAtLeast(0)
        return ptsUs
    }

    @Synchronized
    fun currentAudioPtsUs(): Long {
        return (totalAudioSamplesWritten * 1_000_000L) / audioSampleRate.coerceAtLeast(8000)
    }

    @Synchronized
    fun currentMasterPtsUs(): Long {
        return max(lastEmittedVideoPtsUs.coerceAtLeast(0L), currentAudioPtsUs())
    }
}
