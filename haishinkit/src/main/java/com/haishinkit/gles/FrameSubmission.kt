package com.haishinkit.gles

internal class FrameSubmission {
    private var previousCameraTimestamp = 0L
    private var previousPresentationTimestamp = 0L

    fun timestamp(cameraTimestamp: Long, renderTimestamp: Long, usesMonotonicTimestamps: Boolean): Long {
        val presentationTimestamp = if (usesMonotonicTimestamps) cameraTimestamp else renderTimestamp
        val repeatedFallbackBuffer = !usesMonotonicTimestamps && cameraTimestamp == previousCameraTimestamp
        if (cameraTimestamp <= 0L || repeatedFallbackBuffer || presentationTimestamp <= previousPresentationTimestamp) return 0L
        previousCameraTimestamp = cameraTimestamp
        previousPresentationTimestamp = presentationTimestamp
        return presentationTimestamp
    }

    fun clear() {
        previousCameraTimestamp = 0L
        previousPresentationTimestamp = 0L
    }
}
