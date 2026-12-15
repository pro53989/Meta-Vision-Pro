package com.keonyrus.tupovision

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.TextureView
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*

internal class PreviewGrade(private val options: CameraOptions) {
  val parameters = mutableStateListOf<Float>().apply { repeat(7) { add(options.value("grade$it") / 100f) } }

  var bypass by mutableStateOf(false)
  fun save() {
    parameters.forEachIndexed { i, value -> options.set("grade$i", Math.round(value * 100)) }
  }

  fun look(values: List<Float>) {
    parameters.indices.forEach { parameters[it] = values[it] }
    bypass = false
    save()
  }

  private var cached: RuntimeShader? = null

  fun apply(view: TextureView, zebra: Boolean) {
    if (Build.VERSION.SDK_INT < 33) return
    val values = if (bypass) List(7) { 0f } else parameters
    if (!zebra && values.all { it == 0f }) view.setRenderEffect(null)
    else view.setRenderEffect(effect(values, zebra))
  }

  @RequiresApi(33)
  private fun effect(values: List<Float>, zebra: Boolean): RenderEffect {
    val shader = cached ?: RuntimeShader(
        """
        uniform shader image;
        uniform float zebra;
        uniform float4 tone;
        uniform float3 color;
        half4 main(float2 xy) {
          half4 pixel = image.eval(xy);
          float3 rgb = max(float3(pixel.rgb), 0.0);
          rgb *= exp2(tone.x);
          rgb = pow(rgb, float3(exp2(-tone.y)));
          float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
          rgb += tone.z * 0.35 * pow(clamp(1.0-luma, 0.0, 1.0), 3.0) * clamp(luma*4.0, 0.0, 1.0);
          rgb += tone.w * 0.25 * smoothstep(0.45, 1.0, luma);
          rgb = (rgb - 0.5) * exp2(color.x) + 0.5;
          luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
          rgb = mix(float3(luma), rgb, 1.0 + color.y);
          rgb *= float3(1.0 + color.z * 0.25, 1.0, 1.0 - color.z * 0.25);
          if (zebra > 0.5 && max(rgb.r, max(rgb.g, rgb.b)) >= 0.98 && fract((xy.x+xy.y)/16.0) < 0.5)
            return half4(1.0, 0.12, 0.0, 1.0);
          return half4(half3(clamp(rgb, 0.0, 1.0)), pixel.a);
        }
        """.trimIndent(),
    )
    cached = shader
    shader.setFloatUniform("zebra", if (zebra) 1f else 0f)
    shader.setFloatUniform("tone", values[0], values[1], values[2], values[3])
    shader.setFloatUniform("color", values[4], values[5], values[6])
    return RenderEffect.createRuntimeShaderEffect(shader, "image")
  }
}

@Composable
internal fun PreviewGradeControls(grade: PreviewGrade) {
  if (Build.VERSION.SDK_INT < 33) return
  var visible by remember { mutableStateOf(false) }
  TextButton(onClick = { visible = !visible }) {
    Text(if (visible) "Hide preview adjustments" else "Preview adjustments")
  }
  if (visible) Column {
    OptionSwitch("Show original", "Compare with the ungraded preview. Saved files always retain original color.", grade.bypass) { grade.bypass = it }
    androidx.compose.foundation.layout.Row {
      TextButton(onClick = { grade.look(listOf(.4f, .2f, .45f, -.4f, -.12f, .05f, 0f)) }) { Text("Shadows") }
      TextButton(onClick = { grade.look(listOf(-.15f, 0f, .1f, -.45f, .12f, -.1f, .16f)) }) { Text("Warm") }
      TextButton(onClick = { grade.look(List(7) { 0f }) }) { Text("Reset") }
    }
    listOf("Brightness", "Gamma", "Shadows", "Highlights", "Contrast", "Saturation", "White balance")
        .forEachIndexed { index, label ->
          Text("$label  ${"%.2f".format(grade.parameters[index])}")
          Slider(enabled = !grade.bypass, onValueChangeFinished = grade::save, value = grade.parameters[index], onValueChange = { grade.parameters[index] = it }, valueRange = -1f..1f)
        }
  }
}
