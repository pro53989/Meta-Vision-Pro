package com.keonyrus.tupovision

import kotlin.math.*

internal enum class WhistleCommand { NONE, SINGLE, DOUBLE }

/** 20 ms PCM blocks. Keep the first release pending until the second onset window closes. */
internal class Whistle(
    private val threshold: Int = 850,
    private val paired: Boolean = false,
    private val tuned: Boolean = false,
    gapMs: Int = 420,
) {
  private val gap = gapMs.coerceIn(240, 700) / 20
  private val low = if (tuned) 24 else 22
  private val bins = DoubleArray((if (tuned) 44 else 78) - low + 1) {
    2 * cos(2 * PI * (it + low) / 320)
  }
  private var hits = 0
  private var last = -1
  private var silence = 0
  private var cooldown = 0
  private var wait = 0
  private var peak = 0.0
  private var floor = 35.0
  private var blocked = false

  fun feed(samples: ShortArray) = command(samples) != WhistleCommand.NONE

  fun command(samples: ShortArray): WhistleCommand {
    require(samples.size == 320)
    var energy = 0.0
    for (s in samples) energy += s.toDouble() * s
    val level = sqrt(energy / samples.size)
    val minimum = if (tuned) max(110.0, threshold * .25) else threshold.toDouble()
    var winner = -1
    if (level >= max(minimum, floor * 2.1)) {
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
      if (best < energy * samples.size * .175) winner = -1
    }
    if (winner < 0) floor += .04 * (min(level, 1200.0) - floor)
    if (cooldown > 0 || blocked) {
      if (cooldown > 0) cooldown--
      blocked = winner >= 0
      return WhistleCommand.NONE
    }
    if (winner >= 0) {
      if (hits > 0 && abs(winner - last) > 10) hits = 100
      last = winner
      hits = min(100, hits + 1)
      peak = max(peak, level)
      silence = 0
    } else if (hits > 0 && ++silence >= 3) {
      val valid = hits in (if (tuned) 4 else 5)..32 && (!tuned || peak >= threshold * .62)
      hits = 0
      peak = 0.0
      if (valid) {
        if (!paired) {
          cooldown = 65
          return WhistleCommand.SINGLE
        }
        if (wait > 0) {
          wait = 0
          cooldown = 15
          return WhistleCommand.DOUBLE
        }
        wait = gap
        return WhistleCommand.NONE
      }
    }
    if (wait > 0 && hits == 0 && --wait == 0) {
      cooldown = 8
      return WhistleCommand.SINGLE
    }
    return WhistleCommand.NONE
  }
}

internal data class BufferedFrame(val bytes: ByteArray, val pts: Long, val key: Boolean, val width: Int, val height: Int)

internal const val PRE_RECORD_MAX_BYTES = 32 * 1024 * 1024
internal const val PRE_RECORD_EXTENDED_BYTES = 64 * 1024 * 1024
internal const val PRE_RECORD_STANDARD_SECONDS = 300
internal const val PRE_RECORD_EXTENDED_SECONDS = 600

internal class RollingFrames(private val cap: Int = PRE_RECORD_MAX_BYTES) {
  val frames = ArrayDeque<BufferedFrame>()
  var size = 0
    private set
  val durationUs get() = if (frames.size > 1) frames.last().pts - frames.first().pts else 0L
  fun clear() { frames.clear(); size = 0 }
  fun add(packet: BufferedFrame, seconds: Int, budget: Int = cap) {
    if (frames.lastOrNull()?.let { it.width != packet.width || it.height != packet.height || it.pts > packet.pts } == true) clear()
    if (frames.isEmpty() && !packet.key) return
    frames.addLast(packet)
    size += packet.bytes.size
    while (frames.isNotEmpty() && (size > minOf(cap, budget) || packet.pts - frames.first().pts > seconds * 1_000_000L || !frames.first().key)) {
      size -= frames.removeFirst().bytes.size
    }
  }
}
