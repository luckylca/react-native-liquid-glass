package io.github.luckylca.liquidglass.core.shader

import java.util.Locale
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The pinned WebGL renderer's `generateGaussianDisc(16)` backdrop kernel,
 * expressed as an AGSL pre-pass. Coordinates and weights use the same decimal
 * precision as the reference's generated GLSL constants.
 */
internal object ReferenceBackdropBlurShader {
    const val CONTENT = "content"
    const val RADIUS = "blurRadiusPx"
    const val SIZE = "sourceSizePx"

    val SOURCE: String by lazy {
        val taps = gaussianDiscTaps(16)
        buildString {
            appendLine("uniform shader $CONTENT;")
            appendLine("uniform float $RADIUS;")
            appendLine("uniform float2 $SIZE;")
            appendLine("half4 main(float2 coord) {")
            appendLine("    float4 sum = float4(0.0);")
            taps.forEach { (x, y, weight) ->
                appendLine(
                    "    sum += $CONTENT.eval(clamp(coord + float2(${fmtOffset(x)}, ${fmtOffset(y)}) * $RADIUS, " +
                        "float2(0.5), $SIZE - float2(0.5))) * ${fmtWeight(weight)};",
                )
            }
            appendLine("    return half4(sum);")
            appendLine("}")
        }
    }

    private data class Tap(val x: Float, val y: Float, val weight: Float)

    private fun gaussianDiscTaps(count: Int): List<Tap> {
        val goldenAngle = Math.PI * (3.0 - sqrt(5.0))
        val raw = (0 until count).map { index ->
            val t = (index + 0.5) / count
            val radius = 3.0 * sqrt(t)
            val angle = index * goldenAngle
            val x = radius * cos(angle)
            val y = radius * sin(angle)
            Triple(x, y, exp(-0.5 * (x * x + y * y)))
        }
        val weightSum = raw.sumOf { it.third }
        return raw.map { (x, y, weight) ->
            Tap(x.toFloat(), y.toFloat(), (weight / weightSum).toFloat())
        }
    }

    private fun fmtOffset(value: Float): String = String.format(Locale.US, "%.6f", value)
    private fun fmtWeight(value: Float): String = String.format(Locale.US, "%.8f", value)
}
