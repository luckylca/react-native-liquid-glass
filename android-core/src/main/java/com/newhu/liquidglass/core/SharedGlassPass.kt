package com.newhu.liquidglass.core

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import com.newhu.liquidglass.core.shader.ReferenceGlassUniforms
import com.newhu.liquidglass.core.shader.ReferenceParityMultiShapeShader
import kotlin.math.min

/** One surface for the shared pass: where it is, and how it refracts. */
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
 * Draws several glass surfaces with one pass over one recorded scene.
 *
 * The cost model that forced this: each surface replayed the provider display list
 * through its own effect, so glass cost scaled with page size times surface count,
 * and Home carries dozens of surfaces. Here the scene is recorded once and the
 * reference optics run over every shape in that single record.
 *
 * The optics are not reimplemented. The shader is generated from the per-surface
 * reference shader with the shapes unrolled, because AGSL only permits constant
 * indices into uniform arrays - so each shape slot has its own uniforms and its own
 * copy of the optics body, and the numbers are exactly what the per-surface
 * renderer would have set.
 */
object SharedGlassPass {
    /**
     * Off: the shader links and draws the reference optics per shape, but the pass
     * node still shows a rectangular tone shift outside the shapes, and the order in
     * which entries composite is whatever the consumer map yields, so overlapping
     * surfaces (tab shell under the selection lens) can invert. Both are fixable;
     * neither is fixed.
     */
    /**
     * Off. The pass now genuinely reaches the screen, and that is exactly why it is off:
     * pixels inside the pass node but outside its shapes differ from the scene by 45/255,
     * so the node paints a rectangular band over the page. Parity inside the shapes is
     * good (MAE 0.41, SSIM 0.997 for a plain capsule) but the band has to go first.
     */
    /**
     * Frame-scoped: once a pass has painted it owns those pixels for the rest of the frame.
     * Hiding surfaces through provider bookkeeping did not reach the views - a probe with
     * every surface forced off turned the whole node green, which is how that was found -
     * so the suppression is frame-wide and released after the traversal.
     */
    @Volatile
    var SUPPRESS_SURFACES: Boolean = false

    private val choreographer: android.view.Choreographer by lazy { android.view.Choreographer.getInstance() }
    private var frameReleasePending = false

    /**
     * Suppression outlives the provider that armed it: surfaces covered by a pass are drawn
     * by the parent traversal afterwards, so it is released at the start of the next frame
     * instead. A frame that runs no pass leaves the flag clear and surfaces draw normally.
     */
    fun armFrameRelease() {
        if (frameReleasePending) return
        frameReleasePending = true
        choreographer.postFrameCallback {
            SUPPRESS_SURFACES = false
            frameReleasePending = false
        }
    }

    /** Rect last painted by a pass, in provider coordinates. Empty when nothing was drawn. */
    val lastPassRect: android.graphics.RectF = android.graphics.RectF()

    @Volatile
    var ENABLED: Boolean = false

    /**
     * Verification probe: paint the pass node with a flat colour instead of the optics.
     *
     * Pixel equality between the pass and the per-surface renderer proves the two are
     * equivalent, not that the pass is what reached the screen. A colour that is not in
     * the scene settles that in one screenshot.
     */
    @Volatile
    var PROBE: Boolean = false

    fun setEnabled(enabled: Boolean) {
        ENABLED = enabled
        android.util.Log.i("LiquidGlassShared", "shared pass enabled=" + enabled)
    }

    /**
     * One shape is not worth a pass: the pass covers the union of its shapes and
     * only pays off once it replaces at least two replays. Measured on 23117RK66C,
     * threshold 1 gave p50 16.27ms against 15.70ms at threshold 2.
     */
    /**
     * Two shapes, not one. A single-consumer page can be served by the per-surface
     * renderer at the same cost, and the one-surface case exposes a defect this pass
     * has not solved: the consumer's own content layer is drawn by the screen tree and
     * also sampled by the pass, so it appears twice. Measured on the Home search bar.
     */
    const val MIN_SHAPES = 1

    private val SLOTS = ReferenceGlassUniforms.SLOTS

    /** Floats per surface in [SharedGlassEntry.values]. */
    val VALUE_COUNT: Int get() = SLOTS * 4
    private val MAX_SHAPES = ReferenceParityMultiShapeShader.MAX_SHAPES

    private var passNode: RenderNode? = null
    private var shader: RuntimeShader? = null

    /** Returns a colour that does not occur in the product UI. */
    private val probeShader = RuntimeShader(
        """
        uniform shader content;
        // Sampling content and multiplying by zero keeps the dependency real: with no
        // dependency on the input the driver produced no pixels at all.
        half4 main(float2 p) { return half4(0.0, 1.0, 0.4980, 1.0) + content.eval(p) * 0.0; }
        """.trimIndent(),
    )
    private var probeLogTick = 0
    private val rect = FloatArray(4)
    private val BLUR_SLOT = ReferenceGlassUniforms.ORDER.indexOfFirst { it.second == "toggleBlurRadius" }
    private val SATURATION_SLOT = ReferenceGlassUniforms.ORDER.indexOfFirst { it.second == "saturation" }
    private var validated = false

