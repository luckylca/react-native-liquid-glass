package io.github.luckylca.liquidglass.rendering

import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.Looper
import io.github.luckylca.liquidglass.core.shader.ReferenceGaussianDiscBackdropBlur
import io.github.luckylca.liquidglass.optics.GlassHighlight
import io.github.luckylca.liquidglass.optics.GlassMaterial
import io.github.luckylca.liquidglass.optics.GlassOpticsShader
import io.github.luckylca.liquidglass.optics.GlassShapeGeometry
import io.github.luckylca.liquidglass.optics.GlassSurfaceDescriptor
import io.github.luckylca.liquidglass.optics.GlassUniformBinder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Draws one glass surface over a recorded scene, in a single effect chain.
 *
 * The chain is exactly two nodes: a blur of the recorded backdrop, then the
 * optical shader. Everything else — the rim highlight, the inner shadow, the
 * press glow, the surface tint — is a term inside the shader.
 *
 * Cache discipline, by change kind:
 *
 *  - geometry      -> re-bind geometry uniforms, update effect chain
 *  - material      -> re-bind material uniforms, update effect chain
 *  - motion        -> re-bind the interaction uniforms
 *  - scene content -> re-record only when the scene itself changed
 *  - blur radius   -> rebuild only the blur effect, the shader effect survives
 *
 * Drop shadows run in a single GPU RuntimeShader pass ([drawOuterShadow]) with
 * interior scissor culling and zero CPU Bitmap allocation or upload.
 */
internal class GlassSurfaceRenderer {

    private var opticsShader: RuntimeShader? = null
    private var opticsEffect: RenderEffect? = null
    private var blurEffect: RenderEffect? = null
    private var blurChain: ReferenceGaussianDiscBackdropBlur? = null
    private var chainedEffect: RenderEffect? = null

    private var directOpticsShader: RuntimeShader? = null
    private val directPaint: Paint = Paint()
    private var appliedDirectSceneShader: BitmapShader? = null
    private var lastDirectSignature: Long = 0L
    private var hasDirectSignature: Boolean = false
    private var lastDirectOriginX: Float = Float.NaN
    private var lastDirectOriginY: Float = Float.NaN

