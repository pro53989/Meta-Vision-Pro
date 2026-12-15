package com.keonyrus.tupovision

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

internal class LensPreferences(context: Context) {
  private val prefs = context.getSharedPreferences("appearance", 0)
  private val entries = mutableStateMapOf<String,Int>().apply {
    prefs.all.forEach { (key, value) -> if (value is Int) put(key,value) }
  }
  fun number(key: String, default: Int = 0) = entries[key] ?: default
  fun flag(key: String, default: Boolean = false) = number(key, if (default) 1 else 0) == 1
  fun set(key: String, value: Int) {
    entries[key] = value
    prefs.edit().putInt(key,value).apply()
  }
  fun reset() { entries.clear(); prefs.edit().clear().apply() }
}

internal val LocalLens = staticCompositionLocalOf<LensPreferences> { error("Missing preferences") }

@Composable
internal fun LensTheme(options: LensPreferences, content: @Composable () -> Unit) {
  val dark = when(options.number("theme")) {
    1 -> false
    2 -> isSystemInDarkTheme()
    else -> true
  }
  val accent = if (dark) listOf(0xFF91BAFF,0xFF65E4CF,0xFFC2AAFF,0xFFCCFF59,0xFFFFB590)
      else listOf(0xFF185BC6,0xFF006C62,0xFF6940B5,0xFF446600,0xFFA43F0B)
  val color = Color(accent[options.number("accent")])
  val bg = if (options.flag("black")) Color.Black else Color(0xFF0C1018)
  val palette = if (dark) darkColorScheme(
      primary=color, onPrimary=Color(0xFF091523), surface=bg, background=bg,
      surfaceContainerHighest=Color(0xFF1C2331), surfaceVariant=Color(0xFF1C2331),
      surfaceContainer=Color(0xFF151C29), surfaceContainerHigh=Color(0xFF222C3C),
      secondaryContainer=Color(0xFF30415B), onSecondaryContainer=Color.White,
      onSurface=Color(0xFFF4F7FE), onBackground=Color(0xFFF4F7FE),
      onSurfaceVariant=Color(0xFFB2C0D6), outline=Color(0xFF596780))
    else lightColorScheme(primary=color, onPrimary=Color.White, surface=Color(0xFFF3F6FC),
      background=Color(0xFFF3F6FC), surfaceVariant=Color.White, surfaceContainerHighest=Color.White,
      surfaceContainer=Color.White, onSurface=Color(0xFF111C30), onBackground=Color(0xFF111C30),
      secondaryContainer=Color(0xFFD8E7FF), onSecondaryContainer=Color(0xFF11223C))
  val density = LocalDensity.current
  CompositionLocalProvider(LocalLens provides options,
      LocalDensity provides Density(density.density, density.fontScale * listOf(1f,1.1f,1.2f)[options.number("scale")])) {
    MaterialTheme(colorScheme=palette, shapes=Shapes(medium=RoundedCornerShape(20.dp),large=RoundedCornerShape(26.dp)),content=content)
  }
}

@Composable
internal fun AppearanceSettings(options: LensPreferences, storage: () -> Unit) {
  @Composable fun select(key: String, label: String, choices: List<String>) {
    Choice(label, "", choices[options.number(key)], choices) { options.set(key,it) }
  }
  @Composable fun toggle(key: String, title: String, help: String, default: Boolean = false) {
    OptionSwitch(title, help, options.flag(key, default)) { options.set(key, if (it) 1 else 0) }
  }
  Button(onClick=storage, modifier=Modifier.fillMaxWidth()) { Text("Manage storage") }
  Card {
    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
      Text("Appearance", style=MaterialTheme.typography.titleLarge)
      select("theme","Theme",listOf("Dark","Light","Follow phone"))
      select("accent","Accent",listOf("Ocean","Mint","Iris","Lime","Sunset"))
      select("scale","Text size",listOf("Standard","Larger","Largest"))
      toggle("black","True black","Use a black background in dark mode.")
      toggle("dense","Compact home","Use less space between controls.")
      toggle("art","Glasses illustration","Show the glasses on your home screen.",true)
      toggle("tips","Shortcut descriptions","Show subtitles on the home screen.",true)
      toggle("storage","Storage shortcut","Show storage on your home screen.",true)
      toggle("thumbs","Library thumbnails","Turn off to browse with less memory.",true)
      select("order","Library order",listOf("Newest","Oldest","Largest"))
      TextButton(onClick=options::reset) { Text("Reset appearance & layout") }
    }
  }
}

