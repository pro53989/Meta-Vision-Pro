package com.keonyrus.tupovision

internal enum class Gesture { SINGLE, DOUBLE, HOLD, WAIT }

internal fun gesture(durationMs: Long, threshold: Int, second: Boolean, doubleEnabled: Boolean) = when {
  durationMs >= threshold -> Gesture.HOLD
  second -> Gesture.DOUBLE
  !doubleEnabled -> Gesture.SINGLE
  else -> Gesture.WAIT
}
