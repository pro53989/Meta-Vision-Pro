package com.keonyrus.tupovision

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.widget.MediaController
import android.widget.VideoView
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun OriginalsGallery(
    files: List<File>,
    onClose: () -> Unit,
    onExport: (File) -> Unit,
) {
  var selected by remember { mutableStateOf<File?>(null) }
  val original = selected
  if (original != null) {
    MediaReview(
        title = "Original",
        original = original,
        onClose = { selected = null },
        onExport = { onExport(original) },
    )
  } else {
    Dialog(onDismissRequest = onClose) {
      Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
          Text("Originals library", style = MaterialTheme.typography.titleLarge)
          if (files.isEmpty()) Text("No saved originals")
          LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
            items(files, key = { it.name }) { file ->
              TextButton(onClick = { selected = file }) {
                val date = DateFormat.getDateTimeInstance().format(Date(file.lastModified()))
                Text("${file.extension.uppercase(Locale.ROOT)} · $date")
              }
            }
          }
          TextButton(onClick = onClose) { Text("Close") }
        }
      }
    }
  }
}

@Composable
internal fun MediaReview(
    title: String,
    original: File,
    onClose: () -> Unit,
    onExport: () -> Unit,
    result: File? = null,
) {
  var showResult by remember(original, result) { mutableStateOf(result != null) }
  val displayed = if (showResult) result ?: original else original
  Dialog(onDismissRequest = onClose) {
    Surface(shape = MaterialTheme.shapes.large) {
      Column(
          Modifier.fillMaxWidth().padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (result != null) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = showResult, onClick = { showResult = false }) { Text("Original") }
            TextButton(enabled = !showResult, onClick = { showResult = true }) { Text("Result") }
          }
        }
        key(displayed) { LocalMediaPreview(displayed) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(onClick = onClose) { Text("Close") }
          TextButton(onClick = onExport) {
            Text(if (result == null) "Export original" else "Save result")
          }
        }
      }
    }
  }
}

@Composable
private fun LocalMediaPreview(file: File) {
  val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
  if (mime?.startsWith("video/") == true) {
    var failed by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<VideoView?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player?.pause() }
    if (failed) {
      Text("This device could not play the video. You can still export it.")
    } else {
      Box(
          Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 320.dp).background(Color.Black),
          contentAlignment = Alignment.Center,
      ) {
        AndroidView(
            factory = { context ->
              VideoView(context).apply {
                setMediaController(MediaController(context))
                setOnErrorListener { _, _, _ -> failed = true; true }
                setOnPreparedListener { seekTo(1) }
                setVideoPath(file.absolutePath)
                player = this
              }
            },
            onRelease = { view ->
              view.setOnErrorListener(null)
              view.setMediaController(null)
              view.stopPlayback()
            },
            update = {},
            modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 320.dp),
        )
      }
    }
  } else if (mime?.startsWith("image/") == true || file.extension.equals("heic", ignoreCase = true)) {
    val image by produceState<Result<Bitmap>?>(null, file) {
      value = withContext(Dispatchers.IO) {
        runCatching {
          ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val longSide = maxOf(info.size.width, info.size.height)
            if (longSide > 1600) decoder.setTargetSampleSize((longSide + 1599) / 1600)
          }
        }
      }
    }
    val bitmap = image?.getOrNull()
    when {
      bitmap != null -> Image(
          bitmap = bitmap.asImageBitmap(),
          contentDescription = "Saved photo",
          modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
          contentScale = ContentScale.Fit,
      )
      image == null -> CircularProgressIndicator()
      else -> Text("This device could not open the photo. You can still export it.")
    }
  } else {
    Text("Preview is unavailable for this file type. You can still export it.")
  }
}
