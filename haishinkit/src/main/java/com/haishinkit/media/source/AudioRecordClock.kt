package com.haishinkit.media.source

internal class AudioRecordClock {
    var discardedFrames = 0
        private set
    private var readFrames = 0L
    private var originNanos = Long.MIN_VALUE
    private var presentationOriginNanos = Long.MIN_VALUE
    private var presentedFrames = 0L
    private var realigning = false
    private var observationTimes = LongArray(128)
    private var observationOrigins = LongArray(128)
    private var observationHead = 0
    private var observationCount = 0

    fun update(
        framePosition: Long,
        nanoTime: Long,
        sampleRate: Int,
    ) {
        val frameTime = frameTimeNanos(framePosition, sampleRate)
        val origin = nanoTime - frameTime
        while (observationCount > 0 &&
            observationTimes[observationHead] < frameTime - OBSERVATION_WINDOW_NANOS
        ) {
            observationHead = (observationHead + 1) % observationTimes.size
            observationCount--
        }
        while (observationCount > 0 &&
            observationOrigins[(observationHead + observationCount - 1) % observationOrigins.size] >= origin
        ) {
            observationCount--
        }
        if (observationCount == observationTimes.size) {
            val times = LongArray(observationTimes.size * 2)
            val origins = LongArray(observationOrigins.size * 2)
            repeat(observationCount) { index ->
                val oldIndex = (observationHead + index) % observationTimes.size
                times[index] = observationTimes[oldIndex]
                origins[index] = observationOrigins[oldIndex]
            }
            observationTimes = times
            observationOrigins = origins
            observationHead = 0
        }
        val tail = (observationHead + observationCount) % observationTimes.size
        observationTimes[tail] = frameTime
        observationOrigins[tail] = origin
        observationCount++
        originNanos = observationOrigins[observationHead]
    }

    fun timestamp(
        frameCount: Int,
        sampleRate: Int,
        readCompletionNanos: Long,
    ): Long {
        if (originNanos == Long.MIN_VALUE) {
            // With no capture observation, only the first read's completion anchors the estimate.
            // Reanchoring every read would mistake scheduling stalls with queued PCM for lost audio.
            originNanos = readCompletionNanos - frameTimeNanos(readFrames + frameCount, sampleRate)
        }
        discardedFrames = 0
        val estimate = originNanos + frameTimeNanos(readFrames, sampleRate)
        if (presentationOriginNanos == Long.MIN_VALUE) {
            presentationOriginNanos = estimate
        }
        val continuity = presentationOriginNanos + frameTimeNanos(presentedFrames, sampleRate)
        var timestamp = continuity
        if (continuity - estimate > REALIGNMENT_TOLERANCE_NANOS) {
            realigning = true
        }
        if (realigning) {
            val elapsed = continuity - originNanos
            val firstUnpresentedFrame = elapsed / 1000000000L * sampleRate +
                (elapsed % 1000000000L * sampleRate + 999999999L) / 1000000000L
            discardedFrames = (firstUnpresentedFrame - readFrames).coerceIn(0L, frameCount.toLong()).toInt()
            if (discardedFrames < frameCount) {
                timestamp = maxOf(continuity, originNanos + frameTimeNanos(readFrames + discardedFrames, sampleRate))
                presentationOriginNanos = timestamp
                presentedFrames = 0
                realigning = false
            }
        } else if (estimate - continuity > REALIGNMENT_TOLERANCE_NANOS) {
            timestamp = estimate
            presentationOriginNanos = timestamp
            presentedFrames = 0
        }
        readFrames += frameCount
        presentedFrames += frameCount - discardedFrames
        return timestamp / 1000L
    }

    fun reset() {
        readFrames = 0L
        originNanos = Long.MIN_VALUE
        discardedFrames = 0
        presentationOriginNanos = Long.MIN_VALUE
        presentedFrames = 0L
        realigning = false
        observationHead = 0
        observationCount = 0
    }

    private fun frameTimeNanos(
        frames: Long,
        sampleRate: Int,
    ): Long = frames / sampleRate * 1000000000L + frames % sampleRate * 1000000000L / sampleRate

    companion object {
        // At 0.02% sample-clock drift, a two-second minimum lags by at most 0.4 ms.
        private const val OBSERVATION_WINDOW_NANOS = 2000000000L
        private const val REALIGNMENT_TOLERANCE_NANOS = 9000000L
    }
}
