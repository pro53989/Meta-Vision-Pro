package com.keonyrus.tupovision

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

internal data class StoredItem(val file: File, val group: String, val size: Long, val time: Long)
internal class MediaStorage(directory: File) {
  private val root = directory.canonicalFile
  private val groups = mapOf("originals" to "Originals", "enhanced" to "Processed", "agent_jobs" to "Workspace")
  fun scan(): List<StoredItem> = buildList {
    for ((dir,label) in groups) {
      val folder = File(root,dir)
      folder.walkTopDown().onEnter { it.canonicalFile == it.absoluteFile }.filter {
        it.isFile && it.canonicalFile == it.absoluteFile
      }.forEach { file ->
        add(StoredItem(file, if (file.extension=="partial") "Unfinished" else label,file.length(),file.lastModified()))
      }
      File(root,"trash/$dir").listFiles().orEmpty().filter { it.isFile && it.canonicalFile == it.absoluteFile }.forEach {
        add(StoredItem(it,"Trash",it.length(),it.lastModified()))
      }
    }
  }

  fun change(item: StoredItem, operation: String) {
    val file = item.file
    require(file.isFile && file.canonicalFile == file.absoluteFile && file.length() == item.size &&
        file.lastModified() == item.time && file.extension != "partial")
    val dir = checkNotNull(file.parentFile).name
    require(dir == "originals" || dir == "enhanced")
    val source = File(root,dir)
    val trash = File(root,"trash/$dir")
    require(source.canonicalFile == source.absoluteFile && trash.canonicalFile == trash.absoluteFile)
    val inTrash = file.parentFile == trash
    require(if (operation == "Move to trash") file.parentFile == source else inTrash)
    if (operation == "Delete forever") {
      check(file.delete())
      return
    }
    require(operation == "Restore" || operation == "Move to trash")
    val to = if (inTrash) source else trash
    check(to.isDirectory || to.mkdirs())
    val dest = File(to,file.name)
    check(!dest.exists() && file.renameTo(dest))
  }
}

