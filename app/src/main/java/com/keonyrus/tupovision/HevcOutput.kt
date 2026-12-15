package com.keonyrus.tupovision

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

internal class HevcOutput {
  private val headers = AnnexBHeaders()
  private var decoder: MediaCodec? = null
  private var synced = false
  private var muxer: MediaMuxer? = null
  private var track = -1
  private var firstUs = 0L
  private var lastUs = -1L

  var destination: File? = null
    private set

  var written = 0L
    private set
  private var rotate: ((Boolean, Long) -> File?)? = null

  fun arm(file: File, next: (Boolean, Long) -> File?) {
    check(destination == null)
    rotate = next
    destination = file
  }

  fun frame(data: ByteArray, length: Int, width: Int, height: Int, timeUs: Long, config: Boolean, surface: Surface?) {
    val key = headers.scan(data, length) ?: return
    if (config) return
    fun format(): MediaFormat? {
      if (headers.parameters.size != 3 || width <= 0 || height <= 0) return null
      val csd = ByteArrayOutputStream()
      for (type in 32..34) csd.write(headers.parameters.getValue(type))
      return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(csd.toByteArray()))
      }
    }

    if (muxer != null && key && lastUs >= 0) {
      val next = rotate
      val file = next?.invoke(key, timeUs - firstUs)
      if (file != null) {
        checkNotNull(finish()) { "Could not finalize previous clip" }
        arm(file, next)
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
      writer.writeSampleData(track, ByteBuffer.wrap(data, 0, length), MediaCodec.BufferInfo().apply {
        set(0, length, pts, flags)
      })
      lastUs = pts
      written += length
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
    if (length > buffer.remaining()) {
      releaseDecoder()
      return
    }
    buffer.put(data, 0, length)
    codec.queueInputBuffer(slot, 0, length, timeUs, 0)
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
    written = 0
    rotate = null
    lastUs = -1L
    val temporary = staging(target)
    if (complete && temporary.renameTo(target)) return target
    // A failed finalization may still contain recoverable footage.
    if (temporary.length() == 0L) temporary.delete()
    return null
  }
}
