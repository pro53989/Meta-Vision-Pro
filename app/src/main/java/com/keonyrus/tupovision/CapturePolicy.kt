package com.keonyrus.tupovision

internal data class CapturePolicy(
    val clipSeconds: Int,
    val repeat: Boolean,
    val reserveMiB: Int,
    val limitMinutes: Int,
) {
  fun rotate(key: Boolean, durationUs: Long) =
      repeat && key && clipSeconds > 0 && durationUs >= clipSeconds * 1_000_000L

  fun stopReason(elapsedMs: Long, idleMs: Long, available: Long): String? = when {
    available <= reserveMiB * 1_048_576L -> "Storage reserve reached"
    idleMs >= 15_000 -> "No recordable video for 15 seconds"
    limitMinutes > 0 && elapsedMs >= limitMinutes * 60_000L -> "Session limit reached"
    !repeat && clipSeconds > 0 && elapsedMs >= clipSeconds * 1000L -> "Clip complete"
    else -> null
  }
}
