package io.github.luckylca.liquidglass.core.shader

import io.github.luckylca.liquidglass.backdrop.internal.GlassFrame
import io.github.luckylca.liquidglass.core.GlassOpticalInsets
import io.github.luckylca.liquidglass.core.geometry.G2RoundedRectangle

/**
 * Packs one surface's reference parameters into the layout the shared pass reads.
 *
 * The multi-shape shader cannot index uniform arrays (AGSL requires constant
 * indices), so per-shape values arrive through a parameter texture instead. The
 * layout is exactly [ReferenceParityMultiShapeShader.uniforms]: one pixel per
 * uniform, four channels, shapes laid out side by side. Values are the same
 * expressions the per-surface renderer sets as uniforms, so the shared pass draws
 * the same maths rather than a lookalike.
 */
internal object ReferenceGlassUniforms {
    val ORDER: List<Pair<String, String>> get() = ReferenceParityMultiShapeShader.uniforms

    val SLOTS: Int get() = ReferenceParityMultiShapeShader.SLOTS

    private val G2_POINT = Regex("""g2Point(\d+)""")

    fun createBuffer(): FloatArray = FloatArray(SLOTS * 4)

    fun fill(frame: GlassFrame, insets: GlassOpticalInsets, out: FloatArray) {
        require(out.size >= SLOTS * 4) { "buffer too small: ${out.size}" }
        val points = G2RoundedRectangle.sdfControlPoints(frame.widthPx, frame.heightPx, frame.cornerRadiusPx)
        val red = android.graphics.Color.red(frame.tintColor) / 255f
        val green = android.graphics.Color.green(frame.tintColor) / 255f
        val blue = android.graphics.Color.blue(frame.tintColor) / 255f
        val tintAlpha = android.graphics.Color.alpha(frame.tintColor) / 255f
        val surfaceRed = android.graphics.Color.red(frame.surfaceColor) / 255f
        val surfaceGreen = android.graphics.Color.green(frame.surfaceColor) / 255f
        val surfaceBlue = android.graphics.Color.blue(frame.surfaceColor) / 255f
        val surfaceAlpha = android.graphics.Color.alpha(frame.surfaceColor) / 255f
        val trackOff = frame.referenceToggleTrackColorOff
        val trackOn = frame.referenceToggleTrackColorOn
        val solid = frame.referenceToggleSolidBackdropColor

        for (index in ORDER.indices) {
            val base = index * 4
            val name = ORDER[index].second
            val pointIndex = G2_POINT.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()
            when {
                pointIndex != null -> {
                    out[base] = points.getOrElse(pointIndex * 2) { 0f }
                    out[base + 1] = points.getOrElse(pointIndex * 2 + 1) { 0f }
                }
                else -> when (name) {
                    "glassOrigin" -> { out[base] = insets.left; out[base + 1] = insets.top }
                    "glassSize" -> { out[base] = frame.widthPx; out[base + 1] = frame.heightPx }
                    "glassRadius" -> out[base] = frame.cornerRadiusPx
                    "refractionHeight" -> out[base] = frame.refractionHeightPx
                    "refractionAmount" -> out[base] = frame.refractionAmountPx
                    "depthEffect" -> out[base] = if (frame.referenceDepthEffect) 1f else 0f
                    "contentScale" -> { out[base] = frame.contentScaleX; out[base + 1] = frame.contentScaleY }
                    "contentOffset" -> { out[base] = frame.contentOffsetXPx; out[base + 1] = frame.contentOffsetYPx }
                    "layerScale" -> { out[base] = frame.layerScaleX; out[base + 1] = frame.layerScaleY }
                    "layerTranslation" -> { out[base] = frame.layerTranslationXPx; out[base + 1] = frame.layerTranslationYPx }
                    "dispersion" -> out[base] = frame.dispersion.coerceIn(0f, 1f)
                    "saturation" -> out[base] = frame.saturation
                    "brightness" -> out[base] = frame.brightness
                    "contrast" -> out[base] = frame.contrast
                    "tint" -> {
                        out[base] = red
                        out[base + 1] = green
                        out[base + 2] = blue
                        out[base + 3] = tintAlpha
                    }
                    "tintAlpha" -> out[base] = frame.tintAlpha
                    "surfaceColor" -> {
                        out[base] = surfaceRed
                        out[base + 1] = surfaceGreen
                        out[base + 2] = surfaceBlue
                        out[base + 3] = surfaceAlpha
                    }
                    "displacementOnly" -> out[base] = if (frame.displacementOnlyDebug) 1f else 0f
                    "toggleBackdropEnabled" -> out[base] = if (frame.referenceToggleBackdropEnabled) 1f else 0f
                    "toggleFraction" -> out[base] = frame.referenceToggleFraction
                    "toggleTrackColorOff" -> {
                        out[base] = android.graphics.Color.red(trackOff) / 255f
                        out[base + 1] = android.graphics.Color.green(trackOff) / 255f
                        out[base + 2] = android.graphics.Color.blue(trackOff) / 255f
                        out[base + 3] = android.graphics.Color.alpha(trackOff) / 255f
                    }
                    "toggleTrackColorOn" -> {
                        out[base] = android.graphics.Color.red(trackOn) / 255f
                        out[base + 1] = android.graphics.Color.green(trackOn) / 255f
                        out[base + 2] = android.graphics.Color.blue(trackOn) / 255f
                        out[base + 3] = android.graphics.Color.alpha(trackOn) / 255f
                    }
                    "toggleTrackSize" -> {
                        out[base] = frame.referenceToggleTrackWidthPx
                        out[base + 1] = frame.referenceToggleTrackHeightPx
                    }
                    "toggleInset" -> out[base] = 2f * frame.densityScale
                    "toggleBlurRadius" -> out[base] = frame.blurRadiusPx
                    "togglePressProgress" -> out[base] = frame.interactionProgress
                    "toggleUseSolid" -> out[base] = if (frame.referenceToggleUseSolidBackdropColor) 1f else 0f
                    "toggleSolidColor" -> {
                        out[base] = android.graphics.Color.red(solid) / 255f
                        out[base + 1] = android.graphics.Color.green(solid) / 255f
                        out[base + 2] = android.graphics.Color.blue(solid) / 255f
                        out[base + 3] = android.graphics.Color.alpha(solid) / 255f
                    }
                }
            }
        }
    }
}
