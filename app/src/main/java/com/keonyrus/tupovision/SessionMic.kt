package com.keonyrus.tupovision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlin.math.abs

/** One phone mic shared by the detector and optional video soundtrack. No raw audio files. */
internal class SessionMic {
  private var task: Job? = null
  private val gate = kotlinx.coroutines.sync.Mutex()
  private var generation = 0
  fun stop() {
    generation++
    task?.cancel()
    task = null
  }

  fun start(context: Context, listen: Boolean, threshold: Int, audio: Boolean,
            meter: (Int) -> Unit, trigger: () -> Unit, packet: (ByteArray, Long) -> Unit, error: () -> Unit) {
    stop()
    if (!listen && !audio) return
    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      error()
      return
    }
    val token = generation
    task = CoroutineScope(Dispatchers.IO).launch {
      gate.lock()
      var mic: AudioRecord? = null
      var encoder: MediaCodec? = null
      try {
        val detector = Whistle(threshold)
        val input = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(8192, AudioRecord.getMinBufferSize(16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2))
        mic = input
        if (audio) {
          encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
          encoder.configure(format(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
          encoder.start()
        }
        input.startRecording()
        check(input.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        val samples = ShortArray(320)
        val info = MediaCodec.BufferInfo()
        var offset = 0
        var n = 0
        while (isActive) {
          val read = input.read(samples, offset, samples.size - offset)
          check(read > 0)
          offset += read
          if (offset < samples.size) continue
          offset = 0
          val timestamp = SystemClock.elapsedRealtimeNanos()/1000 - 20_000
          val fire = listen && detector.feed(samples)
          if (fire || n++ % 8 == 0) {
            val peak = samples.maxOf { abs(it.toInt()) } * 100 / 32768
            withContext(Dispatchers.Main) {
              if (token == generation) {
                meter(peak)
                if (fire) trigger()
              }
            }
          }
          val codec = encoder ?: continue
          val slot = codec.dequeueInputBuffer(5000)
          if (slot >= 0) {
            codec.getInputBuffer(slot)!!.apply {
              clear()
              order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().put(samples)
            }
            codec.queueInputBuffer(slot, 0, 640, timestamp, 0)
          }
          while (isActive) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) break
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
              val bytes = ByteArray(info.size)
              codec.getOutputBuffer(index)!!.get(bytes)
              val pts = info.presentationTimeUs
              withContext(Dispatchers.Main) { if (token == generation) packet(bytes, pts) }
            }
            codec.releaseOutputBuffer(index, false)
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        withContext(Dispatchers.Main) { if (token == generation) error() }
      } finally {
        runCatching { mic?.release() }
        runCatching { encoder?.release() }
        gate.unlock()
      }
    }
  }

  companion object {
    fun format(track: Boolean) = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 16000, 1).apply {
      setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
      setInteger(MediaFormat.KEY_BIT_RATE, 48000)
      // AudioSpecificConfig: AAC-LC, sampling index 8 (16 kHz), mono.
      if (track) setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(byteArrayOf(0x14, 0x08)))
    }
  }
}
