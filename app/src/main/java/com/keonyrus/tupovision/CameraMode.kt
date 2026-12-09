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
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
  private var pendingFullPhoto: Context? = null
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
    pendingFullPhoto = fullPhotoContext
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
          if (request(Permission.CAMERA) != PermissionStatus.Granted) {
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
        mediaFile(context, extension).also { it.writeBytes(data.imageData) } to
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

  fun importNative(context: Context, uri: android.net.Uri) {
    scope.launch {
      status = "Importing native original"
      status = try {
        val original = withContext(Dispatchers.IO) { NativeMedia.import(context, uri) }
        libraryRevision++
        "Imported original · ${original.extension.uppercase()}"
      } catch (e: Exception) {
        "Import failed · ${e.message}"
      }
    }
  }

  fun requestConsent(quality: VideoQuality, fps: Int, request: suspend (Permission) -> PermissionStatus) {
    if (!needsConsent) return
    start(quality, fps, request, fullPhotoContext = pendingFullPhoto, promptForConsent = true)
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
      video.videoStream.collect { frame ->
        val buffer = frame.buffer.duplicate()
        val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
        if (!frame.isCompressed || data.isEmpty()) return@collect
        bytes += data.size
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
        output.frame(data, frame.width, frame.height, frame.presentationTimeUs, frame.isCodecConfig, surface)
      }
    }
    video.start().onFailure { error, _ -> stop(error.description) }
  }

  fun setSurface(value: Surface?) {
    output.releaseDecoder()
    surface = value
  }

  fun stopIfStreaming() {
    if (session != null) stop()
  }

  fun stop(message: String = "Preview closed") {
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

  fun photo(context: Context) {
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
              try {
                if (bytes != null) target.writeBytes(bytes)
                else target.outputStream().use { check((photo as PhotoData.Bitmap).bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                target
              } catch (e: Exception) {
                target.delete()
                throw e
              }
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

  fun toggleRecording(context: Context) {
    if (recording) {
      val file = output.finish()
      if (file != null) libraryRevision++
      recording = false
      status = if (file == null) "No complete recording" else "Saved ${file.name}"
    } else if (streaming) {
      runCatching { output.arm(mediaFile(context, "mp4")) }
          .onSuccess { recording = true; status = "Recording HEVC · video only" }
          .onFailure { status = it.message ?: "Cannot open recording" }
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
    onPermissions: () -> Unit,
    onRegister: () -> Unit,
    onBack: () -> Unit,
    request: suspend (Permission) -> PermissionStatus,
) {
  var quality by remember { mutableStateOf(VideoQuality.HIGH) }
  var fps by remember { mutableIntStateOf(15) }
  var showLibrary by remember { mutableStateOf(false) }
  var selectedFile by remember { mutableStateOf<File?>(null) }
  val library = remember(CameraMode.libraryRevision, showLibrary) {
    if (!showLibrary) emptyList() else NativeMedia.list(context)
  }
  val exportMedia = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
    val source = selectedFile
    selectedFile = null
    if (source != null && uri != null) CameraMode.exportOriginal(context, source, uri)
  }
  val focus = remember { FocusRequester() }
  val grade = remember { PreviewGrade() }
  val importMedia = rememberLauncherForActivityResult(OpenDocument()) { uri ->
    if (uri != null) CameraMode.importNative(context, uri)
  }
  LaunchedEffect(focus) { focus.requestFocus() }
  BackHandler(onBack = onBack)
  DisposableEffect(Unit) { onDispose { CameraMode.stop(); CameraMode.setSurface(null) } }
  Column(
      Modifier.fillMaxSize().safeDrawingPadding()
          .onPreviewKeyEvent { ring.handle(it.nativeKeyEvent) }
          .focusRequester(focus).focusable()
          .verticalScroll(rememberScrollState()).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    TextButton(onClick = onBack) { Text("Assistant") }
    Text("Glasses camera", style = MaterialTheme.typography.headlineSmall)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(350.dp).background(Color.Black),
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
        update = grade::apply,
        modifier = Modifier.width(previewWidth).aspectRatio(CameraMode.aspect),
      )
    }
    Text(CameraMode.metrics.ifEmpty { "Waiting for stream metrics" })
    Text(CameraMode.status, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    if (CameraMode.needsConsent) {
      TextButton(onClick = { CameraMode.requestConsent(quality, fps, request) }) {
        Text("Open Meta AI camera consent")
      }
    }
    TextButton(enabled = !CameraMode.active, onClick = { importMedia.launch(arrayOf("video/*", "image/*")) }) {
      Text("Import native media")
    }
    if (bluetoothGranted && registered) {
      TextButton(enabled = !CameraMode.active, onClick = {
        CameraMode.start(quality, fps, request, fullPhotoContext = context.applicationContext)
      }) { Text("Full-resolution photo · experimental") }
    }
    RingSettings(ring)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      TextButton(enabled = !CameraMode.active, onClick = {
        val choices = VideoQuality.entries
        quality = choices[(quality.ordinal + 1) % choices.size]
      }) { Text("Resolution · ${quality.name}") }
      TextButton(enabled = !CameraMode.active, onClick = { fps = if (fps == 30) 7 else if (fps == 7) 15 else 30 }) {
        Text("Requested · $fps fps")
      }
    }
    when {
      !bluetoothGranted -> Button(onClick = onPermissions) { Text("Allow Bluetooth access") }
      !registered -> Button(onClick = onRegister) { Text("Link glasses through Meta AI") }
      else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
          if (CameraMode.active) CameraMode.stop() else CameraMode.start(quality, fps, request)
        }) { Text(if (CameraMode.active) "Close" else "Preview") }
        Button(enabled = CameraMode.streaming, onClick = { CameraMode.photo(context) }) { Text("Photo") }
        Button(enabled = CameraMode.streaming || CameraMode.recording, onClick = { CameraMode.toggleRecording(context) }) {
          Text(if (CameraMode.recording) "Stop REC" else "REC")
        }
      }
    }
    PreviewGradeControls(grade)
    TextButton(onClick = { showLibrary = !showLibrary }) {
      Text(if (showLibrary) "Hide originals" else "Originals library")
    }
    if (showLibrary) {
      if (library.isEmpty()) Text("No saved originals")
      library.take(25).forEach { file ->
        TextButton(enabled = !CameraMode.active, onClick = {
          selectedFile = file
          exportMedia.launch(file.name)
        }) {
          val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified()))
          Text("Export ${file.extension.uppercase()} · $date")
        }
      }
    }
  }
}
