package com.newhu.liquidglass.core

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import kotlin.math.min

/**
 * One surface for the shared pass: where it is, and the reference parameters that
 * describe how it refracts.
 */
class SharedGlassEntry(
    val bounds: RectF,
    val values: FloatArray,
)

/** Implemented by glass surfaces that can be composited by the shared pass. */
interface SharedPassGlassSurface {
    /** Null when this surface must keep the exact per-surface renderer. */
    fun sharedPassEntry(): SharedGlassEntry?
}

/**
 * Draws every eligible glass surface with one pass over one recorded scene.
 *
 * Cost model that forced this: each surface replayed the provider display list
 * through its own effect, so glass cost scaled with page size times surface count -
 * Home carries dozens of surfaces. Here the scene is drawn once into the pass node
 * and the reference optics run per pixel for every shape.
 *
 * The optics are not reimplemented. The shader is generated from the per-surface
 * reference shader (see ReferenceParityMultiShapeShader), and per-shape parameters
 * arrive through a texture because AGSL forbids dynamic indexing of uniform arrays.
 */
object SharedGlassPass {
    /**
     * On only where it has been verified against the per-surface renderer. It is
     * not yet: the first render of the reference optics through this pass has not
     * been compared pixel for pixel.
     */
    const val ENABLED = false

    /**
     * A single shape is not worth it: the pass covers the union of the shapes and
     * its fill cost only pays off once it replaces at least two replays. Measured
     * on 23117RK66C, threshold 1 gave p50 16.27ms against 15.70ms at threshold 2.
     */
    const val MIN_SHAPES = 2

    private val SLOTS = com.newhu.liquidglass.core.shader.ReferenceGlassUniforms.SLOTS
    private val MAX_SHAPES = com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.MAX_SHAPES

    private var passNode: RenderNode? = null
    private var shader: RuntimeShader? = null
    private var parameterBitmap: Bitmap? = null
    private var parameterShader: BitmapShader? = null
    private var parameterPixels = IntArray(SLOTS * MAX_SHAPES)
    private var validated = false

    fun validateMultiShapeShader() {
        if (validated) return
        validated = true
        try {
            val source = com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.SOURCE
            val runtime = RuntimeShader(source)
            val bitmap = Bitmap.createBitmap(SLOTS * MAX_SHAPES, 1, Bitmap.Config.RGBA_F16)
            runtime.setInputShader(
                com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.PARAMETERS,
                BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP),
            )
            RenderEffect.createRuntimeShaderEffect(runtime, "content")
            android.util.Log.i(
                "LiquidGlassShared",
                "reference multi-shape shader linked: chars=" + source.length +
                    " slots=" + SLOTS + " shapes=" + MAX_SHAPES,
            )
        } catch (error: Throwable) {
            android.util.Log.e("LiquidGlassShared", "multi-shape reference shader failed", error)
        }
    }

    fun draw(canvas: Canvas, width: Int, height: Int, scene: RenderNode?, entries: List<SharedGlassEntry>): Boolean {
        if (!ENABLED || scene == null || width <= 0 || height <= 0) return false
        if (!canvas.isHardwareAccelerated) return false
        val use = min(entries.size, MAX_SHAPES)
        if (use < MIN_SHAPES) return false

        var minLeft = Float.MAX_VALUE
        var minTop = Float.MAX_VALUE
        var maxRight = 0f
        var maxBottom = 0f
        for (index in 0 until use) {
            val bounds = entries[index].bounds
            if (bounds.left < minLeft) minLeft = bounds.left
            if (bounds.top < minTop) minTop = bounds.top
            if (bounds.right > maxRight) maxRight = bounds.right
            if (bounds.bottom > maxBottom) maxBottom = bounds.bottom
        }
        val pad = 2f
        val left = (minLeft - pad).coerceAtLeast(0f)
        val top = (minTop - pad).coerceAtLeast(0f)
        val passWidth = (maxRight + pad - left).coerceAtMost(width - left).toInt().coerceAtLeast(1)
        val passHeight = (maxBottom + pad - top).coerceAtMost(height - top).toInt().coerceAtLeast(1)

        val pixels = SLOTS * MAX_SHAPES
        val bitmap = parameterBitmap?.takeIf { it.width == pixels }
            ?: Bitmap.createBitmap(pixels, 1, Bitmap.Config.RGBA_F16).also { parameterBitmap = it }
        for (index in 0 until use) {
            val values = entries[index].values
            for (slot in 0 until SLOTS) {
                val source = slot * 4
                parameterPixels[index * SLOTS + slot] = android.graphics.Color.argb(
                    channel(values, source + 3),
                    channel(values, source),
                    channel(values, source + 1),
                    channel(values, source + 2),
                )
            }
        }
        bitmap.setPixels(parameterPixels, 0, pixels, 0, 0, pixels, 1)
        val parameterSampler = parameterShader
            ?: BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { parameterShader = it }

        val runtime = shader ?: RuntimeShader(
            com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.SOURCE,
        ).also { shader = it }
        runtime.setInputShader(
            com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.PARAMETERS,
            parameterSampler,
        )
        runtime.setFloatUniform(
            com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.PASS_ORIGIN,
            left,
            top,
        )
        runtime.setIntUniform(
            com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.COUNT,
            use,
        )
        for (index in 0 until use) {
            val bounds = entries[index].bounds
            rects[index * 4] = bounds.left
            rects[index * 4 + 1] = bounds.top
            rects[index * 4 + 2] = bounds.right
            rects[index * 4 + 3] = bounds.bottom
        }
        runtime.setFloatUniform(
            com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader.RECTS,
            rects,
        )

        val node = passNode ?: RenderNode("LiquidGlassSharedPass").also { passNode = it }
        node.setPosition(left.toInt(), top.toInt(), passWidth, passHeight)
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(runtime, "content"))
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

    private val rects = FloatArray(MAX_SHAPES * 4)

    private fun channel(values: FloatArray, index: Int): Int =
        (values.getOrElse(index) { 0f }.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
}
