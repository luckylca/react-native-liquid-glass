package com.newhu.liquidglass.rendering

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import com.newhu.liquidglass.optics.GlassMaterial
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
        if (appliedEffect !== effect) {
            node.setRenderEffect(effect)
            appliedEffect = effect
        }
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
        // Kept as a plain shape draw: the reference's drop shadow is a blurred
        // outline, not a rendered effect chain, and the hardware path blurs the
        // mask on the GPU either way.
        canvas.save()
        canvas.translate(0f, shadow.offsetYPx)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = shadow.color
        paint.alpha = (Color.alpha(shadow.color) * shadow.alpha).toInt().coerceIn(0, 255)
        paint.setShadowLayer(shadow.radiusPx, 0f, 0f, shadow.color)
        canvas.drawRect(
            0f,
            0f,
            descriptor.widthPx,
            descriptor.heightPx,
            paint,
        )
        paint.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        paint.reset()
        canvas.restore()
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
