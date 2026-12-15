package com.keonyrus.tupovision

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import android.view.TextureView
import java.io.DataInputStream
import java.io.File
import kotlinx.coroutines.runBlocking

/** Optional device check. Only consumes generated fixtures staged in app cache. */
class StudioProbe : Instrumentation() {
  private var wifi = false
  override fun onCreate(arguments: Bundle?) {
    super.onCreate(arguments)
    wifi = arguments?.getString("wifi") == "yes"
    start()
  }

  override fun onStart() {
    val report = Bundle()
    try {
      var shaderError: Throwable? = null
      runOnMainSync {
        runCatching {
          val preview = PreviewGrade(CameraOptions(targetContext))
          preview.apply(TextureView(targetContext), true)
        }.onFailure { shaderError = it }
      }
      shaderError?.let { throw it }
      report.putString("shader", "OK")
      val folder = File(targetContext.cacheDir, "studio-probe")
      val target = File(folder, "probe.mp4")
      check(!target.exists())
      val writer = HevcOutput()
      writer.audio = true
      writer.arm(target) { _, _ -> null }
      DataInputStream(File(folder, "synthetic.bin").inputStream().buffered()).use { input ->
        var epoch = 0L
        repeat(input.readInt()) {
          val audio = input.readBoolean()
          val pts = input.readLong()
          val data = ByteArray(input.readInt())
          input.readFully(data)
          if (audio) writer.sound(data, epoch + pts)
          else {
            writer.frame(data, data.size, 320, 240, pts, false, null)
            if (epoch == 0L) epoch = SystemClock.elapsedRealtimeNanos()/1000
          }
        }
      }
      check(writer.finish() == target)
      report.putString("mux", target.mediaDetails())
      val replay = HevcOutput().apply { preRoll = 5 }
      val first = File(folder, "pre.mp4")
      val second = File(folder, "split.mp4")
      check(!first.exists() && !second.exists())
      DataInputStream(File(folder, "synthetic.bin").inputStream().buffered()).use { input ->
        repeat(input.readInt()) {
          val audio = input.readBoolean()
          val pts = input.readLong()
          val data = ByteArray(input.readInt())
          input.readFully(data)
          if (!audio) {
            if (pts == 1_000_000L) replay.arm(first) { _, us -> if (us >= 2_000_000) second else null }
            replay.frame(data, data.size, 320, 240, pts, false, null)
          }
        }
      }
      check(replay.finish() == second)
      report.putString("preroll", first.mediaDetails())
      report.putString("split", second.mediaDetails())
      if (wifi) {
        runBlocking { DirectWifi.send(targetContext, target, "original") {} }
        report.putString("wifi", "OK")
        val hlg = File(folder, "test-hlg.mp4")
        if (hlg.exists()) {
          val copy = runBlocking { DirectWifi.send(targetContext, hlg, "steady-color") {} }
          checkNotNull(copy)
          report.putString("returned", copy.mediaDetails())
          check(copy.parentFile == File(targetContext.filesDir, "enhanced"))
          copy.delete()
        }
      }
      finish(-1,report)
    } catch (e: Throwable) {
      report.putString("failure", e.javaClass.simpleName + " " + e.message?.take(250))
      finish(0,report)
    }
  }
}
