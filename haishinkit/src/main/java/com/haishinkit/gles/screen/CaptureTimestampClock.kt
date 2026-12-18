package com.haishinkit.gles.screen

internal class CaptureTimestampClock(requested: Boolean) {
    @Volatile
    var isQualified = false
        private set
    var isChecked = !requested
        private set
    private var observedBuffers = 0
    private var fallbackPending = !requested

    fun observe(timestampNanos: Long, nowNanos: Long): Boolean {
        if (isChecked) {
            if (!fallbackPending) return false
            fallbackPending = false
            return true
        }
        if (timestampNanos > 0L && timestampNanos <= nowNanos &&
            timestampNanos >= nowNanos - MAX_FIRST_BUFFER_DISTANCE_NS
        ) {
            isQualified = true
            isChecked = true
            return false
        }
        observedBuffers++
        if (observedBuffers < MAX_INITIAL_BUFFERS) return false
        isChecked = true
        return true
    }

    companion object {
        const val MAX_INITIAL_BUFFERS = 5
        // One second allows over six times the observed ~150 ms healthy capture-to-callback delay.
        const val MAX_FIRST_BUFFER_DISTANCE_NS = 1_000_000_000L
    }
}
