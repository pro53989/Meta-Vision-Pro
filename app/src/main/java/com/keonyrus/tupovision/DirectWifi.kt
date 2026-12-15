package com.keonyrus.tupovision

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import javax.net.ssl.*
import kotlinx.coroutines.*
import org.json.JSONObject

internal object DirectWifi {
  fun config(context: Context) = File(context.filesDir, "lens-wifi.json")
  private fun socket(json: JSONObject): SSLSocketFactory {
    val certificate = CertificateFactory.getInstance("X.509").generateCertificate(
        Base64.decode(json.getString("certificate"), Base64.DEFAULT).inputStream())
    val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
      load(null)
      setCertificateEntry("paired", certificate)
    }
    val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
    return SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
  }
  private fun host(json: JSONObject): String {
    val ip = json.getString("host")
    require(ip.matches(Regex("[0-9]{1,3}([.][0-9]{1,3}){3}")) && java.net.InetAddress.getByName(ip).isSiteLocalAddress)
    require(json.getString("token").matches(Regex("[a-f0-9]{64}")))
    return ip
  }
  fun pair(context: Context, uri: Uri) {
    val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
      val buffer = ByteArray(8193)
      var used = 0
      while (used < buffer.size) {
        val n = stream.read(buffer,used,buffer.size-used)
        if (n <= 0) break
        used += n
      }
      buffer.copyOf(used)
    }
    require(bytes.size < 8193)
    val json = JSONObject(String(bytes))
    host(json)
    socket(json)
    val temp = File(context.filesDir, "wifi-pair.partial")
    temp.writeBytes(bytes)
    check(temp.renameTo(config(context)))
  }
  private fun sha(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buffer = ByteArray(128*1024)
      while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        md.update(buffer,0,count)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
  }
  suspend fun send(context: Context, file: File, mode: String, progress: (String) -> Unit): File? {
    val json = JSONObject(config(context).readText())
    val hash = sha(file)
    val url = URL("https://${host(json)}:48716/$mode/$hash.${file.extension.lowercase()}")
    val connection = url.openConnection() as HttpsURLConnection
    try {
      connection.sslSocketFactory = socket(json)
      connection.instanceFollowRedirects = false
      connection.requestMethod = "POST"
      connection.connectTimeout = 10000
      connection.readTimeout = if (mode.contains("seedvr2")) 3_600_000 else 900_000
      connection.doOutput = true
      connection.setFixedLengthStreamingMode(file.length())
      connection.setRequestProperty("Authorization", "Bearer " + json.getString("token"))
      file.inputStream().use { input ->
        connection.outputStream.use { out ->
          val buffer = ByteArray(128*1024)
          var sent = 0L
          var last = -1L
          while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer,0,count)
            sent += count
            val percent = sent*100/file.length()
            if (percent != last) {
              last = percent
              progress("Sending · $percent%")
            }
          }
        }
      }
      progress("Waiting for PC…")
      check(connection.responseCode == 200) { "PC declined transfer or processing (${connection.responseCode})" }
      val expected = connection.getHeaderField("X-Content-SHA256")
      if (mode == "original" || expected == hash) {
        check(hash == expected)
        return null
      }
      check(connection.getHeaderField("X-Extension") == "mp4")
      progress("Receiving processed copy…")
      val folder = File(context.filesDir, "enhanced").also { it.mkdirs() }
      val result = File(folder, "$hash-$mode.mp4")
      if (result.exists() && sha(result) == expected) return result
      val destination = if (!result.exists()) result else File(folder, "${java.util.UUID.randomUUID()}-$mode.mp4")
      stageOriginal(destination) { temp ->
        connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it, 128*1024) } }
        check(sha(temp) == expected)
      }
      return destination
    } finally { connection.disconnect() }
  }
}

@Composable
internal fun WifiAction(file: File) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var open by remember { mutableStateOf(false) }
  var busy by remember { mutableStateOf(false) }
  var message by remember { mutableStateOf("") }
  val history = remember { context.getSharedPreferences("wifi_returns", 0) }
  var result by remember(file) { mutableStateOf(history.getString(file.name, null)?.let {
    File(File(context.filesDir, "enhanced"), it).takeIf { saved -> saved.isFile }
  }) }
  var review by remember { mutableStateOf(false) }
  val pairing = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) scope.launch {
      message = runCatching { withContext(Dispatchers.IO) { DirectWifi.pair(context,uri) }; "PC paired" }
          .getOrElse { "Invalid pairing file" }
    }
  }
  fun finish(mode: String) {
    open = false
    busy = true
    message = "Checking original…"
    scope.launch {
      try {
        val copy = withContext(Dispatchers.IO) { DirectWifi.send(context, file, mode) { message = it } }
        if (copy != null) {
          history.edit().putString(file.name, copy.name).apply()
          result = copy
          review = true
        }
        message = if (copy == null) "Verified on PC · original retained" else "Processed copy ready"
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        message = "Transfer or processing failed. Check the Vanta Lens Wi-Fi window on your PC."
      } finally {
        busy = false
      }
    }
  }
  val paired = DirectWifi.config(context).isFile
  if (paired && file.isMovie()) {
    Button(enabled = !busy, onClick = { finish("studio-4k") }, modifier = androidx.compose.ui.Modifier.fillMaxWidth()) {
      Text(if (busy) "Finishing on PC…" else "Finish on PC · 4K")
    }
    Text("Clean up and upscale. Keeps HLG for HDR originals and saves a separate copy.",
        style = MaterialTheme.typography.bodySmall)
  }
  OutlinedButton(enabled = !busy, onClick = { open = true }) {
    Text(if (paired && file.isMovie()) "More PC presets" else "Direct Wi-Fi")
  }
  DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
    if (paired) {
      val modes = mutableMapOf("original" to "Back up original")
      if (file.isMovie()) modes.putAll(mapOf(
        "topaz-proteus-4k" to "Topaz Proteus · 4K SDR",
        "seedvr2-4k" to "SeedVR2 · 4K SDR",
        "topaz-seedvr2-4k" to "Topaz + SeedVR2 · 4K SDR",
        "studio-finish" to "Studio Finish · same resolution",
        "studio-sdr" to "Studio SDR · Rec.709",
        "cinema-hdr" to "Cinema HDR · HLG source",
        "steady-color" to "Steady Color",
        "auto-light" to "Auto Low Light",
        "low-light-pro" to "Low Light Pro",
      ))
      for ((mode, name) in modes) DropdownMenuItem(text = { Text(name) }, onClick = { finish(mode) })
    }
    DropdownMenuItem(text = { Text("Pair with trusted PC file") }, onClick = {
      open = false
      pairing.launch(arrayOf("application/json"))
    })
  }
  if (message.isNotBlank()) Text(message)
  result?.let { processed ->
    TextButton(onClick = { review = true }) { Text("Review processed copy") }
    if (review) MediaReview("Wi-Fi result", file, onClose = { review = false }, onExport = {
      scope.launch {
        message = runCatching { withContext(Dispatchers.IO) { saveGalleryCopy(context, processed) }; "Copy saved to gallery" }
            .getOrElse { "Copy could not be saved" }
        review = false
      }
    }, result = processed)
  }
}