    private var pressGlowShader: RuntimeShader? = null
    private val pressGlowPaint: Paint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }

    private var outerShadowShader: RuntimeShader? = null
    private var outerShadowUnavailable: Boolean = false
    private val shadowPaint: Paint = Paint()
    private var lastShadowSignature: Long = 0L
    private var hasShadowSignature: Boolean = false

    private val backdropLayer = RetainedBackdropLayer("LiquidGlassSurface")
    private var appliedEffect: RenderEffect? = null
    private var appliedSignature: Long = 0L
    private var hasAppliedSignature: Boolean = false

    private val binder = GlassUniformBinder()

    /** Identity of every shader uniform set currently baked into [chainedEffect]. */
    private var opticalSignature: Long = 0L
    private var hasOpticalSignature: Boolean = false

    /**
     * 64-bit hash of every input [GlassUniformBinder] writes to the RuntimeShader.
     *
     * Used to decide when uniform upload / effect chain rebuild / setRenderEffect
     * can be skipped cleanly.
     */
    private fun opticalSignature(
        descriptor: GlassSurfaceDescriptor,
        originX: Float,
        originY: Float,
    ): Long {
        val material = descriptor.material
        var h1 = descriptor.widthPx.toBits().toLong()
        h1 = h1 * 31L + descriptor.heightPx.toBits()
        h1 = h1 * 31L + descriptor.cornerRadiusDp.toBits()
        h1 = h1 * 31L + descriptor.density.toBits()
        h1 = h1 * 31L + originX.toBits()
        h1 = h1 * 31L + originY.toBits()
        h1 = h1 * 31L + descriptor.contentScaleX.toBits()
        h1 = h1 * 31L + descriptor.contentScaleY.toBits()
        h1 = h1 * 31L + descriptor.contentOffsetXPx.toBits()
        h1 = h1 * 31L + descriptor.contentOffsetYPx.toBits()
        h1 = h1 * 31L + descriptor.layerScaleX.toBits()
        h1 = h1 * 31L + descriptor.layerScaleY.toBits()
        h1 = h1 * 31L + descriptor.sceneScaleX.toBits()
        h1 = h1 * 31L + descriptor.sceneScaleY.toBits()
        h1 = h1 * 31L + material.cornerRadiusDp.toBits()
        h1 = h1 * 31L + material.blurRadiusPx.toBits()
        h1 = h1 * 31L + material.refractionHeightPx.toBits()
        h1 = h1 * 31L + material.refractionAmountPx.toBits()

        var h2 = if (material.depthEffect) 1L else 0L
        h2 = h2 * 31L + if (material.chromaticAberration) 1L else 0L
        h2 = h2 * 31L + material.saturation.toBits()
        h2 = h2 * 31L + material.brightness.toBits()
        h2 = h2 * 31L + material.contrast.toBits()
        h2 = h2 * 31L + material.tint
        h2 = h2 * 31L + material.surfaceColor
        h2 = h2 * 31L + material.highlightStyle.hashCode()
        h2 = h2 * 31L + material.highlightWidthPx.toBits()
        h2 = h2 * 31L + material.highlightAlpha.toBits()
        h2 = h2 * 31L + material.innerShadow.hashCode()
        h2 = h2 * 31L + descriptor.motion.opticalProgress.toBits()
        h2 = h2 * 31L + if (descriptor.backdropAlreadyBlurred) 1L else 0L
        h2 = h2 * 31L + if (material.isReferenceButton) 1L else 0L
        h2 = h2 * 31L + descriptor.debugStage.toBits()
        return h1 * -7046029254386353131L + h2
    }

    private fun shadowSignature(
        descriptor: GlassSurfaceDescriptor,
        shadow: io.github.luckylca.liquidglass.optics.GlassShadow,
    ): Long {
        var h1 = descriptor.widthPx.toBits().toLong()
        h1 = h1 * 31L + descriptor.heightPx.toBits()
        h1 = h1 * 31L + descriptor.cornerRadiusDp.toBits()
        h1 = h1 * 31L + descriptor.density.toBits()
        var h2 = shadow.radiusPx.toBits().toLong()
        h2 = h2 * 31L + shadow.offsetYPx.toBits()
        h2 = h2 * 31L + shadow.alpha.toBits()
        h2 = h2 * 31L + shadow.color
        return h1 * -7046029254386353131L + h2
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
        sceneRevision: Long = -1L,
        sceneShader: BitmapShader? = null,
    ): Boolean {
        if (!canvas.isHardwareAccelerated) return false
        val width = descriptor.widthPx.toInt()
        val height = descriptor.heightPx.toInt()
        if (width <= 0 || height <= 0) return false

        if (sceneShader != null &&
            descriptor.debugStage == GlassOpticsShader.DebugStage.FINAL &&
            (descriptor.backdropAlreadyBlurred || descriptor.material.blurRadiusPx <= 0.05f) &&
            drawDirect(canvas, sceneShader, descriptor, originX, originY)
        ) {
            return true
        }

        // Keep a local source region around the surface instead of drawing a full
        // screen/provider RenderNode at (0, 0) into a surface-sized layer. The
        // latter clips the source at the origin while the shader samples using
        // provider coordinates, so color lookups outside the layer become
        // transparent even though the displacement field itself is nonzero.
        val highlightExtent = if (descriptor.material.highlightAlpha > 0.001f) {
            val strokeHalf = max(ceil(descriptor.material.highlightWidthPx), 0.5f)
            val sigma = max(descriptor.material.highlightWidthPx * 0.5f, 0.35f)
            strokeHalf + 4f * sigma
        } else {
            0f
        }
        val leftInset: Int
        val topInset: Int
        val rightInset: Int
        val bottomInset: Int
        if (descriptor.backdropAlreadyBlurred) {
            // Backdrop is already pre-blurred on the shared full-scene node, so
            // no blur kernel margin is needed here. When refraction is inward
            // (refractionAmountPx < 0), samples inside depth < refractionHeight
            // step toward the opposite edge and can only overshoot the layer by
            // maxDisp + min(refractionHeight, axisSize * 0.5) - axisSize.
            val amt = descriptor.material.refractionAmountPx
            val basePad = max(highlightExtent + 2f, 4f)
            if (amt < 0f) {
                val maxScale = max(max(descriptor.layerScaleX, descriptor.layerScaleY), 1f)
                val dispersionFactor = if (descriptor.material.chromaticAberration) 2f else 1f
                val maxDisp = (-amt) * 1.3f * dispersionFactor * maxScale
                val refrH = descriptor.material.refractionHeightPx.coerceAtLeast(0f)
                val overshootX = max(0f, maxDisp + min(refrH, width * 0.5f) - width)
                val overshootY = max(0f, maxDisp + min(refrH, height * 0.5f) - height)
                val marginX = ceil(basePad + overshootX).toInt().coerceAtLeast(0)
                val marginY = ceil(basePad + overshootY).toInt().coerceAtLeast(0)
                leftInset = marginX + ceil(max(-descriptor.contentOffsetXPx, 0f)).toInt()
                topInset = marginY + ceil(max(-descriptor.contentOffsetYPx, 0f)).toInt()
                rightInset = marginX + ceil(max(descriptor.contentOffsetXPx, 0f)).toInt()
                bottomInset = marginY + ceil(max(descriptor.contentOffsetYPx, 0f)).toInt()
            } else {
                val margin = ceil(basePad + amt).toInt().coerceAtLeast(0)
                leftInset = margin + ceil(max(-descriptor.contentOffsetXPx, 0f)).toInt()
                topInset = margin + ceil(max(-descriptor.contentOffsetYPx, 0f)).toInt()
                rightInset = margin + ceil(max(descriptor.contentOffsetXPx, 0f)).toInt()
                bottomInset = margin + ceil(max(descriptor.contentOffsetYPx, 0f)).toInt()
            }
        } else {
            val margin = ceil(
                descriptor.material.blurRadiusPx * 3f +
                    abs(descriptor.material.refractionAmountPx) +
                    descriptor.material.highlightWidthPx + 2f,
            ).toInt().coerceAtLeast(0)
            leftInset = margin + ceil(max(-descriptor.contentOffsetXPx, 0f)).toInt()
            topInset = margin + ceil(max(-descriptor.contentOffsetYPx, 0f)).toInt()
            rightInset = margin + ceil(max(descriptor.contentOffsetXPx, 0f)).toInt()
            bottomInset = margin + ceil(max(descriptor.contentOffsetYPx, 0f)).toInt()
        }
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
        // Scroll changes only the projection's native translation. The layer
        // and its effect keep their original sampling bounds and display lists.
        val node = backdropLayer.update(scene, layerWidth, layerHeight, leftInset - originX, topInset - originY)

        val effectChanged = appliedEffect !== effect ||
            !hasAppliedSignature ||
            appliedSignature != opticalSignature
        if (effectChanged) {
            node.setRenderEffect(effect)
            appliedEffect = effect
            appliedSignature = opticalSignature
            hasAppliedSignature = true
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
        val scaleCanvas = !descriptor.material.isReferenceButton
        val identity = !scaleCanvas || (abs(scaleX - 1f) < 1e-5f && abs(scaleY - 1f) < 1e-5f)
        val save = canvas.save()
        if (!identity) canvas.scale(scaleX, scaleY, descriptor.widthPx * 0.5f, descriptor.heightPx * 0.5f)
        // The RenderNode is expanded by (leftInset, topInset) so the shader has
        // scene context outside the surface silhouette; shift it back so the
        // surface-local origin lands at (0, 0) on the caller's canvas.
        canvas.translate(-leftInset.toFloat(), -topInset.toFloat())
        canvas.drawRenderNode(node)
        canvas.restoreToCount(save)
        if (descriptor.material.isReferenceButton && descriptor.pressAmount > 0.001f) {
            drawPressGlow(canvas, descriptor)
        }
        return true
    }

    private fun drawDirect(
        canvas: Canvas,
        sceneShader: BitmapShader,
        descriptor: GlassSurfaceDescriptor,
        originX: Float,
        originY: Float,
    ): Boolean {
        if (isShaderUnavailable) return false
        val shader = directOpticsShader ?: runCatching {
            RuntimeShader(GlassOpticsShader.SOURCE).also {
                directOpticsShader = it
                directPaint.shader = it
                shaderCharacterCount = GlassOpticsShader.SOURCE.length
            }
        }.getOrElse {
            isShaderUnavailable = true
            return false
        }
        val sig = opticalSignature(descriptor, 0f, 0f)
        if (!hasDirectSignature || sig != lastDirectSignature) {
            binder.bind(
                shader = shader,
                descriptor = descriptor,
                originX = 0f,
                originY = 0f,
                sceneOriginX = originX,
                sceneOriginY = originY,
                forceControlPoints = false,
            )
            lastDirectSignature = sig
            hasDirectSignature = true
            lastDirectOriginX = originX
            lastDirectOriginY = originY
        } else if (originX != lastDirectOriginX || originY != lastDirectOriginY) {
            shader.setFloatUniform(GlassOpticsShader.SCENE_ORIGIN, originX, originY)
            lastDirectOriginX = originX
            lastDirectOriginY = originY
        }
        if (appliedDirectSceneShader !== sceneShader) {
            shader.setInputBuffer(GlassOpticsShader.CONTENT, sceneShader)
            appliedDirectSceneShader = sceneShader
        }
        directPaint.shader = shader

        val pad = if (descriptor.material.highlightAlpha > 0.001f) {
            val strokeHalf = max(ceil(descriptor.material.highlightWidthPx), 0.5f)
            val sigma = max(descriptor.material.highlightWidthPx * 0.5f, 0.35f)
            ceil(strokeHalf + 4f * sigma + 2f)
        } else {
            2f
        }
        val motion = descriptor.motion
        val scaleX = motion.deformationScaleX.coerceAtLeast(1e-4f)
        val scaleY = motion.deformationScaleY.coerceAtLeast(1e-4f)
        val scaleCanvas = !descriptor.material.isReferenceButton
        val identity = !scaleCanvas || (abs(scaleX - 1f) < 1e-5f && abs(scaleY - 1f) < 1e-5f)
        if (!identity) {
            val save = canvas.save()
            canvas.scale(scaleX, scaleY, descriptor.widthPx * 0.5f, descriptor.heightPx * 0.5f)
            canvas.drawRect(-pad, -pad, descriptor.widthPx + pad, descriptor.heightPx + pad, directPaint)
            canvas.restoreToCount(save)
        } else {
            canvas.drawRect(-pad, -pad, descriptor.widthPx + pad, descriptor.heightPx + pad, directPaint)
        }
        if (descriptor.material.isReferenceButton && descriptor.pressAmount > 0.001f) {
            drawPressGlow(canvas, descriptor)
        }
        return true
    }

    private fun drawPressGlow(canvas: Canvas, descriptor: GlassSurfaceDescriptor) {
        val shader = pressGlowShader ?: runCatching {
            RuntimeShader(GlassOpticsShader.PRESS_GLOW_SOURCE).also {
                pressGlowShader = it
                pressGlowPaint.shader = it
            }
        }.getOrElse { return }
        binder.bindPressGlow(shader, descriptor)
        pressGlowPaint.shader = shader
        canvas.drawRect(-1f, -1f, descriptor.widthPx + 1f, descriptor.heightPx + 1f, pressGlowPaint)
    }

    /**
     * Builds the effect chain, reusing every part that has not changed.
     *
     * Uniforms are only bound when [opticalSignature] changes, eliminating
     * redundant per-frame JNI uniform writes on stationary or scrolling surfaces.
     */
    private fun ensureEffect(
        descriptor: GlassSurfaceDescriptor,
        originX: Float,
        originY: Float,
        sourceWidth: Float,
        sourceHeight: Float,
    ): RenderEffect? {
        if (isShaderUnavailable) return null
        val signature = opticalSignature(descriptor, originX, originY)
        val existingEffect = chainedEffect
        if (hasOpticalSignature && signature == opticalSignature && existingEffect != null) {
            return existingEffect
        }

        val uiThread = isUiThread()
        val material = descriptor.material
        val requestedBlur = if (!descriptor.backdropAlreadyBlurred && material.blurRadiusPx > 0.05f) {
            material.blurRadiusPx
        } else {
            0f
        }
        val canUseGlobalCache = uiThread &&
            descriptor.debugStage == GlassOpticsShader.DebugStage.FINAL &&
            descriptor.motion.opticalProgress == 0f &&
            abs(descriptor.layerScaleX - 1f) < 1e-5f &&
            abs(descriptor.layerScaleY - 1f) < 1e-5f &&
            requestedBlur == 0f
        val cacheKey = if (canUseGlobalCache) surfaceEffectKey(descriptor, originX, originY) else null
        if (cacheKey != null) {
            sharedEffectCache[cacheKey]?.let { cached ->
                opticalSignature = signature
                hasOpticalSignature = true
                opticsEffect = cached
                blurEffect = null
                blurChain = null
                blurRadius = 0f
                chainedEffect = cached
                return cached
            }
        }

        val usingSharedTemplate = uiThread
        val shader = if (usingSharedTemplate) {
            sharedTemplateOpticsShader ?: runCatching {
                RuntimeShader(GlassOpticsShader.SOURCE).also {
                    sharedTemplateOpticsShader = it
                    shaderCharacterCount = GlassOpticsShader.SOURCE.length
                }
            }.getOrElse {
                isShaderUnavailable = true
                return null
            }
        } else {
            opticsShader ?: runCatching {
                RuntimeShader(GlassOpticsShader.SOURCE).also {
                    opticsShader = it
                    shaderCharacterCount = GlassOpticsShader.SOURCE.length
                }
            }.getOrElse {
                isShaderUnavailable = true
                return null
            }
        }

        binder.bind(shader, descriptor, originX, originY, forceControlPoints = usingSharedTemplate)
        if (SYSTEM_DEBUG_UNIFORMS || glassDebugUniforms) {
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

        if (requestedBlur > 0f && requestedBlur <= 16f) {
            if (blurChain?.updateSize(sourceWidth, sourceHeight) == true) {
                blurEffect = blurChain?.effect
                chainDirty = true
            }
        }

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
            val built = if (blur != null) {
                RenderEffect.createChainEffect(shaderEffect, blur)
            } else {
                shaderEffect
            }
            chainedEffect = built
            if (cacheKey != null) {
                putSharedEffect(cacheKey, built)
            }
        }
        return chainedEffect
    }

    /**
     * Drop shadows are drawn outside the shape's bounds using a single-pass GPU
     * RuntimeShader matching the G2/capsule/circle SDF, with interior scissor
     * culling and zero CPU Bitmap allocation or upload.
     */
    fun drawOuterShadow(canvas: Canvas, descriptor: GlassSurfaceDescriptor) {
        if (!canvas.isHardwareAccelerated || outerShadowUnavailable) return
        val shadow = descriptor.material.shadow
        if (shadow.radiusPx <= 0.0005f || shadow.alpha <= 0.0005f) return
        if (shadow.color == Color.TRANSPARENT) return
        val w = descriptor.widthPx
        val h = descriptor.heightPx
        if (w <= 0f || h <= 0f) return

        val uiThread = isUiThread()
        val key = if (uiThread) {
            ShadowCacheKey(
                widthBits = w.toBits(),
                heightBits = h.toBits(),
                radiusDpBits = descriptor.cornerRadiusDp.toBits(),
                densityBits = descriptor.density.toBits(),
                shadowRadiusBits = shadow.radiusPx.toBits(),
                shadowOffsetYBits = shadow.offsetYPx.toBits(),
                shadowAlphaBits = shadow.alpha.toBits(),
                shadowColor = shadow.color,
            )
        } else {
            null
        }
        if (key != null && Build.VERSION.SDK_INT >= 29) {
            val cached = sharedOuterShadowLayerCache[key]
            if (cached != null && cached.node.hasDisplayList()) {
                val save = canvas.save()
                canvas.translate(cached.left.toFloat(), cached.top.toFloat())
                canvas.drawRenderNode(cached.node)
                canvas.restoreToCount(save)
                return
            }
        }

        val sigma = max(shadow.radiusPx / 3f, 1f)
        val tail = ceil(max(sigma * 3.4f, shadow.radiusPx) + 2f)
        val left = -tail
        val top = -tail + min(shadow.offsetYPx, 0f)
        val right = w + tail
        val bottom = h + tail + max(shadow.offsetYPx, 0f)
        if (right <= left || bottom <= top) return

        val geometry: GlassShapeGeometry
        if (key != null) {
            var shader = sharedOuterShadowCache[key]
            if (shader == null) {
                shader = runCatching {
                    RuntimeShader(GlassOpticsShader.OUTER_SHADOW_SOURCE)
                }.getOrElse {
                    outerShadowUnavailable = true
                    return
                }
                geometry = binder.bindOuterShadow(shader, descriptor, forceControlPoints = true)
                putSharedOuterShadow(key, shader)
            } else {
                geometry = binder.geometry(w, h, binder.radiusPx(descriptor))
            }
            shadowPaint.shader = shader
        } else {
            val shader = outerShadowShader ?: runCatching {
                RuntimeShader(GlassOpticsShader.OUTER_SHADOW_SOURCE).also {
                    outerShadowShader = it
                    shadowPaint.shader = it
                }
            }.getOrElse {
                outerShadowUnavailable = true
                return
            }

            val sig = shadowSignature(descriptor, shadow)
            geometry = if (!hasShadowSignature || sig != lastShadowSignature) {
                lastShadowSignature = sig
                hasShadowSignature = true
                binder.bindOuterShadow(shader, descriptor)
            } else {
                binder.geometry(w, h, binder.radiusPx(descriptor))
            }
        }

        // Scissor out guaranteed-zero deep interior bands along the straight sides so the
        // GPU only dispatches shadow fragments near the outline and corners.
        val cornerSpan = min(
            if (geometry.usesContinuousCurvature) geometry.radiusPx * 1.53f else geometry.radiusPx,
            min(w, h) * 0.5f,
        )
        val canClipHoriz = w > cornerSpan * 2f + 6f && h > 6f
        val canClipVert = h > cornerSpan * 2f + 6f && w > 6f

        if (key != null && Build.VERSION.SDK_INT >= 29) {
            val layerLeft = floor(left).toInt()
            val layerTop = floor(top).toInt()
            val layerWidth = (ceil(right).toInt() - layerLeft).coerceAtLeast(1)
            val layerHeight = (ceil(bottom).toInt() - layerTop).coerceAtLeast(1)
            val layerNode = RenderNode("GlassOuterShadow")
            layerNode.setPosition(0, 0, layerWidth, layerHeight)
            val rec = layerNode.beginRecording(layerWidth, layerHeight)
            try {
                rec.translate(-layerLeft.toFloat(), -layerTop.toFloat())
                if (canClipHoriz) rec.clipOutRect(cornerSpan + 3f, 2f, w - cornerSpan - 3f, h - 2f)
                if (canClipVert) rec.clipOutRect(2f, cornerSpan + 3f, w - 2f, h - cornerSpan - 3f)
                rec.drawRect(left, top, right, bottom, shadowPaint)
            } finally {
                layerNode.endRecording()
            }
            layerNode.setUseCompositingLayer(true, null)
            val entry = ShadowLayerEntry(layerNode, layerLeft, layerTop).also {
                putSharedOuterShadowLayer(key, it)
            }
            val save = canvas.save()
            canvas.translate(entry.left.toFloat(), entry.top.toFloat())
            canvas.drawRenderNode(entry.node)
            canvas.restoreToCount(save)
            return
        }

        if (canClipHoriz || canClipVert) {
            val save = canvas.save()
            if (canClipHoriz) canvas.clipOutRect(cornerSpan + 3f, 2f, w - cornerSpan - 3f, h - 2f)
            if (canClipVert) canvas.clipOutRect(2f, cornerSpan + 3f, w - 2f, h - cornerSpan - 3f)
            canvas.drawRect(left, top, right, bottom, shadowPaint)
            canvas.restoreToCount(save)
        } else {
            canvas.drawRect(left, top, right, bottom, shadowPaint)
        }
    }

    /** Releases every GPU-side object. Must be called from the surface's detach. */
    fun release() {
        outerShadowShader = null
        shadowPaint.shader = null
        outerShadowUnavailable = false
        lastShadowSignature = 0L
        hasShadowSignature = false
        directOpticsShader = null
        directPaint.shader = null
        appliedDirectSceneShader = null
        lastDirectSignature = 0L
        hasDirectSignature = false
        lastDirectOriginX = Float.NaN
        lastDirectOriginY = Float.NaN
        pressGlowShader = null
        pressGlowPaint.shader = null
        backdropLayer.release()
        opticsEffect = null
        blurEffect = null
        blurChain = null
        chainedEffect = null
        appliedEffect = null
        appliedSignature = 0L
        hasAppliedSignature = false
        opticsShader = null
        blurRadius = Float.NaN
        opticalSignature = 0L
        hasOpticalSignature = false
        binder.invalidate()
    }

    /** A cheap material identity used to skip redundant uniform writes. */
    private var lastMaterial: GlassMaterial? = null

    /** Records the material that was last bound, for diagnostics. */
    fun noteMaterial(material: GlassMaterial) {
        lastMaterial = material
    }

    private companion object {
        private const val EFFECT_CACHE_CAPACITY = 96
        private const val SHADOW_CACHE_CAPACITY = 64

        val SYSTEM_DEBUG_UNIFORMS: Boolean = System.getProperty("glass.debug.uniforms") != null

        private data class SurfaceEffectKey(
            val widthBits: Int,
            val heightBits: Int,
            val radiusDpBits: Int,
            val densityBits: Int,
            val originXBits: Int,
            val originYBits: Int,
            val contentScaleXBits: Int,
            val contentScaleYBits: Int,
            val contentOffsetXBits: Int,
            val contentOffsetYBits: Int,
            val refrHeightBits: Int,
            val refrAmountBits: Int,
            val depthEffect: Boolean,
            val chromaticAberration: Boolean,
            val brightnessBits: Int,
            val contrastBits: Int,
            val saturationBits: Int,
            val tint: Int,
            val surfaceColor: Int,
            val highlightKind: Int,
            val highlightColor: Int,
            val highlightAngleBits: Int,
            val highlightFalloffBits: Int,
            val highlightWidthBits: Int,
            val highlightAlphaBits: Int,
            val innerAlphaBits: Int,
            val innerRadiusBits: Int,
            val innerOffsetYBits: Int,
            val backdropAlreadyBlurred: Boolean,
        )

        private data class ShadowCacheKey(
            val widthBits: Int,
            val heightBits: Int,
            val radiusDpBits: Int,
            val densityBits: Int,
            val shadowRadiusBits: Int,
            val shadowOffsetYBits: Int,
            val shadowAlphaBits: Int,
            val shadowColor: Int,
        )

        private var sharedTemplateOpticsShader: RuntimeShader? = null
        private val sharedEffectCache = LinkedHashMap<SurfaceEffectKey, RenderEffect>(EFFECT_CACHE_CAPACITY, 0.75f, true)
        private val sharedOuterShadowCache = LinkedHashMap<ShadowCacheKey, RuntimeShader>(SHADOW_CACHE_CAPACITY, 0.75f, true)

        private class ShadowLayerEntry(
            val node: RenderNode,
            val left: Int,
            val top: Int,
        )

        private val sharedOuterShadowLayerCache = LinkedHashMap<ShadowCacheKey, ShadowLayerEntry>(SHADOW_CACHE_CAPACITY, 0.75f, true)

        private fun isUiThread(): Boolean = try {
            val main = Looper.getMainLooper()
            main != null && Looper.myLooper() === main
        } catch (_: Throwable) {
            false
        }

        private fun surfaceEffectKey(
            descriptor: GlassSurfaceDescriptor,
            originX: Float,
            originY: Float,
        ): SurfaceEffectKey {
            val m = descriptor.material
            val hlKind: Int
            val hlColor: Int
            val hlAngle: Float
            val hlFalloff: Float
            when (val hl = m.highlightStyle) {
                is GlassHighlight.Default -> {
                    hlKind = 0; hlColor = hl.color; hlAngle = hl.angleDegrees; hlFalloff = hl.falloff
                }
                is GlassHighlight.Ambient -> {
                    hlKind = 1; hlColor = Color.WHITE; hlAngle = hl.angleDegrees; hlFalloff = hl.falloff
                }
                is GlassHighlight.Plain -> {
                    hlKind = 2; hlColor = hl.color; hlAngle = 0f; hlFalloff = 1f
                }
            }
            val inner = m.innerShadow
            val innerAlpha = if (inner.radiusPx > 0.0005f) inner.alpha else 0f
            return SurfaceEffectKey(
                widthBits = descriptor.widthPx.toBits(),
                heightBits = descriptor.heightPx.toBits(),
                radiusDpBits = descriptor.cornerRadiusDp.toBits(),
                densityBits = descriptor.density.toBits(),
                originXBits = originX.toBits(),
                originYBits = originY.toBits(),
                contentScaleXBits = descriptor.contentScaleX.toBits(),
                contentScaleYBits = descriptor.contentScaleY.toBits(),
                contentOffsetXBits = descriptor.contentOffsetXPx.toBits(),
                contentOffsetYBits = descriptor.contentOffsetYPx.toBits(),
                refrHeightBits = m.refractionHeightPx.toBits(),
                refrAmountBits = m.refractionAmountPx.toBits(),
                depthEffect = m.depthEffect,
                chromaticAberration = m.chromaticAberration,
                brightnessBits = m.brightness.toBits(),
                contrastBits = m.contrast.toBits(),
                saturationBits = m.saturation.toBits(),
                tint = m.tint,
                surfaceColor = m.surfaceColor,
                highlightKind = hlKind,
                highlightColor = hlColor,
                highlightAngleBits = hlAngle.toBits(),
                highlightFalloffBits = hlFalloff.toBits(),
                highlightWidthBits = m.highlightWidthPx.toBits(),
                highlightAlphaBits = m.highlightAlpha.toBits(),
                innerAlphaBits = innerAlpha.toBits(),
                innerRadiusBits = inner.radiusPx.toBits(),
                innerOffsetYBits = inner.offsetYPx.toBits(),
                backdropAlreadyBlurred = descriptor.backdropAlreadyBlurred,
            )
        }

        private fun putSharedEffect(key: SurfaceEffectKey, effect: RenderEffect) {
            sharedEffectCache[key] = effect
            if (sharedEffectCache.size > EFFECT_CACHE_CAPACITY) {
                val eldest = sharedEffectCache.entries.iterator().next()
                sharedEffectCache.remove(eldest.key)
            }
        }

        private fun putSharedOuterShadow(key: ShadowCacheKey, shader: RuntimeShader) {
            sharedOuterShadowCache[key] = shader
            if (sharedOuterShadowCache.size > SHADOW_CACHE_CAPACITY) {
                val eldest = sharedOuterShadowCache.entries.iterator().next()
                sharedOuterShadowCache.remove(eldest.key)
            }
        }

        private fun putSharedOuterShadowLayer(key: ShadowCacheKey, entry: ShadowLayerEntry) {
            sharedOuterShadowLayerCache[key] = entry
            if (sharedOuterShadowLayerCache.size > SHADOW_CACHE_CAPACITY) {
                val eldest = sharedOuterShadowLayerCache.entries.iterator().next()
                sharedOuterShadowLayerCache.remove(eldest.key)
            }
        }
    }
}
