package com.newhu.liquidglass.core

import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import kotlin.math.min

/** One rounded-rectangle glass shape, in provider pixel coordinates. */
data class SharedGlassShape(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val radiusPx: Float,
    val refractionHeightPx: Float,
    val refractionAmountPx: Float,
    val dispersion: Float,
    val surfaceRed: Float,
    val surfaceGreen: Float,
    val surfaceBlue: Float,
    val tintAlpha: Float,
    val highlightAlpha: Float,
    val highlightWidthPx: Float,
    val saturation: Float,
)

/** Implemented by glass surfaces that can be composited by the shared pass. */
interface SharedPassGlassSurface {
    /** Null when this surface must keep the exact per-surface renderer. */
    fun sharedPassShape(): SharedGlassShape?
}

/**
 * Draws every eligible glass shape with a single RuntimeShader pass over one
 * recorded scene.
 *
 * Cost model that motivated this: each consumer used to replay the provider
 * display list through its own effect, so glass cost scaled with page size times
 * surface count. Here the scene is drawn once into the pass node and the shader
 * evaluates all shapes per pixel, so cost scales with screen area.
 */
object SharedGlassPass {
    /**
     * Off until the pass node's coordinate space matches the recorded scene.
     * With it on, the region the pass covers shows a rectangular seam where the
     * shader's identity path fails to reproduce the scene exactly, so the tab bar
     * gains a visible edge. Measured with it on: p50 15.70ms against 17.45ms.
     */
    /**
     * Disabled: the pass is structurally right and cheap, but the shader is a
     * first approximation and does not reproduce the reference optics - on Home it
     * paints a visibly larger, flatter panel around the tab bar. Correctness comes
     * before the frames this would buy.
     */
    const val ENABLED = false

    private var passNode: RenderNode? = null
    private var shader: RuntimeShader? = null
    private var uniforms = UniformBuffer()

    private class UniformBuffer {
        var rects = FloatArray(SharedGlassPassShader.MAX_SHAPES * 4)
        var params = FloatArray(SharedGlassPassShader.MAX_SHAPES * 4)
        var colors = FloatArray(SharedGlassPassShader.MAX_SHAPES * 4)
        var styles = FloatArray(SharedGlassPassShader.MAX_SHAPES * 4)
    }

    private var validated = false

    /**
     * Builds the generated multi-shape reference shader once and links it, so a
     * compile failure surfaces in logcat instead of at the first frame needing it.
     */
    fun validateMultiShapeShader() {
        if (validated) return
        validated = true
        try {
            val source = com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.SOURCE
            val shader = RuntimeShader(source)
            RenderEffect.createRuntimeShaderEffect(shader, "content")
            android.util.Log.i(
                "LiquidGlassShared",
                "multi-shape reference shader linked: chars=" + source.length +
                    " uniforms=" + com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.uniformNames.size,
            )
        } catch (error: Throwable) {
            val generated = com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.SOURCE
            val lines = generated.lines()
            for (index in 195 until minOf(206, lines.size)) {
                android.util.Log.e("LiquidGlassShared", (index + 1).toString() + ": " + lines[index])
            }
            android.util.Log.e("LiquidGlassShared", "multi-shape reference shader failed", error)
        }
    }

    /**
     * A single shape is not worth it: the pass covers the whole provider, and its
     * fill cost only pays off once it replaces at least two replays. Measured on
     * 23117RK66C, threshold 1 gave p50 16.27ms against 15.70ms at threshold 2.
     */
    const val MIN_SHAPES = 2

    fun draw(canvas: Canvas, width: Int, height: Int, scene: RenderNode?, shapes: List<SharedGlassShape>): Boolean {
        if (!ENABLED || scene == null || width <= 0 || height <= 0) return false
        if (!canvas.isHardwareAccelerated) return false
        val use = min(shapes.size, SharedGlassPassShader.MAX_SHAPES)
        if (use < MIN_SHAPES) return false

        for (index in 0 until use) {
            val shape = shapes[index]
            val base = index * 4
            uniforms.rects[base] = shape.left
            uniforms.rects[base + 1] = shape.top
            uniforms.rects[base + 2] = shape.right - shape.left
            uniforms.rects[base + 3] = shape.bottom - shape.top
            uniforms.params[base] = shape.radiusPx
            uniforms.params[base + 1] = shape.refractionHeightPx
            uniforms.params[base + 2] = shape.refractionAmountPx
            uniforms.params[base + 3] = shape.dispersion
            uniforms.colors[base] = shape.surfaceRed
            uniforms.colors[base + 1] = shape.surfaceGreen
            uniforms.colors[base + 2] = shape.surfaceBlue
            uniforms.colors[base + 3] = shape.tintAlpha
            uniforms.styles[base] = shape.highlightAlpha
            uniforms.styles[base + 1] = shape.highlightWidthPx
            uniforms.styles[base + 2] = shape.saturation
            uniforms.styles[base + 3] = 0f
        }

        val runtimeShader = shader ?: RuntimeShader(SharedGlassPassShader.SOURCE).also { shader = it }
        runtimeShader.setFloatUniform(SharedGlassPassShader.SIZE, width.toFloat(), height.toFloat())
        runtimeShader.setIntUniform(SharedGlassPassShader.COUNT, use)
        runtimeShader.setFloatUniform(SharedGlassPassShader.RECT, uniforms.rects.copyOf(SharedGlassPassShader.MAX_SHAPES * 4))
        runtimeShader.setFloatUniform(SharedGlassPassShader.PARAMS, uniforms.params.copyOf(SharedGlassPassShader.MAX_SHAPES * 4))
        runtimeShader.setFloatUniform(SharedGlassPassShader.COLOR, uniforms.colors.copyOf(SharedGlassPassShader.MAX_SHAPES * 4))
        runtimeShader.setFloatUniform(SharedGlassPassShader.STYLE, uniforms.styles.copyOf(SharedGlassPassShader.MAX_SHAPES * 4))

        // Confine the pass to the union of the shapes. A provider-sized pass shifted
        // every pixel of the screen by a rounding step, which showed up as a visible
        // rectangle around the tab bar. It is also far less fill.
        var minLeft = Float.MAX_VALUE
        var minTop = Float.MAX_VALUE
        var maxRight = 0f
        var maxBottom = 0f
        for (index in 0 until use) {
            val shape = shapes[index]
            if (shape.left < minLeft) minLeft = shape.left
            if (shape.top < minTop) minTop = shape.top
            if (shape.right > maxRight) maxRight = shape.right
            if (shape.bottom > maxBottom) maxBottom = shape.bottom
        }
        val pad = 2f
        val left = (minLeft - pad).coerceAtLeast(0f)
        val top = (minTop - pad).coerceAtLeast(0f)
        val passWidth = (maxRight + pad - left).coerceAtMost(width - left).toInt().coerceAtLeast(1)
        val passHeight = (maxBottom + pad - top).coerceAtMost(height - top).toInt().coerceAtLeast(1)

        runtimeShader.setFloatUniform(SharedGlassPassShader.ORIGIN, left, top)
        val node = passNode ?: RenderNode("LiquidGlassSharedPass").also { passNode = it }
        node.setPosition(left.toInt(), top.toInt(), passWidth, passHeight)
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(runtimeShader, "content"))
        val recording = node.beginRecording(passWidth, passHeight)
        try {
            recording.translate(-left, -top)
            recording.drawRenderNode(scene)
        } finally {
            node.endRecording()
        }
        canvas.drawRenderNode(node)
        return true
    }
}
