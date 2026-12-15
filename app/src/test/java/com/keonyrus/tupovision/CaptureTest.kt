package com.keonyrus.tupovision

import org.junit.Assert.*
import org.junit.Test

class CaptureTest {
  private val policy = CapturePolicy(15, true, 512, 1)
  private val free = 513L * 1048576

  @Test fun continuousClipsWaitForKeyframe() {
    assertFalse(policy.rotate(true, 14_999_999))
    assertFalse(policy.rotate(false, 15_000_000))
    assertTrue(policy.rotate(true, 15_000_001))
    assertNull(policy.stopReason(15_000, 0, free))
    assertNotNull(policy.stopReason(60_000, 0, free))
  }

  @Test fun oneShotOrUnlimited() {
    val one = policy.copy(repeat = false)
    assertFalse(one.rotate(true, 16_000_000))
    assertNotNull(one.stopReason(15_000, 0, free))
    val unlimited = policy.copy(clipSeconds = 0, limitMinutes = 0)
    assertFalse(unlimited.rotate(true, Long.MAX_VALUE))
    assertNull(unlimited.stopReason(Long.MAX_VALUE, 0, free))
  }

  @Test fun safetyStops() {
    assertNull(policy.stopReason(0, 14_999, free))
    assertNotNull(policy.stopReason(0, 15_000, free))
    assertNotNull(policy.stopReason(0, 0, 512L * 1048576))
    assertNotNull(policy.copy(reserveMiB = 4096).stopReason(0, 0, free))
  }

  @Test fun reusedBufferCannotLeakOldKeyframes() {
    val headers = AnnexBHeaders()
    val data = byteArrayOf(0,0,1,2,1,0,0,0,1,38,1)
    assertEquals(true, headers.scan(data, data.size))
    assertEquals(false, headers.scan(data, 5))
    assertNull(headers.scan(data, 2))
  }

  @Test fun parameterSetsRetainOwnBytes() {
    val headers = AnnexBHeaders()
    val data = byteArrayOf(0,0,1,64,1,0,0,1,66,1,0,0,1,68,1)
    headers.scan(data, data.size)
    data.fill(0)
    assertEquals(setOf(32,33,34), headers.parameters.keys)
    assertArrayEquals(byteArrayOf(0,0,1,68,1), headers.parameters[34])
  }

  @Test fun remoteReleaseTiming() {
    assertEquals(Gesture.WAIT, gesture(549, 550, false, true))
    assertEquals(Gesture.HOLD, gesture(550, 550, false, false))
    assertEquals(Gesture.SINGLE, gesture(30, 550, false, false))
    assertEquals(Gesture.DOUBLE, gesture(30, 550, true, true))
    assertEquals(Gesture.HOLD, gesture(600, 550, true, true))
  }
}