@Composable
internal fun StoragePage(back: () -> Unit) {
  val context = LocalContext.current
  val storage = remember { MediaStorage(context.filesDir) }
  val scope = rememberCoroutineScope()
  val options = remember { CameraOptions(context) }
  val colors = listOf(Accent,Color(0xFF2AB997),Color(0xFF9C85EB),Color(0xFFFAB663),Color(0xFFEB7188))
  val groups = listOf("Originals","Processed","Workspace","Unfinished","Trash")
  var category by remember { mutableStateOf("") }
  var revision by remember { mutableIntStateOf(0) }
  var entries by remember { mutableStateOf<List<StoredItem>?>(null) }
  var free by remember { mutableLongStateOf(0L) }
  var capacity by remember { mutableLongStateOf(0L) }
  var pending by remember { mutableStateOf<Pair<StoredItem,String>?>(null) }
  var busy by remember { mutableStateOf(false) }
  var message by remember { mutableStateOf("") }
  val fmt: (Long) -> String = { Formatter.formatFileSize(context,it) }
  val counts = remember(entries) { groups.map { group -> entries.orEmpty().filter { it.group == group } } }
  val sizes = remember(counts) { counts.map { items -> items.sumOf { it.size } } }
  val total = sizes.sum()
  val list = remember(counts,category) { counts.getOrNull(groups.indexOf(category)).orEmpty().sortedByDescending { it.size } }
  LaunchedEffect(revision,CameraMode.libraryRevision) {
    val (files, available, volume) = withContext(Dispatchers.IO) {
      val volumeStats = android.os.StatFs(context.filesDir.absolutePath)
      Triple(storage.scan(), volumeStats.availableBytes, volumeStats.totalBytes)
    }
    entries = files
    free = available
    capacity = volume
  }
  fun up() {
    if (category.isEmpty()) back() else { category=""; message="" }
  }
  BackHandler { up() }
  LazyColumn(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=18.dp),
      verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=14.dp)) {
    item {
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        TextButton(onClick=::up) { Text(if (category.isEmpty()) "‹  Home" else "‹  Storage") }
        TextButton(onClick={ revision++ }) { Text("Refresh") }
      }
      Text(category.ifEmpty { "Storage" },style=MaterialTheme.typography.headlineMedium)
      if (entries == null) CircularProgressIndicator()
      if (message.isNotBlank()) Text(message,color=Accent)
    }
    if (category.isEmpty()) {
      item {
        Card {
          Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if (capacity > 0) {
              Text("${fmt(free)} available", style = MaterialTheme.typography.titleLarge)
              Text("of ${fmt(capacity)} total on this phone volume", style = MaterialTheme.typography.bodyMedium)
              LinearProgressIndicator(
                  progress = { (free.toDouble() / capacity).toFloat().coerceIn(0f,1f) },
                  modifier = Modifier.fillMaxWidth())
            }
            HorizontalDivider()
            Text("${fmt(total)} in Vanta Lens",style=MaterialTheme.typography.titleMedium)
            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
              var x = 0f
              for ((i,amount) in sizes.withIndex()) {
                val width = size.width * (amount.toFloat()/total.coerceAtLeast(1))
                drawRect(colors[i], Offset(x,0f),Size(width,size.height))
                x += width
              }
            }
            Text("Includes local media and jobs. Gallery exports and PC backups are separate.",
                style=MaterialTheme.typography.bodySmall)
          }
        }
      }
      items(groups) { group ->
        val i = groups.indexOf(group)
        Surface(onClick={category=group;message=""},shape=MaterialTheme.shapes.medium,
            color=MaterialTheme.colorScheme.surfaceVariant) {
          Row(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("●  ",color=colors[i])
            Text(group,Modifier.weight(1f))
            Text("${fmt(sizes[i])}   ›")
          }
        }
      }
      item {
        val reserves=listOf(128,256,512,1024,2048,4096)
        Choice("Space reserve","Applied to camera recording and imports.",
            "${options.policy.reserveMiB} MiB",reserves.map { "$it MiB" }) { options.set("reserve",reserves[it]) }
        Text("Moving items to Trash preserves them. Only permanent deletion frees space. Nothing expires automatically.",
            style=MaterialTheme.typography.bodySmall)
      }
    } else {
      item {
        Text("${list.size} files · largest first")
        if (category == "Workspace") Text("Protected task history and working copies. Review jobs in AI Workspace.")
        if (category == "Unfinished") Text("Partial files are protected during transfer and recovery.")
        if (category == "Trash") Text("Deleted items can be restored until you delete them forever.")
      }
      items(list,key={it.file.path}) { item ->
        Card {
          Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
              if (category in listOf("Trash","Originals","Processed") && LocalLens.current.flag("thumbs",true)) {
                Thumbnail(item.file)
                Spacer(Modifier.width(10.dp))
              }
              Text("${item.file.extension.uppercase()}  ·  ${fmt(item.size)}",style=MaterialTheme.typography.titleMedium)
            }
            Text(DateFormat.getDateTimeInstance().format(Date(item.time)),style=MaterialTheme.typography.bodySmall)
            Text(item.file.name,style=MaterialTheme.typography.bodySmall,maxLines=2)
            if (category in listOf("Trash","Originals","Processed")) Row {
              val actions = if (category=="Trash") listOf("Restore","Delete forever") else listOf("Move to trash")
              actions.forEach { op ->
                TextButton(enabled = !busy && CameraMode.importProgress.isBlank(), onClick = { pending = item to op }) {
                  Text(op,color=if (op=="Delete forever") MaterialTheme.colorScheme.error else Accent)
                }
              }
            }
          }
        }
      }
    }
  }
  pending?.let { (item,op) ->
    AlertDialog(onDismissRequest={pending=null},title={Text("$op?")},text={
      Text("${item.file.name} · ${fmt(item.size)}" + when(op) {
        "Delete forever" -> "\nThis permanently removes this local file. It may be your only copy."
        "Restore" -> "\nReturn this file to its original location."
        else -> "\nYou can restore this file from Trash."
      })
    },confirmButton={ TextButton(onClick={
      pending = null
      busy = true
      scope.launch {
        message = runCatching { withContext(Dispatchers.IO) { storage.change(item,op) }; "Storage updated" }
            .getOrElse { "Could not change this file. Refresh and retry." }
        busy = false
        revision++
      }
    }) { Text(op) } },dismissButton={ TextButton(onClick={pending=null}) { Text("Cancel") } })
  }
}
