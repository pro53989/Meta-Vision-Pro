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
    if (active || Engine.state.value.running) return
    active = true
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
            stop("Meta AI reports camera access is unavailable")
            needsConsent = true
            return@launch
          }
          awaitingConsent = true
          val granted = try { request(Permission.CAMERA) } finally { awaitingConsent = false }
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
            created.errors.collect { stop(it.description) }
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
                DeviceSessionState.STOPPED -> if (started) stop("Glasses ended the session")
                else -> Unit
              }
            }
          }
          status = "Connecting to glasses"
          Log.i("MvpCamera", "Starting camera session, devMode=${Wearables.isDevMode}")
          created.start()
          delay(20_000)
          if (fullPhotoContext == null && !startedStreaming()) stop("No camera frames received")
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        stop(e.message ?: "Camera failed")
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

  fun importNative(context: Context, uris: List<android.net.Uri>) {
    if (importProgress.isNotEmpty()) return
    scope.launch {
      var saved = 0
      var failure: String? = null
      try {
        for ((index, uri) in uris.withIndex()) {
          importProgress = "Importing ${index + 1} of ${uris.size}"
          try {
            withContext(Dispatchers.IO) { NativeMedia.import(context, uri) }
            saved++
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            failure = e.message ?: "Could not read original"
          }
        }
        status = "Imported $saved of ${uris.size}" + (failure?.let { " · $it" } ?: "")
      } finally {
        importProgress = ""
        libraryRevision++
      }
    }
  }

  fun requestConsent(context: Context, quality: VideoQuality, fps: Int, request: suspend (Permission) -> PermissionStatus) {
    if (!needsConsent) return
    start(quality, fps, request, fullPhotoContext = if (pendingFullPhoto) context.applicationContext else null, promptForConsent = true)
  }

  private fun startedStreaming(): Boolean = metrics.isNotEmpty()

  private suspend fun openStream(created: DeviceSession, quality: VideoQuality, fps: Int) = coroutineScope {
    val video = created.addCamera(StreamConfiguration(videoQuality = quality, frameRate = fps, compressVideo = true))
        .fold(onSuccess = { it.stream }, onFailure = { error, _ -> stop(error.description); null })
        ?: return@coroutineScope
    stream = video
    launch(start = CoroutineStart.UNDISPATCHED) {
      video.errorStream.collect { status = it.description }
    }
    launch(start = CoroutineStart.UNDISPATCHED) {
      var started = false
      video.state.collect { state ->
        streaming = state == StreamState.STREAMING
        if (streaming) started = true
        if (started && (state == StreamState.CLOSED || state == StreamState.STOPPED)) stop("Camera preview ended")
        else status = state.toString()
      }
    }
    launch(start = CoroutineStart.UNDISPATCHED) {
      var windowStart = SystemClock.elapsedRealtime()
      var bytes = 0L
      var frames = 0
      // One reusable scratch buffer per session. Both muxer and codec consume it synchronously.
      var data = ByteArray(0)
      video.videoStream.collect { frame ->
        val buffer = frame.buffer.duplicate()
        val length = buffer.remaining()
        if (!frame.isCompressed || length == 0) return@collect
        if (length > data.size) data = ByteArray(length)
        buffer.get(data, 0, length)
        bytes += length
        if (!frame.isCodecConfig) frames++
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - windowStart
        if (elapsed >= 1000) {
          if (frame.width > 0 && frame.height > 0) aspect = frame.width.toFloat() / frame.height
          metrics = "${frame.width} × ${frame.height}   ${frames * 1000 / elapsed} fps   ${bytes * 8 / elapsed} kb/s HEVC"
          Log.i("MvpCamera", metrics)
          frames = 0
          bytes = 0
          windowStart = now
        }
        output.frame(data, length, frame.width, frame.height, frame.presentationTimeUs, frame.isCodecConfig, if (skipPreview) null else surface)
      }
    }
    video.start().onFailure { error, _ -> stop(error.description) }
  }

  fun setSurface(value: Surface?) {
    output.releaseDecoder()
    surface = value
  }

  fun stopIfStreaming() {
    if (session != null || (active && !awaitingConsent)) stop()
  }

  fun stop(message: String = "Preview closed") {
    cancelTimer()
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
    status = if (saved == null) message else "$message · saved ${saved.name}"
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
  }

  fun photo(context: Context) {
    if (!streaming || shooting || countdown > 0) return
    val app = context.applicationContext
    val seconds = CameraOptions(app).value("delay")
    timer = scope.launch {
      for (second in seconds downTo 1) {
        countdown = second
        delay(1000)
      }
      countdown = 0
      capture(app)
    }
  }

  private fun capture(context: Context) {
    val video = stream ?: return
    if (!streaming || shooting) return
    shooting = true
    scope.launch {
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
            status = "Saved ${file.name}"
          }.onFailure { error, _ -> status = error.description }
        }
      } catch (e: Exception) {
        status = e.message ?: "Photo capture failed"
      } finally {
        shooting = false
      }
    }
  }

  private fun endRecording(reason: String) {
    monitor?.cancel()
    recording = false
    skipPreview = false
    splitPending = false
    recordInfo = ""
    val file = output.finish()
    if (file != null) libraryRevision++
    status = "$reason · " + if (file == null) "No complete clip" else "Saved ${file.name}"
  }

  fun toggleRecording(context: Context) {
    if (recording) return endRecording("Stopped")
    if (!streaming) return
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
          libraryRevision++
          next
        } else null
      }
    } catch (e: Exception) {
      status = e.message ?: "Cannot open recording"
      return
    }
    recording = true
    status = "HEVC · video only"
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
        recordInfo = if (bytes == 0L) "Waiting for keyframe · $clock"
          else "REC $clock · Clip $clip · ${bytes / 1024} KiB · ${available / 1048576} MiB free"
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
  DisposableEffect(view, CameraMode.active, options.enabled("awake", true)) {
    val previous = view.keepScreenOn
    if (CameraMode.active && options.enabled("awake", true)) view.keepScreenOn = true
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
  val importMedia = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
    if (uris.isNotEmpty()) CameraMode.importNative(context.applicationContext, uris.distinct())
  }
  LaunchedEffect(focus) {
    focus.requestFocus()
    // Only the deliberate Home preview shortcut starts a camera. Never on reconnect or resume.
    if (startPreview && registered && bluetoothGranted && connectionError == null) {
      CameraMode.start(quality, fps, request)
    }
  }
  var exitAction by remember { mutableStateOf<(() -> Unit)?>(null) }
  fun leave(action: () -> Unit) {
    if (CameraMode.recording) exitAction = action else action()
  }
  BackHandler { leave(onBack) }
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
  DisposableEffect(Unit) { onDispose { CameraMode.stop(); CameraMode.setSurface(null) } }
  Scaffold(
      bottomBar = {
        if (CameraMode.recording) Surface(color = Color(0xFF4C101D)) {
          Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(CameraMode.recordInfo, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.labelMedium)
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
        TextButton(onClick = { leave(onBack) }) { Text("‹ Home") }
        Spacer(Modifier.weight(1f))
        Text("${quality.name}  /  $fps FPS  /  VIDEO ONLY", style = MaterialTheme.typography.labelMedium,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
      }
      BoxWithConstraints(
          Modifier.fillMaxWidth().height(350.dp).clip(RoundedCornerShape(22.dp)).background(Color.Black),
          contentAlignment = Alignment.Center,
      ) {
        val previewWidth = minOf(maxWidth, maxHeight * CameraMode.aspect)
        AndroidView(
          factory = { viewContext ->
            TextureView(viewContext).apply {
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
          StandbyFinder(if (CameraMode.active) "CONNECTING" else "STANDBY")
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
        if (CameraMode.countdown > 0) Text(CameraMode.countdown.toString(), style = MaterialTheme.typography.displayLarge)
        if (CameraMode.recording) Text(if (CameraMode.recordInfo.startsWith("REC")) "● REC" else "ARMED",
            Modifier.align(Alignment.TopCenter).background(Color(0xFF990E27)).padding(6.dp),
            color = Color.White, style = MaterialTheme.typography.labelMedium)
      }
      if (options.enabled("metrics", true) && CameraMode.active && CameraMode.metrics.isNotEmpty())
        Text(CameraMode.metrics, color = Accent, style = MaterialTheme.typography.labelMedium,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
      Text(if (!CameraMode.active && CameraMode.status == "Ready") "Tap Preview to connect your glasses" else CameraMode.status, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
      if (registered && !linkedDevice && !CameraMode.streaming) {
        Text("Linked · Waiting for glasses. Check Bluetooth and put them on.", style = MaterialTheme.typography.bodySmall)
      }
      if (CameraMode.needsConsent) {
        TextButton(onClick = { CameraMode.requestConsent(context, quality, fps, request) }) {
          Text("Open Meta AI camera consent")
        }
      }
      when {
        !bluetoothGranted -> Button(onClick = onPermissions) { Text("Allow Bluetooth access") }
        connectionError != null -> Button(onClick = Engine::refreshEnvironment) { Text("Retry connection") }
        !registered -> Button(onClick = onRegister) { Text("Link glasses through Meta AI") }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp), onClick = {
            if (CameraMode.active) leave { CameraMode.stop() } else CameraMode.start(quality, fps, request)
          }) { Text(if (CameraMode.active) "Close" else "Preview") }
          Button(modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp), enabled = CameraMode.streaming, onClick = {
            if (CameraMode.countdown > 0) CameraMode.cancelTimer() else CameraMode.photo(context)
          }) { Text(if (CameraMode.countdown > 0) "Cancel" else "Photo") }
          Button(modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp),
              colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF6864), contentColor = Color.Black),
              enabled = CameraMode.streaming || CameraMode.recording, onClick = { CameraMode.toggleRecording(context) }) {
            Text(if (CameraMode.recording) "Stop REC" else "REC")
          }
        }
      }
      CameraSettings(options, ring, grade)
      TextButton(enabled = !CameraMode.active && CameraMode.importProgress.isEmpty(), onClick = { importMedia.launch(arrayOf("video/*", "image/*")) }) {
        Text(CameraMode.importProgress.ifEmpty { "Import photos & videos" })
      }
      if (bluetoothGranted && registered) {
        TextButton(enabled = !CameraMode.active, onClick = {
          CameraMode.start(quality, fps, request, fullPhotoContext = context.applicationContext)
        }) { Text("Full-resolution photo · experimental") }
      }
      TextButton(enabled = !CameraMode.active, onClick = { showLibrary = true }) { Text("Originals library") }
    }
  }
  if (showLibrary) {
    OriginalsGallery(
        files = library,
        onProcess = onProcess,
        onClose = { if (openLibrary) onBack() else showLibrary = false },
        onExport = { file ->
          selectedFile = file
          exportMedia.launch(file.name)
        },
    )
  }
}
