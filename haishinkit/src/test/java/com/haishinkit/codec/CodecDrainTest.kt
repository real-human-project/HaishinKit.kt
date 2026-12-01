package com.haishinkit.codec

import android.media.MediaCodec
import android.media.MediaFormat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class CodecDrainTest {
    @Test
    fun drainWaitsForOutputEosBeforeReleaseAndRetainsPendingSamples() {
        val native = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val signalled = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val output = mutableListOf<Int>()
        val executor = Executors.newSingleThreadExecutor()
        val owner = object : Codec() {
            override var codec: MediaCodec? = native
            override var inputMimeType = MediaFormat.MIMETYPE_AUDIO_RAW
            override var outputMimeType = MediaFormat.MIMETYPE_AUDIO_AAC
            override fun createMediaFormat(mime: String) = MediaFormat.createAudioFormat(mime, 44100, 1)
            override fun signalInputEndOfStream() {
                signalled.countDown()
                executor.submit {
                    assertTrue(finish.await(3, TimeUnit.SECONDS))
                    listener!!.onSampleOutput(outputMimeType, 0, MediaCodec.BufferInfo(), ByteBuffer.wrap(byteArrayOf(7)))
                    onOutputBufferAvailable(native, 0, MediaCodec.BufferInfo().apply { flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM })
                }
            }
        }
        owner.isRunning.set(true)
        owner.listener = object : Codec.Listener {
            override fun onInputBufferAvailable(mime: String, codec: MediaCodec, index: Int) {}
            override fun onFormatChanged(mime: String, mediaFormat: MediaFormat) {}
            override fun onSampleOutput(mime: String, index: Int, info: MediaCodec.BufferInfo, buffer: ByteBuffer): Boolean {
                if (buffer.hasRemaining()) output.add(buffer.get().toInt())
                return true
            }
        }
        val draining = Executors.newSingleThreadExecutor()
        try {
            val stopped = draining.submit { owner.drain() }
            assertTrue(signalled.await(3, TimeUnit.SECONDS))
            assertThrows(java.util.concurrent.TimeoutException::class.java) { stopped.get(50, TimeUnit.MILLISECONDS) }
            assertTrue(owner.isRunning.get())
            finish.countDown()
            stopped.get(3, TimeUnit.SECONDS)
            assertEquals(listOf(7), output)
            assertTrue(owner.isRunning.get())
            owner.stopRunning()
            assertFalse(owner.isRunning.get())
        } finally {
            finish.countDown()
            executor.shutdownNow()
            draining.shutdownNow()
            native.release()
        }
    }
    @Test
    fun failedInputEosDoesNotPoisonTheNextDrain() {
        val native = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var attempts = 0
        val owner = object : Codec() {
            override var codec: MediaCodec? = native
            override var inputMimeType = MediaFormat.MIMETYPE_AUDIO_RAW
            override var outputMimeType = MediaFormat.MIMETYPE_AUDIO_AAC
            override fun createMediaFormat(mime: String) = MediaFormat.createAudioFormat(mime, 44100, 1)
            override fun signalInputEndOfStream() {
                if (++attempts == 1) throw IllegalStateException("input EOS failed")
                onOutputBufferAvailable(native, 0, MediaCodec.BufferInfo().apply { flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM })
            }
        }
        owner.isRunning.set(true)
        try {
            assertEquals("input EOS failed", assertThrows(IllegalStateException::class.java) { owner.drain() }.message)
            owner.drain()
            assertEquals(2, attempts)
        } finally { owner.stopRunning(); native.release() }
    }
}
