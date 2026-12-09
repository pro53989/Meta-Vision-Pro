package com.keonyrus.tupovision

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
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
  private var shooting by mutableStateOf(false)
  private var session: DeviceSession? = null
  private var stream: com.meta.wearable.dat.camera.Stream? = null
  private var job: Job? = null
  private var output = HevcOutput()
  private var surface: Surface? = null
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  fun start(quality: VideoQuality, fps: Int, request: suspend (Permission) -> PermissionStatus) {
    if (active || Engine.state.value.running) return
    active = true
    status = "Checking camera access"
    metrics = ""
    aspect = 9f / 16f
    job = scope.launch {
      try {
        val permission = Wearables.checkPermissionStatus(Permission.CAMERA).getOrDefault(PermissionStatus.Denied)
        if (permission != PermissionStatus.Granted && request(Permission.CAMERA) != PermissionStatus.Granted) {
          stop("Camera access was declined")
          return@launch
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
                    openStream(created, quality, fps)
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
          if (!startedStreaming()) stop("No camera frames received")
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        stop(e.message ?: "Camera failed")
      }
    }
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
      recording = false
      status = if (file == null) "No complete recording" else "Saved ${file.name}"
    } else if (streaming) {
      runCatching { output.arm(mediaFile(context, "mp4")) }
          .onSuccess { recording = true; status = "Recording HEVC · video only" }
          .onFailure { status = it.message ?: "Cannot open recording" }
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
  val focus = remember { FocusRequester() }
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
          SurfaceView(viewContext).apply {
            holder.addCallback(object : SurfaceHolder.Callback {
              override fun surfaceCreated(holder: SurfaceHolder) = CameraMode.setSurface(holder.surface)
              override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
              override fun surfaceDestroyed(holder: SurfaceHolder) = CameraMode.setSurface(null)
            })
          }
        },
        modifier = Modifier.width(previewWidth).aspectRatio(CameraMode.aspect),
      )
    }
    Text(CameraMode.metrics.ifEmpty { "Waiting for stream metrics" })
    Text(CameraMode.status, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
  }
}
