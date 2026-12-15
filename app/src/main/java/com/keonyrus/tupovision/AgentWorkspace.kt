package com.keonyrus.tupovision

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object AgentJobs {
  fun root(context: Context): File = File(context.filesDir, "agent_jobs").also {
    check(it.isDirectory || it.mkdirs()) { "Could not create the workspace queue" }
  }

  fun list(context: Context): List<File> =
      root(context).listFiles().orEmpty()
          .filter { it.isDirectory && File(it, "task.json").isFile }
          .sortedByDescending { it.lastModified() }

  fun json(path: File): JSONObject? =
      runCatching { JSONObject(path.readText()) }.getOrNull()

  fun create(context: Context, uri: Uri, instructions: String, preset: String? = null): File {
    val extension = when (context.contentResolver.getType(uri)) {
      "video/mp4" -> "mp4"
      "video/quicktime" -> "mov"
      "video/x-matroska" -> "mkv"
      "video/webm" -> "webm"
      "image/heic", "image/heif" -> "heic"
      "image/jpeg" -> "jpg"
      "image/png" -> "png"
      "image/webp" -> "webp"
      else -> error("Choose an MP4, MOV, MKV, WebM, HEIC, JPEG, PNG or WebP file")
    }
    require(instructions.isNotBlank() && instructions.length <= 8000) { "Enter processing instructions" }
    val directory = File(root(context), UUID.randomUUID().toString())
    check(directory.mkdir() && File(directory, "requests").mkdir()) { "Could not create job" }
    val name = "source.$extension"
    val target = File(directory, name)
    val hash = MessageDigest.getInstance("SHA-256")
    try {
      val count = checkNotNull(context.contentResolver.openInputStream(uri)) { "Cannot read media" }.use { input ->
        target.outputStream().use { out ->
          java.security.DigestOutputStream(out, hash).use { input.copyTo(it) }
        }
      }
      check(count > 0L) { "The selected file is empty" }
      val checksum = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
      if (preset != null) request(directory, "render-preset", "preset", preset)
      writeJson(File(directory, "task.json"), JSONObject().put("media", name)
          .put("instructions", instructions.trim()).put("sha256", checksum))
    } catch (error: Exception) {
      target.delete()
      val requests = File(directory, "requests")
      requests.listFiles().orEmpty().forEach { it.delete() }
      requests.delete()
      directory.delete()
      throw error
    }
    return directory
  }

  fun request(job: File, action: String, key: String, value: String) {
    val requests = File(job, "requests")
    writeJson(File(requests, "${UUID.randomUUID()}.json"), JSONObject().put("action", action).put(key, value))
  }

  fun export(context: Context, source: File, uri: Uri, checksum: String) {
    check(source.isFile && source.name.matches(Regex("result\\.(mp4|mov|mkv|webm|heic|jpg|png|webp)"))) {
      "No completed result is available"
    }
    val hash = MessageDigest.getInstance("SHA-256")
    source.inputStream().use { input ->
      val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
      var count = input.read(buffer)
      while (count >= 0) {
        hash.update(buffer, 0, count)
        count = input.read(buffer)
      }
    }
    val actual = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    check(actual == checksum) { "The result did not pass SHA-256 verification" }
    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
      source.inputStream().use { it.copyTo(output) }
    }
  }

  private fun writeJson(file: File, data: JSONObject) {
    val stage = File(file.parentFile, "${file.name}.partial")
    try {
      stage.writeText(data.toString())
      check(stage.renameTo(file)) { "Could not publish workspace data" }
    } finally {
      stage.delete()
    }
  }
}

