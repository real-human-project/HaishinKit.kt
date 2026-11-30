package com.haishinkit.rtmp

import androidx.core.net.toUri
import junit.framework.TestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RtmpUriTests : TestCase() {
    @Test
    fun main() {
        val uri = RtmpUri("rtmp://localhost/live/live".toUri())
        assertEquals(uri.tcUrl, "rtmp://localhost/live")
        assertEquals(uri.streamName, "live")
    }

    @Test
    fun legQueryBelongsToPublishNameNotConnectionUrl() {
        val leg = "43240192-1a64-49a5-84b1-85d4870fa4cd"
        val uri = RtmpUri("rtmp://localhost/live/key?leg=$leg".toUri())
        assertEquals("key?leg=$leg", uri.streamName)
        assertEquals("rtmp://localhost/live", uri.tcUrl)
    }
}
