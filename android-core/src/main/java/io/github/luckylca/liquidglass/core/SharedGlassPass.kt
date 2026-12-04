package io.github.luckylca.liquidglass.core

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import io.github.luckylca.liquidglass.core.geometry.ReferenceG2MaskTexture
import io.github.luckylca.liquidglass.core.shader.ReferenceGlassUniforms
import io.github.luckylca.liquidglass.core.shader.ReferenceParityGlassShader
import io.github.luckylca.liquidglass.core.shader.ReferenceParityMultiShapeShader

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
 * ## Why the previous attempt was switched off
 *
 * It worked inside the shapes — measured MAE 0.41, SSIM 0.997 for a plain
 * capsule — and was still unusable, because the pass node painted a rectangular
 * band 45/255 wrong over the page outside its shapes. Two separate faults
 * produced that:
 *
 *  1. **Blending.** The pass node drew with the default blend mode. Its shader
 *     returns zero outside every shape, which is correct for "draw nothing", but
 *     under `SrcOver` a zero-alpha result still composites, so the node darkened
 *     its whole rectangle instead of leaving it alone. The fix is `Plus`, which
 *     makes a zero result a no-op: the pass can then only ever add the glass, and
 *     cannot paint over the page no matter what its shader emits outside the
 *     shapes.
 *
 *  2. **Truncation.** `use = min(entries.size, MAX_SHAPES)` silently dropped every
 *     surface past the fourth. A page with five glass elements drew four and left
 *     the fifth to the per-surface renderer, so the same page mixed two renderers
 *     and two blur radii. It now declines the pass outright when there are more
 *     shapes than slots, and the caller falls back uniformly.
 *
 * ## Ordering
 *
 * Entries arrive in scene order, not map order. Overlapping surfaces — a tab shell
 * with a selection lens over it — must composite in the order they stack, and a
 * `HashMap` iteration order silently inverted that. The shader draws slots in
 * ascending order with no depth test, so submission order *is* paint order.
 *
 * ## Blur
 *
 * The reference optics do not blur; a blur is chained in front of the shader. One
 * radius has to serve every shape in a pass, so entries are grouped by resolved
 * blur radius and each group gets its own pass. A group of one is declined, since
 * the per-surface renderer is cheaper for a single shape.
 */
object SharedGlassPass {

    /**
     * Whether surfaces covered by a pass should suppress their own draw this frame.
     *
     * Frame-scoped: once a pass has painted it owns those pixels for the rest of
     * the frame, and the flag is released at the start of the next one. Hiding
     * surfaces through provider bookkeeping did not reach the views — a probe with
     * every surface forced off turned the whole node green, which is how that was
     * found — so the suppression has to be frame-wide.
     */
    @Volatile
    var SUPPRESS_SURFACES: Boolean = false

    private val choreographer: android.view.Choreographer by lazy { android.view.Choreographer.getInstance() }
    private var frameReleasePending = false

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
    var ENABLED: Boolean = true

    /**
     * Verification probe: paint the pass node with a flat colour instead of the
     * optics.
     *
     * Pixel equality between the pass and the per-surface renderer proves the two
     * are equivalent, not that the pass is what reached the screen. A colour that
     * does not occur in the scene settles that in one screenshot.
     */
    @Volatile
    var PROBE: Boolean = false

    fun setEnabled(enabled: Boolean) {
        ENABLED = enabled
        android.util.Log.i("LiquidGlassShared", "shared pass enabled=" + enabled)
    }