@Composable
private fun GlassesArt(modifier: Modifier) {
  Canvas(modifier) {
    val scale = minOf(size.width / 320f,size.height / 110f)
    withTransform({
      translate((size.width-320f*scale)/2,(size.height-110f*scale)/2)
      scale(scale,scale,Offset.Zero)
    }) {
      drawOval(Color(0x4A001948),Offset(28f,94f),androidx.compose.ui.geometry.Size(264f,12f))
      val arm = Path().apply { moveTo(11f,28f); lineTo(102f,4f); quadraticTo(123f,0f,143f,17f) }
      val shape = Path().apply {
        moveTo(10f,26f); cubicTo(43f,17f,103f,19f,146f,28f)
        lineTo(139f,65f); cubicTo(135f,93f,117f,99f,79f,99f)
        cubicTo(46f,99f,31f,95f,25f,74f); close()
      }
      fun side() {
        drawPath(arm,Color(0xFF152036),style=Stroke(9f,cap=StrokeCap.Round))
        drawPath(shape, Brush.linearGradient(listOf(Color(0xFF506890),Color(0xFF1E324F),Color(0xFF0C1827)),
            Offset(30f,18f),Offset(94f,112f)))
        drawPath(shape,Color(0xFF091120),style=Stroke(10f,join=StrokeJoin.Round))
        drawLine(Color(0x296DDFFF),Offset(56f,33f),Offset(36f,57f),4f)
        drawLine(Color(0x296DDFFF),Offset(67f,33f),Offset(39f,68f),2f)
        drawCircle(Color(0xFF060D18),11f,Offset(17f,31f))
        drawCircle(Color(0xFF7D99B9),6f,Offset(17f,31f),style=Stroke(1.5f))
        drawCircle(Color(0xFF90D9FF),2f,Offset(15f,29f))
      }
      side()
      scale(-1f,1f,Offset(160f,0f)) { side() }
      drawPath(Path().apply { moveTo(143f,35f); quadraticTo(160f,27f,177f,35f) },
          Color(0xFF091120),style=Stroke(12f))
    }
  }
}

