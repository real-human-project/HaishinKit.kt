package com.haishinkit.codec

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowMediaCodec

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], shadows = [KeyframeCodecBoundary::class])
class VideoCodecGapTest {
    @Test
    fun resumedInterFrameRequestsOneKeyframeAfterLongCaptureGap() = withCodec { owner, native, boundary ->
        sample(owner, native, 1_000_000, MediaCodec.BUFFER_FLAG_KEY_FRAME)
        sample(owner, native, 1_033_333)
        assertEquals(emptyList<Int>(), boundary.syncRequests)
        sample(owner, native, 4_000_001)
        sample(owner, native, 4_033_334)
        assertEquals(listOf(0), boundary.syncRequests)
    }

    @Test
    fun resumedKeyframeDoesNotRequestAnotherKeyframe() = withCodec { owner, native, boundary ->
        sample(owner, native, 1_000_000)
        sample(owner, native, 5_000_000, MediaCodec.BUFFER_FLAG_KEY_FRAME)
        assertEquals(emptyList<Int>(), boundary.syncRequests)
    }

    @Test
    fun configurationAndEmptyBuffersDoNotReplaceTheLastFrameTime() = withCodec { owner, native, boundary ->
        sample(owner, native, 1_000_000)
        sample(owner, native, 9_000_000, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
        sample(owner, native, 9_000_000, size = 0)
        sample(owner, native, 4_000_000)
        assertEquals(listOf(0), boundary.syncRequests)
    }

    @Test
    fun gapMustExceedTheConfiguredKeyframeInterval() = withCodec { owner, native, boundary ->
        owner.IFrameInterval = 3
        sample(owner, native, 1_000_000)
        sample(owner, native, 4_000_000)
        assertEquals(emptyList<Int>(), boundary.syncRequests)
        sample(owner, native, 8_000_000)
        assertEquals(listOf(0), boundary.syncRequests)
    }

    @Test
    fun stoppedAndRetiredCodecCallbacksCannotRequestKeyframes() = withCodec { owner, native, boundary ->
        sample(owner, native, 1_000_000)
        owner.isRunning.set(false)
        sample(owner, native, 5_000_000)
        owner.isRunning.set(true)
        val retired = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            sample(owner, retired, 9_000_000)
            assertEquals(emptyList<Int>(), boundary.syncRequests)
        } finally {
            retired.release()
        }
    }

    @Test
    fun decoderDoesNotRequestKeyframes() = withCodec(decoding = true) { owner, native, boundary ->
        sample(owner, native, 1_000_000)
        sample(owner, native, 5_000_000)
        assertEquals(emptyList<Int>(), boundary.syncRequests)
    }

    private fun sample(owner: VideoCodec, native: MediaCodec, timestampUs: Long, flags: Int = 0, size: Int = 1) {
        owner.onOutputBufferAvailable(native, 0, MediaCodec.BufferInfo().apply { set(0, size, timestampUs, flags) })
    }

    private fun withCodec(decoding: Boolean = false, test: (VideoCodec, MediaCodec, KeyframeCodecBoundary) -> Unit) {
        val native = if (decoding) {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        } else {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }
        val owner = VideoCodec(RuntimeEnvironment.getApplication()).apply {
            codec = native
            mode = if (decoding) Codec.MODE_DECODE else Codec.MODE_ENCODE
            isRunning.set(true)
        }
        native.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 640, 480), null, null, if (decoding) 0 else MediaCodec.CONFIGURE_FLAG_ENCODE)
        native.start()
        try {
            test(owner, native, Shadow.extract(native))
        } finally {
            owner.isRunning.set(false)
            native.stop()
            native.release()
        }
    }
}

@Implements(MediaCodec::class)
class KeyframeCodecBoundary : ShadowMediaCodec() {
    val syncRequests = mutableListOf<Int>()

    @Implementation
    fun setParameters(parameters: Bundle) {
        if (parameters.containsKey(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME)) {
            syncRequests.add(parameters.getInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME))
        }
    }
}
