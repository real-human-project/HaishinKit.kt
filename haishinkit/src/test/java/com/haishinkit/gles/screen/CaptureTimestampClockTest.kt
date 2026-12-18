package com.haishinkit.gles.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureTimestampClockTest {
    @Test
    fun clockIsUnqualifiedUntilTheFirstRealBuffer() {
        val clock = CaptureTimestampClock(true)
        assertFalse(clock.isQualified)
        assertFalse(clock.observe(0L, 10_000_000_000L))
        assertFalse(clock.isQualified)
        assertFalse(clock.observe(9_850_000_000L, 10_000_000_000L))
        assertTrue(clock.isQualified)
    }

    @Test
    fun delayedFirstBufferCanBeFollowedByAQualifiedBuffer() {
        val clock = CaptureTimestampClock(true)
        assertFalse(clock.observe(8_999_999_999L, 10_000_000_000L))
        assertFalse(clock.isChecked)
        assertFalse(clock.observe(9_850_000_000L, 10_000_000_000L))
        assertTrue(clock.isQualified)
        assertTrue(clock.isChecked)
    }

    @Test
    fun fiveUnqualifiedBuffersFallBackAndReportOnlyOnce() {
        val clock = CaptureTimestampClock(true)
        repeat(4) {
            assertFalse(clock.observe(8_999_999_999L, 10_000_000_000L))
            assertFalse(clock.isChecked)
        }
        assertTrue(clock.observe(8_999_999_999L, 10_000_000_000L))
        assertTrue(clock.isChecked)
        assertFalse(clock.isQualified)
        assertFalse(clock.observe(9_850_000_000L, 10_000_000_000L))
        assertFalse(clock.isQualified)
    }

    @Test
    fun evenOneNanosecondInTheFutureCannotQualify() {
        val clock = CaptureTimestampClock(true)
        clock.observe(10_000_000_001L, 10_000_000_000L)
        assertFalse(clock.isQualified)
    }

    @Test
    fun thePastBoundaryAndCurrentTimeCanQualify() {
        for (timestamp in listOf(9_000_000_000L, 10_000_000_000L)) {
            val clock = CaptureTimestampClock(true)
            assertFalse(clock.observe(timestamp, 10_000_000_000L))
            assertTrue(clock.isQualified)
        }
    }

    @Test
    fun invalidBuffersCannotLeaveQualificationPendingForever() {
        val clock = CaptureTimestampClock(true)
        repeat(4) { assertFalse(clock.observe(0L, 10_000_000_000L)) }
        assertTrue(clock.observe(0L, 10_000_000_000L))
        assertTrue(clock.isChecked)
        assertFalse(clock.isQualified)
    }

    @Test
    fun acceptedFirstBufferDoesNotFallBackDuringALaterStall() {
        val clock = CaptureTimestampClock(true)
        assertFalse(clock.observe(9_850_000_000L, 10_000_000_000L))
        assertFalse(clock.observe(10_000_000_000L, 15_000_000_000L))
        assertTrue(clock.isQualified)
    }

    @Test
    fun unrequestedClockReportsFallbackOnItsFirstBufferOnly() {
        val clock = CaptureTimestampClock(false)
        assertTrue(clock.observe(9_850_000_000L, 10_000_000_000L))
        assertFalse(clock.observe(9_900_000_000L, 10_000_000_000L))
        assertFalse(clock.isQualified)
    }
}
