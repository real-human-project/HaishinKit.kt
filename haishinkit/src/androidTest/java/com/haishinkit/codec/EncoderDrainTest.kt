package com.haishinkit.codec

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.util.Size
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.haishinkit.graphics.PixelTransform
import com.haishinkit.graphics.VideoGravity
import com.haishinkit.graphics.effect.DefaultVideoEffect
import com.haishinkit.graphics.effect.VideoEffect
import com.haishinkit.screen.Screen
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class EncoderDrainTest {
    @Test
    fun audioDrainKeepsQueuedPcmBeforeInputEos() {
        val samples = CopyOnWriteArrayList<Long>()
        val audio = AudioCodec()
        audio.listener = listener(samples)
        try {
            audio.startRunning()
            assertTrue(audio.isRunning.get())
            audio.append(ByteBuffer.allocateDirect(1024 * 4 * 2), 3_000_000)
            audio.drain()
            assertTrue(samples.size >= 4)
            assertTrue(samples.last() >= 3_000_000 + 3 * 1024 * 1_000_000 / 44100)
        } finally { audio.stopRunning() }
    }

    @Test
    fun videoDrainKeepsEverySubmittedSurfaceFrame() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previous = PixelTransform.factory
        val transform = InputSurface(context)
        PixelTransform.factory = { transform }
        val video = VideoCodec(context)
        val samples = CopyOnWriteArrayList<Long>()
        video.width = 160
        video.height = 120
        video.listener = listener(samples)
        try {
            video.startRunning()
            assertTrue(video.isRunning.get())
            render(checkNotNull(transform.surface), 3)
            video.drain()
            assertEquals(listOf(1_000_000L, 1_033_333L, 1_066_666L), samples.sorted())
        } finally {
            video.stopRunning()
            PixelTransform.factory = previous
        }
    }

    private fun listener(samples: MutableList<Long>) = object : Codec.Listener {
        override fun onInputBufferAvailable(mime: String, codec: MediaCodec, index: Int) {}
        override fun onFormatChanged(mime: String, mediaFormat: MediaFormat) {}
        override fun onSampleOutput(mime: String, index: Int, info: MediaCodec.BufferInfo, buffer: ByteBuffer): Boolean {
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) samples.add(info.presentationTimeUs)
            return true
        }
    }

    private fun render(surface: Surface, count: Int) {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        assertTrue(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0))
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val attributes = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE)
        assertTrue(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, IntArray(1), 0))
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val output = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        try {
            assertTrue(EGL14.eglMakeCurrent(display, output, output, context))
            repeat(count) { index ->
                GLES20.glClearColor(index.toFloat() / count, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                assertTrue(EGLExt.eglPresentationTimeANDROID(display, output, (1_000_000L + index * 33_333L) * 1000))
                assertTrue(EGL14.eglSwapBuffers(display, output))
            }
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, output)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }

    private class InputSurface(override val context: Context) : PixelTransform {
        override var screen: Screen? = null
        override var surface: Surface? = null
        override var imageExtent = Size(0, 0)
        override var videoEffect: VideoEffect = DefaultVideoEffect.shared
        override var videoGravity = VideoGravity.RESIZE_ASPECT
        override var frameRate = 30
        override var backgroundColor = 0
    }
}
