package com.haishinkit.gles.screen

import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import com.haishinkit.BuildConfig
import com.haishinkit.media.source.VideoSource

internal class VideoTextureRegistry : SurfaceTexture.OnFrameAvailableListener {
    val timestamp: Long
        get() = timestampTexture?.timestamp ?: -1L

    val usesMonotonicTimestamps: Boolean
        get() = requiresFreshFrames && timestampTexture?.clock?.isQualified == true

    val requiresFreshFrames: Boolean
        get() = textures.size == 1 && timestampTexture?.source?.requiresFreshVideoFrames == true

    private val textures = mutableMapOf<Int, VideoTexture>()
    private val surfaceTextures = mutableMapOf<SurfaceTexture, VideoTexture>()
    private var timestampTexture: VideoTexture? = null

    fun get(track: Int): VideoTexture? = textures[track]

    fun frameTimestamp(renderTimestamp: Long, hasVideoTrack: Boolean): Long =
        when {
            textures.isEmpty() -> if (hasVideoTrack) 0L else renderTimestamp
            requiresFreshFrames -> if (timestampTexture?.clock?.isChecked == false) 0L else timestamp
            else -> renderTimestamp
        }

    fun register(
        track: Int,
        video: VideoSource,
    ): VideoTexture {
        unregister(track)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texture =
            SurfaceTexture(ids[0]).apply {
                setDefaultBufferSize(video.videoSize.width, video.videoSize.height)
                setOnFrameAvailableListener(this@VideoTextureRegistry, Handler(checkNotNull(Looper.myLooper())))
            }
        val entry = VideoTexture(ids[0], texture, Surface(texture), video)
        textures[track] = entry
        surfaceTextures[texture] = entry
        timestampTexture = textures.values.firstOrNull()
        video.surface = entry.surface
        return entry
    }

    fun unregister(track: Int) {
        val entry = textures.remove(track) ?: return
        surfaceTextures.remove(entry.texture)
        timestampTexture = textures.values.firstOrNull()
        entry.surface.release()
        entry.texture.setOnFrameAvailableListener(null)
        entry.texture.release()
        GLES20.glDeleteTextures(1, intArrayOf(entry.id), 0)
    }

    override fun onFrameAvailable(surfaceTexture: SurfaceTexture?) {
        try {
            surfaceTexture?.updateTexImage()
            surfaceTextures[surfaceTexture]?.let {
                val timestamp = it.texture.timestamp
                if (it.source.requiresFreshVideoFrames && it.clock.observe(timestamp, System.nanoTime())) {
                    if (it.source.usesMonotonicTimestamps) {
                        Log.w(TAG, "Camera buffers did not qualify within the 1 s monotonic bound; retaining render timestamps for this source session")
                    }
                    it.source.onVideoTimestampFallback()
                }
                it.timestamp = timestamp
            }
        } catch (e: RuntimeException) {
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "", e)
            }
        }
    }

    class VideoTexture(
        val id: Int,
        val texture: SurfaceTexture,
        val surface: Surface,
        val source: VideoSource,
    ) {
        val clock = CaptureTimestampClock(source.usesMonotonicTimestamps && source.requiresFreshVideoFrames)
        @Volatile
        var timestamp: Long = 0L
    }

    private companion object {
        private val TAG = VideoTextureRegistry::class.java.simpleName
    }
}
