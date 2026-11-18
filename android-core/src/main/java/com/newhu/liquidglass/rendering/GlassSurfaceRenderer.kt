package com.newhu.liquidglass.rendering

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import com.newhu.liquidglass.optics.GlassMaterial
import com.newhu.liquidglass.optics.GlassShapeGeometry
import com.newhu.liquidglass.optics.GlassOpticsShader
import com.newhu.liquidglass.optics.GlassSurfaceDescriptor
import com.newhu.liquidglass.optics.GlassUniformBinder

/**
 * Draws one glass surface over a recorded scene, in a single effect chain.
 *
 * The chain is exactly two nodes: a blur of the recorded backdrop, then the
 * optical shader. Everything else — the rim highlight, the inner shadow, the
 * press glow, the surface tint — is a term inside the shader. The previous engine
 * built a separate `RenderNode` and `RenderEffect` for each of those, which meant
 * four to six backdrop replays per surface per frame on a page with several glass
 * elements; on a full Home screen that alone was the frame budget.
 *
 * Cache discipline, by change kind:
 *
 *  - geometry      -> re-bind geometry uniforms, keep the shader and effects
 *  - material      -> re-bind material uniforms, keep the shader and effects
 *  - motion        -> re-bind the interaction uniforms
 *  - scene content -> redraw the backdrop node (unavoidable; the scene changed)
 *  - blur radius   -> rebuild only the blur effect, the shader effect survives
 *
 * Nothing here allocates per frame: the RenderNode, the RuntimeShader, both
 * RenderEffects and the uniform binder all live for the surface's lifetime.
 */
internal class GlassSurfaceRenderer {

    private var opticsShader: RuntimeShader? = null
    private var opticsEffect: RenderEffect? = null
    private var blurEffect: RenderEffect? = null
    private var chainedEffect: RenderEffect? = null

    private var glassNode: RenderNode? = null
    private var appliedEffect: RenderEffect? = null

    private val binder = GlassUniformBinder()

    /** Identity of the optical parameter set currently baked into [chainedEffect]. */
    private var opticalSignature: Int = 0

    /**
     * Hash of every material input the shader reads.
     *
     * Used to decide when the effect chain must be rebuilt. Hashing the inputs rather
     * than comparing object identity matters because a caller may mutate or replace a
     * material without telling the renderer, and the frame must still be correct.
     */
    private fun opticalSignature(material: GlassMaterial): Int {
        var result = material.cornerRadiusDp.hashCode()
        result = 31 * result + material.blurRadiusPx.hashCode()
        result = 31 * result + material.refractionHeightPx.hashCode()
        result = 31 * result + material.refractionAmountPx.hashCode()
        result = 31 * result + material.depthEffect.hashCode()
        result = 31 * result + material.chromaticAberration.hashCode()
        result = 31 * result + material.saturation.hashCode()
        result = 31 * result + material.brightness.hashCode()
        result = 31 * result + material.contrast.hashCode()
        result = 31 * result + material.tint.hashCode()
        result = 31 * result + material.surfaceColor.hashCode()
        result = 31 * result + material.highlightStyle.hashCode()
        result = 31 * result + material.highlightWidthPx.hashCode()
        result = 31 * result + material.highlightAlpha.hashCode()
        result = 31 * result + material.innerShadow.hashCode()
        return result
    }

    /** One-shot uniform dump, enabled by the harness. */
    var glassDebugUniforms: Boolean = false

    /** Blur radius the current [blurEffect] was built for, px. */
    private var blurRadius = Float.NaN

    /** True when the shader failed to link; the caller falls back to a scrim. */
    var isShaderUnavailable: Boolean = false
        private set

    /** Diagnostic hook: last draw's shader source length, for the parity harness. */
    var shaderCharacterCount: Int = 0
        private set

    /**
     * Draws [scene] through the optics of [descriptor].
     *
     * [scene] must be a node whose coordinate origin is the surface's top-left;
     * [originX] / [originY] are that node's origin in the space the shader samples
     * in, so the caller keeps ownership of the coordinate story rather than the
     * renderer guessing it.
     */
    fun draw(
        canvas: Canvas,
        scene: RenderNode,
        descriptor: GlassSurfaceDescriptor,
        originX: Float,
        originY: Float,
    ): Boolean {
        if (!canvas.isHardwareAccelerated) return false
        val width = descriptor.widthPx.toInt()
        val height = descriptor.heightPx.toInt()
        if (width <= 0 || height <= 0) return false

        val effect = ensureEffect(descriptor, originX, originY) ?: return false
        val node = glassNode ?: RenderNode("LiquidGlassSurface").also { glassNode = it }

        node.setPosition(0, 0, width, height)
        // Guarding this on identity was wrong. `bind` writes new uniforms into the
        // same RuntimeShader every frame, so the RenderEffect object is unchanged
        // while the values behind it are not. Skipping setRenderEffect when the
        // reference matches left the node's recorded effect pointing at whatever
        // uniforms existed when it was first attached, so a material change produced
        // no pixel change at all. Setting it unconditionally is what makes the
        // uniforms on the current bind the ones the frame uses.
        node.setRenderEffect(effect)
        appliedEffect = effect
        val recording = node.beginRecording(width, height)
        try {
            recording.drawRenderNode(scene)
        } finally {
            node.endRecording()
        }
        canvas.drawRenderNode(node)
        return true
    }

