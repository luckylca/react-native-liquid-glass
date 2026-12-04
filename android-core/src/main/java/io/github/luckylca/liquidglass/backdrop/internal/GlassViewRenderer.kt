package io.github.luckylca.liquidglass.backdrop.internal

import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Looper
import androidx.annotation.RequiresApi
import io.github.luckylca.liquidglass.core.GlassUniforms
import io.github.luckylca.liquidglass.core.GlassOpticsModel
import io.github.luckylca.liquidglass.core.GlassOpticalInsets
import io.github.luckylca.liquidglass.core.SdfScaleLensConfig
import io.github.luckylca.liquidglass.core.shader.HeightFieldGlassShader
import io.github.luckylca.liquidglass.core.shader.SdfScaleLensShader
import io.github.luckylca.liquidglass.core.geometry.G2RoundedRectangle
import io.github.luckylca.liquidglass.core.geometry.ReferenceG2MaskTexture
import io.github.luckylca.liquidglass.core.shader.ReferenceParityGlassShader
import io.github.luckylca.liquidglass.core.shader.ReferenceGaussianDiscBackdropBlur
import io.github.luckylca.liquidglass.telemetry.LiquidGlassPerfTelemetry
import io.github.luckylca.liquidglass.rendering.RetainedBackdropLayer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal const val MIN_BLUR_RADIUS_PX = 0.05f
internal const val SATURATION_EPSILON = 0.01f

/** Everything the renderer needs for one frame, resolved to pixels. */

/**
 * Per-view drawing engine for the View system, mirroring the Compose
 * `GlassPainter` tier behavior with [RenderNode]/[RenderEffect] primitives and
 * the shared AGSL program from `liquidglass-core`.
 */
internal class GlassViewRenderer {

    internal val backdropLayer = RetainedBackdropLayer("LiquidGlass")
    internal var runtimeShader: RuntimeShader? = null
    internal var sdfScaleLensShader: RuntimeShader? = null
    internal var referenceParityShader: RuntimeShader? = null
    internal var referenceBackdropBlur: ReferenceGaussianDiscBackdropBlur? = null
    internal var referenceSystemBlurEffect: RenderEffect? = null
    internal var referenceBackdropBlurRadius = Float.NaN
    internal var referenceBackdropBlurWidth = Float.NaN
    internal var referenceBackdropBlurHeight = Float.NaN
    internal var referenceHighlightShader: RuntimeShader? = null
    internal var referencePressGlowShader: RuntimeShader? = null
    internal var referenceInteractiveOverlayShader: RuntimeShader? = null
    internal var referenceParityEffect: RenderEffect? = null
    internal var referenceParitySignature: Int = 0
    internal var hasReferenceParitySignature: Boolean = false
    internal var directParityShader: RuntimeShader? = null
    internal val directParityPaint = Paint()
    internal var appliedDirectParitySceneShader: BitmapShader? = null
    internal var lastDirectParitySignature: Int = 0
    internal var hasDirectParitySignature: Boolean = false
    internal var lastDirectParityOriginX: Float = Float.NaN
    internal var lastDirectParityOriginY: Float = Float.NaN
    internal var referenceOuterShadowShader: RuntimeShader? = null
    internal var referenceInnerShadowShader: RuntimeShader? = null
    // One immutable geometry per light-pass shader: all five reference light
    // shaders are view-local. Avoid resending 14 AGSL uniforms to GPU on every
    // scroll frame when the shape is stationary (but backdrop content moves).
    internal val cachedLightGeometry = java.util.IdentityHashMap<RuntimeShader, FloatArray>()
    internal val cachedLightMaskText = java.util.IdentityHashMap<RuntimeShader, String>()
    internal val clipPath = Path()
    internal val scrimPaint = Paint()
    internal val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    internal val parityHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val rectF = RectF()
    internal val packedShapes = FloatArray(GlassUniforms.MAX_SHAPES * GlassUniforms.SHAPE_FLOATS).apply {
        for (i in 0 until GlassUniforms.MAX_SHAPES) {
            val base = i * GlassUniforms.SHAPE_FLOATS
            this[base] = GlassUniforms.SENTINEL_CENTER
            this[base + 1] = GlassUniforms.SENTINEL_CENTER
            this[base + 2] = 1f
            this[base + 3] = 1f
        }
    }
    internal val packedRadii = FloatArray(GlassUniforms.MAX_SHAPES)
    internal var shaderEffect: RenderEffect? = null
    internal var sdfScaleLensEffect: RenderEffect? = null
    internal var cachedPrepEffect: RenderEffect? = null
    internal var cachedPrepBlur = Float.NaN
    internal var cachedPrepSaturation = Float.NaN
    internal var cachedPrepValid = false
    internal var cachedChainEffect: RenderEffect? = null
    internal var cachedChainPrep: RenderEffect? = null
    internal var cachedChainRuntimeEffect: RenderEffect? = null
    internal var appliedRenderEffect: RenderEffect? = null
    internal var cachedLightAngle = Float.NaN
    internal var cachedLightDirX = 0f
    internal var cachedLightDirY = 0f
    internal var cachedSdfWidth = Float.NaN
    internal var cachedSdfHeight = Float.NaN
    internal var cachedSdfMaxRawDisplacement = 0f
    internal var cachedSdfMaxSampleDisplacementX = 0f
    internal var cachedSdfMaxSampleDisplacementY = 0f
    internal var cachedG2Width = Float.NaN
    internal var cachedG2Height = Float.NaN
    internal var cachedG2Radius = Float.NaN
    internal var cachedG2Points = FloatArray(20)
    internal var referenceG2MaskTexture: ReferenceG2MaskTexture? = null
    internal var cachedShapeWidth = Float.NaN
    internal var cachedShapeHeight = Float.NaN
    internal var cachedShapeRadius = Float.NaN
    internal var cachedShapeModel: GlassOpticsModel? = null

