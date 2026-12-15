package com.keonyrus.tupovision

import kotlin.math.*

/** 20 ms blocks at 16 kHz. Trigger on release of a short, isolated tonal sound. */
internal class Whistle(private val threshold: Int = 850) {
  private var run = 0
  private var last = 0
  private var quiet = 4
  private var cooldown = 0
  private val bins = DoubleArray(57) { 2 * cos(2 * PI * (it + 22) / 320) }

  fun feed(samples: ShortArray): Boolean {
    require(samples.size == 320)
    if (cooldown > 0) { cooldown--; return false }
    var energy = 0.0
    for (s in samples) energy += s.toDouble() * s
    var winner = -1
    if (energy > threshold.toDouble() * threshold * samples.size) {
      var best = 0.0
      for (bin in bins.indices) {
        var a = 0.0
        var b = 0.0
        val c = bins[bin]
        for (s in samples) {
          val next = s + c * a - b
          b = a
          a = next
        }
        val power = a*a + b*b - c*a*b
        if (power > best) { best = power; winner = bin }
      }
      if (best < energy * samples.size * .185) winner = -1
    }
    if (winner >= 0) {
      if (run > 0 && abs(winner - last) > 7) run = 100
      last = winner
      run++
      quiet = 0
    } else if (++quiet >= 3) {
      val trigger = run in 5..32
      run = 0
      if (trigger) cooldown = 65
      return trigger
    }
    return false
  }
}

internal data class BufferedFrame(val bytes: ByteArray, val pts: Long, val key: Boolean, val width: Int, val height: Int)

internal class RollingFrames(private val cap: Int = 8 * 1024 * 1024) {
  val frames = ArrayDeque<BufferedFrame>()
  private var size = 0
  fun clear() { frames.clear(); size = 0 }
  fun add(packet: BufferedFrame, seconds: Int) {
    if (frames.lastOrNull()?.let { it.width != packet.width || it.height != packet.height || it.pts > packet.pts } == true) clear()
    if (frames.isEmpty() && !packet.key) return
    frames.addLast(packet)
    size += packet.bytes.size
    while (frames.isNotEmpty() && (size > cap || packet.pts - frames.first().pts > seconds * 1_000_000L || !frames.first().key)) {
      size -= frames.removeFirst().bytes.size
    }
  }
}
