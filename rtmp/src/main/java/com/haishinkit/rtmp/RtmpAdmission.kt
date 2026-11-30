package com.haishinkit.rtmp

class RtmpAdmission(private val capBytes: Long) {
    var paused: Boolean = false
        private set
    private var connected = false
    private var waitingForKeyframe = true

    @Synchronized
    fun open() {
        connected = true
        paused = false
        waitingForKeyframe = true
    }

    @Synchronized
    fun close() {
        connected = false
    }

    @Synchronized
    fun admit(type: Int, keyframe: Boolean, queueBytes: Long): Boolean {
        if (!connected) return false
        if (queueBytes >= capBytes) {
            paused = true
            waitingForKeyframe = true
        }
        if (paused && queueBytes >= capBytes / 4) return false
        if (waitingForKeyframe) {
            if (type != 9 || !keyframe) return false
            waitingForKeyframe = false
            paused = false
        }
        return true
    }
}
