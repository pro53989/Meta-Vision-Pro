package com.keonyrus.tupovision

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF0B0D10)
private val Slate = Color(0xFF191D21)
internal val LensColors = darkColorScheme(
    primary = Accent, onPrimary = Ink, primaryContainer = Color(0xFF36451E),
    onPrimaryContainer = Accent, secondary = Color(0xFFA6D9FF),
    secondaryContainer = Color(0xFF273647), onSecondaryContainer = Color(0xFFE4F2FF),
    background = Ink, surface = Ink, surfaceVariant = Slate, surfaceContainerHighest = Slate,
    surfaceContainer = Color(0xFF15191D), surfaceContainerHigh = Color(0xFF20262B),
    onBackground = Color(0xFFF6F8F8), onSurface = Color(0xFFF6F8F8),
    onSurfaceVariant = Color(0xFFB3BFC6), outline = Color(0xFF667179),
)

@Composable
internal fun LensDashboard(connected: Boolean, linked: Boolean, camera: () -> Unit, workspace: () -> Unit, actionLabel: String, action: () -> Unit, library: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Image(painterResource(R.drawable.vanta_mark), null, Modifier.size(52.dp))
    Text("VANTA", fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
    Text(" LENS", fontSize = 22.sp, fontWeight = FontWeight.Light, letterSpacing = 1.sp)
    Spacer(Modifier.weight(1f))
    Text(if (connected) "● Online" else if (linked) "○ Offline" else "○ Unlinked",
        color = if (connected) Accent else LensColors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
  }
  Surface(onClick = camera, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = Accent) {
    Box {
      Canvas(Modifier.matchParentSize()) {
        val c = Offset(size.width * .87f, size.height * .46f)
        val radius = size.height * .71f
        val shade = Ink.copy(alpha = .44f)
        for (i in 0..5) drawCircle(shade, radius * (.32f + .135f*i), c, style = Stroke(1.dp.toPx()))
        for (i in 0 until 90) rotate(i*4f, c) {
          drawLine(shade, c + Offset(0f, radius * .86f),
              c + Offset(0f, radius * if (i%5 == 0) .99f else .92f), 1.dp.toPx())
        }
        drawCircle(Ink, radius * .27f, c)
        drawCircle(Color.White, radius * .05f, c - Offset(radius*.08f, radius*.08f))
        drawRect(Brush.horizontalGradient(0f to Accent, .49f to Accent, .78f to Color.Transparent))
      }
      Column(Modifier.padding(20.dp).fillMaxWidth(.72f)) {
        Text("01  /  CAPTURE", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(20.dp))
        Text("Camera", fontWeight = FontWeight.Black, fontSize = 32.sp, lineHeight = 36.sp)
        Text("Photo  ·  Video  ·  Originals", style = MaterialTheme.typography.bodySmall)
      }
    }
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(onClick = action, modifier = Modifier.weight(1.35f), contentPadding = PaddingValues(8.dp)) {
      Text(actionLabel)
    }
    OutlinedButton(onClick = library, modifier = Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
      Text("Originals")
    }
  }
  Surface(onClick = workspace, color = Slate, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("02  /  STUDIO", fontFamily = FontFamily.Monospace, color = LensColors.secondary,
            style = MaterialTheme.typography.labelMedium)
        Text("AI Workspace", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Text("Send originals to your PC for processing", style = MaterialTheme.typography.bodySmall,
            color = LensColors.onSurfaceVariant)
      }
      Text("↗", fontSize = 26.sp, color = LensColors.secondary)
    }
  }
}

@Composable
internal fun StandbyFinder(label: String) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Image(painterResource(R.drawable.vanta_mark), null, Modifier.size(92.dp))
    Text(label, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium,
        letterSpacing = 2.sp, color = LensColors.onSurfaceVariant)
  }
}
