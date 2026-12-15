package com.keonyrus.tupovision

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.content.Intent
import java.security.MessageDigest
import android.webkit.MimeTypeMap
import java.io.File
import java.util.UUID

internal object NativeMedia {
  // A crash between MP4 finalization and rename can leave a complete clip hidden.
  // Never publish an unfinished container or overwrite another take.
  fun recover(context: Context, started: Long): Int {
    val folder = File(context.filesDir, "originals")
    return folder.listFiles().orEmpty().count { part ->
      if (!part.name.endsWith(".mp4.partial") || part.lastModified() >= started || !part.isFile) return@count false
      val target = File(folder, part.name.removeSuffix(".partial"))
      if (target.exists()) return@count false
      val extractor = android.media.MediaExtractor()
      try {
        extractor.setDataSource(part.absolutePath)
        val video = (0 until extractor.trackCount).firstOrNull {
          extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: return@count false
        extractor.selectTrack(video)
        extractor.sampleSize > 0 && extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0 &&
            !target.exists() && part.renameTo(target)
      } catch (_: Exception) {
        false
      } finally { extractor.release() }
    }
  }

  fun list(context: Context): List<File> =
      File(context.filesDir, "originals").listFiles().orEmpty()
          .filter { it.isFile && it.extension != "partial" }.sortedByDescending { it.lastModified() }

  private fun prefs(context: Context) = context.getSharedPreferences("import_folder", 0)
  fun folder(context: Context) = prefs(context).getString("tree", null)?.let(Uri::parse)

  fun watch(context: Context, tree: Uri?) {
    val old = folder(context)
    if (tree == old) return
    val flag = Intent.FLAG_GRANT_READ_URI_PERMISSION
    if (tree != null) context.contentResolver.takePersistableUriPermission(tree, flag)
    prefs(context).edit().putString("tree", tree?.toString()).apply()
    if (old != null) runCatching { context.contentResolver.releasePersistableUriPermission(old, flag) }
  }

  fun scan(context: Context, tree: Uri): List<Pair<Uri, String>> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val keys = arrayOf("document_id", "mime_type", "_size", "last_modified")
    val results = mutableListOf<Pair<Uri, String>>()
    val index = prefs(context)
    checkNotNull(context.contentResolver.query(children, keys, null, null, null)).use { cursor ->
      while (cursor.moveToNext()) {
        val mime = cursor.getString(1) ?: continue
        if (!mime.startsWith("video/") && !mime.startsWith("image/")) continue
        val size = cursor.getLong(2)
        if (size <= 0) continue
        val modified = cursor.getLong(3)
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
        val id = "seen-$uri-$size-$modified"
        if (!index.getBoolean(id, false)) results.add(uri to id)
      }
    }
    return results
  }

  fun seen(context: Context, id: String) = prefs(context).edit().putBoolean(id,true).apply()

  fun import(context: Context, uri: Uri): File? {
    val resolver = context.contentResolver
    val mime = resolver.getType(uri).orEmpty()
    require(mime.startsWith("image/") || mime.startsWith("video/")) { "Select a photo or video" }
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        ?.takeIf { it.matches(Regex("[a-z0-9]{2,8}")) }
        ?: throw IllegalArgumentException("Unsupported media type: $mime")
    val directory = File(context.filesDir, "originals")
    check(directory.isDirectory || directory.mkdirs()) { "Cannot create originals directory" }
    val temp = File(directory, "${UUID.randomUUID()}.partial")
    val reserve = CameraOptions(context).policy.reserveMiB * 1048576L
    try {
      val checksum = MessageDigest.getInstance("SHA-256")
      checkNotNull(resolver.openInputStream(uri)) { "Cannot open selected media" }.use { input ->
        temp.outputStream().use { output ->
          val buffer = ByteArray(128 * 1024)
          var blocks = 0
          while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (blocks++ % 16 == 0) check(directory.usableSpace > reserve + 2097152) { "Storage reserve reached" }
            checksum.update(buffer, 0, count)
            output.write(buffer, 0, count)
          }
        }
      }
      check(temp.length() > 0) { "Empty media" }
      val hash = checksum.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
      val existing = prefs(context).getString(hash,null)
      if (existing != null && File(directory,existing).isFile) return null
      val target = File(directory, "${System.currentTimeMillis()}-${UUID.randomUUID()}.$extension")
      check(temp.renameTo(target))
      prefs(context).edit().putString(hash, target.name).apply()
      return target
    } finally { temp.delete() }
  }
}
