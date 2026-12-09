package com.keonyrus.tupovision

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

internal class HevcOutput {
  private val parameters = mutableMapOf<Int, ByteArray>()
  private var decoder: MediaCodec? = null
  private var synced = false
  private var muxer: MediaMuxer? = null
  private var track = -1
  private var firstUs = 0L
  private var lastUs = -1L

  var destination: File? = null
    private set

  fun arm(file: File) {
    check(destination == null)
    destination = file
  }

  fun frame(data: ByteArray, width: Int, height: Int, timeUs: Long, config: Boolean, surface: Surface?) {
    val starts = mutableListOf<Pair<Int, Int>>()
    var offset = 0
    while (offset + 3 < data.size) {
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
      if (header >= data.size) continue
      val type = (data[header].toInt() ushr 1) and 63
      if (type in 32..34) parameters[type] = data.copyOfRange(begin, starts.getOrNull(index + 1)?.first ?: data.size)
      if (type in 16..21) key = true
    }
    if (config || starts.isEmpty()) return
    fun format(): MediaFormat? {
      if (parameters.size != 3 || width <= 0 || height <= 0) return null
      val csd = ByteArrayOutputStream()
      for (type in 32..34) csd.write(parameters.getValue(type))
      return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(csd.toByteArray()))
      }
    }

    val target = destination
    if (target != null && muxer == null && key) {
      format()?.let { videoFormat ->
        val writer = MediaMuxer(staging(target).absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = writer
        track = writer.addTrack(videoFormat)
        writer.start()
        firstUs = timeUs
      }
    }
    muxer?.let { writer ->
      val pts = maxOf(timeUs - firstUs, lastUs + 1)
      val flags = if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
      writer.writeSampleData(track, ByteBuffer.wrap(data), MediaCodec.BufferInfo().apply {
        set(0, data.size, pts, flags)
      })
      lastUs = pts
    }

    if (surface?.isValid != true) return
    if (decoder == null && key) {
      format()?.let { videoFormat ->
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
        decoder = codec
        codec.configure(videoFormat, surface, null, 0)
        codec.start()
      }
    }
    val codec = decoder ?: return
    val info = MediaCodec.BufferInfo()
    var rendered = codec.dequeueOutputBuffer(info, 0)
    while (rendered >= 0) {
      codec.releaseOutputBuffer(rendered, true)
      rendered = codec.dequeueOutputBuffer(info, 0)
    }
    if (!synced && !key) return
    val slot = codec.dequeueInputBuffer(0)
    if (slot < 0) {
      synced = false
      return
    }
    val buffer = checkNotNull(codec.getInputBuffer(slot))
    buffer.clear()
    if (data.size > buffer.remaining()) {
      releaseDecoder()
      return
    }
    buffer.put(data)
    codec.queueInputBuffer(slot, 0, data.size, timeUs, 0)
    synced = true
  }

  fun releaseDecoder() {
    decoder?.let { runCatching { it.release() } }
    decoder = null
    synced = false
  }

  private fun staging(target: File): File = File(target.parentFile, "${target.name}.partial")

  fun finish(): File? {
    val target = destination ?: return null
    val writer = muxer
    val complete = writer != null && lastUs >= 0 && runCatching { writer.stop() }.isSuccess
    writer?.let { runCatching { it.release() } }
    muxer = null
    destination = null
    lastUs = -1L
    val temporary = staging(target)
    if (complete && temporary.renameTo(target)) return target
    temporary.delete()
    return null
  }
}