@Composable
internal fun LensDashboard(state: UiState, camera: () -> Unit, workspace: () -> Unit, actionLabel: String,
    action: () -> Unit, library: () -> Unit, hands: () -> Unit, page: (String) -> Unit) {
  val prefs = LocalLens.current
  val scheme = MaterialTheme.colorScheme
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Image(painterResource(R.drawable.vanta_mark), null, Modifier.size(42.dp).background(Color(0xFF2658EC),CircleShape))
    Spacer(Modifier.width(10.dp))
    Text("Vanta Lens", fontWeight = FontWeight.Bold, style=MaterialTheme.typography.headlineSmall,modifier=Modifier.weight(1f))
    TextButton(onClick={page("Settings")}) { Text("Settings") }
  }
  Surface(shape=RoundedCornerShape(28.dp), color=Color(0xFF113377)) {
    Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(
        Color(0xFF102657),Color(0xFF2357C0),Color(0xFF489CC6)))).padding(18.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment=Alignment.CenterVertically) {
        Text("Ray-Ban Meta", color=Color.White, fontWeight=FontWeight.SemiBold,
            style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
        Text(if (state.hasActiveDevice) "● Connected" else if (state.registered) "○ Offline" else "Link needed",
            color=Color.White, style=MaterialTheme.typography.labelMedium,
            modifier=Modifier.background(Color(0x42000B29),CircleShape).padding(horizontal=11.dp,vertical=6.dp))
      }
      if (CameraMode.handsFree) {
        val handsStatus = when {
          CameraMode.recording -> "Recording video"
          CameraMode.pausedForMeta -> "Paused for Meta capture"
          CameraMode.micStandbyReady -> "Listening for a whistle · camera off"
          CameraMode.handsMicOnly -> if (CameraMode.active) "Starting video" else CameraMode.status
          CameraMode.handsReady -> CameraMode.bufferLine.ifEmpty { "Whistle controls ready" }
          else -> "Armed · waiting for glasses"
        }
        Text(handsStatus, color = Color.White, style = MaterialTheme.typography.bodySmall)
      }
      if (prefs.flag("art",true)) GlassesArt(Modifier.fillMaxWidth().height(if (prefs.flag("dense")) 90.dp else 118.dp))
      Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick=action,modifier=Modifier.weight(1f),contentPadding=PaddingValues(8.dp),
            colors=ButtonDefaults.buttonColors(containerColor=Color.White,contentColor=Color(0xFF133472))) { Text(actionLabel) }
        if (state.registered && !state.running) Button(onClick=hands,modifier=Modifier.weight(1f),
            colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF102756),contentColor=Color.White)) {
          Text(if (CameraMode.handsFree) "Hands-free armed" else "Hands-free")
        }
      }
    }
  }
  @Composable fun RowScope.tile(title: String, detail: String, icon: Int, onClick: () -> Unit) {
    Surface(onClick=onClick,shape=RoundedCornerShape(22.dp),color=scheme.surfaceVariant,modifier=Modifier.weight(1f)) {
      Column(Modifier.padding(if (prefs.flag("dense")) 13.dp else 17.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(28.dp)) {
          val w=size.width
          val ink=scheme.primary
          val stroke=Stroke(2.dp.toPx())
          when (icon) {
            0 -> { drawRoundRect(ink,Offset(1f,w*.22f),androidx.compose.ui.geometry.Size(w-2,w*.63f),
                androidx.compose.ui.geometry.CornerRadius(w*.14f),stroke); drawCircle(ink,w*.17f,Offset(w*.5f,w*.535f),style=stroke) }
            1 -> { drawRoundRect(ink,Offset(2f,2f),androidx.compose.ui.geometry.Size(w-4,w-4),
                androidx.compose.ui.geometry.CornerRadius(w*.18f),stroke); drawCircle(ink,w*.08f,Offset(w*.68f,w*.32f))
                drawLine(ink,Offset(w*.12f,w*.78f),Offset(w*.39f,w*.5f),stroke.width)
                drawLine(ink,Offset(w*.39f,w*.5f),Offset(w*.8f,w*.9f),stroke.width) }
            2 -> for(i in 0..4) {
              val h=listOf(.15f,.33f,.46f,.27f,.12f)[i]
              drawLine(ink,Offset(w*(.1f+i*.2f),w*(.5f-h)),Offset(w*(.1f+i*.2f),w*(.5f+h)),stroke.width,StrokeCap.Round)
            }
            else -> for(i in 0..2) {
              drawLine(ink,Offset(w*.1f,w*(.2f+i*.3f)),Offset(w*.9f,w*(.2f+i*.3f)),stroke.width,StrokeCap.Round)
              drawCircle(ink,w*.11f,Offset(w*(if(i==1) .68f else .35f),w*(.2f+i*.3f)))
            }
          }
        }
        Text(title, fontWeight=FontWeight.SemiBold, style=MaterialTheme.typography.titleMedium)
        if (prefs.flag("tips",true)) Text(detail,style=MaterialTheme.typography.bodySmall,color=scheme.onSurfaceVariant)
      }
    }
  }
  Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
    tile("Camera","Photo & video",0,camera)
    tile("Originals","Browse & share",1,library)
  }
  Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
    tile("Assistant",if (state.liveMode) "Gemini Live" else "ChatGPT",2) { page("Assistant") }
    tile("AI Workspace","Edit with your PC",3,workspace)
  }
  if (prefs.flag("storage",true)) OutlinedButton(onClick={page("Storage")}, modifier=Modifier.fillMaxWidth()) { Text("Manage storage") }
}

@Composable
internal fun StandbyFinder(label: String) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Image(painterResource(R.drawable.vanta_mark), null, Modifier.size(112.dp))
    Text(label, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, style = MaterialTheme.typography.labelMedium,
        letterSpacing = 2.sp, color = Color(0xFFB2C0D6))
  }
}
