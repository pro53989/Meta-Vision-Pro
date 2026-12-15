package com.keonyrus.tupovision

import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*

internal enum class RingAction(val label: String) {
  PHOTO("Photo"), VIDEO("Toggle recording"), GEMINI("Gemini"), FULL_PHOTO("Full photo · idle"),
  START("Start recording"), STOP("Stop recording"), MARK("Bookmark"), SPLIT("New clip"), CANCEL("Cancel timer"), CLOSE("Close preview"), NONE("Off"),
  OPEN("Open preview"),
}

internal class RingControls(private val context: MainActivity) {
  private val prefs = context.getSharedPreferences("ring", Context.MODE_PRIVATE)
  private val scope = CoroutineScope(Dispatchers.Main.immediate)
  val options = CameraOptions(context)
  private val defaults = listOf(RingAction.PHOTO, RingAction.VIDEO, RingAction.GEMINI)
  inner class Binding(index: Int) {
    // Slot one retains the existing single-button settings.
    private val prefix = if (index == 0) "" else "slot${index}_"
    private var descriptor = prefs.getString(prefix + "device", null)
    private var key = prefs.getInt(prefix + "key", KeyEvent.KEYCODE_UNKNOWN)
    var name by mutableStateOf(prefs.getString(prefix + "name", null))
      private set
    val label get() = name?.let { "$it · ${KeyEvent.keyCodeToString(key).removePrefix("KEYCODE_")}" }
    var actions by mutableStateOf(defaults.mapIndexed { i, fallback ->
      RingAction.entries.firstOrNull { it.name == prefs.getString(prefix + "action_$i", null) } ?: fallback
    })
      private set
    private var pending: Job? = null
    private var down = false
    private var second = false

    fun matches(device: InputDevice, code: Int) = descriptor == device.descriptor && key == code

    fun bind(device: InputDevice?) {
      cancelPress()
      name = device?.name
      descriptor = device?.descriptor
      prefs.edit().putString(prefix + "name", name).putString(prefix + "device", descriptor)
          .putInt(prefix + "key", key).apply()
    }

    fun learnKey(device: InputDevice, code: Int) {
      key = code
      bind(device)
    }

    fun assign(index: Int, action: RingAction) {
      cancelPress()
      actions = actions.toMutableList().apply { set(index, action) }
      prefs.edit().putString(prefix + "action_$index", action.name).apply()
    }

    fun cancelPress() {
      pending?.cancel()
      pending = null
      down = false
      second = false
    }

    fun handle(event: KeyEvent) {
      if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
        second = pending != null
        pending?.cancel()
        pending = null
        down = true
      } else if (event.action == KeyEvent.ACTION_UP) {
        if (!down || event.isCanceled) return cancelPress()
        down = false
        when (gesture(event.eventTime - event.downTime, options.value("hold", 550), second, actions[1] != RingAction.NONE)) {
          Gesture.HOLD -> run(actions[2])
          Gesture.DOUBLE -> run(actions[1])
          Gesture.SINGLE -> run(actions[0])
          Gesture.WAIT -> pending = scope.launch {
            delay(options.value("double", 300).toLong())
            pending = null
            run(actions[0])
          }
        }
      }
    }
  }

  val slots = List(6) { Binding(it) }
  var learning by mutableStateOf<Binding?>(null)
    private set
  var feedback by mutableStateOf("")
    private set

  fun learn(slot: Binding) {
    val previous = learning
    cancel()
    if (previous != slot) learning = slot
    feedback = ""
  }

  fun cancel() {
    slots.forEach { it.cancelPress() }
    learning = null
  }

  fun handle(event: KeyEvent): Boolean {
    if (!options.enabled("remote", true)) return false
    val device = event.device ?: return false
    if (!device.isExternal || device.isVirtual || event.keyCode == KeyEvent.KEYCODE_UNKNOWN) return false
    val existing = slots.firstOrNull { it.matches(device, event.keyCode) }
    learning?.let { slot ->
      if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
        if (existing != null && existing != slot) feedback = "Already assigned to button ${slots.indexOf(existing) + 1}"
        else {
          slot.learnKey(device, event.keyCode)
          feedback = "Bound ${slot.label}"
        }
        learning = null
      }
      return true
    }
    existing ?: return false
    existing.handle(event)
    return true
  }

  private fun run(action: RingAction) {
    if (options.enabled("testRemote")) {
      feedback = "Test · ${action.label}"
      return
    }
    feedback = when {
      action == RingAction.GEMINI && CameraMode.recording -> "Stop recording before starting Gemini"
      action == RingAction.FULL_PHOTO && CameraMode.active -> "Close preview for a full photo"
      action in listOf(RingAction.START, RingAction.VIDEO, RingAction.PHOTO) &&
          !CameraMode.streaming && !CameraMode.recording -> "Open preview first"
      else -> action.label
    }
    when (action) {
      RingAction.PHOTO -> CameraMode.photo(context)
      RingAction.VIDEO -> CameraMode.toggleRecording(context)
      RingAction.START -> if (!CameraMode.recording) CameraMode.toggleRecording(context)
      RingAction.STOP -> if (CameraMode.recording) CameraMode.toggleRecording(context)
      RingAction.MARK -> CameraMode.mark()
      RingAction.SPLIT -> CameraMode.splitClip()
      RingAction.CANCEL -> CameraMode.cancelTimer()
      RingAction.CLOSE -> CameraMode.stop()
      RingAction.OPEN -> context.previewFromRing()
      RingAction.GEMINI -> if (!CameraMode.recording) context.startGeminiFromRing()
      RingAction.FULL_PHOTO -> context.fullPhotoFromRing()
      RingAction.NONE -> Unit
    }
  }
}

