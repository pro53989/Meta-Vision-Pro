package com.keonyrus.tupovision

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import java.io.File
import java.util.UUID

internal object NativeMedia {
  fun list(context: Context): List<File> =
      File(context.filesDir, "originals").listFiles().orEmpty()
          .filter { it.isFile && it.extension != "partial" }.sortedByDescending { it.lastModified() }

  fun import(context: Context, uri: Uri): File {
    val resolver = context.contentResolver
    val mime = resolver.getType(uri).orEmpty()
    require(mime.startsWith("image/") || mime.startsWith("video/")) { "Select a photo or video" }
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        ?.takeIf { it.matches(Regex("[a-z0-9]{2,8}")) }
        ?: throw IllegalArgumentException("Unsupported media type: $mime")
    val directory = File(context.filesDir, "originals")
    check(directory.isDirectory || directory.mkdirs()) { "Cannot create originals directory" }
    val target = File(directory, "${System.currentTimeMillis()}-${UUID.randomUUID()}.$extension")
    val staging = File(directory, "${target.name}.partial")
    try {
      val bytes = checkNotNull(resolver.openInputStream(uri)) { "Cannot open selected media" }.use { input ->
        staging.outputStream().use { input.copyTo(it) }
      }
      check(bytes > 0 && staging.renameTo(target)) { "Cannot finalize imported original" }
      return target
    } finally {
      staging.delete()
    }
  }
}
