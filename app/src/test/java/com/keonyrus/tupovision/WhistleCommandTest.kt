package com.keonyrus.tupovision

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class WhistleCommandTest {
  private val detector = Whistle(850, paired = true, tuned = true)
  private val commands = mutableListOf<WhistleCommand>()

  private fun blocks(n: Int, frequency: Int = 0, volume: Int = 3000) {
    repeat(n) {
      val action = detector.command(ShortArray(320) { i ->
        (volume * sin(2 * PI * frequency * i / 16000)).toInt().toShort()
      })
      if (action != WhistleCommand.NONE) commands.add(action)
    }
  }

  @Test fun doubleNeverTriggersVideoFirst() {
    blocks(7,1800)
    blocks(8)
    assertTrue(commands.isEmpty())
    blocks(8,1550)
    blocks(40)
    assertEquals(listOf(WhistleCommand.DOUBLE),commands)
  }

  @Test fun singleThenDoubleThenSingle() {
    blocks(12,1600)
    blocks(40)
    blocks(6,1900)
    blocks(7)
    blocks(7,1550)
    blocks(35)
    blocks(10,1600)
    blocks(40)
    assertEquals(listOf(WhistleCommand.SINGLE, WhistleCommand.DOUBLE, WhistleCommand.SINGLE),commands)
  }

  @Test fun ignoreOffBandMusicClicksAndLongTones() {
    for (hz in listOf(440,950,3500)) { blocks(12,hz); blocks(40) }
    blocks(42,1600)
    blocks(40)
    blocks(2,1500)
    blocks(40)
    blocks(10,1700,150)
    blocks(40)
    assertTrue(commands.isEmpty())
  }

  @Test fun pairNearDeadlineStillWaitsForRelease() {
    blocks(7,1900)
    blocks(20)
    blocks(10,1550)
    blocks(40)
    assertEquals(listOf(WhistleCommand.DOUBLE), commands)
  }
}
