package com.keonyrus.tupovision

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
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
  private val excluded = setOf("sound", "background", "whistle", "sensitivity", "gap", "personal", "input", "handsMinutes", "handsVibrate", "handsReconnect", "handsMicOnly", "handsAutoStandby", "handsAutoInput")
  fun saveProfile(slot: Int) {
    val snapshot = org.json.JSONObject(values.filterKeys { it !in excluded })
    prefs.edit().putString("profile_$slot", snapshot.toString()).apply()
  }
  fun loadProfile(slot: Int): Boolean {
    val saved = prefs.getString("profile_$slot", null) ?: return false
    val snapshot = org.json.JSONObject(saved)
    val edit = prefs.edit()
    values.keys.toList().filterNot { it in excluded }.forEach { values.remove(it); edit.remove(it) }
    for (key in snapshot.keys()) {
      val number = snapshot.getInt(key)
      values[key] = number
      edit.putInt(key, number)
    }
    edit.apply()
    return true
  }
  private val extendedBuffer = context.getSystemService(ActivityManager::class.java).let {
    it != null && !it.isLowRamDevice && it.memoryClass >= 192
  }
  val autoMicStandby get() = enabled("handsMicOnly") && enabled("handsAutoStandby")
  val maxPreRecordSeconds get() = if (extendedBuffer) PRE_RECORD_EXTENDED_SECONDS else PRE_RECORD_STANDARD_SECONDS
  val preRecordSeconds get() = value("buffer").coerceIn(0, maxPreRecordSeconds)
  val quality get() = VideoQuality.entries.getOrNull(value("quality", VideoQuality.HIGH.ordinal)) ?: VideoQuality.HIGH
  val fps get() = value("fps", 30)
  fun maxVideoQuality() {
    set("quality", VideoQuality.HIGH.ordinal)
    set("fps", 30)
  }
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
  val context = androidx.compose.ui.platform.LocalContext.current
  var section by remember { mutableIntStateOf(0) }
  var pending by remember { mutableStateOf<Pair<String, Int>?>(null) }
  var note by remember { mutableStateOf("") }
  val permission = androidx.activity.compose.rememberLauncherForActivityResult(
      androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { allowed ->
    if (allowed) pending?.let { set(it.first, it.second) }
    else note = "Permission unavailable. Enable access in Android app settings."
    pending = null
  }
  fun gated(key: String, value: Int, permissionName: String) {
    note = ""
    if (value == 0 || context.checkSelfPermission(permissionName) == android.content.pm.PackageManager.PERMISSION_GRANTED)
      set(key, value)
    else {
      pending = key to value
      permission.launch(permissionName)
    }
  }
  Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
      .padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
    listOf("Capture", "Monitor", "Remote").forEachIndexed { i, name ->
      TextButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp),
          colors = ButtonDefaults.textButtonColors(contentColor = if (tab == i) Accent else MaterialTheme.colorScheme.onSurface),
          onClick = { tab = if (tab == i) -1 else i }) {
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
      val pages = listOf("Video", "Photo", "Sound", "Profiles")
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        pages.forEachIndexed { i, title ->
          SegmentedButton(selected = section == i, onClick = { section = i },
              shape = SegmentedButtonDefaults.itemShape(i, pages.size)) { Text(title, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
        }
      }
      if (note.isNotEmpty()) Text(note)
      if (section == 0) {
        Text("Vanta Lens saves the HEVC it receives from the glasses. For native HDR and audio, use the glasses capture button and import the original.",
            style = MaterialTheme.typography.bodySmall)
        if (!CameraMode.active && !CameraMode.handsFree) {
          TextButton(onClick = {
            context.packageManager.getLaunchIntentForPackage("com.facebook.stella")?.let { context.startActivity(it) }
          }) { Text("Open Meta AI") }
        }
        if (!CameraMode.active && !CameraMode.handsFree) {
          Choice("Video quality", "Requests the DAT camera stream. Actual resolution and bitrate appear after connection.", quality.name,
              VideoQuality.entries.map { it.name }) { set("quality", it) }
          pick("fps", "Frame rate", "Lower rates can reduce bandwidth.", listOf(7, 15, 30), 30) { "$it fps" }
          if (quality != VideoQuality.HIGH || fps != 30) {
            TextButton(onClick = ::maxVideoQuality) { Text("Use max DAT quality · High / 30 fps") }
          }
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
        if (enabled("sound")) Text("Turn off Record microphone to use pre-record.")
        else if (!CameraMode.active && !CameraMode.handsFree) PreRecordChoice(this@with)
        if (!CameraMode.recording) OptionSwitch("Continue with screen off",
            "Only after REC. A visible notification lets you stop. Disconnecting ends recording.", enabled("background")) {
          if (android.os.Build.VERSION.SDK_INT >= 33) gated("background", if (it) 1 else 0, android.Manifest.permission.POST_NOTIFICATIONS)
          else set("background", if (it) 1 else 0)
        }
        toggle("awake", "Keep display awake", "While the camera is active. Uses more battery.", true)
      } else if (section == 1) {
        pick("burst", "Frames", "Sequential preview photos. Full-resolution stills use a separate session.", listOf(1,3,5,10,30,60)) { "$it" }
        if (value("burst", 1) > 1) pick("interval", "Interval", "Wait after each saved frame.", listOf(0,1,2,5,10,30,60), 1) { if (it==0) "Fastest" else "$it sec" }
        pick("delay", "Photo timer", "Applies to preview photos and remote shutter. Tap Cancel to disarm.",
            listOf(0, 2, 3, 5, 10)) { if (it == 0) "Instant" else "$it sec" }
      } else if (section == 2) {
        if (CameraMode.active) Text("Close preview to change microphone or whistle settings.")
        else {
          MicChoice(options)
          OptionSwitch("Record microphone", "Listen from preview start and save mono AAC with video. Disables pre-record.", enabled("sound")) {
            gated("sound", if (it) 1 else 0, android.Manifest.permission.RECORD_AUDIO)
          }
          if (enabled("sound")) pick("sync", "Audio delay", "Positive values delay audio relative to arriving video.", listOf(-300,-200,-100,0,100,200,300,500)) { "$it ms" }
          val modes = listOf("Off", "Test only", "Video only", "Photo / stop video", "One video · two photo")
          Choice("Preview whistles", "Applies to regular preview. Hands-free uses one for video and two to turn off the camera.",
              modes[value("whistle")], modes) { gated("whistle", it, android.Manifest.permission.RECORD_AUDIO) }
          run {
            val levels = listOf(1500,850,400)
            val names = listOf("Low", "Normal", "High")
            Choice("Sensitivity", "Local detection only. Whistles may be audible in recorded audio.",
                names[levels.indexOf(value("sensitivity",850))], names) { set("sensitivity",levels[it]) }
          }
        }
      } else if (CameraMode.active) Text("Close preview to manage profiles.")
      else {
        Text("Save framing, grade and capture settings. Mic, whistle and background access stay separate.")
        for (slot in 1..3) Row(verticalAlignment = Alignment.CenterVertically) {
          Text("Profile $slot", Modifier.weight(1f))
          TextButton(onClick = {
            if (loadProfile(slot)) {
              grade.reload()
              note = "Loaded profile $slot"
            } else note = "Empty profile"
          }) { Text("Load") }
          TextButton(onClick = { saveProfile(slot); note = "Saved profile $slot" }) { Text("Save") }
        }
      }
    }
    1 -> {
      toggle("metrics", "Stream statistics", "Show measured size, frame rate and HEVC bitrate.", true)
      Text("Viewfinder only · originals keep the camera’s automatic exposure and white balance.",
          style = MaterialTheme.typography.bodySmall)
      toggle("histogram", "Histogram", "Sample preview brightness three times per second.")
      pick("zoom", "Preview zoom", "Magnify the viewfinder only.", listOf(1,2,3,4), 1) { "$it×" }
      if (android.os.Build.VERSION.SDK_INT >= 33) {
        toggle("peaking", "Focus peaking", "Green edges show local contrast. Focus stays automatic.")
        toggle("steady", "Steady color & exposure", "Software preview reference. Hold framing steady, then reset the reference as needed. Use Steady Color on PC for a saved copy.")
        if (enabled("steady")) TextButton(onClick = { grade.resetReference() }) { Text("Reset reference") }
      }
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


@Composable
internal fun PreRecordChoice(options: CameraOptions) {
  val choices = listOf(0, 5, 10, 15, 30, 60, 120, 180, PRE_RECORD_STANDARD_SECONDS, PRE_RECORD_EXTENDED_SECONDS)
      .filter { it <= options.maxPreRecordSeconds }
  fun label(seconds: Int) = when {
    seconds == 0 -> "Off"
    seconds < 60 -> "$seconds sec"
    else -> "${seconds / 60} min"
  }
  val budget = if (options.maxPreRecordSeconds > PRE_RECORD_STANDARD_SECONDS)
    "32 MiB up to 5 min. The 10 min option uses up to 64 MiB." else "Up to 32 MiB in memory."
  Choice("Pre-record", "Keeps recent silent stream footage while the camera is active. $budget Actual time depends on bitrate.",
      label(options.preRecordSeconds), choices.map(::label)) { options.set("buffer", choices[it]) }
}