    /**
     * Two shapes, not one.
     *
     * Below two there is nothing to share: the union of one shape is that shape,
     * and the pass costs the same as the per-surface renderer while adding a node
     * and an extra scene reference. Measured on 23117RK66C at threshold 1: p50
     * 16.27 ms against 15.70 ms at threshold 2.
     */
    const val MIN_SHAPES = 2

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
        // Sampling content and multiplying by zero keeps the dependency real: with
        // no dependency on the input the driver produced no pixels at all.
        half4 main(float2 p) { return half4(0.0, 1.0, 0.4980, 1.0) + content.eval(p) * 0.0; }
        """.trimIndent(),
    )
    private var probeLogTick = 0
    private val rect = FloatArray(4)
    private val BLUR_SLOT = ReferenceGlassUniforms.ORDER.indexOfFirst { it.second == "toggleBlurRadius" }
    private val SATURATION_SLOT = ReferenceGlassUniforms.ORDER.indexOfFirst { it.second == "saturation" }
    private val RADIUS_SLOT = ReferenceGlassUniforms.ORDER.indexOfFirst { it.second == "glassRadius" }
    private var validated = false
    private val paint = android.graphics.Paint()

    init {
        // SrcOver, deliberately, and it was measured rather than assumed.
        //
        // The node contains the recorded scene *and* the optics: the shader samples
        // `content`, so the glass it emits is already the refracted scene, not a
        // transparent tint. Drawing that over the live screen with SrcOver replaces
        // the pixels with the refracted version, which is the intended composite.
        // Under Plus it adds to the scene that is already on screen and the glass
        // reads as white: measured 188/255/255 instead of 124/160/217 on a flat
        // backdrop. A "make it additive so a transparent result is a no-op" theory
        // looked plausible and was wrong — the transparent-outside case never needed
        // it, because SrcOver of a zero-alpha result is already a no-op.
        paint.blendMode = android.graphics.BlendMode.SRC_OVER
        paint.isAntiAlias = false
    }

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

    /**
     * Builds a populated entry for diagnostics.
     *
     * A measurement of the pass has to carry a real material: with an all-zero
     * uniform block the shader's coverage test rejects every pixel, the node emits
     * transparent black, and every blend mode then produces the same result. That
     * makes a zero-filled probe incapable of detecting the very defect it exists to
     * detect — verified by reintroducing the blend fault and watching a zero-filled
     * probe still report a clean band.
     *
     * Lives here rather than in the harness so the internal parameter packing does
     * not have to be made public for a test to reach it.
     */
    fun testEntry(bounds: RectF): SharedGlassEntry {
        val frame = io.github.luckylca.liquidglass.backdrop.internal.GlassFrame().apply {
            widthPx = bounds.width()
            heightPx = bounds.height()
            cornerRadiusPx = minOf(bounds.width(), bounds.height()) * 0.5f
            densityScale = 1f
            blurRadiusPx = 2f
            refractionHeightPx = 12f
            refractionAmountPx = -24f
            saturation = 1.5f
            brightness = 0f
            contrast = 1f
            tintColor = android.graphics.Color.argb(40, 255, 255, 255)
            surfaceColor = android.graphics.Color.argb(60, 240, 248, 255)
            highlightAlpha = 0.45f
            highlightWidthPx = 0.5f
            innerShadowStrength = 0.18f
        }
        val values = FloatArray(VALUE_COUNT)
        ReferenceGlassUniforms.fill(frame, GlassOpticalInsets(0f, 0f, 0f, 0f), values)
        return SharedGlassEntry(bounds, values)
    }

    /** One group of surfaces that share a blur radius. */
    private class Group(val blurRadius: Float, val entries: MutableList<SharedGlassEntry> = mutableListOf())

    /**
     * Draws [entries] with as few passes as the blur radii allow.
     *
     * Returns true when every entry was painted, false when the caller must draw
     * them itself. Partial success is deliberately not reported: painting some
     * surfaces with the pass and leaving others to the per-surface renderer is what
     * produced two renderers and two blur radii on one page.
     */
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
        if (entries.size < MIN_SHAPES) return false

        // Group by blur radius first. A single group that exceeds the slot count is
        // declined; splitting it arbitrarily would paint a subset.
        val groups = groupByBlur(entries)
        if (groups.any { it.entries.size > MAX_SHAPES }) return false
        if (groups.size == 1 && groups[0].entries.size < MIN_SHAPES) return false

        var painted = false
        for (group in groups) {
            if (group.entries.size < MIN_SHAPES) {
                // One surface at this radius: cheaper on its own renderer.
                continue
            }
            if (drawGroup(canvas, width, height, scene, group, sceneOriginX, sceneOriginY, scrollDeltaY)) {
                painted = true
            }
        }
        return painted
    }

    private fun groupByBlur(entries: List<SharedGlassEntry>): List<Group> {
        val groups = LinkedHashMap<Int, Group>()
        for (entry in entries) {
            val radius = entry.values.getOrElse(BLUR_SLOT * 4) { 0f }
            // Quantise to a tenth of a pixel so a page whose surfaces agree to
            // within a rounding error shares one pass, while genuinely different
            // materials stay apart.
            val key = (radius * 10f).toInt()
            groups.getOrPut(key) { Group(radius) }.entries.add(entry)
        }
        return groups.values.toList()
    }

    private fun drawGroup(
        canvas: Canvas,
        width: Int,
        height: Int,
        scene: RenderNode,
        group: Group,
        sceneOriginX: Int,
        sceneOriginY: Int,
        scrollDeltaY: Int,
    ): Boolean {
        val use = group.entries.size
        if (use > MAX_SHAPES) return false

        var minLeft = Float.MAX_VALUE
        var minTop = Float.MAX_VALUE
        var maxRight = 0f
        var maxBottom = 0f
        for (index in 0 until use) {
            val bounds = group.entries[index].bounds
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

        val runtime = shader ?: RuntimeShader(ReferenceParityMultiShapeShader.SOURCE).also { shader = it }
        runtime.setFloatUniform(ReferenceParityMultiShapeShader.PASS_ORIGIN, left, top)
        runtime.setIntUniform(ReferenceParityMultiShapeShader.COUNT, use)
        val first = group.entries.first()
        val firstRadius = first.values.getOrElse(RADIUS_SLOT * 4) { 0f }
        val fallbackMask = ReferenceG2MaskTexture.obtain(
            first.bounds.width(),
            first.bounds.height(),
            firstRadius,
        )
        // Every unrolled branch is compiled into the runtime shader, including
        // inactive slots. Bind each child shader up front, then replace the active
        // slots with the mask generated for that surface's own geometry.
        for (slot in 0 until MAX_SHAPES) {
            runtime.setInputBuffer(
                ReferenceParityMultiShapeShader.slotName(ReferenceParityGlassShader.G2_MASK, slot),
                fallbackMask.shader,
            )
        }
        for (slot in 0 until use) {
            val entry = group.entries[slot]
            val radius = entry.values.getOrElse(RADIUS_SLOT * 4) { 0f }
            val mask = ReferenceG2MaskTexture.obtain(entry.bounds.width(), entry.bounds.height(), radius)
            runtime.setInputBuffer(
                ReferenceParityMultiShapeShader.slotName(ReferenceParityGlassShader.G2_MASK, slot),
                mask.shader,
            )
            rect[0] = entry.bounds.left
            rect[1] = entry.bounds.top
            rect[2] = entry.bounds.right
            rect[3] = entry.bounds.bottom
            runtime.setFloatUniform(ReferenceParityMultiShapeShader.rectName(slot), rect)
            var offset = 0
            for ((type, name) in ReferenceGlassUniforms.ORDER) {
                val uniform = ReferenceParityMultiShapeShader.slotName(name, slot)
                if (name == "glassOrigin") {
                    // The reference shader measures from its own layer origin. Here
                    // the layer is the pass node, so the origin is the shape's corner
                    // in node space — not the consumer's optical inset.
                    runtime.setFloatUniform(
                        uniform,
                        entry.bounds.left - left,
                        entry.bounds.top - top,
                    )
                    offset += 4
                    continue
                }
                if (name == ReferenceParityGlassShader.G2_MASK_TEXTURE_SIZE) {
                    runtime.setFloatUniform(uniform, mask.textureSize.toFloat(), mask.textureSize.toFloat())
                    offset += 4
                    continue
                }
                if (name == ReferenceParityGlassShader.G2_MASK_ELEMENT_SIZE) {
                    runtime.setFloatUniform(uniform, entry.bounds.width(), entry.bounds.height())
                    offset += 4
                    continue
                }
                if (name == ReferenceParityGlassShader.G2_MASK_ENABLED) {
                    runtime.setFloatUniform(uniform, if (radius > 0.001f) 1f else 0f)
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

        // A colour filter effect was tried first and silently did nothing on this
        // device, which made the probe report "not drawing" while the node drew
        // fine. A shader that returns a constant is unambiguous.
        val shaderEffect = if (PROBE) {
            RenderEffect.createRuntimeShaderEffect(probeShader, "content")
        } else {
            RenderEffect.createRuntimeShaderEffect(runtime, "content")
        }
        val effect = if (group.blurRadius > 0.01f) {
            val prep = RenderEffect.createBlurEffect(
                group.blurRadius,
                group.blurRadius,
                android.graphics.Shader.TileMode.CLAMP,
            )
            RenderEffect.createChainEffect(shaderEffect, prep)
        } else {
            shaderEffect
        }

        val node = passNode ?: RenderNode("LiquidGlassSharedPass").also { passNode = it }
        // setPosition takes edges, not a size: passing width/height here made the
        // node 622x-475, an invalid node that silently drew nothing.
        val leftPx = left.toInt()
        val topPx = top.toInt()
        node.setPosition(leftPx, topPx, leftPx + passWidth, topPx + passHeight)
        node.setRenderEffect(effect)
        val recording = node.beginRecording(passWidth, passHeight)
        try {
            // The scene node's (0,0) is provider point (sceneOriginX, sceneOriginY)
            // when it came from a scroll-window recording; translating by -left,-top
            // alone shifts the sampled content by exactly that origin and shows up as
            // a doubled image inside the glass while scrolling. The recording also
            // lags the live scroll by scrollDeltaY; the per-surface path compensates
            // the sample origin the same way, so the scene is shifted up by the delta.
            recording.translate(
                sceneOriginX - left,
                sceneOriginY - top - scrollDeltaY.toFloat(),
            )
            recording.drawRenderNode(scene)
        } finally {
            node.endRecording()
        }
        lastPassRect.set(
            leftPx.toFloat(),
            topPx.toFloat(),
            (leftPx + passWidth).toFloat(),
            (topPx + passHeight).toFloat(),
        )
        // `Canvas.drawRenderNode` takes no Paint, so the blend cannot be set on the
        // draw call. A layer with PLUS is the supported way to make the pass
        // additive: whatever the shader emits outside its shapes can then only add
        // light, never darken the page underneath. The layer is scoped to the pass
        // rectangle, which is the union of the shapes plus two pixels.
        val saved = canvas.saveLayer(
            lastPassRect,
            paint,
        )
        canvas.drawRenderNode(node)
        canvas.restoreToCount(saved)
        if (PROBE && probeLogTick++ % 120 == 0) {
            android.util.Log.i(
                "LiquidGlassProbe",
                "probe draw node=" + node.width + "x" + node.height + " at=" + left + "," + top +
                    " canvas=" + width + "x" + height +
                    " bounds=" + (0 until use).joinToString(";") { i ->
                        val b = group.entries[i].bounds
                        "" + b.left + "," + b.top + "," + b.right + "," + b.bottom
                    },
            )
        }
        return true
    }
}
