package com.haishinkit.gles

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameSubmissionTest {
    @Test
    fun staleCameraTextureDoesNotProduceAnotherPresentationTime() {
        val submission = FrameSubmission()
        submission.timestamp(100L, 200L, true)
        assertEquals(0L, submission.timestamp(100L, 300L, true))
        assertEquals(400L, submission.timestamp(400L, 900L, true))
    }

    @Test
    fun freshCameraTextureCarriesItsOwnCaptureTimestamp() {
        val submission = FrameSubmission()
        assertEquals(100L, submission.timestamp(100L, 200L, true))
        assertEquals(400L, submission.timestamp(400L, 900L, true))
    }

    @Test
    fun missingCameraTextureCannotProduceAFrame() {
        assertEquals(0L, FrameSubmission().timestamp(0L, 200L, true))
    }

    @Test
    fun unqualifiedCameraClockRetainsRenderTimeButDoesNotRepeatStalePictures() {
        val submission = FrameSubmission()
        assertEquals(200L, submission.timestamp(100L, 200L, false))
        assertEquals(0L, submission.timestamp(100L, 300L, false))
        assertEquals(900L, submission.timestamp(400L, 900L, false))
    }

    @Test
    fun restartAllowsTheCurrentCameraBufferInTheNewEncoder() {
        val submission = FrameSubmission()
        submission.timestamp(100L, 200L, true)
        submission.clear()
        assertEquals(100L, submission.timestamp(100L, 300L, true))
    }

    @Test
    fun decreasingCameraTimestampCannotRegressPresentationTime() {
        val submission = FrameSubmission()
        assertEquals(200L, submission.timestamp(200L, 300L, true))
        assertEquals(0L, submission.timestamp(100L, 400L, true))
        assertEquals(250L, submission.timestamp(250L, 500L, true))
    }

    @Test
    fun returningToCaptureTimeWaitsUntilItPassesTheLastRenderTimestamp() {
        val submission = FrameSubmission()
        assertEquals(200L, submission.timestamp(100L, 200L, false))
        assertEquals(0L, submission.timestamp(150L, 300L, true))
        assertEquals(250L, submission.timestamp(250L, 400L, true))
    }

    @Test
    fun unqualifiedClockRejectsNonIncreasingRenderTimestamps() {
        val submission = FrameSubmission()
        assertEquals(300L, submission.timestamp(200L, 300L, false))
        assertEquals(0L, submission.timestamp(300L, 250L, false))
        assertEquals(0L, submission.timestamp(400L, 300L, false))
        assertEquals(350L, submission.timestamp(500L, 350L, false))
    }

    @Test
    fun fallbackSourcesDoNotCompareUnrelatedRawTimestampEpochs() {
        val submission = FrameSubmission()
        assertEquals(300L, submission.timestamp(20_000L, 300L, false))
        assertEquals(400L, submission.timestamp(100L, 400L, false))
    }

    @Test
    fun qualifiedCameraCanFollowAFallbackWithALargerRawEpoch() {
        val submission = FrameSubmission()
        assertEquals(100L, submission.timestamp(20_000L, 100L, false))
        assertEquals(200L, submission.timestamp(200L, 300L, true))
    }
}
