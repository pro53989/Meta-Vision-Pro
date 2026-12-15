package com.keonyrus.tupovision

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class StudioTest {
  private fun tone(hz: Int, amplitude: Int = 6000) = ShortArray(320) {
    (amplitude * sin(2*PI*hz*it/16000)).toInt().toShort()
  }
  private fun sounds(detector: Whistle, hz: Int, count: Int, amplitude: Int = 6000): Int {
    var events = 0
    repeat(count) { if (detector.feed(tone(hz, amplitude))) events++ }
    repeat(4) { if (detector.feed(ShortArray(320))) events++ }
    return events
  }
  @Test fun shortWhistleAndCooldown() {
    val detector = Whistle()
    assertEquals(1, sounds(detector, 2330, 12))
    assertEquals(0, sounds(detector, 2330, 12))
    repeat(70) { detector.feed(ShortArray(320)) }
    assertEquals(1, sounds(detector, 1800, 8))
  }
  @Test fun rejectClicksHumQuietAndLongTones() {
    for ((hz, length) in listOf(2000 to 2, 440 to 15, 3200 to 50, 0 to 15))
      assertEquals(0, sounds(Whistle(), hz,length))
    assertEquals(0,sounds(Whistle(), 1800, 12, 150))
  }
  @Test fun bufferStartsAtKeyAndRespectsByteBudget() {
    val buffer = RollingFrames(6)
    for (i in 0..5) buffer.add(BufferedFrame(ByteArray(2),i*100000L,i%3==1,1,1),5)
    assertEquals(400000L, buffer.frames.first().pts)
    assertEquals(2,buffer.frames.size)
    buffer.add(BufferedFrame(ByteArray(8),600000,true,1,1),5)
    assertTrue(buffer.frames.isEmpty())
  }
  @Test fun bufferDiscardsOldFormatAndExpiredFrames() {
    val buffer = RollingFrames()
    buffer.add(BufferedFrame(ByteArray(1),0,true,1,1),1)
    buffer.add(BufferedFrame(ByteArray(1),2000000,false,1,1),1)
    assertTrue(buffer.frames.isEmpty())
    buffer.add(BufferedFrame(ByteArray(1),3000000,true,1,1),1)
    buffer.add(BufferedFrame(ByteArray(1),3100000,false,2,1),1)
    assertTrue(buffer.frames.isEmpty())
  }

  @Test fun fiveMinuteBufferRetainsKeyframeAndReportsActualDuration() {
    val buffer = RollingFrames()
    // 30 samples per second, a keyframe every second, approximately 0.5 Mbps.
    repeat(30 * 330) { i ->
      buffer.add(BufferedFrame(ByteArray(2084), i * 1_000_000L / 30, i % 30 == 0, 720, 1280), 300)
    }
    assertTrue(buffer.frames.first().key)
    assertTrue(buffer.durationUs in 299_000_000..300_000_000)
    assertTrue(buffer.size in 18_000_000..PRE_RECORD_MAX_BYTES)
    buffer.clear()
    assertEquals(0L,buffer.durationUs)
    assertEquals(0,buffer.size)
  }
}
