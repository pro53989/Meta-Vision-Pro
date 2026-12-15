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
            paired: Boolean, tuned: Boolean, gapMs: Int, source: Int, route: (String) -> Unit,
            meter: (Int) -> Unit, trigger: (WhistleCommand) -> Unit, packet: (ByteArray, Long) -> Unit, error: () -> Unit) {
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
      val manager = context.getSystemService(AudioManager::class.java)
      var requested: AudioDeviceInfo? = null
      var restoreMode = false
      val previousMode = manager.mode
      try {
        val detector = Whistle(threshold, paired, tuned, gapMs)
        val bluetooth = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
        if (source == 1 || source == 2) {
          fun recognized(device: AudioDeviceInfo): Boolean {
            val label = device.productName.toString().lowercase()
            return listOf("rb meta", "ray-ban", "ray ban", "oakley meta").any { label.contains(it) }
          }
          val available = manager.availableCommunicationDevices.filter { it.type in bluetooth }
          val media = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && recognized(it)
          }
          val candidate = available.firstOrNull { headset ->
            recognized(headset) || media.any { headset.address.isNotBlank() && it.address == headset.address }
          } ?: if (source == 2 || (media.size == 1 && available.size == 1))
            available.singleOrNull() else null
          if (candidate != null && previousMode == AudioManager.MODE_NORMAL) {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            restoreMode = true
            if (manager.setCommunicationDevice(candidate)) {
              requested = candidate
              withTimeoutOrNull(2500) {
                while (manager.communicationDevice?.type !in bluetooth) delay(80)
              }
            } else {
              manager.mode = previousMode
              restoreMode = false
            }
          }
          if (source == 2) check(requested != null)
        }
        val audioSource = if (requested != null) MediaRecorder.AudioSource.VOICE_COMMUNICATION
            else MediaRecorder.AudioSource.MIC
        val input = AudioRecord(audioSource, 16000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(8192, AudioRecord.getMinBufferSize(16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2))
        mic = input
        val devices = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val selected = requested
        val preferred = if (selected != null) devices.firstOrNull {
          it.type == selected.type && (it.address == selected.address || devices.count { d -> d.type in bluetooth } == 1)
        } else devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        if (preferred != null) input.preferredDevice = preferred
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
        var lastId = -1
        var checks = 0
        while (isActive) {
          val read = input.read(samples, offset, samples.size - offset)
          check(read > 0)
          offset += read
          if (offset < samples.size) continue
          offset = 0
          val timestamp = SystemClock.elapsedRealtimeNanos()/1000 - 20_000
          if (n % 8 == 0 || source == 2) {
            val device = input.routedDevice
            val onBluetooth = device?.type in bluetooth
            if (source == 2 && !onBluetooth) {
              if (++checks > 150) throw IllegalStateException("Bluetooth input unavailable")
              n++
              continue
            }
            checks = 0
            if (device != null && device.id != lastId) {
              lastId = device.id
              val label = when {
                onBluetooth -> "Bluetooth mic"
                device.type == AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone mic"
                else -> "Input · ${device.productName}"
              }
              withContext(Dispatchers.Main) { if (token == generation) route(label) }
            }
          }
          val fire = if (listen) detector.command(samples) else WhistleCommand.NONE
          if (n++ % 8 == 0 || fire != WhistleCommand.NONE) {
            val peak = samples.maxOf { abs(it.toInt()) } * 100 / 32768
            withContext(Dispatchers.Main) {
              if (token == generation) {
                meter(peak)
                if (fire != WhistleCommand.NONE) trigger(fire)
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
        runCatching {
          if (requested != null && manager.communicationDevice?.id == requested.id) {
            manager.clearCommunicationDevice()
          }
        }
        if (restoreMode) runCatching { manager.mode = AudioManager.MODE_NORMAL }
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
