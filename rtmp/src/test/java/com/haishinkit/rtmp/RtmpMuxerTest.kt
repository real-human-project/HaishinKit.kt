package com.haishinkit.rtmp

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Size
import android.view.Surface
import com.haishinkit.graphics.PixelTransform
import com.haishinkit.graphics.VideoGravity
import com.haishinkit.graphics.effect.DefaultVideoEffect
import com.haishinkit.graphics.effect.VideoEffect
import com.haishinkit.media.source.VideoSource
import com.haishinkit.net.NetSocket
import com.haishinkit.screen.Screen
import com.haishinkit.screen.ScreenObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class RtmpMuxerTest {
    private val originalScreenFactory = Screen.factory
    private val originalTransformFactory = PixelTransform.factory

    @Before
    fun setUp() {
        Screen.factory = { TestScreen(it) }
        PixelTransform.factory = { TestTransform(it) }
    }

    @After
    fun tearDown() {
        Screen.factory = originalScreenFactory
        PixelTransform.factory = originalTransformFactory
    }

    @Test
    fun recordingOutputOwnsExactBodiesAndRawPtsBeforeChunking() {
        val stream = RtmpStream(RuntimeEnvironment.getApplication(), RtmpConnection())
        val messages = mutableListOf<RtmpEncodedMessage>()
        stream.encodedOutput = { messages.add(it) }
        val data = byteArrayOf(0x11, 0x22, 0x33)
        val info = MediaCodec.BufferInfo().apply { set(0, data.size, 1_000_000, 0) }
        stream.muxer.onSampleOutput(MediaFormat.MIMETYPE_AUDIO_AAC, 0, info, ByteBuffer.wrap(data))
        data.fill(0)
        info.presentationTimeUs = 999_000
        stream.muxer.onSampleOutput(MediaFormat.MIMETYPE_AUDIO_AAC, 0, info, ByteBuffer.wrap(data))
        assertEquals(2, messages.size)
        assertArrayEquals(byteArrayOf(0xaf.toByte(), 1, 0x11, 0x22, 0x33), messages[0].body)
        assertEquals(8, messages[0].type)
        assertEquals(1_000_000L, messages[0].presentationTimeUs)
        assertEquals(999_000L, messages[1].presentationTimeUs)
        assertEquals(0, messages[1].timestampDelta)
        stream.dispose()
    }

    @Test
    fun transportLegsDoNotReplaceOrStopRecordingNativeCodecs() {
        fun codecDelegate(stream: RtmpStream, name: String): Lazy<*> =
            com.haishinkit.stream.Stream::class.java.getDeclaredField("${name}\$delegate").let {
                it.isAccessible = true
                it.get(stream) as Lazy<*>
            }
        val recording = RtmpStream(RuntimeEnvironment.getApplication(), RtmpConnection())
        var activeLeg: RtmpStream? = null
        val messages = mutableListOf<RtmpEncodedMessage>()
        recording.hasAudio = true
        recording.hasVideo = true
        try {
            recording.startEncoding { message ->
                messages.add(message)
                activeLeg?.writeEncoded(message, message.timestampDelta)
            }
            val audio = codecDelegate(recording, "audioCodec").value as com.haishinkit.codec.Codec
            val video = codecDelegate(recording, "videoCodec").value as com.haishinkit.codec.Codec
            val nativeAudio = audio.codec
            val nativeVideo = video.codec
            assertTrue(audio.isRunning.get())
            assertTrue(video.isRunning.get())
            repeat(2) { index ->
                val connection = RtmpConnection()
                RtmpSocket::class.java.getDeclaredField("socket").apply {
                    isAccessible = true
                    set(connection.socket, CapturingSocket())
                }
                connection.socket.chunkSizeS = 65536
                val leg = RtmpStream(RuntimeEnvironment.getApplication(), connection).apply {
                    externalEncoding = true
                    readyState = RtmpStream.ReadyState.PUBLISHING
                }
                activeLeg = leg
                try {
                    val timestamp = (index + 1) * 1_000_000L
                    val audioBytes = byteArrayOf(0x11, 0x22, 0x33)
                    val videoBytes = byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22, 0x33)
                    recording.muxer.onSampleOutput(MediaFormat.MIMETYPE_AUDIO_AAC, 0,
                        MediaCodec.BufferInfo().apply { set(0, audioBytes.size, timestamp, 0) }, ByteBuffer.wrap(audioBytes))
                    recording.muxer.onSampleOutput(MediaFormat.MIMETYPE_VIDEO_AVC, 0,
                        MediaCodec.BufferInfo().apply { set(0, videoBytes.size, timestamp, MediaCodec.BUFFER_FLAG_KEY_FRAME) },
                        ByteBuffer.wrap(videoBytes))
                } finally {
                    activeLeg = null
                    leg.close()
                    leg.dispose()
                }
                assertTrue(audio.isRunning.get())
                assertTrue(video.isRunning.get())
                assertSame(audio, codecDelegate(recording, "audioCodec").value)
                assertSame(video, codecDelegate(recording, "videoCodec").value)
                assertSame(nativeAudio, audio.codec)
                assertSame(nativeVideo, video.codec)
                assertFalse(codecDelegate(leg, "audioCodec").isInitialized())
                assertFalse(codecDelegate(leg, "videoCodec").isInitialized())
            }
            assertEquals(listOf(8, 9, 8, 9), messages.filter { !it.configuration }.map { it.type })
        } finally {
            recording.dispose()
        }
    }

    @Test
    fun encodingRejectsMissingCaptureSourcesAndCanStartAfterAttachment() {
        val context = RuntimeEnvironment.getApplication() as Context
        val mixer = com.haishinkit.media.MediaMixer(context)
        val recording = RtmpStream(context, RtmpConnection())
        mixer.registerOutput(recording)
        try {
            org.junit.Assert.assertThrows(IllegalStateException::class.java) { recording.startEncoding {} }
            kotlinx.coroutines.runBlocking {
                mixer.attachVideo(0, object : VideoSource {
                    override var surface: Surface? = null
                    override val videoSize = Size(16, 16)
                    override val imageOrientation = com.haishinkit.graphics.ImageOrientation.UP
                    override suspend fun open(mixer: com.haishinkit.media.MediaMixer) = Result.success(Unit)
                    override suspend fun close() = Result.success(Unit)
                }).getOrThrow()
            }
            org.junit.Assert.assertThrows(IllegalStateException::class.java) { recording.startEncoding {} }
            kotlinx.coroutines.runBlocking {
                mixer.attachAudio(0, object : com.haishinkit.media.source.AudioSource {
                    override var isMuted = false
                    override fun read(track: Int): com.haishinkit.media.MediaBuffer = error("No capture input in this test")
                    override suspend fun open(mixer: com.haishinkit.media.MediaMixer) = Result.success(Unit)
                    override suspend fun close() = Result.success(Unit)
                }).getOrThrow()
            }
            recording.startEncoding {}
            assertTrue(codecOf(recording, "audioCodec").isRunning.get())
            assertTrue(codecOf(recording, "videoCodec").isRunning.get())
        } finally { mixer.unregisterOutput(recording); recording.dispose(); mixer.dispose() }
    }

    @Test
    fun interruptedDrainStopsCodecsAndCanBeRetried() {
        val recording = RtmpStream(RuntimeEnvironment.getApplication(), RtmpConnection())
        recording.hasAudio = true
        recording.hasVideo = true
        recording.startEncoding {}
        try {
            Thread.currentThread().interrupt()
            org.junit.Assert.assertThrows(InterruptedException::class.java) { recording.drainEncoding() }
            assertFalse(codecOf(recording, "audioCodec").isRunning.get())
            assertFalse(codecOf(recording, "videoCodec").isRunning.get())
            recording.drainEncoding()
        } finally {
            Thread.interrupted()
            recording.dispose()
        }
    }

    @Test
    fun backwardAacTimestampsPreserveFramingAndBase() {
        assertBackwardTimestamps(MediaFormat.MIMETYPE_AUDIO_AAC)
    }

    @Test
    fun backwardAvcTimestampsPreserveFramingAndBase() {
        assertBackwardTimestamps(MediaFormat.MIMETYPE_VIDEO_AVC)
    }

    @Test
    fun backwardEnhancedVideoTimestampsPreserveFramingAndBase() {
        for (mime in enhancedVideoTypes) {
            assertBackwardTimestamps(mime)
        }
    }

    @Test
    fun largeDeltasStopBeforeTheExtendedTimestampMarker() {
        for (mime in mediaTypes) {
            val base = 1_000_000L
            val maximum = 0xFFFFFE
            assertEncodedSamples(
                mime,
                listOf(base, base + maximum * 1000L, base + (maximum * 2L + 1) * 1000L, base + (maximum * 2L + 3) * 1000L),
                listOf(0, maximum, maximum, 3),
            )
        }
    }

    private fun assertBackwardTimestamps(mime: String) {
        for (behindUs in listOf(1000L, 1500L, 1999L)) {
            assertEncodedSamples(
                mime,
                listOf(1_000_000L, 1_020_500L, 1_020_000L - behindUs, 1_023_500L, 1_024_000L),
                listOf(0, 20, 0, 3, 1),
            )
        }
    }

    private fun codecOf(stream: RtmpStream, name: String): com.haishinkit.codec.Codec =
        com.haishinkit.stream.Stream::class.java.getDeclaredField("${name}\$delegate").let {
            it.isAccessible = true
            (it.get(stream) as Lazy<*>).value as com.haishinkit.codec.Codec
        }

    private fun assertEncodedSamples(
        mime: String,
        timestamps: List<Long>,
        expectedDeltas: List<Int>,
    ) {
        val connection = RtmpConnection()
        val transport = CapturingSocket()
        RtmpSocket::class.java.getDeclaredField("socket").apply {
            isAccessible = true
            set(connection.socket, transport)
        }
        connection.socket.chunkSizeS = 65536
        val stream = RtmpStream(RuntimeEnvironment.getApplication(), connection)
        val audio = mime == MediaFormat.MIMETYPE_AUDIO_AAC
        val chunkStreamID = if (audio) RtmpChunk.AUDIO else RtmpChunk.VIDEO
        val vp9 = mime == MediaFormat.MIMETYPE_VIDEO_VP9
        val sample =
            when {
                audio -> byteArrayOf(0x11, 0x22, 0x33)
                vp9 -> javaClass.getResourceAsStream("/vpx/vp9-keyframe.bin")!!.use { it.readBytes() }
                else -> byteArrayOf(0, 0, 0, 1, 0x41, 0x11, 0x22, 0x33)
            }
        val payload =
            when (mime) {
                MediaFormat.MIMETYPE_AUDIO_AAC -> byteArrayOf(0xAF.toByte(), 1) + sample
                MediaFormat.MIMETYPE_VIDEO_AVC -> byteArrayOf(0x27, 1, 0, 0, 0, 0, 0, 0, 4, 0x41, 0x11, 0x22, 0x33)
                else -> {
                    val header = ByteBuffer.allocate(5)
                    header.put(
                        when {
                            mime == MediaFormat.MIMETYPE_VIDEO_HEVC -> 0xA3.toByte()
                            vp9 -> 0x91.toByte()
                            else -> 0xA1.toByte()
                        },
                    )
                    header.putInt(RtmpMuxer.getVideoFourCCByType(mime))
                    header.array() + if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) byteArrayOf(0, 0, 0, 4, 0x41, 0x11, 0x22, 0x33) else sample
                }
            }
        for (timestamp in timestamps) {
            val flags = if (vp9) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            val info = MediaCodec.BufferInfo().apply { set(0, sample.size, timestamp, flags) }
            assertTrue(stream.muxer.onSampleOutput(mime, 0, info, ByteBuffer.wrap(sample.copyOf())))
        }
        val bytes = ByteBuffer.wrap(transport.output.toByteArray())
        if (vp9) {
            assertEquals(chunkStreamID.toInt(), bytes.get().toInt() and 0xFF)
            val sequence = RtmpChunk.ZERO.decode(chunkStreamID, connection, bytes)
            assertEquals(0, sequence.timestamp)
            assertEquals(9, sequence.type.toInt())
            bytes.position(bytes.position() + sequence.length)
        }
        val firstSampleOffset = bytes.position()
        for ((index, delta) in expectedDeltas.withIndex()) {
            assertEquals("$mime message $index offset", firstSampleOffset + index * (8 + payload.size), bytes.position())
            assertEquals(0x40 or chunkStreamID.toInt(), bytes.get().toInt() and 0xFF)
            val timestampOffset = bytes.position()
            val encodedDelta =
                ((bytes.get(timestampOffset).toInt() and 0xFF) shl 16) or
                    ((bytes.get(timestampOffset + 1).toInt() and 0xFF) shl 8) or
                    (bytes.get(timestampOffset + 2).toInt() and 0xFF)
            assertNotEquals("$mime message $index must not signal an extended timestamp", 0xFFFFFF, encodedDelta)
            val decoded = RtmpChunk.ONE.decode(chunkStreamID, connection, bytes)
            assertEquals("$mime message $index delta", delta, decoded.timestamp)
            assertEquals(if (audio) 8 else 9, decoded.type.toInt())
            assertEquals(payload.size, decoded.length)
            val decodedPayload = ByteArray(decoded.length)
            bytes.get(decodedPayload)
            assertArrayEquals("$mime message $index payload", payload, decodedPayload)
        }
        assertEquals(0, bytes.remaining())
    }

    private class CapturingSocket : NetSocket {
        val output = ByteArrayOutputStream()
        override var timeout = 0
        override var listener: NetSocket.Listener? = null
        override val totalBytesIn = AtomicLong()
        override val totalBytesOut = AtomicLong()
        override val queueBytesOut = AtomicLong()

        override fun connect(
            dstName: String,
            dstPort: Int,
            isSecure: Boolean,
        ) = Unit

        override fun doOutput(buffer: ByteBuffer) {
            buffer.flip()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            output.write(bytes)
        }

        override fun close(disconnected: Boolean) = Unit

        override fun createByteBuffer(capacity: Int): ByteBuffer = ByteBuffer.allocate(capacity)
    }

    private class TestScreen(context: Context) : Screen(context) {
        override fun readPixels(lambda: (Bitmap?) -> Unit) {}

        override fun bind(screenObject: ScreenObject) {}

        override fun unbind(screenObject: ScreenObject) {}

        override fun attachVideo(
            track: Int,
            video: VideoSource?,
        ) {}
    }

    private class TestTransform(override val context: Context) : PixelTransform {
        override var screen: Screen? = null
        override var surface: Surface? = null
        override var imageExtent = Size(0, 0)
        override var videoEffect: VideoEffect = DefaultVideoEffect.shared
        override var videoGravity = VideoGravity.RESIZE_ASPECT
        override var frameRate = 30
        override var backgroundColor = 0
    }

    companion object {
        private val enhancedVideoTypes =
            listOf(MediaFormat.MIMETYPE_VIDEO_AV1, MediaFormat.MIMETYPE_VIDEO_VP9, MediaFormat.MIMETYPE_VIDEO_HEVC)
        private val mediaTypes = listOf(MediaFormat.MIMETYPE_AUDIO_AAC, MediaFormat.MIMETYPE_VIDEO_AVC) + enhancedVideoTypes
    }
}
