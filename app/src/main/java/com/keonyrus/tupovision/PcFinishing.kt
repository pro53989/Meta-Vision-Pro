package com.keonyrus.tupovision

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File

internal enum class VideoSignal { REC709, HLG, OTHER_HDR, UNKNOWN }

internal fun videoSignal(file: File) = inspectVideo { setDataSource(file.absolutePath) }

internal fun videoSignal(context: Context, uri: Uri) =
    inspectVideo { setDataSource(context, uri, null) }

private fun inspectVideo(open: MediaExtractor.() -> Unit): VideoSignal {
  val extractor = MediaExtractor()
  return try {
    extractor.open()
    val format = (0 until extractor.trackCount).asSequence().map(extractor::getTrackFormat)
        .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        ?: return VideoSignal.UNKNOWN
    when (format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0)) {
      MediaFormat.COLOR_TRANSFER_HLG -> VideoSignal.HLG
      MediaFormat.COLOR_TRANSFER_ST2084 -> VideoSignal.OTHER_HDR
      MediaFormat.COLOR_TRANSFER_SDR_VIDEO ->
        if (format.getInteger(MediaFormat.KEY_COLOR_STANDARD, 0) == MediaFormat.COLOR_STANDARD_BT709 &&
            format.getInteger(MediaFormat.KEY_COLOR_RANGE, 0) == MediaFormat.COLOR_RANGE_LIMITED)
          VideoSignal.REC709 else VideoSignal.UNKNOWN
      else -> VideoSignal.UNKNOWN
    }
  } catch (_: Exception) {
    VideoSignal.UNKNOWN
  } finally {
    extractor.release()
  }
}

internal data class PcPreset(val id: String, val label: String, val description: String)

internal object PcFinishing {
  val topaz = PcPreset("topaz-proteus-4k", "Topaz Proteus · 4K SDR",
      "Clean up compression and upscale Rec.709 stream footage using Topaz Proteus.")
  val studio = PcPreset("studio-4k", "Studio 4K · keep source color",
      "Denoise and upscale to a 3840-pixel long edge. Keeps the aspect ratio, source color and audio.")
  private val seed = PcPreset("seedvr2-4k", "SeedVR2 · 4K SDR",
      "Restore texture using temporal SeedVR2. Compare motion and fine detail with the original.")
  private val twoPass = PcPreset("topaz-seedvr2-4k", "Topaz + SeedVR2 · 4K SDR",
      "Clean up compression in Topaz, then refine the intermediate in SeedVR2. Allow extra processing time.")
  private val general = listOf(
      PcPreset("studio-finish", "Studio Finish · same resolution", "Clean up noise and banding at the original size."),
      PcPreset("studio-sdr", "Studio SDR · Rec.709", "Create an SDR delivery copy. HLG sources are tone-mapped."),
      PcPreset("steady-color", "Steady Color · exposure + WB", "Reduce exposure and color shifts. Works best with steady framing."),
      PcPreset("auto-light", "Auto Low Light", "Analyze the opening scene. Dark clips get an SDR finish."),
      PcPreset("low-light-pro", "Low Light Pro", "Lift shadows, reduce noise and protect highlights in an SDR copy."),
      PcPreset("pro-log", "Prepare for Resolve", "Return the original with a Resolve color setup recipe."),
      PcPreset("cinema-4k", "Cinema 4K", "Create a graded 4K copy at the original aspect ratio."),
  )
  private val cinemaHdr = PcPreset("cinema-hdr", "Cinema HDR · HLG source",
      "Process and deliver a Rec.2100 HLG copy.")

  fun choices(signal: VideoSignal, supported: Set<String>): List<PcPreset> {
    val candidates = when (signal) {
      VideoSignal.REC709 -> listOf(topaz, studio, seed, twoPass) + general
      VideoSignal.HLG -> listOf(studio, cinemaHdr) + general
      VideoSignal.OTHER_HDR -> emptyList()
      VideoSignal.UNKNOWN -> listOf(studio, topaz, seed, twoPass, cinemaHdr) + general
    }
    return candidates.filter { it.id in supported }
  }

  fun recommended(signal: VideoSignal, supported: Set<String>): PcPreset? {
    if (signal == VideoSignal.OTHER_HDR) return null
    if (signal == VideoSignal.REC709 && topaz.id in supported) return topaz
    return studio.takeIf { it.id in supported }
  }

  fun action(preset: PcPreset, signal: VideoSignal) = when {
    preset == topaz -> "Finish with Topaz"
    signal == VideoSignal.HLG -> "Finish in HLG · 4K"
    else -> "Finish on PC · 4K"
  }
}