    /** Rebind the cached source/effect after the host window becomes visible again. */
    fun invalidateHostAttachment() {
        appliedRenderEffect = null
        backdropLayer.invalidate()
    }

    fun release() {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            backdropLayer.release()
        }
        runtimeShader = null
        sdfScaleLensShader = null
        referenceParityShader = null
        referenceBackdropBlur = null
        referenceBackdropBlurRadius = Float.NaN
        referenceBackdropBlurWidth = Float.NaN
        referenceBackdropBlurHeight = Float.NaN
        referenceHighlightShader = null
        referencePressGlowShader = null
        referenceInteractiveOverlayShader = null
        referenceParityEffect = null
        referenceParitySignature = 0
        hasReferenceParitySignature = false
        directParityShader = null
        directParityPaint.shader = null
        appliedDirectParitySceneShader = null
        lastDirectParitySignature = 0
        hasDirectParitySignature = false
        lastDirectParityOriginX = Float.NaN
        lastDirectParityOriginY = Float.NaN
        referenceSystemBlurEffect = null
        referenceOuterShadowShader = null
        referenceInnerShadowShader = null
        cachedLightGeometry.clear()
        shaderEffect = null
        sdfScaleLensEffect = null
        cachedPrepEffect = null
        cachedPrepBlur = Float.NaN
        cachedPrepSaturation = Float.NaN
        cachedPrepValid = false
        cachedChainEffect = null
        cachedChainPrep = null
        cachedChainRuntimeEffect = null
        appliedRenderEffect = null
        cachedLightAngle = Float.NaN
        cachedSdfWidth = Float.NaN
        cachedSdfHeight = Float.NaN
        cachedSdfMaxRawDisplacement = 0f
        cachedSdfMaxSampleDisplacementX = 0f
        cachedSdfMaxSampleDisplacementY = 0f
        cachedG2Width = Float.NaN
        cachedG2Height = Float.NaN
        cachedG2Radius = Float.NaN
        referenceG2MaskTexture = null
        cachedShapeWidth = Float.NaN
        cachedShapeHeight = Float.NaN
        cachedShapeRadius = Float.NaN
        cachedShapeModel = null
    }

    /** SHADER (33+) and BLUR (31+) tiers: backdrop slice + RenderEffect. */
    @RequiresApi(31)
    /** Last frame handed to the optical path, for the shared multi-shape pass. */
    internal var lastFrame: GlassFrame? = null
    internal var lastInsets: GlassOpticalInsets? = null

    fun drawEffectGlass(
        canvas: Canvas,
        providerNode: RenderNode,
        frame: GlassFrame,
        useShader: Boolean,
        sceneShader: BitmapShader? = null,
    ) {
        if (useShader &&
            sceneShader != null &&
            android.os.Build.VERSION.SDK_INT >= 33 &&
            frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY &&
            (frame.backdropAlreadyBlurred || frame.blurRadiusPx < 0.5f) &&
            !frame.displacementOnlyDebug &&
            frame.progressiveBlurIntensity <= 0.001f &&
            !frame.referenceToggleUseSolidBackdropColor &&
            frame.shapeMaskText.isNullOrBlank() &&
            drawDirectParity(canvas, sceneShader, frame)
        ) {
            return
        }
        val insets = opticalInsets(frame)
        // Kept for the shared multi-shape pass, which needs the same per-surface
        // values the per-surface renderer sets as uniforms.
        lastFrame = frame
        lastInsets = insets
        val layerWidth = kotlin.math.ceil(frame.widthPx + insets.left + insets.right).toInt()
        val layerHeight = kotlin.math.ceil(frame.heightPx + insets.top + insets.bottom).toInt()
        if (layerWidth <= 0 || layerHeight <= 0) return

        val translateX = insets.left - frame.relativeX
        val translateY = insets.top - frame.relativeY
        val node = backdropLayer.update(providerNode, layerWidth, layerHeight, translateX, translateY)
        val effect = if (useShader && android.os.Build.VERSION.SDK_INT >= 33) {
            buildShaderEffect(frame, insets)
        } else {
            buildBackdropPrepEffect(frame.blurRadiusPx, frame.saturation)
        }
        if (appliedRenderEffect !== effect) {
            node.setRenderEffect(effect)
            appliedRenderEffect = effect
        }

        if (useShader && frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY && frame.outerShadowAlpha > 0f) {
            drawReferenceOuterShadow(canvas, frame, insets, layerWidth, layerHeight)
        }

        canvas.save()
        if (!useShader) {
            canvas.clipPath(shapePath(frame))
        }
        canvas.translate(-insets.left, -insets.top)
        canvas.drawRenderNode(node)
        canvas.restore()

        if (useShader && frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY) {
            drawReferencePostPasses(canvas, frame, insets, layerWidth, layerHeight)
        }

        if (!useShader) {
            if (Color.alpha(frame.tintColor) > 0) {
                drawFill(canvas, frame, frame.tintColor)
            }
            drawRim(canvas, frame)
        }
    }

    /** API 29–30: real backdrop, clipped, with a scrim — no RenderEffect. */
    @RequiresApi(29)
    fun drawBackdropScrim(
        canvas: Canvas,
        providerNode: RenderNode,
        frame: GlassFrame,
        scrimColor: Int,
    ) {
        canvas.save()
        canvas.clipPath(shapePath(frame))
        canvas.translate(-frame.relativeX, -frame.relativeY)
        canvas.drawRenderNode(providerNode)
        canvas.restore()
        drawFill(canvas, frame, scrimColor)
        drawRim(canvas, frame)
    }

    /** Last resort everywhere: translucent scrim + rim, no backdrop sample. */
    fun drawPlainScrim(canvas: Canvas, frame: GlassFrame, scrimColor: Int) {
        drawFill(canvas, frame, scrimColor)
        drawRim(canvas, frame)
    }

    @RequiresApi(33)
    internal fun buildShaderEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect {
        if (frame.opticsModel == GlassOpticsModel.SDF_SCALE_LENS) {
            return buildSdfScaleLensEffect(frame, insets)
        }
        if (frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY) {
            return buildReferenceParityEffect(frame, insets)
        }
        val shader = runtimeShader
            ?: RuntimeShader(HeightFieldGlassShader.SOURCE).also {
                runtimeShader = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        val halfWidth = frame.widthPx / 2f
        val halfHeight = frame.heightPx / 2f
        packedShapes[0] = halfWidth + insets.left
        packedShapes[1] = halfHeight + insets.top
        packedShapes[2] = halfWidth
        packedShapes[3] = halfHeight
        packedRadii[0] = min(frame.cornerRadiusPx, max(min(halfWidth, halfHeight), 0f))
        if (cachedLightAngle != frame.lightAngleDegrees) {
            val angleRadians = Math.toRadians(frame.lightAngleDegrees.toDouble())
            cachedLightDirX = cos(angleRadians).toFloat()
            cachedLightDirY = sin(angleRadians).toFloat()
            cachedLightAngle = frame.lightAngleDegrees
        }
        with(shader) {
            setFloatUniform(GlassUniforms.SHAPES, packedShapes)
            setFloatUniform(GlassUniforms.SHAPE_RADII, packedRadii)
            setFloatUniform(GlassUniforms.MERGE_SMOOTHING, 0f)
            setFloatUniform(GlassUniforms.REFRACTION_HEIGHT, frame.refractionHeightPx)
            setFloatUniform(GlassUniforms.REFRACTION_AMOUNT, frame.refractionAmountPx)
            setFloatUniform(GlassUniforms.BODY_REFRACTION_AMOUNT, frame.bodyRefractionAmountPx)
            setFloatUniform(GlassUniforms.INTERACTION_PROGRESS, frame.interactionProgress)
            setFloatUniform(GlassUniforms.CHROMATIC_ABERRATION, frame.chromaticAberration)
            setFloatUniform(
                GlassUniforms.TINT,
                Color.red(frame.tintColor) / 255f,
                Color.green(frame.tintColor) / 255f,
                Color.blue(frame.tintColor) / 255f,
                Color.alpha(frame.tintColor) / 255f,
            )
            setFloatUniform(GlassUniforms.TINT_ALPHA, frame.tintAlpha)
            setFloatUniform(GlassUniforms.NOISE_ALPHA, frame.noiseAlpha)
            setFloatUniform(
                GlassUniforms.LIGHT_DIRECTION,
                cachedLightDirX,
                cachedLightDirY,
            )
            setFloatUniform(GlassUniforms.HIGHLIGHT_ALPHA, frame.highlightAlpha)
            setFloatUniform(GlassUniforms.SPECULAR_STRENGTH, frame.specularStrength)
            setFloatUniform(GlassUniforms.FRESNEL_STRENGTH, frame.fresnelStrength)
            setFloatUniform(GlassUniforms.INNER_SHADOW_STRENGTH, frame.innerShadowStrength)
            setFloatUniform(GlassUniforms.HIGHLIGHT_WIDTH, frame.highlightWidthPx)
            setFloatUniform(GlassUniforms.PRESS_AMOUNT, max(frame.pressAmount, 0f))
            setFloatUniform(GlassUniforms.MOTION, frame.motionX, frame.motionY)
            setFloatUniform(GlassUniforms.DISPLACEMENT_ONLY, if (frame.displacementOnlyDebug) 1f else 0f)
            setFloatUniform(
                GlassUniforms.PRESS_POINT,
                frame.pressX + insets.left,
                frame.pressY + insets.top,
            )
        }
        val runtimeEffect = shaderEffect
            ?: RenderEffect.createRuntimeShaderEffect(shader, GlassUniforms.CONTENT).also {
                shaderEffect = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        val prep = if (frame.displacementOnlyDebug) {
            null
        } else {
            buildBackdropPrepEffect(frame.blurRadiusPx, frame.saturation)
        } ?: return runtimeEffect
        if (cachedChainEffect == null || cachedChainRuntimeEffect !== runtimeEffect || cachedChainPrep !== prep) {
            cachedChainRuntimeEffect = runtimeEffect
            cachedChainPrep = prep
            cachedChainEffect = RenderEffect.createChainEffect(runtimeEffect, prep).also {
                LiquidGlassPerfTelemetry.effectBuild()
            }
        }
        return cachedChainEffect!!
    }

    /**
     * Highlight and shadow outputs depend only on local shape coordinates and
     * uniforms. They do not sample the backdrop, so replaying the Provider's
     * complete RenderNode through a RuntimeShader RenderEffect is unnecessary.
     */

    @RequiresApi(33)
    internal fun buildSdfScaleLensEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect {
        val shader = sdfScaleLensShader
            ?: RuntimeShader(SdfScaleLensShader.SOURCE).also {
                sdfScaleLensShader = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        ensureSdfDisplacementBounds(frame)
        with(shader) {
            setFloatUniform(SdfScaleLensShader.GLASS_ORIGIN, insets.left, insets.top)
            setFloatUniform(SdfScaleLensShader.GLASS_SIZE, frame.widthPx, frame.heightPx)
            setFloatUniform(SdfScaleLensShader.GLASS_RADIUS, frame.cornerRadiusPx)
            setFloatUniform(SdfScaleLensShader.MAX_RAW_DISPLACEMENT, cachedSdfMaxRawDisplacement)
            setFloatUniform(SdfScaleLensShader.CONTRAST, frame.sdfScaleLens.contrast)
            setFloatUniform(SdfScaleLensShader.BRIGHTNESS, frame.sdfScaleLens.brightness)
            setFloatUniform(SdfScaleLensShader.SATURATION, frame.sdfScaleLens.saturation)
            setFloatUniform(SdfScaleLensShader.OUTER_SHADOW_ALPHA, frame.sdfScaleLens.outerShadowAlpha)
            setFloatUniform(
                SdfScaleLensShader.OUTER_SHADOW_BLUR,
                frame.sdfScaleLens.outerShadowBlurRadiusDp * frame.densityScale,
            )
            setFloatUniform(
                SdfScaleLensShader.OUTER_SHADOW_OFFSET_Y,
                frame.sdfScaleLens.outerShadowOffsetYDp * frame.densityScale,
            )
            setFloatUniform(SdfScaleLensShader.INNER_SHADOW_ALPHA, frame.sdfScaleLens.innerShadowAlpha)
            setFloatUniform(
                SdfScaleLensShader.INNER_SHADOW_EXTENT,
                frame.sdfScaleLens.innerShadowExtentDp * frame.densityScale,
            )
            setFloatUniform(
                SdfScaleLensShader.DISPLACEMENT_MAP_DEBUG,
                if (frame.sdfDisplacementMapDebug) 1f else 0f,
            )
            setFloatUniform(
                SdfScaleLensShader.DISPLACEMENT_ONLY_DEBUG,
                if (frame.displacementOnlyDebug) 1f else 0f,
            )
        }
        val runtimeEffect = sdfScaleLensEffect
            ?: RenderEffect.createRuntimeShaderEffect(shader, GlassUniforms.CONTENT).also {
                sdfScaleLensEffect = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        val prep = if (frame.displacementOnlyDebug || frame.sdfDisplacementMapDebug) {
            null
        } else {
            buildBackdropPrepEffect(frame.blurRadiusPx, 1f)
        } ?: return runtimeEffect
        if (cachedChainEffect == null || cachedChainRuntimeEffect !== runtimeEffect || cachedChainPrep !== prep) {
            cachedChainRuntimeEffect = runtimeEffect
            cachedChainPrep = prep
            cachedChainEffect = RenderEffect.createChainEffect(runtimeEffect, prep).also {
                LiquidGlassPerfTelemetry.effectBuild()
            }
        }
        return cachedChainEffect!!
    }

    @RequiresApi(31)
    internal fun buildBackdropPrepEffect(blurRadiusPx: Float, saturation: Float): RenderEffect? {
        if (cachedPrepValid && cachedPrepBlur == blurRadiusPx && cachedPrepSaturation == saturation) {
            return cachedPrepEffect
        }
        val blur = if (blurRadiusPx > MIN_BLUR_RADIUS_PX) {
            RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP).also {
                LiquidGlassPerfTelemetry.effectBuild()
            }
        } else {
            null
        }
        val effect = if (abs(saturation - 1f) < SATURATION_EPSILON) {
            blur
        } else {
            val filter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) })
            if (blur != null) {
                RenderEffect.createColorFilterEffect(filter, blur).also { LiquidGlassPerfTelemetry.effectBuild() }
            } else {
                RenderEffect.createColorFilterEffect(filter).also { LiquidGlassPerfTelemetry.effectBuild() }
            }
        }
        cachedPrepBlur = blurRadiusPx
        cachedPrepSaturation = saturation
        cachedPrepEffect = effect
        cachedPrepValid = true
        return effect
    }

    internal fun opticalInsets(frame: GlassFrame): GlassOpticalInsets {
        if (frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY) {
            // The native RuntimeShader chain samples an expanded backdrop
            // RenderNode. Do not contract these margins without a proven
            // region-alignment invariant: fixed-input device captures showed
            // a roughly 0.8/255 change throughout the interior when the
            // independent extents were replaced by max(...).
            if (frame.backdropAlreadyBlurred &&
                !frame.referenceToggleBackdropEnabled &&
                frame.referenceInteractionProfile != 1
            ) {
                val strokeHalf = max(kotlin.math.ceil(frame.highlightWidthPx), 0.5f)
                val highlightSigma = max(frame.highlightWidthPx * 0.5f, 0.35f)
                val highlightMargin = if (frame.highlightAlpha > 0.001f) {
                    strokeHalf + 4f * highlightSigma
                } else {
                    0f
                }
                val basePad = max(highlightMargin + 2f, 4f)
                val amt = frame.refractionAmountPx
                if (amt < 0f && frame.widthPx > 0f && frame.heightPx > 0f) {
                    val maxScale = max(max(frame.layerScaleX, frame.layerScaleY), 1f)
                    val dispersionFactor = if (frame.dispersion > 0.5f) 2f else 1f
                    val maxDisp = (-amt) * 1.3f * dispersionFactor * maxScale
                    val refrH = frame.refractionHeightPx.coerceAtLeast(0f)
                    val overshootX = max(0f, maxDisp + min(refrH, frame.widthPx * 0.5f) - frame.widthPx)
                    val overshootY = max(0f, maxDisp + min(refrH, frame.heightPx * 0.5f) - frame.heightPx)
                    val marginX = basePad + overshootX
                    val marginY = basePad + overshootY
                    return GlassOpticalInsets(
                        left = marginX + max(-frame.contentOffsetXPx, 0f),
                        top = marginY + max(-frame.contentOffsetYPx, 0f),
                        right = marginX + max(frame.contentOffsetXPx, 0f),
                        bottom = marginY + max(frame.contentOffsetYPx, 0f),
                    )
                }
                val margin = basePad + abs(amt)
                return GlassOpticalInsets(
                    left = margin + max(-frame.contentOffsetXPx, 0f),
                    top = margin + max(-frame.contentOffsetYPx, 0f),
                    right = margin + max(frame.contentOffsetXPx, 0f),
                    bottom = margin + max(frame.contentOffsetYPx, 0f),
                )
            }
            val blurExtent = frame.blurRadiusPx * 3f
            val refractExtent = abs(frame.refractionAmountPx)
            val strokeExtent = frame.highlightWidthPx + 2f
            // The outer shadow is a procedural light pass: it never reads the
            // backdrop, and it is clipped to its own footprint where it is drawn.
            // Carrying its radius into this margin only enlarged the layer the
            // optical shader has to evaluate — on the fixture that was 70% of a
            // 328px margin, i.e. ~3x the shader work for no sampled pixel.
            val margin = blurExtent + refractExtent + strokeExtent
            // Keep the validated optical margins unchanged. A reference effect
            // that deliberately samples away from its glass body needs extra
            // source pixels on that side of the layer so the child shader is
            // not evaluated against a clipped consumer crop.
            return GlassOpticalInsets(
                left = margin + max(-frame.contentOffsetXPx, 0f),
                top = margin + max(-frame.contentOffsetYPx, 0f),
                right = margin + max(frame.contentOffsetXPx, 0f),
                bottom = margin + max(frame.contentOffsetYPx, 0f),
            )
        }
        if (frame.opticsModel != GlassOpticsModel.SDF_SCALE_LENS) {
            val margin = frame.blurRadiusPx * 2f + abs(frame.refractionAmountPx) +
                abs(frame.bodyRefractionAmountPx) + 4f
            return GlassOpticalInsets(margin, margin, margin, margin)
        }
        ensureSdfDisplacementBounds(frame)
        val shadowExtent = frame.sdfScaleLens.outerShadowBlurRadiusDp * frame.densityScale * 3f
        val shadowOffset = frame.sdfScaleLens.outerShadowOffsetYDp * frame.densityScale
        val prepBlurExtent = frame.blurRadiusPx * 3f
        val safety = 1f
        return GlassOpticalInsets(
            left = cachedSdfMaxSampleDisplacementX + shadowExtent + prepBlurExtent + safety,
            top = cachedSdfMaxSampleDisplacementY + max(shadowExtent - shadowOffset, 0f) + prepBlurExtent + safety,
            right = cachedSdfMaxSampleDisplacementX + shadowExtent + prepBlurExtent + safety,
            bottom = cachedSdfMaxSampleDisplacementY + shadowExtent + shadowOffset + prepBlurExtent + safety,
        )
    }

    internal fun ensureSdfDisplacementBounds(frame: GlassFrame) {
        if (cachedSdfWidth == frame.widthPx && cachedSdfHeight == frame.heightPx) return
        cachedSdfWidth = frame.widthPx
        cachedSdfHeight = frame.heightPx
        cachedSdfMaxRawDisplacement = SdfScaleLensShader.maxRawDisplacementPx(frame.widthPx, frame.heightPx)
        val (maxX, maxY) = SdfScaleLensShader.maxSampleDisplacementAxesPx(frame.widthPx, frame.heightPx)
        cachedSdfMaxSampleDisplacementX = maxX
        cachedSdfMaxSampleDisplacementY = maxY
    }

    internal fun shapePath(frame: GlassFrame): Path {
        if (cachedShapeWidth != frame.widthPx || cachedShapeHeight != frame.heightPx || cachedShapeRadius != frame.cornerRadiusPx || cachedShapeModel != frame.opticsModel) {
            if (frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY) {
                clipPath.set(G2RoundedRectangle.path(frame.widthPx, frame.heightPx, frame.cornerRadiusPx))
            } else {
                clipPath.rewind()
                rectF.set(0f, 0f, frame.widthPx, frame.heightPx)
                clipPath.addRoundRect(rectF, frame.cornerRadiusPx, frame.cornerRadiusPx, Path.Direction.CW)
            }
            cachedShapeWidth = frame.widthPx
            cachedShapeHeight = frame.heightPx
            cachedShapeRadius = frame.cornerRadiusPx
            cachedShapeModel = frame.opticsModel
        }
        return clipPath
    }

    internal fun drawFill(canvas: Canvas, frame: GlassFrame, color: Int) {
        scrimPaint.shader = null
        scrimPaint.color = color
        canvas.drawPath(shapePath(frame), scrimPaint)
    }

    internal fun drawRim(canvas: Canvas, frame: GlassFrame) {
        if (frame.highlightAlpha <= 0f || frame.highlightWidthPx <= 0f) return
        val angleRadians = Math.toRadians(frame.lightAngleDegrees.toDouble())
        val dirX = cos(angleRadians).toFloat()
        val dirY = sin(angleRadians).toFloat()
        val cx = frame.widthPx / 2f
        val cy = frame.heightPx / 2f
        val reach = max(frame.widthPx, frame.heightPx) / 2f
        val alpha = (frame.highlightAlpha * 255).toInt().coerceIn(0, 255)
        rimPaint.strokeWidth = frame.highlightWidthPx
        rimPaint.shader = LinearGradient(
            cx + dirX * reach, cy + dirY * reach,
            cx - dirX * reach, cy - dirY * reach,
            intArrayOf(
                Color.argb(alpha, 255, 255, 255),
                Color.argb((alpha * 0.08f).toInt(), 255, 255, 255),
                Color.argb((alpha * 0.55f).toInt(), 255, 255, 255),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(shapePath(frame), rimPaint)
    }

    internal companion object {
        internal const val PARITY_EFFECT_CACHE_CAPACITY = 96
        internal const val LIGHT_SHADER_CACHE_CAPACITY = 64
        internal val ZERO_INSETS = GlassOpticalInsets(0f, 0f, 0f, 0f)

        internal data class ParityEffectKey(
            val insetLeftBits: Int,
            val insetTopBits: Int,
            val widthBits: Int,
            val heightBits: Int,
            val radiusBits: Int,
            val refrHeightBits: Int,
            val refrAmountBits: Int,
            val depthEffect: Boolean,
            val contentScaleXBits: Int,
            val contentScaleYBits: Int,
            val contentOffsetXBits: Int,
            val contentOffsetYBits: Int,
            val layerScaleXBits: Int,
            val layerScaleYBits: Int,
            val layerTransXBits: Int,
            val layerTransYBits: Int,
            val interactionProfile: Int,
            val dispersionBits: Int,
            val saturationBits: Int,
            val brightnessBits: Int,
            val contrastBits: Int,
            val lightAngleBits: Int,
            val highlightAlphaBits: Int,
            val highlightWidthBits: Int,
            val progressiveBlurBits: Int,
            val tintColor: Int,
            val tintAlphaBits: Int,
            val surfaceColor: Int,
        )

        internal data class OuterShadowKey(
            val insetLeftBits: Int,
            val insetTopBits: Int,
            val widthBits: Int,
            val heightBits: Int,
            val radiusBits: Int,
            val alphaBits: Int,
            val shadowRadiusBits: Int,
            val offsetYBits: Int,
        )

        internal data class InnerShadowKey(
            val insetLeftBits: Int,
            val insetTopBits: Int,
            val widthBits: Int,
            val heightBits: Int,
            val radiusBits: Int,
            val strengthBits: Int,
            val shadowRadiusBits: Int,
            val offsetYBits: Int,
        )

        internal data class HighlightKey(
            val insetLeftBits: Int,
            val insetTopBits: Int,
            val widthBits: Int,
            val heightBits: Int,
            val radiusBits: Int,
            val alphaBits: Int,
            val widthStrokeBits: Int,
            val angleBits: Int,
            val style: Int,
            val falloffBits: Int,
            val color: Int,
        )

        internal var sharedTemplateParityShader: RuntimeShader? = null
        internal val sharedParityEffectCache = LinkedHashMap<ParityEffectKey, RenderEffect>(PARITY_EFFECT_CACHE_CAPACITY, 0.75f, true)
        internal val sharedOuterShadowCache = LinkedHashMap<OuterShadowKey, RuntimeShader>(LIGHT_SHADER_CACHE_CAPACITY, 0.75f, true)
        internal val sharedInnerShadowCache = LinkedHashMap<InnerShadowKey, RuntimeShader>(LIGHT_SHADER_CACHE_CAPACITY, 0.75f, true)
        internal val sharedHighlightCache = LinkedHashMap<HighlightKey, RuntimeShader>(LIGHT_SHADER_CACHE_CAPACITY, 0.75f, true)

        internal fun isUiThread(): Boolean = try {
            val main = Looper.getMainLooper()
            main != null && Looper.myLooper() === main
        } catch (_: Throwable) {
            false
        }

        internal fun parityEffectKey(frame: GlassFrame, insets: GlassOpticalInsets): ParityEffectKey =
            ParityEffectKey(
                insetLeftBits = insets.left.toBits(),
                insetTopBits = insets.top.toBits(),
                widthBits = frame.widthPx.toBits(),
                heightBits = frame.heightPx.toBits(),
                radiusBits = frame.cornerRadiusPx.toBits(),
                refrHeightBits = frame.refractionHeightPx.toBits(),
                refrAmountBits = frame.refractionAmountPx.toBits(),
                depthEffect = frame.referenceDepthEffect,
                contentScaleXBits = frame.contentScaleX.toBits(),
                contentScaleYBits = frame.contentScaleY.toBits(),
                contentOffsetXBits = frame.contentOffsetXPx.toBits(),
                contentOffsetYBits = frame.contentOffsetYPx.toBits(),
                layerScaleXBits = frame.layerScaleX.toBits(),
                layerScaleYBits = frame.layerScaleY.toBits(),
                layerTransXBits = frame.layerTranslationXPx.toBits(),
                layerTransYBits = frame.layerTranslationYPx.toBits(),
                interactionProfile = frame.referenceInteractionProfile,
                dispersionBits = frame.dispersion.toBits(),
                saturationBits = frame.saturation.toBits(),
                brightnessBits = frame.brightness.toBits(),
                contrastBits = frame.contrast.toBits(),
                lightAngleBits = frame.lightAngleDegrees.toBits(),
                highlightAlphaBits = frame.highlightAlpha.toBits(),
                highlightWidthBits = frame.highlightWidthPx.toBits(),
                progressiveBlurBits = frame.progressiveBlurIntensity.toBits(),
                tintColor = frame.tintColor,
                tintAlphaBits = frame.tintAlpha.toBits(),
                surfaceColor = frame.surfaceColor,
            )

        internal fun putSharedParityEffect(key: ParityEffectKey, effect: RenderEffect) {
            sharedParityEffectCache[key] = effect
            if (sharedParityEffectCache.size > PARITY_EFFECT_CACHE_CAPACITY) {
                val eldest = sharedParityEffectCache.entries.iterator().next()
                sharedParityEffectCache.remove(eldest.key)
            }
        }

        internal fun <K> putSharedLightShader(cache: LinkedHashMap<K, RuntimeShader>, key: K, shader: RuntimeShader) {
            cache[key] = shader
            if (cache.size > LIGHT_SHADER_CACHE_CAPACITY) {
                val eldest = cache.entries.iterator().next()
                cache.remove(eldest.key)
            }
        }
    }
}
