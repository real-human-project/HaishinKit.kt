package com.haishinkit.rtmp

import org.junit.Assert.*
import org.junit.Test

class RtmpAdmissionTest {
    @Test
    fun capKeepsRejectingUntilQueueRecoversAndVideoKeyframeArrives() {
        val gate = RtmpAdmission(100)
        gate.open()
        assertFalse(gate.admit(9, false, 0))
        assertTrue(gate.admit(9, true, 0))
        assertTrue(gate.admit(8, false, 99))
        assertFalse(gate.admit(8, false, 100))
        assertFalse(gate.admit(9, true, 25))
        assertFalse(gate.admit(8, false, 24))
        assertFalse(gate.admit(9, false, 24))
        assertTrue(gate.admit(9, true, 24))
        assertTrue(gate.admit(8, false, 24))
        gate.close()
        assertFalse(gate.admit(9, true, 0))
    }
}