@Composable
internal fun RingSettings(ring: RingControls) {
  val options = ring.options
  OptionSwitch("Remote controls", "Pair in Android first. Supports external key events delivered to this camera, including compatible Bluetooth HID shutter buttons.", options.enabled("remote", true)) {
    ring.cancel()
    options.set("remote", if (it) 1 else 0)
  }
  if (!options.enabled("remote", true)) return
  OptionSwitch("Test without capturing", "Show the assigned action here without running it.", options.enabled("testRemote")) {
    ring.cancel()
    options.set("testRemote", if (it) 1 else 0)
  }
  Text("Assign Open preview to start the stream from the camera screen. Full photo needs idle glasses. Hold triggers on release. Set Double to Off for faster single presses.")
  var index by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
  val labels = ring.slots.mapIndexed { i, slot -> "Button ${i+1} · ${slot.label ?: "Unassigned"}" }
  Choice("Edit", "Save up to six buttons across paired remotes.", labels[index], labels) {
    ring.cancel()
    index = it
  }
  val slot = ring.slots[index]
  Row {
    TextButton(onClick = { ring.learn(slot) }) {
      Text(if (ring.learning != null) "Press remote key · Cancel" else "Learn button")
    }
    if (slot.name != null) TextButton(onClick = { ring.cancel(); slot.bind(null) }) { Text("Forget") }
  }
  if (ring.feedback.isNotEmpty()) Text(ring.feedback)
  listOf("Single", "Double", "Hold").forEachIndexed { i, label ->
    Choice(label, "", slot.actions[i].label, RingAction.entries.map { it.label }) {
      slot.assign(i, RingAction.entries[it])
    }
  }
  val taps = listOf(180, 250, 300, 400, 500)
  val holds = listOf(400, 550, 750, 1000, 1500)
  Choice("Double", "Maximum gap between taps.", "${options.value("double", 300)} ms", taps.map { "$it ms" }) {
    options.set("double", taps[it])
  }
  Choice("Hold", "Minimum press duration.", "${options.value("hold", 550)} ms", holds.map { "$it ms" }) {
    options.set("hold", holds[it])
  }
}
