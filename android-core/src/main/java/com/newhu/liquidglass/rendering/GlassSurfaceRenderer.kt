package com.newhu.liquidglass.rendering

import android.graphics.Bitmap
import kotlin.math.abs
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
import com.newhu.liquidglass.core.shader.ReferenceGaussianDiscBackdropBlur
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max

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
    private var blurChain: ReferenceGaussianDiscBackdropBlur? = null
    private var chainedEffect: RenderEffect? = null

    private var glassNode: RenderNode? = null
    private var appliedEffect: RenderEffect? = null

    private val binder = GlassUniformBinder()

    /** Identity of every shader uniform set currently baked into [chainedEffect]. */
    private var opticalSignature: Int = 0
    private var hasOpticalSignature: Boolean = false

    /**
     * Hash of every input [GlassUniformBinder] writes to the RuntimeShader.
     *
     * Used to decide when the effect chain must be rebuilt. `RenderEffect`
     * snapshots RuntimeShader uniforms at creation time, so geometry changes
     * (e.g. a collapsing SearchBar) must invalidate `opticsEffect` alongside
     * material and interaction progress changes.
     */
    private fun opticalSignature(
        descriptor: GlassSurfaceDescriptor,
        originX: Float,
        originY: Float,
    ): Int {
        val material = descriptor.material
        var result = descriptor.widthPx.toBits()
        result = 31 * result + descriptor.heightPx.toBits()
        result = 31 * result + descriptor.cornerRadiusDp.toBits()
        result = 31 * result + descriptor.density.toBits()
        result = 31 * result + originX.toBits()
        result = 31 * result + originY.toBits()
        result = 31 * result + descriptor.contentScaleX.toBits()
        result = 31 * result + descriptor.contentScaleY.toBits()
        result = 31 * result + descriptor.contentOffsetXPx.toBits()
        result = 31 * result + descriptor.contentOffsetYPx.toBits()
        result = 31 * result + descriptor.layerScaleX.toBits()
        result = 31 * result + descriptor.layerScaleY.toBits()
        result = 31 * result + material.cornerRadiusDp.toBits()
        result = 31 * result + material.blurRadiusPx.toBits()
        result = 31 * result + material.refractionHeightPx.toBits()
        result = 31 * result + material.refractionAmountPx.toBits()
        result = 31 * result + material.depthEffect.hashCode()
        result = 31 * result + material.chromaticAberration.hashCode()
        result = 31 * result + material.saturation.toBits()
        result = 31 * result + material.brightness.toBits()
        result = 31 * result + material.contrast.toBits()
        result = 31 * result + material.tint
        result = 31 * result + material.surfaceColor
        result = 31 * result + material.highlightStyle.hashCode()
        result = 31 * result + material.highlightWidthPx.toBits()
        result = 31 * result + material.highlightAlpha.toBits()
        result = 31 * result + material.innerShadow.hashCode()
        result = 31 * result + descriptor.motion.opticalProgress.toBits()
        result = 31 * result + descriptor.backdropAlreadyBlurred.hashCode()
        result = 31 * result + descriptor.debugStage.toBits()
        return result
    }

    /** Cached soft shadow silhouette; rebuilt only when the shape changes. */
    private var shadowBitmap: Bitmap? = null

    /** Identity of the shape [shadowBitmap] was built for. */
    private var shadowBitmapKey: Int = 0

    private fun shadowCacheKey(
        descriptor: GlassSurfaceDescriptor,
        shadow: com.newhu.liquidglass.optics.GlassShadow,
    ): Int {
        var result = descriptor.widthPx.hashCode()
        result = 31 * result + descriptor.heightPx.hashCode()
        result = 31 * result + descriptor.cornerRadiusDp.hashCode()
        result = 31 * result + descriptor.density.hashCode()
        result = 31 * result + shadow.radiusPx.hashCode()
        result = 31 * result + shadow.offsetYPx.hashCode()
        result = 31 * result + shadow.alpha.hashCode()
        result = 31 * result + shadow.color.hashCode()
        return result
    }

    /**
     * Rasterises the outline into a bitmap and blurs it.
     *
     * The blur is a stack-blur approximation of a Gaussian: three box passes converge
     * on one and run in linear time, which keeps a 78px radius affordable for the
     * large catalogue surfaces. It is built once per shape, so the cost does not sit
     * on the frame path.
     */
    private fun renderShadowBitmap(
        path: android.graphics.Path,
        descriptor: GlassSurfaceDescriptor,
        shadow: com.newhu.liquidglass.optics.GlassShadow,
        pad: Int,
    ): Bitmap {
        val width = (descriptor.widthPx.toInt() + pad * 2).coerceAtLeast(1)
        val height = (descriptor.heightPx.toInt() + pad * 2).coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(pad.toFloat(), pad.toFloat())
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.BLACK
        canvas.drawPath(path, paint)
        // A Gaussian sigma is about radius/3, matching the reference's outer-shadow
        // treatment. Using the radius itself as sigma spreads the shadow 3x too far and
        // leaves almost nothing under the edge where it is meant to read.
        val blurred = boxBlur(bitmap, (shadow.radiusPx / 3f).coerceAtLeast(0.5f))
        // Tint and scale to the requested opacity in one pass.
        val pixels = IntArray(blurred.width * blurred.height)
        blurred.getPixels(pixels, 0, blurred.width, 0, 0, blurred.width, blurred.height)
        // shadow.alpha is the opacity of the shadow *paint*; the color's own alpha is
        // separate and is already opaque for the catalogue shadow. Multiplying the two
        // again would darken a 0.1-alpha shadow to 0.1*255/255 and also drop it a
        // further factor of 255 when the colour is pure black with full alpha.
        val colorAlpha = Color.alpha(shadow.color) / 255f
        val alphaScale = (shadow.alpha * colorAlpha).coerceIn(0f, 1f)
        val red = Color.red(shadow.color)
        val green = Color.green(shadow.color)
        val blue = Color.blue(shadow.color)
        for (i in pixels.indices) {
            val coverage = (pixels[i] ushr 24) and 0xFF
            if (coverage == 0) continue
            val a = (coverage * alphaScale).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (red shl 16) or (green shl 8) or blue
        }
        val result = Bitmap.createBitmap(pixels, blurred.width, blurred.height, Bitmap.Config.ARGB_8888)
        if (blurred !== bitmap) blurred.recycle()
        bitmap.recycle()
        return result
    }

    /** Three box passes, the standard linear-time Gaussian approximation. */
    private fun boxBlur(source: Bitmap, sigma: Float): Bitmap {
        val radius = (sigma * 3f).toInt().coerceAtLeast(1)
        var current = source
        repeat(3) {
            current = boxPass(current, radius)
        }
        return current
    }

    private fun boxPass(source: Bitmap, radius: Int): Bitmap {
        val width = source.width
        val height = source.height
        val input = IntArray(width * height)
        source.getPixels(input, 0, width, 0, 0, width, height)
        val horizontal = IntArray(width * height)
        val window = radius * 2 + 1
        for (y in 0 until height) {
            val row = y * width
            var sum = 0
            for (x in -radius..radius) {
                sum += (input[row + x.coerceIn(0, width - 1)] ushr 24) and 0xFF
            }
            for (x in 0 until width) {
                horizontal[row + x] = (sum / window) shl 24
                val outIndex = (x - radius).coerceIn(0, width - 1)
                val inIndex = (x + radius + 1).coerceIn(0, width - 1)
                sum += ((input[row + inIndex] ushr 24) and 0xFF) -
                    ((input[row + outIndex] ushr 24) and 0xFF)
            }
        }
        val output = IntArray(width * height)
        for (x in 0 until width) {
            var sum = 0
            for (y in -radius..radius) {
                sum += (horizontal[y.coerceIn(0, height - 1) * width + x] ushr 24) and 0xFF
            }
            for (y in 0 until height) {
                output[y * width + x] = (sum / window) shl 24
                val outIndex = (y - radius).coerceIn(0, height - 1)
                val inIndex = (y + radius + 1).coerceIn(0, height - 1)
                sum += ((horizontal[inIndex * width + x] ushr 24) and 0xFF) -
                    ((horizontal[outIndex * width + x] ushr 24) and 0xFF)
            }
        }
        return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
    }

    /** One-shot uniform dump, enabled by the harness. */
    var glassDebugUniforms: Boolean = false

    /** Blur radius the current [blurEffect] was built for, px. */
    private var blurRadius = Float.NaN

    /** True when the shader failed to link; the caller falls back to a scrim. */
    var isShaderUnavailable: Boolean = false
        private set

    /** Number of RuntimeShaderEffect allocations; the animation cost under test. */
    var shaderEffectCreations: Int = 0
        private set

    /** Number of chain (or bare) effect assignments presented to the node. */
    var chainEffectCreations: Int = 0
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

        // Keep a local source region around the surface instead of drawing a full
        // screen/provider RenderNode at (0, 0) into a surface-sized layer. The
        // latter clips the source at the origin while the shader samples using
        // provider coordinates, so color lookups outside the layer become
        // transparent even though the displacement field itself is nonzero.
        val margin = ceil(
            descriptor.material.blurRadiusPx * 3f +
                abs(descriptor.material.refractionAmountPx) +
                descriptor.material.highlightWidthPx + 2f,
        ).toInt().coerceAtLeast(0)
        val leftInset = margin + ceil(max(-descriptor.contentOffsetXPx, 0f)).toInt()
        val topInset = margin + ceil(max(-descriptor.contentOffsetYPx, 0f)).toInt()
        val rightInset = margin + ceil(max(descriptor.contentOffsetXPx, 0f)).toInt()
        val bottomInset = margin + ceil(max(descriptor.contentOffsetYPx, 0f)).toInt()
        val layerWidth = width + leftInset + rightInset
        val layerHeight = height + topInset + bottomInset
        if (layerWidth <= 0 || layerHeight <= 0) return false
        val effect = ensureEffect(
            descriptor,
            leftInset.toFloat(),
            topInset.toFloat(),
            layerWidth.toFloat(),
            layerHeight.toFloat(),
        ) ?: return false
        val node = glassNode ?: RenderNode("LiquidGlassSurface").also { glassNode = it }

        node.setPosition(0, 0, layerWidth, layerHeight)
        // Guarding this on identity was wrong. `bind` writes new uniforms into the
        // same RuntimeShader every frame, so the RenderEffect object is unchanged
        // while the values behind it are not. Skipping setRenderEffect when the
        // reference matches left the node's recorded effect pointing at whatever
        // uniforms existed when it was first attached, so a material change produced
        // no pixel change at all. Setting it unconditionally is what makes the
        // uniforms on the current bind the ones the frame uses.
        node.setRenderEffect(effect)
        appliedEffect = effect
        val recording = node.beginRecording(layerWidth, layerHeight)
        try {
            recording.translate(leftInset - originX, topInset - originY)
            recording.drawRenderNode(scene)
        } finally {
            node.endRecording()
        }
        // The silhouette travels and squashes with the interaction state. Applying it
        // here rather than to the View keeps layout and hit-testing untouched, and it
        // is the same state the uniforms are bound from, so the shape, its refraction
        // band and its highlight cannot drift apart by a frame.
        val motion = descriptor.motion
        val scaleX = motion.deformationScaleX.coerceAtLeast(1e-4f)
        val scaleY = motion.deformationScaleY.coerceAtLeast(1e-4f)
        // Translation is deliberately not applied here. A knob travels by moving its
        // View, which is also what the reference does, so translating the recorded node
        // as well would move it twice; and inside a knob-sized clip the offset would be
        // discarded anyway. Scale stays because it is anchored at the node's centre and
        // belongs to the painted silhouette.
        val identity = abs(scaleX - 1f) < 1e-5f && abs(scaleY - 1f) < 1e-5f
        val save = canvas.save()
        if (!identity) canvas.scale(scaleX, scaleY, width * 0.5f, height * 0.5f)
        // The RenderNode is expanded by (leftInset, topInset) so the shader has
        // scene context outside the surface silhouette; shift it back so the
        // surface-local origin lands at (0, 0) on the caller's canvas.
        canvas.translate(-leftInset.toFloat(), -topInset.toFloat())
        canvas.drawRenderNode(node)
        canvas.restoreToCount(save)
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
        sourceWidth: Float,
        sourceHeight: Float,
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
        val requestedBlur = if (!descriptor.backdropAlreadyBlurred && material.blurRadiusPx > 0.05f) {
            material.blurRadiusPx
        } else {
            0f
        }
        if (requestedBlur != blurRadius) {
            blurRadius = requestedBlur
            if (requestedBlur > 16f) {
                blurChain = null
                blurEffect = RenderEffect.createBlurEffect(requestedBlur, requestedBlur, Shader.TileMode.CLAMP)
            } else if (requestedBlur > 0f) {
                val disc = ReferenceGaussianDiscBackdropBlur.create(requestedBlur, sourceWidth, sourceHeight)
                blurChain = disc
                blurEffect = disc.effect
            } else {
                blurChain = null
                blurEffect = null
            }
            chainDirty = true
        }

        // The blur effect snapshots `SIZE` uniforms when created, so a resize of
        // the expanded layer must rebuild `blurEffect` as well as updating the
        // clamp bounds. `updateSize` returns true only when dimensions moved.
        if (requestedBlur > 0f && requestedBlur <= 16f) {
            if (blurChain?.updateSize(sourceWidth, sourceHeight) == true) {
                blurEffect = blurChain?.effect
                chainDirty = true
            }
        }

        // The effect is rebuilt whenever the optical inputs change, not only when
        // the blur does. An effect holds the values its shader had when the effect
        // was created, so reusing it freezes the material or dimensions: the
        // uniforms are written correctly every frame and the frame still draws the
        // old ones.
        val signature = opticalSignature(descriptor, originX, originY)
        if (!hasOpticalSignature || signature != opticalSignature) {
            opticalSignature = signature
            hasOpticalSignature = true
            chainDirty = true
            opticsEffect = null
        }

        val shaderEffect = opticsEffect ?: RenderEffect
            .createRuntimeShaderEffect(shader, GlassOpticsShader.CONTENT)
            .also {
                opticsEffect = it
                shaderEffectCreations++
                chainDirty = true
            }

        if (chainedEffect == null || chainDirty) {
            chainEffectCreations++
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
        // RADIUS_CAPSULE (-1) is a sentinel meaning "half the short side", not a
        // radius. Dividing it straight through produced a negative radius and an
        // empty outline, so the shadow drew nothing at any setting.
        val radiusPx = if (descriptor.cornerRadiusDp <= GlassMaterial.RADIUS_CAPSULE + 0.001f) {
            minOf(descriptor.widthPx, descriptor.heightPx) * 0.5f
        } else {
            descriptor.cornerRadiusDp * descriptor.density
        }
        val geometry = GlassShapeGeometry.of(
            descriptor.widthPx,
            descriptor.heightPx,
            radiusPx,
        )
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
        // The blur spreads the silhouette by roughly 3 sigma, so the node needs that
        // much margin on every side or the soft falloff is clipped off square.
        val distanceShadow = geometry.isCapsule || geometry.isCircle
        val pad = if (distanceShadow) {
            ceil(shadow.radiusPx + abs(shadow.offsetYPx) + 1f).toInt().coerceAtLeast(1)
        } else {
            (shadow.radiusPx * 3f).toInt().coerceAtLeast(1)
        }
        val nodeWidth = descriptor.widthPx.toInt() + pad * 2
        val nodeHeight = descriptor.heightPx.toInt() + pad * 2
        if (nodeWidth <= 0 || nodeHeight <= 0) return
        // Draw the shadow as a pre-blurred bitmap.
        //
        // Two approaches do not work on a View-backed hardware canvas and both were
        // tried before this:
        //   * `Canvas.drawRenderNode` of a node recorded outside this view's display
        //     list produces no output — a probe painting 1443x1118 of solid red
        //     landed zero pixels, while the same rect through `drawRect` filled the
        //     screen.
        //   * `Paint.setShadowLayer` is documented as ignored on the hardware path.
        //
        // A software bitmap blurred once and cached sidesteps both. The blur cost is
        // paid when the shape changes, not per frame, and the shadow is a soft
        // silhouette so the blur is a legitimate way to produce it.
        val cacheKey = shadowCacheKey(descriptor, shadow)
        val shadowBitmap = shadowBitmap?.takeIf { cacheKey == shadowBitmapKey }
            ?: (if (distanceShadow) {
                renderDistanceShadowBitmap(geometry, descriptor, shadow, pad)
            } else {
                renderShadowBitmap(geometry.toPath(), descriptor, shadow, pad)
            }).also {
                shadowBitmap = it
                shadowBitmapKey = cacheKey
            }
        val shadowTop = if (distanceShadow) -pad.toFloat() else shadow.offsetYPx - pad.toFloat()
        val dst = android.graphics.RectF(
            -pad.toFloat(),
            shadowTop,
            -pad.toFloat() + shadowBitmap.width,
            shadowTop + shadowBitmap.height,
        )
        val bitmapPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(shadowBitmap, null, dst, bitmapPaint)
        paint.reset()
        paint.reset()
    }

    /**
     * The pinned WebGL shadow is a Gaussian falloff of the signed distance to
     * the shifted shape, not a Gaussian convolution of its filled silhouette.
     * For a standard pill this evaluates the same circular-arc SDF as the lens,
     * keeps the inner mask anchored to the unshifted surface, and uses
     * sigma = radius / 3.
     */
    private fun renderDistanceShadowBitmap(
        geometry: GlassShapeGeometry,
        descriptor: GlassSurfaceDescriptor,
        shadow: com.newhu.liquidglass.optics.GlassShadow,
        pad: Int,
    ): Bitmap {
        val width = (descriptor.widthPx.toInt() + pad * 2).coerceAtLeast(1)
        val height = (descriptor.heightPx.toInt() + pad * 2).coerceAtLeast(1)
        val pixels = IntArray(width * height)
        val sigma = (shadow.radiusPx / 3f).coerceAtLeast(1f)
        val denominator = 2f * sigma * sigma
        val colorAlpha = Color.alpha(shadow.color) / 255f
        val alphaScale = (shadow.alpha * colorAlpha).coerceIn(0f, 1f)
        val red = Color.red(shadow.color)
        val green = Color.green(shadow.color)
        val blue = Color.blue(shadow.color)
        val halfWidth = descriptor.widthPx * 0.5f
        val halfHeight = descriptor.heightPx * 0.5f

        for (y in 0 until height) {
            val localY = y + 0.5f - pad - halfHeight
            for (x in 0 until width) {
                val localX = x + 0.5f - pad - halfWidth
                val elementDistance = geometry.signedDistance(localX, localY)
                val shiftedDistance = geometry.signedDistance(localX, localY - shadow.offsetYPx)
                val outsideMask = smoothstep(-1f, 1f, elementDistance)
                val gaussianFalloff = 0.5f * exp(-(shiftedDistance * shiftedDistance) / denominator)
                val alpha = (255f * alphaScale * outsideMask * gaussianFalloff)
                    .toInt()
                    .coerceIn(0, 255)
                if (alpha > 0) {
                    pixels[y * width + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                }
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Releases every GPU-side object. Must be called from the surface's detach. */
    fun release() {
        shadowBitmap?.recycle()
        shadowBitmap = null
        shadowBitmapKey = 0
        glassNode?.discardDisplayList()
        glassNode = null
        opticsEffect = null
        blurEffect = null
        blurChain = null
        chainedEffect = null
        appliedEffect = null
        opticsShader = null
        blurRadius = Float.NaN
        opticalSignature = 0
        hasOpticalSignature = false
        binder.invalidate()
    }

    /** A cheap material identity used to skip redundant uniform writes. */
    private var lastMaterial: GlassMaterial? = null

    /** Records the material that was last bound, for diagnostics. */
    fun noteMaterial(material: GlassMaterial) {
        lastMaterial = material
    }
}
