package com.haishinkit.gles.screen

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import com.haishinkit.graphics.ImageOrientation
import com.haishinkit.media.MediaMixer
import com.haishinkit.media.source.VideoSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSurfaceTexture
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], shadows = [ClockTextureBoundary::class])
class VideoTextureRegistryTest {
    @Test
    fun callbackLatchesOnTheRegisteringScreenLooperEvenWhenConstructedElsewhere() {
        val registry = VideoTextureRegistry()
        val worker = HandlerThread("texture-registration")
        worker.start()
        val registered = CompletableFuture<VideoTextureRegistry.VideoTexture>()
        try {
            Handler(worker.looper).post {
                registered.complete(registry.register(0, Source(fresh = true, monotonic = false)))
            }
            shadowOf(worker.looper).idle()
            val entry = registered.get(2, TimeUnit.SECONDS)
            val boundary = Shadow.extract<ClockTextureBoundary>(entry.texture)
            boundary.sendFrame(100L)
            shadowOf(worker.looper).idle()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(100L, entry.timestamp)
            assertEquals(worker.looper, boundary.updateLooper)
        } finally {
            registry.unregister(0)
            worker.quitSafely()
        }
    }

    @Test
    fun pendingQualificationDoesNotPublishRenderStampedFrames() {
        val registry = VideoTextureRegistry()
        val entry = registry.register(0, Source(fresh = true, monotonic = true))
        try {
            val boundary = Shadow.extract<ClockTextureBoundary>(entry.texture)
            boundary.sendFrame(System.nanoTime() - 2_000_000_000L)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0L, registry.frameTimestamp(300L, true))
            assertFalse(registry.usesMonotonicTimestamps)
        } finally {
            registry.unregister(0)
        }
    }

    @Test
    fun fallbackNotifiesTheSourceOnceForUnsupportedAndUnqualifiedClocks() {
        for (monotonic in listOf(false, true)) {
            val registry = VideoTextureRegistry()
            val source = Source(fresh = true, monotonic = monotonic)
            val entry = registry.register(0, source)
            try {
                val boundary = Shadow.extract<ClockTextureBoundary>(entry.texture)
                repeat(4) {
                    boundary.sendFrame(Long.MAX_VALUE)
                    shadowOf(Looper.getMainLooper()).idle()
                    assertEquals(if (monotonic) 0 else 1, source.fallbacks)
                }
                repeat(2) {
                    boundary.sendFrame(Long.MAX_VALUE)
                    shadowOf(Looper.getMainLooper()).idle()
                    assertEquals(1, source.fallbacks)
                }
            } finally {
                registry.unregister(0)
            }
        }
    }

    @Test
    fun anEarlyQualifiedBufferPublishesCaptureTimeWithoutAFallbackNotification() {
        val registry = VideoTextureRegistry()
        val source = Source(fresh = true, monotonic = true)
        val entry = registry.register(0, source)
        try {
            val boundary = Shadow.extract<ClockTextureBoundary>(entry.texture)
            boundary.sendFrame(Long.MAX_VALUE)
            shadowOf(Looper.getMainLooper()).idle()
            val captured = System.nanoTime() - 1_000_000L
            boundary.sendFrame(captured)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(registry.usesMonotonicTimestamps)
            assertEquals(captured, registry.frameTimestamp(300L, true))
            assertEquals(0, source.fallbacks)
        } finally {
            registry.unregister(0)
        }
    }

    @Test
    fun videoTrackWithoutARegisteredTextureCannotUseRenderTime() {
        assertEquals(0L, VideoTextureRegistry().frameTimestamp(300L, true))
    }

    @Test
    fun compositionWithoutVideoTracksKeepsItsRenderClock() {
        assertEquals(300L, VideoTextureRegistry().frameTimestamp(300L, false))
    }

    @Test
    fun singleCameraKeepsItsBufferIdentityEvenWithAnUnqualifiedClock() {
        val registry = VideoTextureRegistry()
        val texture = registry.register(0, Source(fresh = true, monotonic = false))
        try {
            texture.timestamp = 100L
            assertTrue(registry.requiresFreshFrames)
            assertFalse(registry.usesMonotonicTimestamps)
            assertEquals(100L, registry.frameTimestamp(300L, true))
        } finally {
            registry.unregister(0)
        }
    }

    @Test
    fun multipleTracksKeepRenderingWhenTheFirstTrackIsStatic() {
        val registry = VideoTextureRegistry()
        registry.register(7, Source(fresh = true, monotonic = true)).timestamp = 100L
        registry.register(1, Source(fresh = true, monotonic = true)).timestamp = 200L
        try {
            assertFalse(registry.requiresFreshFrames)
            assertFalse(registry.usesMonotonicTimestamps)
            assertEquals(300L, registry.frameTimestamp(300L, true))
            assertEquals(400L, registry.frameTimestamp(400L, true))
        } finally {
            registry.unregister(7)
            registry.unregister(1)
        }
    }

    @Test
    fun displayCaptureKeepsItsRenderCadenceWithoutNewBuffers() {
        val registry = VideoTextureRegistry()
        registry.register(0, Source(fresh = false, monotonic = false)).timestamp = 100L
        try {
            assertFalse(registry.requiresFreshFrames)
            assertEquals(300L, registry.frameTimestamp(300L, true))
            assertEquals(400L, registry.frameTimestamp(400L, true))
        } finally {
            registry.unregister(0)
        }
    }

    private class Source(fresh: Boolean, monotonic: Boolean) : VideoSource {
        var fallbacks = 0
        override fun onVideoTimestampFallback() { fallbacks++ }
        override var surface: Surface? = null
        override val videoSize = Size(2, 2)
        override val imageOrientation = ImageOrientation.UP
        override val requiresFreshVideoFrames = fresh
        override val usesMonotonicTimestamps = monotonic
        override suspend fun open(mixer: MediaMixer): Result<Unit> = Result.success(Unit)
        override suspend fun close(): Result<Unit> = Result.success(Unit)
    }
}

@Implements(SurfaceTexture::class)
class ClockTextureBoundary : ShadowSurfaceTexture() {
    @RealObject
    private lateinit var texture: SurfaceTexture
    private var listener: SurfaceTexture.OnFrameAvailableListener? = null
    private var handler: Handler? = null
    private var timestamp = 0L
    var updateLooper: Looper? = null

    @Implementation
    fun setOnFrameAvailableListener(listener: SurfaceTexture.OnFrameAvailableListener?) {
        setOnFrameAvailableListener(listener, Handler(checkNotNull(Looper.myLooper())))
    }

    @Implementation
    fun setOnFrameAvailableListener(listener: SurfaceTexture.OnFrameAvailableListener?, handler: Handler?) {
        this.listener = listener
        this.handler = handler
    }

    @Implementation
    fun updateTexImage() {
        updateLooper = Looper.myLooper()
    }

    @Implementation
    fun getTimestamp(): Long = timestamp

    fun sendFrame(timestamp: Long) {
        this.timestamp = timestamp
        handler!!.post { listener!!.onFrameAvailable(texture) }
    }
}
