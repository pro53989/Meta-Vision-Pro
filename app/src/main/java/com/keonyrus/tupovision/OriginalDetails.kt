package com.keonyrus.tupovision

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.security.MessageDigest
import java.security.DigestInputStream

internal fun File.mediaType() = MimeTypeMap.getSingleton()
    .getMimeTypeFromExtension(extension.lowercase()) ?: "application/octet-stream"

internal fun File.isMovie() = mediaType().startsWith("video/")

internal fun File.mediaDetails(): String {
  if (!isMovie()) {
    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(absolutePath, info)
    return if (info.outWidth > 0) "${info.outWidth} × ${info.outHeight}" else ""
  }
  return MediaMetadataRetriever().use { reader ->
    reader.setDataSource(absolutePath)
    fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull()
    val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
    val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
    val rotation = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
    val rotated = rotation == 90L || rotation == 270L
    val displayedWidth = if (rotated) height else width
    val displayedHeight = if (rotated) width else height
    val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
    val frameCount = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
    val measuredFps = if (frameCount != null && frameCount > 0 && duration != null && duration > 0)
      frameCount * 1000.0 / duration else null
    val bitrate = number(MediaMetadataRetriever.METADATA_KEY_BITRATE)
    val audio = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
    val transfer = number(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)
    listOfNotNull(
        if (displayedWidth != null && displayedHeight != null) "$displayedWidth × $displayedHeight" else null,
        measuredFps?.let { "%.1f fps".format(it) },
        duration?.let { "%d:%02d".format(it / 60000, it / 1000 % 60) },
        bitrate?.let { "%.2f Mbps".format(it / 1_000_000.0) },
        when (audio) {
          "yes" -> "Audio"
          "no" -> "Video only"
          else -> null
        },
        when (transfer?.toInt()) {
          android.media.MediaFormat.COLOR_TRANSFER_HLG -> "HLG HDR"
          android.media.MediaFormat.COLOR_TRANSFER_ST2084 -> "PQ HDR"
          else -> null
        },
    ).joinToString(" · ")
  }
}

internal fun saveGalleryCopy(context: Context, file: File) {
  val resolver = context.contentResolver
  val video = file.isMovie()
  val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
  val values = ContentValues().apply {
    put(MediaStore.MediaColumns.DISPLAY_NAME, "Vanta-${file.name}")
    put(MediaStore.MediaColumns.MIME_TYPE, file.mediaType())
    put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Vanta Lens" else "Pictures/Vanta Lens")
    put(MediaStore.MediaColumns.IS_PENDING, 1)
  }
  val uri = checkNotNull(resolver.insert(collection, values))
  try {
    val original = MessageDigest.getInstance("SHA-256")
    val copy = MessageDigest.getInstance("SHA-256")
    DigestInputStream(file.inputStream(), original).use { input ->
      checkNotNull(resolver.openOutputStream(uri)).use { out ->
        check(input.copyTo(out, 65536) == file.length())
      }
    }
    DigestInputStream(checkNotNull(resolver.openInputStream(uri)), copy).use { input ->
      val buffer = ByteArray(65536)
      while (input.read(buffer) != -1) Unit
    }
    check(original.digest().contentEquals(copy.digest())) { "Copy verification failed" }
    values.clear()
    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
    check(resolver.update(uri, values, null, null) == 1)
  } catch (e: Exception) {
    resolver.delete(uri, null, null)
    throw e
  }
}