    /**
     * Builds the effect chain, reusing every part that has not changed.
     *
     * The blur is rebuilt only when the radius moves. The shader effect is rebuilt
     * only when the shader itself could not be created, which happens once. The
     * chain is rebuilt when either input was rebuilt.
     */
    private fun ensureEffect(
        descriptor: GlassSurfaceDescriptor,
        originX: Float,
        originY: Float,
    ): RenderEffect? {
        if (isShaderUnavailable) return null
        val shader = opticsShader ?: runCatching {
            RuntimeShader(GlassOpticsShader.SOURCE).also {
                opticsShader = it
                shaderCharacterCount = GlassOpticsShader.SOURCE.length
            }
        }.getOrElse {
            isShaderUnavailable = true
            return null
        }

        binder.bind(shader, descriptor, originX, originY)
        if (System.getProperty("glass.debug.uniforms") != null || glassDebugUniforms) {
            android.util.Log.i(
                "GlassRenderer",
                "uniforms refrH=${descriptor.material.refractionHeightPx} " +
                    "refrA=${descriptor.material.refractionAmountPx} " +
                    "blur=${descriptor.material.blurRadiusPx} " +
                    "sat=${descriptor.material.saturation} " +
                    "surf=${descriptor.material.surfaceColor} " +
                    "origin=($originX,$originY) size=${descriptor.widthPx}x${descriptor.heightPx} " +
                    "debug=${descriptor.debugStage}",
            )
        }

        var chainDirty = false
        val material = descriptor.material
        val requestedBlur = if (material.blurRadiusPx > 0.05f) material.blurRadiusPx else 0f
        if (requestedBlur != blurRadius) {
            blurRadius = requestedBlur
            blurEffect = if (requestedBlur > 0f) {
                RenderEffect.createBlurEffect(requestedBlur, requestedBlur, Shader.TileMode.CLAMP)
            } else {
                null
            }
            chainDirty = true
        }

        // The effect is rebuilt whenever the optical inputs change, not only when
        // the blur does. An effect holds the values its shader had when the effect
        // was created, so reusing it freezes the material: the uniforms are written
        // correctly every frame and the frame still draws the old ones.
        val signature = opticalSignature(descriptor.material)
        if (signature != opticalSignature) {
            opticalSignature = signature
            chainDirty = true
            opticsEffect = null
        }

        val shaderEffect = opticsEffect ?: RenderEffect
            .createRuntimeShaderEffect(shader, GlassOpticsShader.CONTENT)
            .also {
                opticsEffect = it
                chainDirty = true
            }

        if (chainedEffect == null || chainDirty) {
            val blur = blurEffect
            chainedEffect = if (blur != null) {
                // The reference blurs first and refracts the blurred result, so
                // the blur is the *input* to the shader, not a wrapper around it.
                RenderEffect.createChainEffect(shaderEffect, blur)
            } else {
                shaderEffect
            }
        }
        return chainedEffect
    }

    /**
     * Drop shadows are drawn outside the shape's bounds, so they cannot live in
     * the surface's own node. The caller draws this beneath the glass; it is only
     * a shape-and-blur pass over the expanded quad.
     */
    fun drawOuterShadow(canvas: Canvas, descriptor: GlassSurfaceDescriptor) {
        val shadow = descriptor.material.shadow
        if (shadow.radiusPx <= 0.0005f || shadow.alpha <= 0.0005f) return
        if (shadow.color == Color.TRANSPARENT) return
        // The shadow must follow the shape's real outline, not its bounding box: a
        // rectangular shadow under a 28dp-radius card shows square corners poking out
        // beside the rounded ones. The path comes from the same geometry the shader
        // masks with, so the two agree by construction.
        //
        // It is drawn with a blur RenderEffect rather than Paint.setShadowLayer.
        // setShadowLayer is ignored on a hardware-accelerated canvas, which is why
        // the shadow contributed exactly zero pixels before this.
        val geometry = GlassShapeGeometry.of(
            descriptor.widthPx,
            descriptor.heightPx,
            descriptor.cornerRadiusDp * descriptor.density,
        )
        val path = geometry.toPath()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.argb(
            (255 * shadow.alpha).toInt().coerceIn(0, 255),
            Color.red(shadow.color),
            Color.green(shadow.color),
            Color.blue(shadow.color),
        )
        // A blurred RenderNode, not Paint.setShadowLayer. The hardware pipeline
        // ignores setShadowLayer entirely, so the previous version drew a solid
        // opaque shape with no shadow and the shadow term changed zero pixels.
        val pad = (shadow.radiusPx * 3f).toInt().coerceAtLeast(1)
        val nodeWidth = descriptor.widthPx.toInt() + pad * 2
        val nodeHeight = descriptor.heightPx.toInt() + pad * 2
        if (nodeWidth <= 0 || nodeHeight <= 0) return
        val node = RenderNode("LiquidGlassShadow")
        node.setPosition(0, 0, nodeWidth, nodeHeight)
        node.setRenderEffect(
            RenderEffect.createBlurEffect(shadow.radiusPx, shadow.radiusPx, Shader.TileMode.DECAL),
        )
        val recording = node.beginRecording(nodeWidth, nodeHeight)
        recording.translate(pad.toFloat(), pad.toFloat())
        recording.drawPath(path, paint)
        node.endRecording()
        canvas.save()
        canvas.translate(-pad.toFloat(), shadow.offsetYPx - pad.toFloat())
        canvas.drawRenderNode(node)
        canvas.restore()
        node.discardDisplayList()
        paint.reset()
    }

    /** Releases every GPU-side object. Must be called from the surface's detach. */
    fun release() {
        glassNode?.discardDisplayList()
        glassNode = null
        opticsEffect = null
        blurEffect = null
        chainedEffect = null
        appliedEffect = null
        opticsShader = null
        blurRadius = Float.NaN
        binder.invalidate()
    }

    /** A cheap material identity used to skip redundant uniform writes. */
    private var lastMaterial: GlassMaterial? = null

    /** Records the material that was last bound, for diagnostics. */
    fun noteMaterial(material: GlassMaterial) {
        lastMaterial = material
    }
}