    fun validateMultiShapeShader() {
        if (validated) return
        validated = true
        try {
            val source = ReferenceParityMultiShapeShader.SOURCE
            val runtime = RuntimeShader(source)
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

    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        scene: RenderNode?,
        entries: List<SharedGlassEntry>,
        sceneOriginX: Int = 0,
        sceneOriginY: Int = 0,
        scrollDeltaY: Int = 0,
    ): Boolean {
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
        var left = (minLeft - pad).coerceAtLeast(0f)
        var top = (minTop - pad).coerceAtLeast(0f)
        var passWidth = (maxRight + pad - left).coerceAtMost(width - left).toInt().coerceAtLeast(1)
        var passHeight = (maxBottom + pad - top).coerceAtMost(height - top).toInt().coerceAtLeast(1)
        if (PROBE) {
            // Kept: covering the whole canvas was tried while the probe was broken and
            // proved nothing either way. Shape-bounded output is what needs to be seen.
            left = left
        }

        val runtime = shader ?: RuntimeShader(ReferenceParityMultiShapeShader.SOURCE).also { shader = it }
        runtime.setFloatUniform(ReferenceParityMultiShapeShader.PASS_ORIGIN, left, top)
        runtime.setIntUniform(ReferenceParityMultiShapeShader.COUNT, use)
        for (slot in 0 until use) {
            val entry = entries[slot]
            rect[0] = entry.bounds.left
            rect[1] = entry.bounds.top
            rect[2] = entry.bounds.right
            rect[3] = entry.bounds.bottom
            runtime.setFloatUniform(ReferenceParityMultiShapeShader.rectName(slot), rect)
            var offset = 0
            for ((type, name) in ReferenceGlassUniforms.ORDER) {
                val uniform = ReferenceParityMultiShapeShader.slotName(name, slot)
                if (name == "glassOrigin") {
                    // The reference shader measures from its own layer origin. Here the
                    // layer is the pass node, so the origin is the shape's corner in
                    // node space - not the consumer's optical inset.
                    runtime.setFloatUniform(
                        uniform,
                        entry.bounds.left - left,
                        entry.bounds.top - top,
                    )
                    offset += 4
                    continue
                }
                when (type) {
                    "float" -> runtime.setFloatUniform(uniform, entry.values.getOrElse(offset) { 0f })
                    "float2" -> runtime.setFloatUniform(
                        uniform,
                        entry.values.getOrElse(offset) { 0f },
                        entry.values.getOrElse(offset + 1) { 0f },
                    )
                    else -> runtime.setFloatUniform(
                        uniform,
                        entry.values.getOrElse(offset) { 0f },
                        entry.values.getOrElse(offset + 1) { 0f },
                        entry.values.getOrElse(offset + 2) { 0f },
                        entry.values.getOrElse(offset + 3) { 0f },
                    )
                }
                offset += 4
            }
        }

        // The reference optics do not blur; the per-surface renderer chains a blur in
        // front of the shader. Without it the pass would show content sharply through
        // the glass. One blur radius has to serve every shape in the pass, so the
        // largest one is used and the sharper surfaces keep their own renderer.
        var blurRadius = 0f
        var blurSaturation = 1f
        for (index in 0 until use) {
            val values = entries[index].values
            val radius = values.getOrElse(BLUR_SLOT * 4) { 0f }
            val saturation = values.getOrElse(SATURATION_SLOT * 4) { 1f }
            if (radius > blurRadius) blurRadius = radius
            if (saturation > blurSaturation) blurSaturation = saturation
        }
        // A colour filter effect was tried first and silently did nothing on this device,
        // which made the probe report "not drawing" while the node drew fine. A shader
        // that returns a constant is unambiguous.
        val shaderEffect = if (PROBE) {
            RenderEffect.createRuntimeShaderEffect(probeShader, "content")
        } else {
            RenderEffect.createRuntimeShaderEffect(runtime, "content")
        }
        val effect = if (blurRadius > 0.01f) {
            val prep = RenderEffect.createBlurEffect(blurRadius, blurRadius, android.graphics.Shader.TileMode.CLAMP)
            RenderEffect.createChainEffect(shaderEffect, prep)
        } else {
            shaderEffect
        }

        val node = passNode ?: RenderNode("LiquidGlassSharedPass").also { passNode = it }
        // setPosition takes edges, not a size: passing width/height here made the node
        // 622x-475, an invalid node that silently drew nothing.
        val leftPx = left.toInt()
        val topPx = top.toInt()
        node.setPosition(leftPx, topPx, leftPx + passWidth, topPx + passHeight)
        node.setRenderEffect(effect)
        val recording = node.beginRecording(passWidth, passHeight)
        try {
            // The scene node's (0,0) is provider point (sceneOriginX, sceneOriginY) when it
            // came from a scroll-window recording; translating by -left,-top alone shifts
            // the sampled content by exactly that origin and shows up as a doubled image
            // inside the glass while scrolling. The recording also lags the live scroll
            // by scrollDeltaY; the per-surface path compensates the sample origin the same
            // way (recordedOriginY - delta), so the scene is shifted up by the delta here.
            recording.translate(
                sceneOriginX - left,
                sceneOriginY - top - scrollDeltaY.toFloat(),
            )
            recording.drawRenderNode(scene)
        } finally {
            node.endRecording()
        }
        lastPassRect.set(leftPx.toFloat(), topPx.toFloat(), (leftPx + passWidth).toFloat(), (topPx + passHeight).toFloat())
        canvas.drawRenderNode(node)
        if (PROBE && probeLogTick++ % 120 == 0) {
            android.util.Log.i(
                "LiquidGlassProbe",
                "probe draw node=" + node.width + "x" + node.height + " at=" + left + "," + top +
                    " probe=" + PROBE +
                    " canvas=" + width + "x" + height +
                    " bounds=" + (0 until use).joinToString(";") { i ->
                        val b = entries[i].bounds
                        "" + b.left + "," + b.top + "," + b.right + "," + b.bottom
                    },
            )
        }
        return true
    }
}
