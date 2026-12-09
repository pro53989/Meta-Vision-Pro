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

internal class PreviewGrade {
  val parameters = mutableStateListOf<Float>().apply { repeat(7) { add(0f) } }

  fun apply(view: TextureView) {
    if (Build.VERSION.SDK_INT < 33) return
    if (parameters.all { it == 0f }) view.setRenderEffect(null)
    else view.setRenderEffect(effect(parameters))
  }

  @RequiresApi(33)
  private fun effect(values: List<Float>): RenderEffect {
    val shader = RuntimeShader(
        """
        uniform shader image;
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
          return half4(half3(clamp(rgb, 0.0, 1.0)), pixel.a);
        }
        """.trimIndent(),
    )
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
    listOf("Brightness", "Gamma", "Shadows", "Highlights", "Contrast", "Saturation", "White balance")
        .forEachIndexed { index, label ->
          Text(label)
          Slider(value = grade.parameters[index], onValueChange = { grade.parameters[index] = it }, valueRange = -1f..1f)
        }
    TextButton(onClick = { grade.parameters.indices.forEach { grade.parameters[it] = 0f } }) { Text("Reset preview") }
  }
}
