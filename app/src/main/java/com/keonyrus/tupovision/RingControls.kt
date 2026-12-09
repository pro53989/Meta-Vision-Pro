package com.keonyrus.tupovision

import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*

internal enum class RingAction(val label: String) {
  PHOTO("Photo"), VIDEO("Record"), GEMINI("Gemini"), FULL_PHOTO("Full photo · idle"), NONE("Off"),
}

internal class RingControls(private val context: MainActivity) {
  private val prefs = context.getSharedPreferences("ring", Context.MODE_PRIVATE)
  private val scope = CoroutineScope(Dispatchers.Main.immediate)
  private var descriptor = prefs.getString("device", null)
  private var key = prefs.getInt("key", KeyEvent.KEYCODE_UNKNOWN)
  var deviceName by mutableStateOf(prefs.getString("name", null))
    private set
  var learning by mutableStateOf(false)
    private set
  private val choices = listOf(RingAction.PHOTO, RingAction.VIDEO, RingAction.GEMINI)
  var actions by mutableStateOf(choices.mapIndexed { index, default ->
    RingAction.entries.firstOrNull { it.name == prefs.getString("action_$index", null) } ?: default
  })
    private set
  private var pending: Job? = null
  private var down = false
  private var suppressLearnRelease = false

  fun learn() {
    cancel()
    learning = true
  }

  fun cycle(index: Int) {
    val next = RingAction.entries[(actions[index].ordinal + 1) % RingAction.entries.size]
    actions = actions.toMutableList().apply { set(index, next) }
    prefs.edit().putString("action_$index", next.name).apply()
  }

  fun cancel() {
    pending?.cancel()
    pending = null
    down = false
    suppressLearnRelease = false
    learning = false
  }

  fun handle(event: KeyEvent): Boolean {
    val device = event.device ?: return false
    if (learning && device.isExternal && !device.isVirtual && event.action == KeyEvent.ACTION_DOWN) {
      descriptor = device.descriptor
      key = event.keyCode
      deviceName = device.name
      prefs.edit().putString("device", descriptor).putInt("key", key).putString("name", deviceName).apply()
      learning = false
      suppressLearnRelease = true
      return true
    }
    if (device.descriptor != descriptor || event.keyCode != key) return false
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
      down = true
    } else if (event.action == KeyEvent.ACTION_UP) {
      if (suppressLearnRelease) {
        suppressLearnRelease = false
        return true
      }
      if (!down || event.isCanceled) return true
      down = false
      when {
        event.eventTime - event.downTime >= 550 -> {
          pending?.cancel()
          pending = null
          run(actions[2])
        }
        pending != null -> {
          pending?.cancel()
          pending = null
          run(actions[1])
        }
        else -> pending = scope.launch {
          delay(300)
          pending = null
          run(actions[0])
        }
      }
    }
    return true
  }

  private fun run(action: RingAction) {
    when (action) {
      RingAction.PHOTO -> CameraMode.photo(context)
      RingAction.VIDEO -> CameraMode.toggleRecording(context)
      RingAction.GEMINI -> context.startGeminiFromRing()
      RingAction.FULL_PHOTO -> context.fullPhotoFromRing()
      RingAction.NONE -> Unit
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RingSettings(ring: RingControls) {
  TextButton(onClick = ring::learn) {
    Text(if (ring.learning) "Press a ring button" else ring.deviceName?.let { "Ring · $it" } ?: "Bind Bluetooth HID ring")
  }
  FlowRow {
    listOf("Single", "Double", "Hold").forEachIndexed { index, label ->
      TextButton(onClick = { ring.cycle(index) }) { Text("$label · ${ring.actions[index].label}") }
    }
  }
}
