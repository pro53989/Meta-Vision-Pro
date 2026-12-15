package com.keonyrus.tupovision

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meta.wearable.dat.camera.types.VideoQuality

internal class CameraOptions(context: Context) {
  private val prefs = context.getSharedPreferences("camera_options", Context.MODE_PRIVATE)
  private val values = mutableStateMapOf<String, Int>().apply {
    prefs.all.forEach { (key, value) -> if (value is Int) put(key, value) }
  }
  fun value(key: String, default: Int = 0) = values[key] ?: default
  fun set(key: String, value: Int) {
    values[key] = value
    prefs.edit().putInt(key, value).apply()
  }
  fun enabled(key: String, default: Boolean = false) = value(key, if (default) 1 else 0) == 1
  val quality get() = VideoQuality.entries.getOrNull(value("quality", VideoQuality.HIGH.ordinal)) ?: VideoQuality.HIGH
  val fps get() = value("fps", 15)
  val policy get() = CapturePolicy(value("clip"), enabled("repeat"), value("reserve", 512), value("limit"))

}

@Composable
internal fun OptionSwitch(title: String, hint: String, checked: Boolean, change: (Boolean) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title)
      if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall)
    }
    Switch(checked, change)
  }
}

@Composable
internal fun Choice(title: String, hint: String, selected: String, choices: List<String>, change: (Int) -> Unit) {
  var open by remember { mutableStateOf(false) }
  Column {
    Box {
      OutlinedButton(onClick = { open = true }) { Text("$title · $selected ▾") }
      DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        choices.forEachIndexed { i, name ->
          DropdownMenuItem(text = { Text(name) }, onClick = { open = false; change(i) })
        }
      }
    }
    if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall)
  }
}

@Composable
internal fun CameraSettings(options: CameraOptions, ring: RingControls, grade: PreviewGrade) = with(options) {
  var tab by remember { mutableIntStateOf(-1) }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    listOf("Capture", "Monitor", "Remote").forEachIndexed { i, name ->
      TextButton(onClick = { tab = if (tab == i) -1 else i }) {
        Text(name + if (tab == i) " −" else " +")
      }
    }
  }
  @Composable fun toggle(key: String, title: String, help: String, default: Boolean = false) {
    OptionSwitch(title, help, enabled(key, default)) { set(key, if (it) 1 else 0) }
  }
  @Composable fun pick(key: String, title: String, help: String, items: List<Int>, default: Int = 0, format: (Int) -> String) {
    Choice(title, help, format(value(key, default)), items.map(format)) { set(key, items[it]) }
  }
  when (tab) {
    0 -> {
      if (!CameraMode.active) {
        Choice("Video quality", "DAT requests only. Actual dimensions appear after connection.", quality.name,
            VideoQuality.entries.map { it.name }) { set("quality", it) }
        pick("fps", "Frame rate", "Lower rates can reduce bandwidth.", listOf(7, 15, 30), 15) { "$it fps" }
      } else Text("Close preview to change quality and frame rate.")
      if (!CameraMode.recording) {
        pick("clip", "Clip length", "One file runs until Stop or a safety limit.", listOf(0, 15, 30, 60, 180, 300, 600, 1800)) {
          if (it == 0) "One file" else if (it < 60) "$it sec" else "${it / 60} min"
        }
        if (value("clip") > 0) toggle("repeat", "Continuous clips",
            "Start a new file at the next keyframe. Earlier clips stay saved. Off stops after one clip.")
        pick("limit", "Total duration", "Applies across all clips, including startup.", listOf(0, 1, 5, 10, 30, 60, 120)) {
          if (it == 0) "Until stopped" else "$it min"
        }
        pick("reserve", "Free space reserve", "Stop recording before storage fills. No automatic deletion.",
            listOf(128, 256, 512, 1024, 2048, 4096), 512) { "$it MiB" }
      } else Text("Stop recording to change clip limits.")
      pick("delay", "Photo timer", "Applies to preview photos and remote shutter. Tap Cancel to disarm.",
          listOf(0, 2, 3, 5, 10)) { if (it == 0) "Instant" else "$it sec" }
      toggle("awake", "Keep display awake", "While the camera is active. Uses more battery.", true)
      Text("Split starts a new file at the next keyframe. Duration limits still count from the first REC.")
      Text("Keep this screen open. Leaving the app or losing the session ends capture. Use native Meta capture for HDR and audio.")
    }
    1 -> {
      toggle("metrics", "Stream statistics", "Show measured size, frame rate and HEVC bitrate.", true)
      toggle("grid", "Rule of thirds", "Align subjects at grid intersections.")
      toggle("center", "Center marker", "Show the optical frame center.")
      toggle("safe", "Safe area", "Inset a 5% border for cropping.")
      if (!CameraMode.recording) toggle("economy", "Skip video preview", "Release the decoder while recording. Saves decoder memory and disables visual monitoring.")
      if (android.os.Build.VERSION.SDK_INT >= 33)
        toggle("zebra", "Highlight stripes", "Mark bright preview channels at 98% after grading. Display only.")
      PreviewGradeControls(grade)
    }
    2 -> {
      DisposableEffect(ring) { onDispose { ring.cancel() } }
      RingSettings(ring)
    }
    else -> Unit
  }
}
