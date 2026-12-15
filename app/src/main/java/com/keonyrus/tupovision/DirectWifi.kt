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
import java.io.DataInputStream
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
  private fun connection(context: Context, path: String): HttpsURLConnection {
    val json = JSONObject(config(context).readText())
    return (URL("https://${host(json)}:48716/$path").openConnection() as HttpsURLConnection).apply {
      sslSocketFactory = socket(json)
      instanceFollowRedirects = false
      connectTimeout = 10_000
      setRequestProperty("Authorization", "Bearer " + json.getString("token"))
    }
  }

  fun presets(context: Context): Set<String> {
    val connection = connection(context, "presets")
    try {
      connection.readTimeout = 12_000
      when (connection.responseCode) {
        404, 501 -> return setOf("original", "studio-4k", "studio-finish", "studio-sdr", "cinema-hdr",
            "steady-color", "auto-light", "low-light-pro")
        200 -> {
          val length = connection.contentLength
          check(length in 1..4096)
          val payload = ByteArray(length)
          DataInputStream(connection.inputStream).use { it.readFully(payload) }
          val presets = JSONObject(payload.decodeToString()).getJSONArray("presets")
          return (0 until presets.length()).map(presets::getString).toSet()
        }
        else -> error("PC pairing was not accepted")
      }
    } finally { connection.disconnect() }
  }

  suspend fun send(context: Context, file: File, mode: String, progress: (String) -> Unit): File? {
    val hash = sha(file)
    val connection = connection(context, "$mode/$hash.${file.extension.lowercase()}")
    try {
      connection.requestMethod = "POST"
      connection.readTimeout = if (mode.contains("seedvr2")) 3_600_000 else 900_000
      connection.doOutput = true
      connection.setFixedLengthStreamingMode(file.length())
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
  var refresh by remember { mutableIntStateOf(0) }
  var checked by remember { mutableStateOf(false) }
  var supported by remember { mutableStateOf<Set<String>>(emptySet()) }
  val paired = DirectWifi.config(context).isFile
  val signal by produceState<VideoSignal?>(null, file) {
    value = if (file.isMovie()) withContext(Dispatchers.IO) { videoSignal(file) } else null
  }
  LaunchedEffect(paired, refresh) {
    if (!paired) return@LaunchedEffect
    checked = false
    supported = emptySet()
    supported = withContext(Dispatchers.IO) { runCatching { DirectWifi.presets(context) }.getOrDefault(emptySet()) }
    checked = true
  }
  val pairing = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) scope.launch {
      message = runCatching {
        withContext(Dispatchers.IO) { DirectWifi.pair(context, uri) }
        refresh++
        "PC paired"
      }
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
  val sourceSignal = signal
  val choices = sourceSignal?.let { PcFinishing.choices(it, supported) }.orEmpty()
  val recommended = sourceSignal?.let { PcFinishing.recommended(it, supported) }
  if (recommended != null && sourceSignal != null) {
    Button(enabled = !busy, onClick = { finish(recommended.id) }, modifier = androidx.compose.ui.Modifier.fillMaxWidth()) {
      Text(if (busy) "Finishing on PC…" else PcFinishing.action(recommended, sourceSignal))
    }
    Text(recommended.description, style = MaterialTheme.typography.bodySmall)
  }
  OutlinedButton(enabled = !busy, onClick = { open = true }) {
    Text(if (paired && choices.isNotEmpty()) "More PC presets" else "Direct Wi-Fi")
  }
  DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
    if ("original" in supported) DropdownMenuItem(text = { Text("Back up original") }, onClick = { finish("original") })
    for (preset in choices) DropdownMenuItem(text = { Text(preset.label) }, onClick = { finish(preset.id) })
    if (paired && checked && supported.isEmpty()) {
      DropdownMenuItem(text = { Text("Retry PC connection") }, onClick = {
        open = false
        refresh++
      })
    }
    DropdownMenuItem(text = { Text("Pair with trusted PC file") }, onClick = {
      open = false
      pairing.launch(arrayOf("application/json"))
    })
  }
  if (paired && !checked) Text("Checking Wi-Fi receiver…", style = MaterialTheme.typography.bodySmall)
  if (paired && checked && supported.isEmpty()) Text("Open Vanta Lens Wi-Fi on your PC, then retry.",
      style = MaterialTheme.typography.bodySmall)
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