@Composable
internal fun AgentWorkspaceScreen(context: Context, initialMedia: Uri?, onBack: () -> Unit) {
  BackHandler(onBack = onBack)
  var media by remember { mutableStateOf(initialMedia) }
  var instructions by remember { mutableStateOf("") }
  var job by remember { mutableStateOf<File?>(null) }
  var jobs by remember { mutableStateOf<List<File>>(emptyList()) }
  var snapshot by remember { mutableStateOf<JSONObject?>(null) }
  var online by remember { mutableStateOf(false) }
  var capabilities by remember { mutableStateOf<JSONObject?>(null) }
  var message by remember { mutableStateOf("") }
  var pending by remember { mutableStateOf(false) }
  var requestPending by remember { mutableStateOf(false) }
  var exportFile by remember { mutableStateOf<Pair<File, String>?>(null) }
  var reviewOpen by remember(job) { mutableStateOf(false) }
  var presetMenu by remember(job) { mutableStateOf(false) }
  var presetToApprove by remember(job) { mutableStateOf<Pair<String, String>?>(null) }
  val scope = rememberCoroutineScope()
  val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { media = it ?: media }
  val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    if (result.resultCode == Activity.RESULT_OK) {
      val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
      if (!text.isNullOrBlank()) instructions = listOf(instructions, text).filter { it.isNotBlank() }.joinToString("\n").take(8000)
    }
  }
  val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
    val file = exportFile
    exportFile = null
    if (uri != null && file != null) scope.launch {
      message = runCatching {
        withContext(Dispatchers.IO) { AgentJobs.export(context, file.first, uri, file.second) }
        "Result saved"
      }.getOrElse { it.message ?: "Could not save result" }
    }
  }
  LaunchedEffect(job) {
    snapshot = null
    requestPending = false
    while (true) {
      val selection = job
      val (list, state, info) = withContext(Dispatchers.IO) {
        Triple(AgentJobs.list(context), selection?.let { AgentJobs.json(File(it, "status.json")) },
            AgentJobs.json(File(AgentJobs.root(context), "capabilities.json")))
      }
      online = withContext(Dispatchers.IO) {
        val pulse = File(AgentJobs.root(context), ".online").lastModified()
        System.currentTimeMillis() - pulse in 0L..30_000L
      }
      jobs = list
      if (state?.toString() != snapshot?.toString()) requestPending = false
      snapshot = state
      capabilities = info
      delay(1500)
    }
  }

  fun send(action: String, key: String, value: String) {
    val selected = job ?: return
    requestPending = true
    scope.launch {
      runCatching { withContext(Dispatchers.IO) { AgentJobs.request(selected, action, key, value) } }
          .onFailure {
            requestPending = false
            message = it.message ?: "Could not queue action"
          }
    }
  }

  Column(
      Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    TextButton(onClick = onBack) { Text("Back") }
    Text("AI Workspace", style = MaterialTheme.typography.headlineSmall)
    if (online) Text("● PC connected", color = Accent)
    else Text("PC offline · Open Vanta Lens Bridge on your PC. Use the same Wi-Fi with Wireless debugging enabled, or connect USB. Jobs stay queued.")
    if (online && capabilities == null) Text("Checking PC tools…")
    if (online && capabilities != null) {
      val tools = capabilities?.optJSONObject("tools")
      if (tools != null) {
        val installed = tools.keys().asSequence().filter { tools.optBoolean(it) }.joinToString(", ")
        Text(if (installed.isEmpty()) "No supported PC tools detected" else "PC tools · $installed")
      }
    }
    if (message.isNotBlank()) Text(message)

    if (job == null) {
      if (media != null && media == initialMedia) {
        Text("Camera original selected · ${media?.lastPathSegment?.substringAfterLast('.')?.uppercase()}", color = Accent)
      }
      OutlinedButton(enabled = !pending, onClick = {
        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
      }) { Text(if (media == null) "Choose photo or video" else "Change selected media") }
      OutlinedTextField(
          value = instructions, onValueChange = { instructions = it.take(8000) },
          modifier = Modifier.fillMaxWidth(), label = { Text("Processing instructions") },
      )
      TextButton(onClick = {
        runCatching {
          voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
              .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
              .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag()))
        }.onFailure { message = "Speech recognition is unavailable" }
      }) { Text("Dictate instructions") }
      fun enqueue(preset: String? = null) {
        val selected = media ?: return
        pending = true
        message = "Copying gallery original"
        val task = if (preset == "studio-4k") "Studio 4K finish. Keep the original and source color range. Clean up noise and preserve audio."
          else instructions
        scope.launch {
          try {
            job = withContext(Dispatchers.IO) { AgentJobs.create(context, selected, task, preset) }
            media = null
            instructions = ""
            message = ""
          } catch (error: Exception) {
            message = error.message ?: "Could not create job"
          } finally {
            pending = false
          }
        }
      }
      if (media?.let { context.contentResolver.getType(it)?.startsWith("video/") } == true) {
        val studioSupported = capabilities?.optJSONArray("presets")?.toString()?.contains("\"studio-4k\"") == true
        Button(enabled = !pending && studioSupported, onClick = { enqueue("studio-4k") }) {
          Text("Finish on PC · 4K")
        }
        if (!studioSupported) Text("Start the updated Vanta Lens Bridge to use Studio Finish.",
            style = MaterialTheme.typography.bodySmall)
      }
      OutlinedButton(enabled = media != null && instructions.isNotBlank() && !pending, onClick = { enqueue() }) {
        Text("Queue for PC")
      }
      if (!pending && jobs.isNotEmpty()) {
        Text("Processing history", style = MaterialTheme.typography.titleMedium)
        jobs.forEach { saved ->
          val task = remember(saved) { AgentJobs.json(File(saved, "task.json")) }
          TextButton(onClick = { job = saved; message = "" }) {
            Text(task?.optString("instructions")?.take(85).orEmpty().ifBlank { "Workspace job" })
          }
        }
      }
    } else {
      TextButton(onClick = { job = null; message = "" }) { Text("All jobs") }
      val selected = job
      val task = remember(selected) { selected?.let { AgentJobs.json(File(it, "task.json")) } }
      Text(task?.optString("instructions").orEmpty())
      val sourceName = task?.optString("media").orEmpty()
      val phase = snapshot?.optString("phase").orEmpty()
      Text(if (requestPending) "Request queued for PC" else snapshot?.optString("message") ?: "Waiting for PC transfer")
      val eta = snapshot?.optLong("eta_seconds", -1) ?: -1
      if (phase == "processing" && eta > 0) {
        val time = if (eta >= 60) "${(eta + 59) / 60} min" else "$eta sec"
        Text("About $time left in this pass", color = Accent)
      }
      val ready = phase in setOf("ready", "approval", "complete", "error") && !requestPending
      Text("Starting an agent sends instructions and technical metadata to its provider. Media stays on your phone and PC.")
      for ((agent, label) in listOf("codex" to "Codex", "antigravity" to "Antigravity")) {
        val agentInfo = capabilities?.optJSONObject("agents")?.optJSONObject(agent)
        val description = when {
          agentInfo == null -> "Waiting for PC"
          !agentInfo.optBoolean("installed") -> "Unavailable"
          !agentInfo.optBoolean("authenticated") -> "Sign in on PC"
          !agentInfo.optBoolean("available") -> agentInfo.optString("reason", "Unavailable")
          else -> "Ready"
        }
        TextButton(enabled = ready && agentInfo?.optBoolean("available") == true, onClick = {
          send("plan", "agent", agent)
        }) { Text("$label · $description") }
      }
      if (phase == "approval") snapshot?.optJSONObject("proposal")?.let { proposal ->
        Text(proposal.optString("summary"))
        Button(enabled = ready, onClick = {
          send("render", "proposal", proposal.optString("id"))
        }) { Text("Approve ${proposal.optString("preset")}") }
      }
      val availablePresets = capabilities?.optJSONArray("presets")
      val video = sourceName.substringAfterLast('.') in setOf("mp4", "mov", "mkv", "webm")
      if (video && availablePresets != null) {
        val labels = mapOf(
            "steady-color" to "Steady Color · exposure + WB",
            "auto-light" to "Auto Low Light",
            "low-light-pro" to "Low Light Pro",
            "cinema-hdr" to "Cinema HDR",
            "pro-log" to "Prepare for Resolve",
            "cinema-4k" to "Cinema 4K",
            "topaz-proteus-4k" to "Topaz Proteus · 4K SDR",
            "seedvr2-4k" to "SeedVR2 · 4K SDR",
            "topaz-seedvr2-4k" to "Topaz + SeedVR2 · 4K SDR",
            "studio-finish" to "Studio Finish · same resolution",
            "studio-4k" to "Studio 4K · keep source color",
            "studio-sdr" to "Studio SDR · Rec.709",
        )
        Box {
          OutlinedButton(enabled = ready, onClick = { presetMenu = true }) { Text("Choose PC preset") }
          DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
            for (index in 0 until availablePresets.length()) {
              val id = availablePresets.optString(index)
              val label = labels[id] ?: continue
              DropdownMenuItem(text = { Text(label) }, onClick = {
                presetMenu = false
                presetToApprove = id to label
              })
            }
          }
        }
      }
      presetToApprove?.let { (id, label) ->
        AlertDialog(
            onDismissRequest = { presetToApprove = null },
            title = { Text(label) },
            text = { Text(when (id) {
              "steady-color" -> "Reduce exposure and color shifts in a separate copy. Best with steady framing. Scene changes can affect the result."
              "topaz-seedvr2-4k" -> "Clean up compression in Topaz at 2×, then refine at the same size in SeedVR2 before the final 4K export. The PC shows progress for each pass."
              "seedvr2-4k" -> "Use temporal SeedVR2 restoration before a 4K export. Some textures may be reconstructed."
              "topaz-proteus-4k" -> "Use the installed Topaz Proteus model to clean up and upscale a Rec.709 video. For HLG, choose Studio 4K."
              "studio-4k" -> "Denoise and upscale to a 3840-pixel long edge. Keep the aspect ratio, audio and source dynamic range."
              "studio-sdr" -> "Create a Rec.709 delivery copy. HLG originals are tone-mapped."
              "auto-light" -> "Measure the opening scene. Dark clips get an SDR low-light copy. Other clips return unchanged."
              else -> "Run this preset on the PC using a copy of your original?"
            }) },
            confirmButton = {
              TextButton(enabled = ready, onClick = {
                presetToApprove = null
                send("render-preset", "preset", id)
              }) { Text("Run preset") }
            },
            dismissButton = { TextButton(onClick = { presetToApprove = null }) { Text("Cancel") } },
        )
      }
      if (phase != "complete") OutlinedButton(enabled = ready, onClick = {
        send("render", "proposal", "original")
      }) { Text("Return original") }
      if (phase == "complete" && selected != null) {
        val resultName = snapshot?.optString("result").orEmpty()
        if (resultName.matches(Regex("result\\.(mp4|mov|mkv|webm|heic|jpg|png|webp)"))) {
          val completed = File(selected, resultName)
          val saveResult = {
            exportFile = completed to snapshot?.optString("sha256").orEmpty()
            export.launch("Meta-Vision-${selected.name.take(8)}.${completed.extension}")
          }
          val original = File(selected, sourceName)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (sourceName.startsWith("source.") && original.isFile) {
              OutlinedButton(onClick = { reviewOpen = true }) { Text("Review result") }
            }
            Button(onClick = saveResult) { Text("Save result") }
          }
          if (reviewOpen) MediaReview(
              title = "Review result",
              original = original,
              result = completed,
              onClose = { reviewOpen = false },
              onExport = saveResult,
          )
        }
      }
    }
  }
}
