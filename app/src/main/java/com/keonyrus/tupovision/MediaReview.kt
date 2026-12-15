package com.keonyrus.tupovision

import android.graphics.Bitmap
import android.content.Intent
import android.media.ThumbnailUtils
import android.util.Size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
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

private val thumbnailDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
internal fun Thumbnail(file: File) {
  val bitmap by produceState<Bitmap?>(null, file) {
    value = withContext(thumbnailDispatcher) {
      runCatching {
        if (file.isMovie()) ThumbnailUtils.createVideoThumbnail(file, Size(160, 160), null)
        else ThumbnailUtils.createImageThumbnail(file, Size(160, 160), null)
      }.getOrNull()
    }
  }
  Box(Modifier.size(58.dp).background(Color.Black), contentAlignment = Alignment.Center) {
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(58.dp), contentScale = ContentScale.Crop) }
    if (file.isMovie()) Text("▶", color = Color.White, modifier = Modifier.background(Color(0x80000000)))
  }
}

@Composable
internal fun OriginalsGallery(
    files: List<File>?,
    importStatus: String,
    importing: Boolean,
    onImport: () -> Unit,
    onClose: () -> Unit,
    onProcess: (android.net.Uri) -> Unit,
    onExport: (File) -> Unit,
) {
  val context = LocalContext.current
  val prefs = remember { context.getSharedPreferences("favorites", 0) }
  val stars = remember { mutableStateMapOf<String, Boolean>().apply {
    prefs.all.keys.forEach { put(it, true) }
  } }
  var filter by remember { mutableStateOf("All") }
  var selected by remember { mutableStateOf<File?>(null) }
  val original = selected
  if (original != null) {
    MediaReview(
        title = "Original",
        original = original,
        onClose = { selected = null },
        onExport = { onExport(original) },
        onProcess = onProcess,
    )
  } else {
    val visible = when (filter) {
      "Video" -> files.orEmpty().filter { it.isMovie() }
      "Photo" -> files.orEmpty().filterNot { it.isMovie() }
      "★" -> files.orEmpty().filter { stars[it.name] == true }
      else -> files.orEmpty()
    }
    val sorted = when (LocalLens.current.number("order")) {
      1 -> visible.asReversed()
      2 -> remember(visible) { visible.sortedByDescending { it.length() } }
      else -> visible
    }
    val thumbs = LocalLens.current.flag("thumbs",true)
    Dialog(onDismissRequest = onClose) {
      Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Originals · ${visible.size}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close") }
          }
          TextButton(enabled = !importing, onClick = onImport) { Text("Import from gallery") }
          if (importStatus.isNotBlank()) Text(importStatus, style = MaterialTheme.typography.bodySmall)
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("All", "Photo", "Video", "★").forEach { label ->
              FilterChip(filter == label, { filter = label }, label = { Text(label) })
            }
          }
          if (files == null) CircularProgressIndicator()
          else if (visible.isEmpty()) Text("No matching originals")
          LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
            items(sorted, key = { it.name }) { file ->
              Row(Modifier.fillMaxWidth().clickable { selected = file }.padding(vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically) {
                if (thumbs) Thumbnail(file)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                  Text(file.extension.uppercase() + " · " + android.text.format.Formatter.formatFileSize(context, file.length()))
                  Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(file.lastModified())),
                      style = MaterialTheme.typography.bodySmall)
                }
                val starred = stars[file.name] == true
                TextButton(modifier = Modifier.size(48.dp), onClick = {
                  if (starred) {
                    stars.remove(file.name)
                    prefs.edit().remove(file.name).apply()
                  } else {
                    stars[file.name] = true
                    prefs.edit().putBoolean(file.name, true).apply()
                  }
                }) { Text(if (starred) "★" else "☆") }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun OriginalActions(file: File, process: (android.net.Uri) -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var saving by remember { mutableStateOf(false) }
  var saved by remember { mutableStateOf(false) }
  var message by remember { mutableStateOf("") }
  val marks = remember(file) {
    context.getSharedPreferences("bookmarks", 0).getStringSet(file.name, emptySet()).orEmpty()
        .mapNotNull { it.toLongOrNull() }.sorted()
  }
  if (marks.isNotEmpty()) Text("Bookmarks · " + marks.joinToString { "%d:%02d".format(it/60000, it/1000%60) })
  val uri = remember(file) { FileProvider.getUriForFile(context, context.packageName + ".originals", file) }
  Row {
    TextButton(enabled = !saving && !saved, onClick = {
      saving = true
      message = "Verifying gallery copy…"
      scope.launch {
        try {
          withContext(Dispatchers.IO) { saveGalleryCopy(context, file) }
          saved = true
          message = "Saved to Vanta Lens in your gallery"
        } catch (e: Exception) {
          message = "Could not save copy. Original kept."
        } finally { saving = false }
      }
    }) { Text(if (saved) "Saved" else "Save to gallery") }
    TextButton(onClick = {
      val share = Intent(Intent.ACTION_SEND).setType(file.mediaType())
          .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      runCatching { context.startActivity(Intent.createChooser(share, "Share original")) }
          .onFailure { message = "Sharing unavailable" }
    }) { Text("Share") }
  }
  if (file.extension.lowercase() in setOf("mp4", "mov", "mkv", "webm", "heic", "heif", "jpg", "jpeg", "png", "webp")) {
    WifiAction(file)
    androidx.compose.material3.Button(onClick = { process(uri) }, modifier = Modifier.fillMaxWidth()) {
      Text("Open in AI Workspace")
    }
  }
  if (message.isNotEmpty()) Text(message)
}

@Composable
internal fun MediaReview(
    title: String,
    original: File,
    onClose: () -> Unit,
    onExport: () -> Unit,
    result: File? = null,
    onProcess: ((android.net.Uri) -> Unit)? = null,
) {
  var showResult by remember(original, result) { mutableStateOf(result != null) }
  val displayed = if (showResult) result ?: original else original
  var position by remember(original, result) { mutableStateOf(0) }
  var player by remember(original, result) { mutableStateOf<VideoView?>(null) }
  fun select(processed: Boolean) {
    if (showResult == processed) return
    position = player?.currentPosition ?: position
    showResult = processed
  }
  Dialog(onDismissRequest = onClose) {
    Surface(shape = MaterialTheme.shapes.large) {
      Column(
          Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (result != null) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !showResult, onClick = { select(false) }, label = { Text("Original") })
            FilterChip(selected = showResult, onClick = { select(true) }, label = { Text("Processed") })
          }
        }
        key(displayed) {
          LocalMediaPreview(displayed, position, { player = it }, { if (player === it) player = null })
          val details by produceState("", displayed) {
            value = withContext(Dispatchers.IO) { runCatching { displayed.mediaDetails() }.getOrDefault("") }
          }
          if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall)
        }
        if (onProcess != null) OriginalActions(original, onProcess)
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
private fun LocalMediaPreview(
    file: File,
    startAt: Int,
    onPlayer: (VideoView) -> Unit,
    onRelease: (VideoView) -> Unit,
) {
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
                setOnPreparedListener { ready ->
                  if (startAt <= 0) seekTo(1)
                  else ready.seekTo(startAt.coerceAtMost((duration - 1).coerceAtLeast(1)).toLong(),
                      android.media.MediaPlayer.SEEK_CLOSEST)
                }
                setVideoPath(file.absolutePath)
                player = this
                onPlayer(this)
              }
            },
            onRelease = { view ->
              onRelease(view)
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
