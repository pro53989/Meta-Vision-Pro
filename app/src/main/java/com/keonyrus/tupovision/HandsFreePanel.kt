package com.keonyrus.tupovision

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus

@Composable
internal fun MicChoice(options: CameraOptions, automatic: Boolean = false) {
  val choices = listOf("Phone preferred", "Auto · prefer glasses", "Bluetooth required")
  val key = if (automatic) "handsAutoInput" else "input"
  val default = if (automatic) 0 else 1
  val label = if (automatic) "Automatic standby input" else "Input"
  Choice(label, "Auto tries recognized glasses and can fall back to the phone. Check the active route.",
      choices[options.value(key, default)], choices) { options.set(key, it) }
}

@Composable
internal fun HandsFreePanel(options: CameraOptions, request: suspend (Permission) -> PermissionStatus, initiallyOpen: Boolean) {
  val context = LocalContext.current
  var settings by remember { mutableStateOf(initiallyOpen) }
  var test by remember { mutableStateOf(false) }
  var info by remember { mutableStateOf("") }
  var route by remember { mutableStateOf("") }
  var level by remember { mutableIntStateOf(0) }
  var detected by remember { mutableIntStateOf(0) }
  val tester = remember { SessionMic() }
  fun closeTest() {
    tester.stop()
    test = false
    route = ""
    level = 0
  }
  fun beginTest() {
    test = true
    detected = 0
    info = "Whistle once, pause, then twice quickly."
    tester.start(context.applicationContext, true, options.value("sensitivity",850), false,
        true, options.enabled("personal",true), options.value("gap",420),
        if (options.autoMicStandby) options.value("handsAutoInput") else options.value("input",1),
        route = { route = it }, meter = { level = it },
        trigger = {
          detected++
          info = when (it) {
            WhistleCommand.DOUBLE -> if (options.enabled("handsMicOnly")) "Double · no action" else "Double · photo"
            else -> "Single · video"
          }
        },
        packet = { _, _ -> },
        error = { closeTest(); info = "No microphone. Check access or try Phone preferred." })
  }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { closeTest() }
  DisposableEffect(tester) { onDispose { tester.stop() } }
  var wantTest by remember { mutableStateOf(false) }
  fun launchMode() {
    if (wantTest) beginTest()
    else {
      settings = false
      CameraMode.armHandsFree(options, request)
    }
  }
  val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
    if (result.values.all { it } && result.isNotEmpty()) launchMode()
    else info = "Allow microphone and recording notifications in Android settings to arm."
  }
  fun authorize(testOnly: Boolean) {
    wantTest = testOnly
    val needed = buildList {
      add(Manifest.permission.RECORD_AUDIO)
      if (!testOnly && Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    if (needed.isEmpty()) launchMode() else permissions.launch(needed.toTypedArray())
  }
  if (CameraMode.handsFree) {
    OutlinedButton(onClick = {
      if (CameraMode.pausedForMeta) CameraMode.resumeAfterMeta() else CameraMode.pauseForMeta()
    }, modifier = Modifier.fillMaxWidth()) {
      Text(if (CameraMode.pausedForMeta) "Resume Vanta" else if (CameraMode.recording)
        "Save clip & pause for Meta" else "Pause for Meta capture")
    }
    OutlinedButton(onClick = { CameraMode.stop("Hands-free ended") }, modifier = Modifier.fillMaxWidth()) {
      Text(if (CameraMode.recording) "Save & end hands-free" else "End hands-free")
    }
  } else {
    Button(onClick = { settings = true; info = "" }, modifier = Modifier.fillMaxWidth()) {
      Text("Hands-free  ·  Whistle controls")
    }
  }
  if (settings) {
    AlertDialog(onDismissRequest = { closeTest(); settings = false },
        title = { Text(if (test) "Test whistles" else "Hands-free") },
        text = {
          androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
              Text("1 whistle   Start or stop video", color = Accent)
              if (!options.enabled("handsMicOnly")) Text("2 whistles   Take one photo", color = Accent)
            }
            if (test) {
              item {
                Text(route.ifEmpty { "Opening microphone…" })
                LinearProgressIndicator(progress = { level / 100f }, modifier = Modifier.fillMaxWidth())
                Text("$detected detected · $info")
                Text("Test only. No camera, recording or uploads.")
              }
            } else {
              item {
                OptionSwitch("Mic-only standby", "Starts the glasses camera on a single whistle. Keeps it off between clips.",
                    options.enabled("handsMicOnly")) { options.set("handsMicOnly", if (it) 1 else 0) }
              }
              if (options.enabled("handsMicOnly")) {
                item {
                  OptionSwitch("Listen automatically when Vanta opens",
                      "Keeps the mic listening in the background until you end the session or remove Vanta from Recents.",
                      options.autoMicStandby) { options.set("handsAutoStandby", if (it) 1 else 0) }
                }
                item { Text("Wait for video to start after your first whistle. Whistle again to save the clip and turn the camera off. Videos use silent capture and begin with the first available frame.") }
              } else {
                item { Text("Arm once for this session. With reconnect enabled, Vanta waits for the glasses to return. While ready, the camera and mic are active even with the screen off. End the session from the notification.") }
                item { Text("A right-temple tap can pause or resume an open glasses stream. Press Vanta Record or whistle once to save the buffered footage.") }
                if (!options.enabled("sound")) item { PreRecordChoice(options) }
                item {
                  OptionSwitch("Reconnect while armed", "Wait for the linked glasses to return after a disconnect.",
                      options.enabled("handsReconnect", true)) { options.set("handsReconnect", if (it) 1 else 0) }
                }
              }
              item { MicChoice(options, automatic = options.autoMicStandby) }
              item {
                val levels = listOf(1500,850,400)
                val labels = listOf("Low","Normal","High")
                Choice("Sensitivity", "Start with Normal. Use High for quieter whistles.",
                    labels[levels.indexOf(options.value("sensitivity",850))], labels) {
                  options.set("sensitivity",levels[it])
                }
              }
              if (!options.autoMicStandby) item {
                val times = listOf(5,15,30,60,120)
                Choice("Time limit", "Ends the session and saves any active recording.",
                    "${options.value("handsMinutes",30)} min", times.map { "$it min" }) {
                  options.set("handsMinutes",times[it])
                }
              }
              item {
                OptionSwitch("Tuned whistle", "Optimized for short rising whistles. All detection runs locally.",
                    options.enabled("personal",true)) { options.set("personal",if (it) 1 else 0) }
              }
              item {
                val delays = listOf(300,420,550,700)
                Choice("Double gap", "Single whistle waits briefly for the second.",
                    "${options.value("gap",420)} ms", delays.map { "$it ms" }) { options.set("gap", delays[it]) }
              }
              item {
                OptionSwitch("Vibration", "One pulse ready or video requested, two photo saved, three video ended.",
                    options.enabled("handsVibrate",true)) { options.set("handsVibrate",if (it) 1 else 0) }
              }
              if (!options.enabled("handsMicOnly")) item {
                Text(if (options.enabled("sound")) "Video saves microphone audio." else "Video audio is off. Microphone is for detection only.")
              }
              if (info.isNotBlank()) item { Text(info) }
            }
          }
        },
        confirmButton = {
          if (test) Button(onClick = { closeTest(); info = "" }) { Text("Finish test") }
          else Button(onClick = { authorize(false) }) { Text("Arm") }
        },
        dismissButton = {
          if (!test) Row {
            TextButton(onClick = { settings = false }) { Text("Cancel") }
            TextButton(onClick = { authorize(true) }) { Text("Test mic") }
          }
        })
  }
}
