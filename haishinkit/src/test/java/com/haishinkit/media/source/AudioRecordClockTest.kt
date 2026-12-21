package com.haishinkit.media.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRecordClockTest {
    @Test
    fun fractionalFrameDurationsDoNotAccumulateRoundingDrift() {
        val clock = AudioRecordClock()
        clock.update(0, 1000000000L, 44100)
        repeat(44100) { clock.timestamp(1, 44100, 0) }
        assertEquals(2000000L, clock.timestamp(1, 44100, 0))
    }

    @Test
    fun longRecordingsDoNotOverflowFrameToNanosecondConversion() {
        val clock = AudioRecordClock()
        clock.update(0, 2000000000L, 44100)
        repeat(5) { clock.timestamp(Int.MAX_VALUE, 44100, 0) }
        val frames = 5L * Int.MAX_VALUE
        assertEquals(2000000L + frames * 1000000L / 44100L, clock.timestamp(1, 44100, 0))
    }

    @Test
    fun unavailableClockUsesOneCompletionAnchorNotSchedulingDelays() {
        val clock = AudioRecordClock()
        assertEquals(1000000L, clock.timestamp(480, 48000, 1010000000L))
        // A delayed reader can still receive PCM already queued in the native ring.
        assertEquals(1010000L, clock.timestamp(240, 48000, 5000000000L))
        assertEquals(1015000L, clock.timestamp(480, 48000, 6000000000L))
    }

    @Test
    fun newlyAvailableClockPreservesAnObservedForwardDiscontinuity() {
        val clock = AudioRecordClock()
        assertEquals(1000000L, clock.timestamp(480, 48000, 1010000000L))
        clock.update(480, 1210000000L, 48000)
        assertEquals(1210000L, clock.timestamp(480, 48000, 1220000000L))
        assertEquals(1220000L, clock.timestamp(480, 48000, 1230000000L))
    }

    @Test
    fun backwardMappingCannotOverlapAlreadyPresentedAudio() {
        val clock = AudioRecordClock()
        clock.update(0, 1000000000L, 48000)
        assertEquals(1000000L, clock.timestamp(480, 48000, 0))
        clock.update(480, 900000000L, 48000)
        assertEquals(1010000L, clock.timestamp(480, 48000, 0))
        clock.update(960, 1220000000L, 48000)
        assertEquals(1010000L, clock.timestamp(480, 48000, 0))
    }

    @Test
    fun warmupEstimateCannotBeRetroactivelyCorrectedByAnEarlierCaptureMapping() {
        val clock = AudioRecordClock()
        assertEquals(1000000L, clock.timestamp(480, 48000, 1010000000L))
        clock.update(480, 900000000L, 48000)
        assertEquals(1010000L, clock.timestamp(480, 48000, 0))
    }

    @Test
    fun capturedWarmupConvergesToTheSteadyCaptureMapping() {
        val observations = arrayOf(
            longArrayOf(2708, 175631138210387, 175631157464925),
            longArrayOf(3734, 175631158278540, 175631176363464),
            longArrayOf(4760, 175631178137310, 175631187021771),
            longArrayOf(4760, 175631178137310, 175631194072848),
            longArrayOf(6810, 175631198197464, 175631215216156),
            longArrayOf(7836, 175631218264079, 175631230989617),
            longArrayOf(8864, 175631258223387, 175631268756925),
            longArrayOf(9892, 175631298151464, 175631306621310),
            longArrayOf(9892, 175631298151464, 175631314291848),
            longArrayOf(12534, 175631318263233, 175631323407233),
            longArrayOf(12534, 175631318263233, 175631329745848),
            longArrayOf(13992, 175631338470617, 175631351274233),
            longArrayOf(13992, 175631338470617, 175631357175694),
            longArrayOf(16042, 175631358184617, 175631362640310),
            longArrayOf(16042, 175631358184617, 175631368577771),
            longArrayOf(18572, 175631378185540, 175631382535002),
            longArrayOf(19118, 175631398286233, 175631403245079),
            longArrayOf(19118, 175631398286233, 175631409824233),
            longArrayOf(20336, 175631418239925, 175631422214310),
            longArrayOf(21218, 175631438172617, 175631443624848),
        )
        val clock = AudioRecordClock()
        var steadyBuffers = 0
        var previousEnd = Long.MIN_VALUE
        observations.forEachIndexed { index, observation ->
            clock.update(observation[0], observation[1], 44100)
            val timestamp = clock.timestamp(1024, 44100, observation[2])
            if (clock.discardedFrames < 1024) {
                assertTrue(timestamp >= previousEnd)
                previousEnd = timestamp + (1024L - clock.discardedFrames) * 1000000L / 44100
                if (index >= 15) {
                    val expected = (175631438172617L - 21218L * 1000000000L / 44100 +
                        (index * 1024L + clock.discardedFrames) * 1000000000L / 44100) / 1000
                    assertTrue("warmup error: ${timestamp - expected} us", kotlin.math.abs(timestamp - expected) <= 10000)
                    steadyBuffers++
                }
            }
        }
        assertTrue(steadyBuffers > 0)
    }

    @Test
    fun isolatedLateObservationDoesNotShiftLaterTimestamps() {
        val clock = AudioRecordClock()
        clock.update(0, 1000000000L, 48000)
        assertEquals(1000000L, clock.timestamp(480, 48000, 1010000000L))
        clock.update(480, 1070000000L, 48000)
        assertEquals(1010000L, clock.timestamp(480, 48000, 1020000000L))
        clock.update(960, 1020000000L, 48000)
        assertEquals(1020000L, clock.timestamp(480, 48000, 1030000000L))
    }

    @Test
    fun slowerSampleClockDriftIsFollowedOverTenMinutes() {
        assertSampleClockDrift(200)
    }

    @Test
    fun fasterSampleClockDriftIsFollowedOverTenMinutes() {
        assertSampleClockDrift(-200)
    }

    @Test
    fun earlierMappingDoesNotOverlapVariableLengthBuffers() {
        val clock = AudioRecordClock()
        clock.update(0, 1000000000L, 48000)
        assertEquals(1000000L, clock.timestamp(960, 48000, 0))
        clock.update(960, 900000000L, 48000)
        assertEquals(1020000L, clock.timestamp(240, 48000, 0))
        assertEquals(240, clock.discardedFrames)
        clock.update(1200, 800000000L, 48000)
        assertEquals(1020000L, clock.timestamp(480, 48000, 0))
        assertEquals(480, clock.discardedFrames)
    }

    @Test
    fun resetDiscardsBothDeliveredFramesAndThePreviousClockMapping() {
        val clock = AudioRecordClock()
        clock.update(0, 10000000000L, 48000)
        clock.timestamp(480, 48000, 0)
        clock.reset()
        assertEquals(1000000L, clock.timestamp(240, 48000, 1005000000L))
        clock.reset()
        clock.update(0, 2000000000L, 48000)
        assertEquals(2000000L, clock.timestamp(480, 48000, 0))
    }

    private fun assertSampleClockDrift(partsPerMillion: Long) {
        val clock = AudioRecordClock()
        repeat(60001) { index ->
            val nominalNanos = index * 10000000L
            val captureNanos = 1000000000L + nominalNanos + nominalNanos * partsPerMillion / 1000000
            clock.update(index * 480L, captureNanos, 48000)
            val timestamp = clock.timestamp(480, 48000, captureNanos + 10000000L)
            if (clock.discardedFrames < 480) {
                val retainedCapture = captureNanos + clock.discardedFrames * 1000000000L / 48000
                assertTrue(
                    "drift error at buffer $index: ${timestamp - retainedCapture / 1000} us",
                    kotlin.math.abs(timestamp - retainedCapture / 1000) <= 10000,
                )
            }
        }
    }
}
