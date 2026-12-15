package com.keonyrus.tupovision

/** Parse only the valid bytes of the reused input buffer. Null means no Annex B NAL. */
internal class AnnexBHeaders {
  val parameters = mutableMapOf<Int, ByteArray>()

  fun scan(data: ByteArray, length: Int): Boolean? {
    val starts = mutableListOf<Pair<Int, Int>>()
    var offset = 0
    while (offset + 3 < length) {
      val prefix = when {
        data[offset] != 0.toByte() || data[offset + 1] != 0.toByte() -> 0
        data[offset + 2] == 1.toByte() -> 3
        data[offset + 2] == 0.toByte() && data[offset + 3] == 1.toByte() -> 4
        else -> 0
      }
      if (prefix != 0) starts.add(offset to prefix)
      offset += if (prefix == 0) 1 else prefix
    }
    var key = false
    for ((index, start) in starts.withIndex()) {
      val (begin, prefix) = start
      val header = begin + prefix
      if (header >= length) continue
      val type = (data[header].toInt() ushr 1) and 63
      if (type in 32..34) parameters[type] = data.copyOfRange(begin, starts.getOrNull(index + 1)?.first ?: length)
      if (type in 16..21) key = true
    }
    return if (starts.isEmpty()) null else key
  }
}
