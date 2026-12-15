package com.keonyrus.tupovision

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Canvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.photo.types.PhotoQuality
import com.meta.wearable.dat.camera.photo.types.PhotoResolution
import com.meta.wearable.dat.camera.photo.types.PhotoState
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal object CameraMode {
  lateinit var app: android.app.Application
  private val mic = SessionMic()
  private var previewOptions: CameraOptions? = null
  var micActive by mutableStateOf(false)
    private set
  var micLevel by mutableIntStateOf(0)
    private set
  var micLabel by mutableStateOf("")
    private set
  var handsFree by mutableStateOf(false)
    private set
  var handsMicOnly by mutableStateOf(false)
    private set
  var handsUntilStopped = false
    private set
  val micStandbyReady get() = handsFree && handsMicOnly && !pausedForMeta && !active &&
      micActive && inputRoute.isNotBlank() && RecordingService.active
  var inputRoute by mutableStateOf("")
    private set
  private var timeout: Job? = null
  private var lastConnectAttempt = 0L
  private var micRetryAfter = 0L
  var pausedForMeta by mutableStateOf(false)
    private set
  var streamPaused by mutableStateOf(false)
    private set
  private var everReady = false
  private var reconnectAttempts = 0
  var bufferLine by mutableStateOf("")
    private set
  private var lastVideoAt = 0L
  private var armedAt = 0L
  private var controlsReady by mutableStateOf(false)
  private var enabledAt = 0L
  val handsReady get() = handsFree && controlsReady && RecordingService.active && streaming
  var hidden = false

  fun armHandsFree(options: CameraOptions, request: suspend (Permission) -> PermissionStatus, consent: Boolean = false) {
    if (active || handsFree || hidden) return
    if (Engine.state.value.running) {
      status = "Stop the assistant conversation before arming"
      return
    }
    if (Engine.state.value.standby) {
      status = "Turn off assistant standby before starting hands-free capture"
      return
    }
    previewOptions = options
    handsFree = true
    handsMicOnly = options.enabled("handsMicOnly")
    handsUntilStopped = options.autoMicStandby
    pausedForMeta = false
    controlsReady = false
    armedAt = SystemClock.elapsedRealtime()
    lastVideoAt = 0L
    lastConnectAttempt = 0L
    micRetryAfter = 0L
    everReady = false
    reconnectAttempts = 0
    status = if (handsMicOnly) "Opening standby microphone" else "Waiting for linked glasses"
    RecordingService.begin(app)
    if (!handsFree) return
    val minutes = options.value("handsMinutes", 30)
    timeout = scope.launch {
      while (isActive && handsFree) {
        val now = SystemClock.elapsedRealtime()
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        val reason = when {
          !handsUntilStopped && now - armedAt >= minutes * 60_000L -> "Hands-free timer ended"
          !manager.areNotificationsEnabled() || manager.getNotificationChannel("video")?.importance == 0 -> "Notifications disabled"
          now - armedAt > 5_000 && !RecordingService.active -> "Hands-free service stopped"
          app.getSystemService(android.os.PowerManager::class.java).currentThermalStatus >=
              android.os.PowerManager.THERMAL_STATUS_SEVERE -> "Hands-free stopped · phone hot"
          else -> null
        }
        if (reason != null) { stop(reason); break }
        val linked = Engine.state.value.hasActiveDevice
        val cameraTimedOut = !streamPaused && lastVideoAt > 0 && now - lastVideoAt > 20_000
        if (active && !awaitingConsent && (!linked || cameraTimedOut)) {
          interrupted(if (linked) "Glasses stream stalled" else "Glasses disconnected")
        }
        if (handsFree && handsMicOnly && !pausedForMeta && RecordingService.active &&
            !micActive && now >= micRetryAfter) {
          val input = if (handsUntilStopped) options.value("handsAutoInput") else options.value("input", 1)
          if (handsUntilStopped && input == 2 && !linked) {
            status = "Waiting for glasses Bluetooth mic"
            micRetryAfter = now + 5_000
            RecordingService.refresh()
          } else startStandbyMic(options, input)
        }
        if (handsFree && !handsMicOnly && !pausedForMeta && !active && linked &&
            RecordingService.active && now - lastConnectAttempt >= 3_000) {
          lastConnectAttempt = now
          if (everReady) reconnectAttempts++
          lastVideoAt = 0L
          start(options.quality, options.fps, if (consent && !hidden && now - armedAt < 10_000)
            request else { _ -> PermissionStatus.Denied }, promptForConsent = consent && !hidden && now - armedAt < 10_000)
        }
        delay(750)
      }
    }
  }

  private fun interrupted(message: String) {
    if (handsMicOnly && RecordingService.active) {
      closeCamera(message, keepMic = true)
      RecordingService.refresh()
      return
    }
    if (!handsFree || previewOptions?.enabled("handsReconnect", true) != true || !RecordingService.active) {
      stop(message)
      return
    }
    // A restarted stream is a new take. Close any current file and discard its pre-record cache.
    if (reconnectAttempts >= 5) {
      stop("$message · reconnect attempts exhausted")
      return
    }
    lastConnectAttempt = SystemClock.elapsedRealtime() + if (reconnectAttempts == 0) 0L else 3_000L
    Log.i("MvpCamera", "Hands-free waiting to reconnect")
    closeCamera("$message · waiting to reconnect")
    RecordingService.refresh()
  }

  private fun streamFailure(message: String) {
    val permanent = listOf("permission", "access denied", "registration", "unregistered",
        "incompatible", "upgrade", "update required", "need an update").any { message.contains(it, ignoreCase = true) }
    if (handsFree && (handsMicOnly || everReady) && !permanent) interrupted(message)
    else stop(message)
  }

  private fun startStandbyMic(options: CameraOptions, input: Int) {
    micActive = true
    micLabel = "Opening standby microphone"
    mic.start(app, listen = true, threshold = options.value("sensitivity", 850), audio = false,
        paired = true, tuned = options.enabled("personal", true), gapMs = options.value("gap", 420),
        source = input,
        route = {
          inputRoute = it
          if (!active) {
            micLabel = "Mic-only · camera idle"
            status = "Waiting for a whistle"
            RecordingService.refresh()
          }
        },
        meter = { if (!hidden) micLevel = it },
        trigger = {
          when (it) {
            WhistleCommand.SINGLE -> handsAction("video")
            WhistleCommand.DOUBLE -> turnCameraOffFromWhistle()
            WhistleCommand.NONE -> Unit
          }
        },
        packet = { _, _ -> },
        error = {
          if (handsUntilStopped) {
            closeCamera("Microphone unavailable · retrying")
            micRetryAfter = SystemClock.elapsedRealtime() + 5_000
            RecordingService.refresh()
          } else stop("Standby microphone unavailable")
        })
  }

  private fun feedback(pulses: Int) {
    if (!handsFree || previewOptions?.enabled("handsVibrate", true) != true) return
    runCatching {
      val timings = LongArray(pulses*2) { if (it == 0) 0 else if (it % 2 == 0) 100 else 65 }
      app.getSystemService(android.os.VibratorManager::class.java).defaultVibrator.vibrate(
          android.os.VibrationEffect.createWaveform(timings, -1))
    }
  }

  fun pauseForMeta() {
    if (!handsFree || pausedForMeta || awaitingConsent) return
    pausedForMeta = true
    closeCamera("Vanta paused · use the capture button on the glasses")
    RecordingService.refresh()
  }

  fun resumeAfterMeta() {
    if (!handsFree || !pausedForMeta) return
    pausedForMeta = false
    lastConnectAttempt = 0L
    reconnectAttempts = 0
    status = if (handsMicOnly) "Opening standby microphone" else "Waiting for linked glasses"
    RecordingService.refresh()
  }

  private fun turnCameraOffFromWhistle() {
    if (!handsFree || !active || pausedForMeta || !RecordingService.active) return
    // Keep the listener if it is already in mic-only mode. Release any recording audio encoder.
    val keepMic = handsMicOnly
    handsMicOnly = true
    closeCamera("Camera off · whistle once to record", keepMic = keepMic)
    feedback(3)
    RecordingService.refresh()
  }

  fun handsAction(action: String) {
    if (handsMicOnly && action == "video") {
      if (recording) {
        endRecording("Stopped")
      } else if (micStandbyReady) {
        if (!Engine.state.value.hasActiveDevice) {
          status = "Glasses unavailable · whistle again when connected"
          RecordingService.refresh()
          return
        }
        val options = previewOptions ?: return
        lastVideoAt = 0L
        start(options.quality, options.fps, { PermissionStatus.Denied })
        micLabel = "Starting camera"
        RecordingService.refresh()
      }
      return
    }
    if (!handsReady) return
    when (action) {
      "photo" -> photo(app, single = true)
      "video" -> toggleRecording(app)
      "mark" -> mark()
    }
  }
  private var background = false
  private var kbps = 0L
  private var whistleMode = 0
  var lastMark by mutableStateOf("")
    private set
  var burstRemaining by mutableIntStateOf(0)
    private set

  fun visibleAgain() {
    hidden = false
    if (!handsFree && recording && !micActive && whistleMode != 0 && !output.audio) configureInput()
  }

  fun backgroundDenied() {
    if (handsFree) { stop("Enable recording notifications and microphone access first"); return }
    background = false
    status = "Keep camera open · background service unavailable"
    if (hidden) stop(status)
  }

  fun mark() {
    val file = output.destination ?: return
    if (output.written <= 0) return
    val prefs = app.getSharedPreferences("bookmarks", 0)
    val ms = output.positionMs
    val stamps = prefs.getStringSet(file.name, emptySet()).orEmpty() + ms.toString()
    prefs.edit().putStringSet(file.name, stamps).apply()
    lastMark = "★ %d:%02d · %d".format(ms/60000, ms/1000%60, stamps.size)
  }

  fun prepare(options: CameraOptions) {
    previewOptions = options
    if (active && streaming && !recording && !handsFree) configureInput()
  }

  private fun configureInput() {
    val options = previewOptions ?: return
    whistleMode = if (handsFree) 4 else options.value("whistle")
    if (!recording) output.audio = options.enabled("sound")
    output.syncMs = options.value("sync")
    output.preRoll = if (output.audio) 0 else options.preRecordSeconds
    micActive = whistleMode != 0 || output.audio
    micLabel = when {
      !micActive -> ""
      handsFree -> "Hands-free · waiting for stream"
      whistleMode == 1 -> "Whistle test · listening"
      whistleMode > 1 -> "Whistle control on"
      else -> "Phone mic"
    }
    mic.start(app, whistleMode != 0, options.value("sensitivity", 850), output.audio,
      paired = whistleMode == 1 || whistleMode == 4,
      tuned = options.enabled("personal", true), gapMs = options.value("gap", 420),
      source = options.value("input", 1),
      route = { inputRoute = it },
      meter = { micLevel = it },
      trigger = { command ->
        if (streaming && (!hidden || handsReady) && SystemClock.elapsedRealtime() - enabledAt > 500) {
          val double = command == WhistleCommand.DOUBLE
          when (whistleMode) {
            1 -> micLabel = if (double) "Test · double → photo" else "Test · single → video"
            2 -> toggleRecording(app)
            3 -> if (recording) toggleRecording(app) else photo(app)
            4 -> if (!handsFree || handsReady) {
              if (double) {
                if (handsFree) turnCameraOffFromWhistle() else photo(app, single = true)
              } else toggleRecording(app)
            }
          }
        }
      },
      packet = { data, pts -> output.sound(data, pts) },
      error = {
        micActive = false
        output.audio = false
        micLabel = "Mic unavailable · video only"
        if (handsFree) {
          streamFailure("Mic unavailable")
        }

      })
  }

  var active by mutableStateOf(false)
    private set
  var streaming by mutableStateOf(false)
    private set
  var recording by mutableStateOf(false)
    private set
  var status by mutableStateOf("Ready")
    private set
  var metrics by mutableStateOf("")
    private set
  var aspect by mutableFloatStateOf(9f / 16f)
    private set
  var needsConsent by mutableStateOf(false)
    private set
  private var awaitingConsent = false
  private var pendingFullPhoto = false
  private var resumeHands = false
  var libraryRevision by mutableIntStateOf(0)
    private set
  private var shooting by mutableStateOf(false)
  private var session: DeviceSession? = null
  private var stream: com.meta.wearable.dat.camera.Stream? = null
  private var job: Job? = null
  private var output = HevcOutput()
  private var surface: Surface? = null
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  fun start(
      quality: VideoQuality,
      fps: Int,
      request: suspend (Permission) -> PermissionStatus,
      fullPhotoContext: Context? = null,
      promptForConsent: Boolean = false,
  ) {
    if (active || (handsFree && fullPhotoContext != null) || Engine.state.value.running) return
    active = true
    resumeHands = false
    needsConsent = false
    pendingFullPhoto = fullPhotoContext != null
    status = "Checking camera access"
    metrics = ""
    aspect = 9f / 16f
    job = scope.launch {
      try {
        val permission = Wearables.checkPermissionStatus(Permission.CAMERA).fold(
            onSuccess = { it },
            onFailure = { error, _ ->
              Log.i("MvpCamera", "Camera permission check failed: ${error.description}")
              stop("Could not verify camera access · ${error.description}")
              null
            },
        ) ?: return@launch
        if (permission != PermissionStatus.Granted) {
          if (!promptForConsent) {
            resumeHands = handsFree
            stop("Meta AI reports camera access is unavailable")
            needsConsent = true
            return@launch
          }
          awaitingConsent = true
          val granted = try { request(Permission.CAMERA) } finally { awaitingConsent = false }
          if (!active) return@launch
          if (handsFree) armedAt = SystemClock.elapsedRealtime()
          if (granted != PermissionStatus.Granted) {
            stop("Meta AI did not grant camera access")
            needsConsent = true
            return@launch
          }
        }
        val created = Wearables.createSession(AutoDeviceSelector()).fold(
            onSuccess = { it },
            onFailure = { error, _ -> stop(error.description); null },
        ) ?: return@launch
        session = created
        coroutineScope {
          launch(start = CoroutineStart.UNDISPATCHED) {
            created.errors.collect {
              streamFailure(it.description)
            }
          }
          launch(start = CoroutineStart.UNDISPATCHED) {
            var started = false
            created.state.collect { state ->
              when (state) {
                DeviceSessionState.STARTED -> {
                  if (!started) {
                    started = true
                    if (fullPhotoContext == null) openStream(created, quality, fps)
                    else captureFullPhoto(created, fullPhotoContext, quality, fps)
                  }
                }
                DeviceSessionState.STOPPED -> if (started) interrupted("Glasses ended the session")
                else -> Unit
              }
            }
          }
          status = "Connecting to glasses"
          Log.i("MvpCamera", "Starting camera session, devMode=${Wearables.isDevMode}")
          created.start()
          delay(20_000)
          if (fullPhotoContext == null && !startedStreaming()) interrupted("No camera frames received")
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        streamFailure(e.message ?: "Camera failed")
      }
    }
  }

  private suspend fun captureFullPhoto(created: DeviceSession, context: Context, quality: VideoQuality, fps: Int) = coroutineScope {
    val camera = created.addCamera(StreamConfiguration(videoQuality = quality, frameRate = fps)).fold(
        onSuccess = { it }, onFailure = { error, _ -> stop(error.description); null },
    ) ?: return@coroutineScope
    val photo = camera.photo
    try {
      val capture = async(start = CoroutineStart.UNDISPATCHED) { photo.photoStream.first() }
      launch(start = CoroutineStart.UNDISPATCHED) { photo.errors.collect { stop(it.description) } }
      launch(start = CoroutineStart.UNDISPATCHED) { photo.transferProgressStream.collect { status = "Transferring full-resolution photo" } }
      withTimeout(15_000) { photo.state.first { it == PhotoState.STARTED } }
      status = "Capturing full-resolution photo"
      photo.capturePhoto(PhotoResolution.FULL, PhotoQuality.HIGH)
      val data = withTimeout(90_000) { capture.await() }
      val saved = withContext(Dispatchers.IO) {
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(data.imageData, 0, data.imageData.size, options)
        val extension = when (options.outMimeType) {
          "image/heif", "image/heic" -> "heic"
          "image/jpeg" -> "jpg"
          "image/png" -> "png"
          else -> error("The glasses returned an unrecognized photo format")
        }
        mediaFile(context, extension).also { file -> stageOriginal(file) { it.writeBytes(data.imageData) } } to
            "${options.outWidth} × ${options.outHeight}"
      }
      libraryRevision++
      Log.i("MvpCamera", "Full photo ${saved.second}")
      stop("Saved full photo · ${saved.second}")
    } catch (e: TimeoutCancellationException) {
      stop("Full-resolution photo timed out")
    } finally {
      photo.stop()
    }
  }

  var importProgress by mutableStateOf("")
    private set
  var importResult by mutableStateOf("")
    private set

  fun recoverClips() {
    val started = System.currentTimeMillis()
    scope.launch {
      val recovered = withContext(Dispatchers.IO) { NativeMedia.recover(app, started) }
      if (recovered > 0) {
        libraryRevision++
        if (!active) status = "Recovered $recovered completed clips"
      }
    }
  }

  fun syncFolder() {
    val tree = NativeMedia.folder(app) ?: return
    if (active || importProgress.isNotEmpty()) return
    scope.launch {
      importProgress = "Checking folder…"
      val batch = try {
        withContext(Dispatchers.IO) { NativeMedia.scan(app, tree) }
      } catch (_: Exception) {
        status = "Folder unavailable · choose it again"
        emptyList()
      } finally { importProgress = "" }
      if (batch.isNotEmpty() && !active && NativeMedia.folder(app) == tree)
        importNative(app, batch.map { it.first }, batch.toMap(), tree)
    }
  }

  fun importNative(context: Context, uris: List<android.net.Uri>,
      ids: Map<android.net.Uri, String> = emptyMap(), tree: android.net.Uri? = null) {
    if (importProgress.isNotEmpty()) return
    scope.launch {
      var saved = 0
      var skipped = 0
      var failures = 0
      importResult = ""
      try {
        for ((index, uri) in uris.withIndex()) {
          if (tree != null && (NativeMedia.folder(context) != tree || active)) break
          importProgress = "Importing ${index + 1} of ${uris.size}"
          try {
            if (withContext(Dispatchers.IO) { NativeMedia.import(context, uri) } != null) saved++ else skipped++
            ids[uri]?.let { NativeMedia.seen(context, it) }
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            failures++
          }
        }
        importResult = listOfNotNull(
            "Imported $saved",
            if (skipped > 0) "$skipped already saved" else null,
            if (failures > 0) "$failures could not be imported" else null,
        ).joinToString(" · ")
        status = importResult
      } finally {
        importProgress = ""
        libraryRevision++
      }
    }
  }

  fun requestConsent(context: Context, quality: VideoQuality, fps: Int, request: suspend (Permission) -> PermissionStatus) {
    if (!needsConsent || awaitingConsent) return
    val options = previewOptions
    if (resumeHands && options?.enabled("handsMicOnly") == true) {
      awaitingConsent = true
      scope.launch {
        val granted = try { request(Permission.CAMERA) } finally { awaitingConsent = false }
        if (granted == PermissionStatus.Granted) {
          needsConsent = false
          if (!hidden) armHandsFree(options, request)
          else status = "Camera access granted · arm Hands-free"
        } else status = "Open Meta AI camera consent before recording"
      }
      return
    }
    if (resumeHands) return armHandsFree(previewOptions ?: return, request, true)
    start(quality, fps, request, fullPhotoContext = if (pendingFullPhoto) context.applicationContext else null, promptForConsent = true)
  }

  private fun startedStreaming(): Boolean = metrics.isNotEmpty()

  private suspend fun openStream(created: DeviceSession, quality: VideoQuality, fps: Int) = coroutineScope {
    val video = created.addCamera(StreamConfiguration(videoQuality = quality, frameRate = fps, compressVideo = true))
        .fold(onSuccess = { it.stream }, onFailure = { error, _ -> streamFailure(error.description); null })
        ?: return@coroutineScope
    stream = video
    if (handsFree && !RecordingService.active) {
      stop("Hands-free service unavailable")
      return@coroutineScope
    }
    if (!handsMicOnly) configureInput()
    launch(start = CoroutineStart.UNDISPATCHED) {
      video.errorStream.collect { status = it.description }
    }
    launch(start = CoroutineStart.UNDISPATCHED) {
      var started = false
      video.state.collect { state ->
        streaming = state == StreamState.STREAMING
        if (streaming) {
          started = true
          if (streamPaused) {
            streamPaused = false
            lastVideoAt = SystemClock.elapsedRealtime()
            configureInput()
            RecordingService.refresh()
          }
        }
        if (handsFree && started && !streaming) controlsReady = false
        when {
          started && state == StreamState.PAUSED && handsMicOnly -> interrupted("Glasses paused the stream")
          started && state == StreamState.PAUSED -> {
            streamPaused = true
            cancelTimer()
            bufferLine = ""
            output.clearBuffer()
            output.releaseDecoder()
            if (recording) endRecording("Glasses paused the stream")
            mic.stop()
            micActive = false
            inputRoute = ""
            micLabel = ""
            micLevel = 0
            if (!status.startsWith("Glasses paused the stream")) status = "Tap the temple again to resume"
            RecordingService.refresh()
          }
          started && (state == StreamState.CLOSED || state == StreamState.STOPPED) -> interrupted("Camera stream ended")
          else -> status = state.toString()
        }
      }
    }
    launch(start = CoroutineStart.UNDISPATCHED) {
      var windowStart = SystemClock.elapsedRealtime()
      var bytes = 0L
      var frames = 0
      // One reusable scratch buffer per session. Both muxer and codec consume it synchronously.
      var data = ByteArray(0)
      video.videoStream.collect { frame ->
        if (streamPaused) return@collect
        val buffer = frame.buffer.duplicate()
        val length = buffer.remaining()
        if (!frame.isCompressed || length == 0) return@collect
        if (length > data.size) data = ByteArray(length)
        buffer.get(data, 0, length)
        bytes += length
        if (!frame.isCodecConfig) frames++
        val now = SystemClock.elapsedRealtime()
        if (!frame.isCodecConfig) lastVideoAt = now
        if (handsFree && !controlsReady && streaming && RecordingService.active && inputRoute.isNotBlank() && lastVideoAt > 0) {
          controlsReady = true
          everReady = true
          reconnectAttempts = 0
          enabledAt = now
          if (handsMicOnly) {
            toggleRecording(app)
            if (!recording) {
              interrupted(status)
              return@collect
            }
            micLabel = "Whistle once to stop"
          } else {
            micLabel = "Ready · one for video, two for camera off"
            RecordingService.refresh()
            feedback(1)
          }
        }
        val elapsed = now - windowStart
        if (elapsed >= 1000) {
          if (frame.width > 0 && frame.height > 0) aspect = frame.width.toFloat() / frame.height
          kbps = bytes * 8 / elapsed
          metrics = "${frame.width} × ${frame.height}   ${frames * 1000 / elapsed} fps   ${bytes * 8 / elapsed} kb/s HEVC"
          bufferLine = if (output.preRoll > 0 && !recording) {
            val bytesText = android.text.format.Formatter.formatFileSize(app, output.bufferedBytes.toLong())
            val seconds = output.bufferedMs / 1000
            val available = "%d:%02d".format(seconds / 60, seconds % 60)
            val target = "%d:%02d".format(output.preRoll / 60, output.preRoll % 60)
            "Pre-record · $available / $target · $bytesText"
          } else ""
          Log.i("MvpCamera", metrics)
          frames = 0
          bytes = 0
          windowStart = now
        }
        output.frame(data, length, frame.width, frame.height, frame.presentationTimeUs, frame.isCodecConfig, if (skipPreview || hidden) null else surface)
      }
    }
    video.start().onFailure { error, _ -> streamFailure(error.description) }
  }

  fun setSurface(value: Surface?) {
    output.releaseDecoder()
    surface = value
  }

  fun stopIfStreaming() {
    hidden = true
    cancelTimer()
    if (handsFree && !awaitingConsent) {
      output.releaseDecoder()
      return
    }
    if (recording && background && RecordingService.active) {
      if (!output.audio && micActive) {
        mic.stop()
        micActive = false
        micLabel = ""
      }
      return
    }
    if (session != null || (active && !awaitingConsent)) stop()
  }

  fun stop(message: String = "Preview closed") {
    if (message == "Preview closed") resumeHands = false
    if (handsFree) Log.i("MvpCamera", "Hands-free disarmed")
    timeout?.cancel()
    timeout = null
    val service = background || handsFree
    handsFree = false
    handsMicOnly = false
    handsUntilStopped = false
    pausedForMeta = false
    if (service) RecordingService.end(app)
    background = false
    closeCamera(message)
  }

  private fun closeCamera(message: String, keepMic: Boolean = false) {
    cancelTimer()
    if (keepMic) {
      micLabel = "Mic-only · camera idle"
    } else {
      mic.stop()
      micActive = false
      micLabel = ""
      micLevel = 0
      inputRoute = ""
    }
    kbps = 0
    controlsReady = false
    bufferLine = ""
    metrics = ""
    monitor?.cancel()
    skipPreview = false
    splitPending = false
    recordInfo = ""
    val saved = output.finish()
    if (saved != null) libraryRevision++
    recording = false
    output.releaseDecoder()
    output = HevcOutput()
    job?.cancel()
    job = null
    session?.stop()
    session = null
    stream = null
    active = false
    streaming = false
    streamPaused = false
    status = if (saved == null) message else "$message · clip saved"
  }

  var countdown by mutableIntStateOf(0)
    private set
  private var timer: Job? = null
  private var monitor: Job? = null
  private var skipPreview = false
  var splitPending by mutableStateOf(false)
    private set

  fun splitClip() {
    if (recording && output.written > 0) splitPending = true
  }

  var recordInfo by mutableStateOf("")
    private set

  fun cancelTimer() {
    timer?.cancel()
    timer = null
    countdown = 0
    burstRemaining = 0
  }

  fun photo(context: Context, single: Boolean = false) {
    if (!streaming || shooting || timer?.isActive == true || (hidden && !handsReady)) return
    val app = context.applicationContext
    val prefs = CameraOptions(app)
    val seconds = if (single) 0 else prefs.value("delay")
    val count = if (single) 1 else prefs.value("burst", 1)
    val interval = prefs.value("interval", 1)
    timer = scope.launch {
      for (second in seconds downTo 1) {
        countdown = second
        delay(1000)
      }
      countdown = 0
      try {
        repeat(count) { i ->
          if (!streaming || (hidden && !handsReady) || app.filesDir.usableSpace <= prefs.policy.reserveMiB * 1048576L) {
            status = "Sequence stopped · check stream and storage"
            return@launch
          }
          burstRemaining = count - i
          if (!capture(app)) return@launch
          if (i + 1 < count) delay(interval * 1000L)
        }
      } finally { burstRemaining = 0 }
    }
  }

  private suspend fun capture(context: Context): Boolean {
    val video = stream ?: return false
    if (!streaming || shooting) return false
    shooting = true
    var saved = false
    run {
      try {
        withTimeout(12_000) {
          video.capturePhoto().onSuccess { photo ->
            val bytes = when (photo) {
              is PhotoData.HEIC -> photo.data.duplicate().let { buffer ->
                ByteArray(buffer.remaining()).also { buffer.get(it) }
              }
              is PhotoData.Bitmap -> null
            }
            val file = withContext(Dispatchers.IO) {
              val target = mediaFile(context, if (bytes != null) "heic" else "png")
              stageOriginal(target) { temp ->
                if (bytes != null) temp.writeBytes(bytes)
                else temp.outputStream().use { check((photo as PhotoData.Bitmap).bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
              }
              target
            }
            libraryRevision++
            saved = true
            status = "Photo saved"
            feedback(2)
          }.onFailure { error, _ -> status = error.description }
        }
      } catch (e: Exception) {
        status = e.message ?: "Photo capture failed"
      } finally {
        shooting = false
      }
    }
    return saved
  }

  private fun endRecording(reason: String) {
    if (handsMicOnly) {
      closeCamera(reason, keepMic = true)
      feedback(3)
      RecordingService.refresh()
      return
    }
    if (background && !handsFree) RecordingService.end(app)
    background = false
    monitor?.cancel()
    recording = false
    skipPreview = false
    splitPending = false
    recordInfo = ""
    val file = output.finish()
    if (file != null) libraryRevision++
    status = "$reason · " + if (file == null) "No complete clip" else "Clip saved"
    if (handsFree) {
      feedback(3)
      RecordingService.refresh()
    } else if (hidden) stop(status) else if (!streamPaused && !micActive && whistleMode != 0) configureInput()
  }

  fun toggleRecording(context: Context) {
    if (recording) return endRecording("Stopped")
    if (handsFree && !handsReady) return
    if (!streaming || (hidden && !handsReady)) return
    val app = context.applicationContext
    val options = CameraOptions(app)
    val policy = options.policy
    val directory = app.filesDir
    policy.stopReason(0, 0, directory.usableSpace)?.let { status = it; return }
    var clip = 1
    try {
      output.arm(mediaFile(app, "mp4")) { key, us ->
        if ((key && splitPending) || policy.rotate(key, us)) {
          splitPending = false
          val next = mediaFile(app, "mp4")
          clip++
          lastMark = ""
          libraryRevision++
          next
        } else null
      }
    } catch (e: Exception) {
      output.finish()
      status = e.message ?: "Cannot open recording"
      return
    }
    recording = true
    lastMark = ""
    background = !handsFree && options.enabled("background")
    status = if (output.audio) "HEVC + mic AAC" else "HEVC · video only"
    if (background) RecordingService.begin(app)
    if (handsFree) {
      feedback(1)
      RecordingService.refresh()
    }
    skipPreview = options.enabled("economy")
    if (skipPreview) output.releaseDecoder()
    monitor = scope.launch {
      val start = SystemClock.elapsedRealtime()
      var lastWrite = start
      var previous = 0L
      while (isActive && recording) {
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - start
        val bytes = output.written
        if (bytes != previous) lastWrite = now
        previous = bytes
        val available = directory.usableSpace
        val reason = policy.stopReason(elapsed, now - lastWrite, available)
        if (reason != null) {
          endRecording(reason)
          break
        }
        val clock = "%02d:%02d".format(elapsed / 60000, elapsed / 1000 % 60)
        val thermal = app.getSystemService(android.os.PowerManager::class.java).currentThermalStatus
        if (thermal >= android.os.PowerManager.THERMAL_STATUS_CRITICAL) {
          endRecording("Critical phone temperature")
          break
        }
        val battery = app.getSystemService(android.os.BatteryManager::class.java)
            .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val budget = available - policy.reserveMiB * 1048576L
        val minutes = if (kbps > 0) budget * 8 / ((kbps + if (output.audio) 48 else 0) * 60000) else -1
        val left = if (thermal >= android.os.PowerManager.THERMAL_STATUS_SEVERE) "Phone hot" else if (minutes >= 0) "~$minutes min storage" else "${available/1048576} MiB free"
        recordInfo = if (bytes == 0L) "Waiting for keyframe · $clock"
          else "REC $clock · Clip $clip · $battery% phone\n$left"
        delay(500)
      }
    }
  }

  fun exportOriginal(context: Context, file: File, uri: android.net.Uri) {
    scope.launch {
      status = try {
        withContext(Dispatchers.IO) {
          checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out ->
            file.inputStream().use { it.copyTo(out) }
          }
        }
        "Exported original"
      } catch (e: Exception) {
        "Export failed · ${e.message}"
      }
    }
  }

  private fun mediaFile(context: Context, extension: String): File {
    val directory = File(context.filesDir, "originals")
    check(directory.isDirectory || directory.mkdirs()) { "Cannot create originals directory" }
    return File(directory, "${System.currentTimeMillis()}-${UUID.randomUUID()}.$extension")
  }
}

@Composable
internal fun CameraScreen(
    context: Context,
    ring: RingControls,
    registered: Boolean,
    bluetoothGranted: Boolean,
    connectionError: String?,
    linkedDevice: Boolean,
    startPreview: Boolean,
    showHands: Boolean,
    openLibrary: Boolean,
    onProcess: (android.net.Uri) -> Unit,
    onPermissions: () -> Unit,
    onRegister: () -> Unit,
    onBack: () -> Unit,
    request: suspend (Permission) -> PermissionStatus,
) {
  val options = remember { CameraOptions(context) }
  val quality = options.quality
  val fps = options.fps
  val view = androidx.compose.ui.platform.LocalView.current
  DisposableEffect(view, CameraMode.active, CameraMode.handsFree, options.enabled("awake", true)) {
    val previous = view.keepScreenOn
    if (CameraMode.active && !CameraMode.handsFree && options.enabled("awake", true)) view.keepScreenOn = true
    onDispose { view.keepScreenOn = previous }
  }
  var showLibrary by remember { mutableStateOf(openLibrary) }
  var selectedFile by remember { mutableStateOf<File?>(null) }
  val library by produceState<List<File>?>(null, CameraMode.libraryRevision, showLibrary) {
    value = if (showLibrary) withContext(Dispatchers.IO) { NativeMedia.list(context) } else null
  }
  val exportMedia = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
    val source = selectedFile
    selectedFile = null
    if (source != null && uri != null) CameraMode.exportOriginal(context, source, uri)
  }
  val focus = remember { FocusRequester() }
  val grade = remember { PreviewGrade(options) }
  val histogramInk = Accent
  var texture by remember { mutableStateOf<TextureView?>(null) }
  var histogram by remember { mutableStateOf(IntArray(32)) }
  val sampling = CameraMode.streaming && !(CameraMode.recording && options.enabled("economy")) &&
      (options.enabled("histogram") || options.enabled("steady"))
  LaunchedEffect(texture, sampling, options.enabled("steady")) {
    grade.resetReference()
    if (!sampling) return@LaunchedEffect
    val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(64*48)
    try {
      while (isActive) {
        delay(330)
        val viewfinder = texture ?: continue
        if (CameraMode.hidden || !viewfinder.isAvailable) continue
        if (runCatching { viewfinder.getBitmap(bitmap) }.getOrNull() == null) continue
        bitmap.getPixels(pixels, 0, 64, 0, 0, 64, 48)
        grade.measure(pixels)
        if (options.enabled("histogram")) {
          val bins = IntArray(32)
          for (pixel in pixels) {
            val y = 54*((pixel shr 16) and 255) + 183*((pixel shr 8) and 255) + 19*(pixel and 255)
            bins[y shr 11]++
          }
          histogram = bins
        }
      }
    } finally { bitmap.recycle() }
  }
  var watched by remember { mutableStateOf(NativeMedia.folder(context) != null) }
  val folderPicker = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri != null) runCatching {
      NativeMedia.watch(context, uri)
      watched = true
      CameraMode.syncFolder()
    }.onFailure { android.widget.Toast.makeText(context, "Folder permission unavailable", android.widget.Toast.LENGTH_LONG).show() }
  }
  val importMedia = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
    if (uris.isNotEmpty()) CameraMode.importNative(context.applicationContext, uris.distinct())
  }
  LaunchedEffect(focus) {
    focus.requestFocus()
    CameraMode.prepare(options)
    // Only the deliberate Home preview shortcut starts a camera. Never on reconnect or resume.
    if (startPreview && !CameraMode.handsFree && registered && bluetoothGranted && connectionError == null) {
      CameraMode.start(quality, fps, request)
    }
  }
  var exitAction by remember { mutableStateOf<(() -> Unit)?>(null) }
  fun leave(action: () -> Unit) {
    if (CameraMode.recording) exitAction = action else action()
  }
  BackHandler { if (CameraMode.handsFree) onBack() else leave(onBack) }
  if (exitAction != null) {
    AlertDialog(onDismissRequest = { exitAction = null },
        title = { Text("Finish recording?") },
        text = { Text("Closing the camera ends the recording and saves the current clip.") },
        confirmButton = { TextButton(onClick = {
          val action = exitAction
          exitAction = null
          action?.invoke()
        }) { Text("Finish & close") } },
        dismissButton = { TextButton(onClick = { exitAction = null }) { Text("Keep recording") } })
  }
  DisposableEffect(Unit) {
    onDispose {
      if (!CameraMode.handsFree) CameraMode.stop()
      CameraMode.setSurface(null)
    }
  }
  Scaffold(
      bottomBar = {
        if (CameraMode.recording) Surface(color = Color(0xFF4C101D)) {
          Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(CameraMode.recordInfo, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.labelMedium)
            TextButton(modifier = Modifier.widthIn(min = 48.dp), contentPadding = PaddingValues(4.dp), onClick = CameraMode::mark) { Text("Mark") }
            TextButton(enabled = !CameraMode.splitPending, onClick = CameraMode::splitClip) {
              Text(if (CameraMode.splitPending) "Splitting…" else "Split")
            }
            Button(onClick = { CameraMode.toggleRecording(context) }) { Text("Stop") }
          }
        }
      },
  ) { insets ->
    Column(
        Modifier.fillMaxSize().padding(insets)
            .onPreviewKeyEvent { ring.handle(it.nativeKeyEvent) }
            .focusRequester(focus).focusable()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { if (CameraMode.handsFree) onBack() else leave(onBack) }) { Text("‹ Home") }
        Spacer(Modifier.weight(1f))
        val audio = when {
          CameraMode.handsFree -> "HANDS-FREE"
          options.enabled("sound") -> "MIC"
          options.value("whistle") > 0 -> "WHISTLE"
          else -> "SILENT"
        }
        Text("DAT  /  ${quality.name}  /  $fps FPS  /  $audio", style = MaterialTheme.typography.labelMedium,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
      }
      BoxWithConstraints(
          Modifier.fillMaxWidth().height(350.dp).clip(RoundedCornerShape(20.dp))
              .background(Color.Black).border(1.dp, Color(0xFF282E32), RoundedCornerShape(20.dp)),
          contentAlignment = Alignment.Center,
      ) {
        val previewWidth = minOf(maxWidth, maxHeight * CameraMode.aspect)
        AndroidView(
          factory = { viewContext ->
            TextureView(viewContext).apply {
              texture = this
              addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                grade.apply(this, options.enabled("zebra"))
              }
              surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var surface: Surface? = null
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                  surface = Surface(texture).also(CameraMode::setSurface)
                }
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                  CameraMode.setSurface(null)
                  surface?.release()
                  surface = null
                  return true
                }
              }
            }
          },
          update = { grade.apply(it, options.enabled("zebra")) },
          modifier = Modifier.width(previewWidth).aspectRatio(CameraMode.aspect),
        )
        if (!CameraMode.streaming && !CameraMode.recording) {
          StandbyFinder(when {
            CameraMode.pausedForMeta -> "META CAPTURE"
            CameraMode.streamPaused -> "PAUSED ON GLASSES"
            CameraMode.active -> "CONNECTING"
            CameraMode.micStandbyReady -> "MIC ONLY · CAMERA OFF"
            CameraMode.handsFree -> "WAITING FOR GLASSES"
            else -> "STANDBY"
          })
          Canvas(Modifier.matchParentSize().padding(20.dp)) {
            val mark = Color(0xFF525C64)
            val edge = 15.dp.toPx()
            for (x in listOf(0f, size.width)) for (y in listOf(0f, size.height)) {
              drawLine(mark, Offset(x,y), Offset(if (x == 0f) edge else x-edge,y), 1.dp.toPx())
              drawLine(mark, Offset(x,y), Offset(x,if (y == 0f) edge else y-edge), 1.dp.toPx())
            }
          }
        } else if (CameraMode.recording && options.enabled("economy")) {
          Box(Modifier.matchParentSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text("Video preview paused")
          }
        } else {
          Canvas(Modifier.width(previewWidth).aspectRatio(CameraMode.aspect)) {
            val ink = Color.White.copy(alpha = 0.7f)
            val w = size.width
            val h = size.height
            if (options.enabled("grid")) for (i in 1..2) {
              drawLine(ink, Offset(w*i/3, 0f), Offset(w*i/3, h))
              drawLine(ink, Offset(0f, h*i/3), Offset(w, h*i/3))
            }
            if (options.enabled("safe")) drawRect(ink, Offset(w*.05f, h*.05f), size * .9f,
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            if (options.enabled("center")) drawCircle(ink, 5.dp.toPx(),
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
          }
        }
        if (sampling && options.enabled("histogram")) {
          Canvas(Modifier.align(Alignment.BottomStart).padding(8.dp).size(110.dp, 48.dp).background(Color(0x98000000))) {
            val step = size.width / histogram.size
            val peak = histogram.maxOrNull()?.coerceAtLeast(1) ?: 1
            histogram.forEachIndexed { i, v ->
              val x = step * (i + .5f)
              drawLine(histogramInk, Offset(x,size.height), Offset(x,size.height*(1f-v.toFloat()/peak)), step*.85f)
            }
          }
        }
        if (CameraMode.burstRemaining > 1) Text("${CameraMode.burstRemaining} left",
            Modifier.align(Alignment.BottomEnd).background(Color.Black).padding(6.dp))
        if (CameraMode.countdown > 0) Text(CameraMode.countdown.toString(), style = MaterialTheme.typography.displayLarge)
        if (CameraMode.streaming || CameraMode.recording) {
          val writing = CameraMode.recording && CameraMode.recordInfo.startsWith("REC")
          val label = when {
            writing -> "● REC"
            CameraMode.recording -> "STARTING VIDEO"
            else -> "LIVE PREVIEW"
          }
          Text(label, Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
              .background(if (writing) Color(0xFF990E27) else Color(0xC8212730), RoundedCornerShape(20.dp))
              .padding(horizontal = 12.dp, vertical = 5.dp),
              color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
      }
      if (CameraMode.streamPaused) {
        Text("Tap the right temple to resume this session.", style = MaterialTheme.typography.bodySmall)
      }
      if (!CameraMode.recording && CameraMode.bufferLine.isNotEmpty())
        Text(CameraMode.bufferLine, style = MaterialTheme.typography.labelMedium, color = Accent)
      if (CameraMode.micLabel.isNotEmpty()) {
        Text(listOf(CameraMode.micLabel, CameraMode.inputRoute).filter { it.isNotBlank() }.joinToString(" · "), color = Accent, style = MaterialTheme.typography.labelMedium)
        LinearProgressIndicator(progress = { CameraMode.micLevel / 100f }, modifier = Modifier.fillMaxWidth())
      }
      if (CameraMode.recording && CameraMode.lastMark.isNotEmpty()) Text(CameraMode.lastMark, color = Accent)
      if (options.enabled("metrics", true) && CameraMode.active && CameraMode.metrics.isNotEmpty())
        Text(CameraMode.metrics, color = Accent, style = MaterialTheme.typography.labelMedium,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
      Text(if (!CameraMode.active && CameraMode.status == "Ready") "Preview for video   ·   Full photo for stills" else CameraMode.status,
          Modifier.align(Alignment.CenterHorizontally), maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodySmall, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
      if (registered && !linkedDevice && !CameraMode.streaming) {
        Text("Linked · Waiting for glasses. Check Bluetooth and put them on.", style = MaterialTheme.typography.bodySmall)
      }
      if (CameraMode.needsConsent && !CameraMode.active) {
        TextButton(onClick = { CameraMode.requestConsent(context, quality, fps, request) }) {
          Text("Open Meta AI camera consent")
        }
      }
      when {
        !bluetoothGranted -> Button(onClick = onPermissions) { Text("Allow Bluetooth access") }
        connectionError != null -> Button(onClick = Engine::refreshEnvironment) { Text("Retry connection") }
        !registered -> Button(onClick = onRegister) { Text("Link glasses through Meta AI") }
        else -> {
          val cancel = CameraMode.countdown > 0 || CameraMode.burstRemaining > 0
          Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly,
              verticalAlignment = Alignment.CenterVertically) {
            CaptureKey(if (CameraMode.active) "Close" else "Preview", 0,
                CameraMode.active || !CameraMode.handsFree, CameraMode.active) {
              if (CameraMode.active) leave { CameraMode.stop() } else CameraMode.start(quality, fps, request)
            }
            CaptureKey(when {
              cancel -> "Cancel"
              !CameraMode.active -> "Full photo"
              else -> "Photo"
            }, 1, (!CameraMode.active && !CameraMode.handsFree) ||
                (CameraMode.streaming && !CameraMode.handsMicOnly), cancel) {
              when {
                cancel -> CameraMode.cancelTimer()
                !CameraMode.active -> CameraMode.start(quality, fps, request, fullPhotoContext = context.applicationContext)
                else -> CameraMode.photo(context)
              }
            }
            CaptureKey(if (CameraMode.recording) "Stop" else "Record", 2,
                CameraMode.streaming || CameraMode.recording || CameraMode.micStandbyReady, CameraMode.recording) {
              if (CameraMode.handsMicOnly) CameraMode.handsAction("video") else CameraMode.toggleRecording(context)
            }
          }
        }
      }
      if (!showLibrary && registered && bluetoothGranted && connectionError == null && (!CameraMode.active || CameraMode.handsFree))
        HandsFreePanel(options, request, showHands)
      CameraSettings(options, ring, grade)
      if (!CameraMode.active && !CameraMode.handsFree) {
        var libraryOptions by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedButton(onClick = { libraryOptions = !libraryOptions },
              modifier = Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
            Text(if (libraryOptions) "Hide import" else "Native import")
          }
          OutlinedButton(onClick = { showLibrary = true }, modifier = Modifier.weight(1f)) { Text("Originals") }
        }
        if (libraryOptions) {
          OptionSwitch("Auto-import folder", "Copy photos and videos in the chosen folder when Vanta Lens resumes. Select only your Meta media folder. Originals stay in place.", watched) {
            if (it) folderPicker.launch(null) else {
              NativeMedia.watch(context, null)
              watched = false
            }
          }
          if (watched) TextButton(onClick = CameraMode::syncFolder) { Text("Check folder now") }

          Text("Record with the glasses button for native quality, then import and save in Meta AI.",
              style = MaterialTheme.typography.bodySmall)
          TextButton(enabled = CameraMode.importProgress.isEmpty(), onClick = {
            importMedia.launch(arrayOf("video/*", "image/*"))
          }) { Text("Import photos & videos") }
        }
      }
      if (!showLibrary && CameraMode.importProgress.isNotEmpty()) Text(CameraMode.importProgress)
    }
  }
  if (showLibrary) {
    OriginalsGallery(
        files = library,
        importStatus = CameraMode.importProgress.ifEmpty { CameraMode.importResult },
        importing = CameraMode.importProgress.isNotEmpty(),
        onImport = { importMedia.launch(arrayOf("video/*", "image/*")) },
        onProcess = onProcess,
        onClose = { if (openLibrary) onBack() else showLibrary = false },
        onExport = { file ->
          selectedFile = file
          exportMedia.launch(file.name)
        },
    )
  }
}

@Composable
private fun RowScope.CaptureKey(label: String, type: Int, enabled: Boolean, active: Boolean, action: () -> Unit) {
  val color = when (type) {
    0 -> Accent
    1 -> MaterialTheme.colorScheme.onSurface
    else -> Color(0xFFFF5C53)
  }.copy(alpha = if (enabled) 1f else .38f)
  Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
      .clickable(enabled = enabled, role = Role.Button, onClick = action).padding(vertical = 6.dp),
      horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
      val diameter = if (type == 1) 64.dp else 52.dp
      Box(Modifier.size(diameter).border(2.dp, color, CircleShape), contentAlignment = Alignment.Center) {
        if (type == 0 && !active) Canvas(Modifier.size(24.dp)) {
          drawCircle(color, radius = size.width*.45f, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
          drawCircle(color, radius = size.width*.18f)
        } else Box(Modifier.size(if (active) 20.dp else diameter-12.dp)
            .background(color, if (active) RoundedCornerShape(4.dp) else CircleShape))
      }
    }
    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color,
        letterSpacing = .35.sp)
  }
}
