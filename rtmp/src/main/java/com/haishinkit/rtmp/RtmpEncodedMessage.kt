package com.haishinkit.rtmp

class RtmpEncodedMessage(
    val type: Int,
    val body: ByteArray,
    val timestampDelta: Int,
    val presentationTimeUs: Long,
    val keyframe: Boolean,
) {
    val configuration: Boolean get() = body.size > 1 && body[1].toInt() == 0
}
