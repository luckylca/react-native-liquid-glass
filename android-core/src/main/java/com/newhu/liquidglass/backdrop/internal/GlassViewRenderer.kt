package com.newhu.liquidglass.backdrop.internal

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
import com.newhu.liquidglass.core.GlassUniforms
import com.newhu.liquidglass.core.GlassOpticsModel
import com.newhu.liquidglass.core.GlassOpticalInsets
import com.newhu.liquidglass.core.SdfScaleLensConfig
import com.newhu.liquidglass.core.shader.HeightFieldGlassShader
import com.newhu.liquidglass.core.shader.SdfScaleLensShader
import com.newhu.liquidglass.core.geometry.G2RoundedRectangle
import com.newhu.liquidglass.core.geometry.ReferenceG2MaskTexture
import com.newhu.liquidglass.core.shader.ReferenceParityGlassShader
import com.newhu.liquidglass.core.shader.ReferenceGaussianDiscBackdropBlur
import com.newhu.liquidglass.telemetry.LiquidGlassPerfTelemetry
import com.newhu.liquidglass.rendering.RetainedBackdropLayer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val MIN_BLUR_RADIUS_PX = 0.05f
private const val SATURATION_EPSILON = 0.01f

/** Everything the renderer needs for one frame, resolved to pixels. */
internal class GlassFrame(
    var widthPx: Float = 0f,
    var heightPx: Float = 0f,
    var cornerRadiusPx: Float = 0f,
    var shapeMaskText: String? = null,
    var shapeMaskFontSizePx: Float = 0f,
    var shapeMaskFontWeight: Int = 700,
    var progressiveBlurIntensity: Float = 0f,
    var opticsModel: GlassOpticsModel = GlassOpticsModel.HEIGHT_FIELD,
    var sdfScaleLens: SdfScaleLensConfig = SdfScaleLensConfig(),
    var dispersion: Float = 0f,
    var referenceHighlightAmbient: Boolean = false,
    var densityScale: Float = 1f,
    var blurRadiusPx: Float = 0f,
    var backdropAlreadyBlurred: Boolean = false,
    var refractionHeightPx: Float = 0f,
    var refractionAmountPx: Float = 0f,
    var referenceDepthEffect: Boolean = false,
    var bodyRefractionAmountPx: Float = 0f,
    var contentScaleX: Float = 1f,
    var contentScaleY: Float = 1f,
    var contentOffsetXPx: Float = 0f,
    var contentOffsetYPx: Float = 0f,
    /** View-layer scale applied after the backdrop shader, matching Compose graphicsLayer. */
    var layerScaleX: Float = 1f,
    var layerScaleY: Float = 1f,
    var layerTranslationXPx: Float = 0f,
    var layerTranslationYPx: Float = 0f,
    var interactionProgress: Float = 0f,
    var saturation: Float = 1f,
    var brightness: Float = 0f,
    var contrast: Float = 1f,
    var tintColor: Int = Color.TRANSPARENT,
    var tintAlpha: Float = 1f,
    var surfaceColor: Int = Color.TRANSPARENT,
    var referenceHighlightStyle: Int = 0,
    var referenceHighlightFalloff: Float = 1f,
    var referenceHighlightColor: Int = Color.WHITE,
    var referenceInteractionProfile: Int = 0,
    var referenceToggleFraction: Float = 0f,
    var referenceToggleTrackColorOff: Int = Color.TRANSPARENT,
    var referenceToggleTrackColorOn: Int = Color.TRANSPARENT,
    var referenceToggleTrackWidthPx: Float = 0f,
    var referenceToggleTrackHeightPx: Float = 0f,
    var referenceToggleUseSolidBackdropColor: Boolean = false,
    var referenceToggleSolidBackdropColor: Int = Color.TRANSPARENT,
    var referenceToggleBackdropEnabled: Boolean = false,
    var referenceOverlayColor: Int = Color.TRANSPARENT,
    var referenceOverlayAlpha: Float = 0f,
    var referenceOverlayBlackAlpha: Float = 0f,
    var chromaticAberration: Float = 0f,
    var noiseAlpha: Float = 0f,
    var highlightAlpha: Float = 0f,
    var specularStrength: Float = 1f,
    var fresnelStrength: Float = 0.85f,
    var innerShadowStrength: Float = 0.18f,
    var outerShadowAlpha: Float = 0f,
    var outerShadowRadiusPx: Float = 0f,
    var outerShadowOffsetYPx: Float = 0f,
    var highlightWidthPx: Float = 0f,
    var displacementOnlyDebug: Boolean = false,
    var sdfDisplacementMapDebug: Boolean = false,
    var lightAngleDegrees: Float = 245f,
    var pressAmount: Float = 0f,
    var pressX: Float = 0f,
    var pressY: Float = 0f,
    var relativeX: Float = 0f,
    var relativeY: Float = 0f,
    var motionX: Float = 0f,
    var motionY: Float = 0f,
)

/**
 * Per-view drawing engine for the View system, mirroring the Compose
 * `GlassPainter` tier behavior with [RenderNode]/[RenderEffect] primitives and
 * the shared AGSL program from `liquidglass-core`.
 */
internal class GlassViewRenderer {

    private val backdropLayer = RetainedBackdropLayer("LiquidGlass")
    private var runtimeShader: RuntimeShader? = null
    private var sdfScaleLensShader: RuntimeShader? = null
    private var referenceParityShader: RuntimeShader? = null
    private var referenceBackdropBlur: ReferenceGaussianDiscBackdropBlur? = null
    private var referenceSystemBlurEffect: RenderEffect? = null
    private var referenceBackdropBlurRadius = Float.NaN
    private var referenceBackdropBlurWidth = Float.NaN
    private var referenceBackdropBlurHeight = Float.NaN
    private var referenceHighlightShader: RuntimeShader? = null
    private var referencePressGlowShader: RuntimeShader? = null
    private var referenceInteractiveOverlayShader: RuntimeShader? = null
    private var referenceParityEffect: RenderEffect? = null
    private var referenceParitySignature: Int = 0
    private var hasReferenceParitySignature: Boolean = false
    private var directParityShader: RuntimeShader? = null
    private val directParityPaint = Paint()
    private var appliedDirectParitySceneShader: BitmapShader? = null
    private var lastDirectParitySignature: Int = 0
    private var hasDirectParitySignature: Boolean = false
    private var lastDirectParityOriginX: Float = Float.NaN
    private var lastDirectParityOriginY: Float = Float.NaN
    private var referenceOuterShadowShader: RuntimeShader? = null
    private var referenceInnerShadowShader: RuntimeShader? = null
    // One immutable geometry per light-pass shader: all five reference light
    // shaders are view-local. Avoid resending 14 AGSL uniforms to GPU on every
    // scroll frame when the shape is stationary (but backdrop content moves).
    private val cachedLightGeometry = java.util.IdentityHashMap<RuntimeShader, FloatArray>()
    private val cachedLightMaskText = java.util.IdentityHashMap<RuntimeShader, String>()
    private val clipPath = Path()
    private val scrimPaint = Paint()
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val parityHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rectF = RectF()
    private val packedShapes = FloatArray(GlassUniforms.MAX_SHAPES * GlassUniforms.SHAPE_FLOATS).apply {
        for (i in 0 until GlassUniforms.MAX_SHAPES) {
            val base = i * GlassUniforms.SHAPE_FLOATS
            this[base] = GlassUniforms.SENTINEL_CENTER
            this[base + 1] = GlassUniforms.SENTINEL_CENTER
            this[base + 2] = 1f
            this[base + 3] = 1f
        }
    }
    private val packedRadii = FloatArray(GlassUniforms.MAX_SHAPES)
    private var shaderEffect: RenderEffect? = null
    private var sdfScaleLensEffect: RenderEffect? = null
    private var cachedPrepEffect: RenderEffect? = null
    private var cachedPrepBlur = Float.NaN
    private var cachedPrepSaturation = Float.NaN
    private var cachedPrepValid = false
    private var cachedChainEffect: RenderEffect? = null
    private var cachedChainPrep: RenderEffect? = null
    private var cachedChainRuntimeEffect: RenderEffect? = null
    private var appliedRenderEffect: RenderEffect? = null
    private var cachedLightAngle = Float.NaN
    private var cachedLightDirX = 0f
    private var cachedLightDirY = 0f
    private var cachedSdfWidth = Float.NaN
    private var cachedSdfHeight = Float.NaN
    private var cachedSdfMaxRawDisplacement = 0f
    private var cachedSdfMaxSampleDisplacementX = 0f
    private var cachedSdfMaxSampleDisplacementY = 0f
    private var cachedG2Width = Float.NaN
    private var cachedG2Height = Float.NaN
    private var cachedG2Radius = Float.NaN
    private var cachedG2Points = FloatArray(20)
    private var referenceG2MaskTexture: ReferenceG2MaskTexture? = null
    private var cachedShapeWidth = Float.NaN
    private var cachedShapeHeight = Float.NaN
    private var cachedShapeRadius = Float.NaN
    private var cachedShapeModel: GlassOpticsModel? = null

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

    @RequiresApi(33)
    private fun drawReferencePostPasses(
        canvas: Canvas,
        frame: GlassFrame,
        insets: GlassOpticalInsets,
        layerWidth: Int,
        layerHeight: Int,
    ) {
        if (frame.innerShadowStrength > 0f) {
            drawReferenceInnerShadow(canvas, frame, insets, layerWidth, layerHeight)
        }
        if (frame.referenceInteractionProfile == 0 && frame.pressAmount > 0.001f) {
            drawReferencePressGlow(canvas, frame, insets, layerWidth, layerHeight)
        }
        if (frame.referenceInteractionProfile == 4 && frame.pressAmount > 0.001f) {
            drawReferencePressGlow(canvas, frame, insets, layerWidth, layerHeight)
        }
        if (frame.referenceOverlayAlpha > 0.001f || frame.referenceOverlayBlackAlpha > 0.001f) {
            drawReferenceInteractiveOverlay(canvas, frame, insets, layerWidth, layerHeight)
        }
        if (frame.highlightAlpha > 0f) {
            drawReferenceHighlight(canvas, frame, insets, layerWidth, layerHeight)
        }
    }

    @RequiresApi(33)
    private fun drawDirectParity(
        canvas: Canvas,
        sceneShader: BitmapShader,
        frame: GlassFrame,
    ): Boolean {
        val width = ceil(frame.widthPx).toInt()
        val height = ceil(frame.heightPx).toInt()
        if (width <= 0 || height <= 0) return false
        lastFrame = frame
        val lightInsets = opticalInsets(frame)
        lastInsets = lightInsets
        val lightWidth = ceil(frame.widthPx + lightInsets.left + lightInsets.right).toInt()
        val lightHeight = ceil(frame.heightPx + lightInsets.top + lightInsets.bottom).toInt()
        val zeroInsets = ZERO_INSETS
        updateG2Points(frame)
        if (frame.outerShadowAlpha > 0f) {
            drawReferenceOuterShadow(canvas, frame, lightInsets, lightWidth, lightHeight)
        }
        val shader = directParityShader ?: runCatching {
            RuntimeShader(ReferenceParityGlassShader.SOURCE).also {
                directParityShader = it
                directParityPaint.shader = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        }.getOrElse { return false }

        val sig = computeReferenceParitySignature(frame, zeroInsets)
        if (!hasDirectParitySignature || sig != lastDirectParitySignature) {
            bindReferenceParityUniforms(
                shader = shader,
                frame = frame,
                insets = zeroInsets,
                sceneOriginX = frame.relativeX,
                sceneOriginY = frame.relativeY,
                forceUpload = false,
            )
            lastDirectParitySignature = sig
            hasDirectParitySignature = true
            lastDirectParityOriginX = frame.relativeX
            lastDirectParityOriginY = frame.relativeY
        } else if (frame.relativeX != lastDirectParityOriginX || frame.relativeY != lastDirectParityOriginY) {
            shader.setFloatUniform(ReferenceParityGlassShader.SCENE_ORIGIN, frame.relativeX, frame.relativeY)
            lastDirectParityOriginX = frame.relativeX
            lastDirectParityOriginY = frame.relativeY
        }
        if (appliedDirectParitySceneShader !== sceneShader) {
            shader.setInputBuffer(ReferenceParityGlassShader.CONTENT, sceneShader)
            appliedDirectParitySceneShader = sceneShader
        }
        directParityPaint.shader = shader
        canvas.drawRect(-1f, -1f, frame.widthPx + 1f, frame.heightPx + 1f, directParityPaint)
        drawReferencePostPasses(canvas, frame, lightInsets, lightWidth, lightHeight)
        return true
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
    private fun buildShaderEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect {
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

    @RequiresApi(33)
    private fun buildReferenceParityEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect {
        updateG2Points(frame)
        val signature = computeReferenceParitySignature(frame, insets)
        val existingEffect = referenceParityEffect
        if (hasReferenceParitySignature && signature == referenceParitySignature && existingEffect != null) {
            return existingEffect
        }

        val uiThread = isUiThread()
        val canUseGlobalCache = uiThread &&
            frame.backdropAlreadyBlurred &&
            frame.interactionProgress == 0f &&
            !frame.displacementOnlyDebug &&
            !frame.referenceToggleBackdropEnabled &&
            (frame.referenceInteractionProfile == 0 || frame.referenceInteractionProfile == 4) &&
            frame.shapeMaskText.isNullOrBlank()
        val cacheKey = if (canUseGlobalCache) parityEffectKey(frame, insets) else null
        if (cacheKey != null) {
            sharedParityEffectCache[cacheKey]?.let { cached ->
                referenceParitySignature = signature
                hasReferenceParitySignature = true
                referenceParityEffect = cached
                return cached
            }
        }

        val shader = if (uiThread) {
            sharedTemplateParityShader ?: RuntimeShader(ReferenceParityGlassShader.SOURCE).also {
                sharedTemplateParityShader = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        } else {
            referenceParityShader ?: RuntimeShader(ReferenceParityGlassShader.SOURCE).also {
                referenceParityShader = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        }

        referenceParitySignature = signature
        hasReferenceParitySignature = true
        bindReferenceParityUniforms(shader, frame, insets, 0f, 0f, uiThread)
        return finishReferenceParityEffect(shader, frame, insets, cacheKey)
    }

    @RequiresApi(33)
    private fun bindReferenceParityUniforms(
        shader: RuntimeShader,
        frame: GlassFrame,
        insets: GlassOpticalInsets,
        sceneOriginX: Float,
        sceneOriginY: Float,
        forceUpload: Boolean,
    ) {
        setReferenceGeometry(shader, frame, insets, forceUpload = forceUpload)
        with(shader) {
            setFloatUniform(ReferenceParityGlassShader.SCENE_ORIGIN, sceneOriginX, sceneOriginY)
            setFloatUniform(ReferenceParityGlassShader.ORIGIN, insets.left, insets.top)
            setFloatUniform(ReferenceParityGlassShader.SIZE, frame.widthPx, frame.heightPx)
            setFloatUniform(ReferenceParityGlassShader.RADIUS, frame.cornerRadiusPx)
            setFloatUniform(ReferenceParityGlassShader.REFRACTION_HEIGHT, frame.refractionHeightPx)
            // WebGL shader samples at screenCoord + distance * outward SDF normal.
            setFloatUniform(ReferenceParityGlassShader.REFRACTION_AMOUNT, frame.refractionAmountPx)
            setFloatUniform(ReferenceParityGlassShader.DEPTH_EFFECT, if (frame.referenceDepthEffect) 1f else 0f)
            setFloatUniform(ReferenceParityGlassShader.CONTENT_SCALE, frame.contentScaleX, frame.contentScaleY)
            setFloatUniform(ReferenceParityGlassShader.CONTENT_OFFSET, frame.contentOffsetXPx, frame.contentOffsetYPx)
            setFloatUniform(ReferenceParityGlassShader.LAYER_SCALE, frame.layerScaleX, frame.layerScaleY)
            setFloatUniform(ReferenceParityGlassShader.LAYER_TRANSLATION, frame.layerTranslationXPx, frame.layerTranslationYPx)
            setFloatUniform(ReferenceParityGlassShader.TOGGLE_BACKDROP_ENABLED, if (frame.referenceToggleBackdropEnabled) 1f else 0f)
            setFloatUniform(ReferenceParityGlassShader.TOGGLE_FRACTION, frame.referenceToggleFraction)
            setFloatUniform(
                ReferenceParityGlassShader.TOGGLE_TRACK_COLOR_OFF,
                Color.red(frame.referenceToggleTrackColorOff) / 255f,
                Color.green(frame.referenceToggleTrackColorOff) / 255f,
                Color.blue(frame.referenceToggleTrackColorOff) / 255f,
                Color.alpha(frame.referenceToggleTrackColorOff) / 255f,
            )
            setFloatUniform(
                ReferenceParityGlassShader.TOGGLE_TRACK_COLOR_ON,
                Color.red(frame.referenceToggleTrackColorOn) / 255f,
                Color.green(frame.referenceToggleTrackColorOn) / 255f,
                Color.blue(frame.referenceToggleTrackColorOn) / 255f,
                Color.alpha(frame.referenceToggleTrackColorOn) / 255f,
            )
            setFloatUniform(ReferenceParityGlassShader.TOGGLE_TRACK_SIZE, frame.referenceToggleTrackWidthPx, frame.referenceToggleTrackHeightPx)
            setFloatUniform(ReferenceParityGlassShader.TOGGLE_INSET, 2f * frame.densityScale)
            setFloatUniform(ReferenceParityGlassShader.TOGGLE_BLUR_RADIUS, frame.blurRadiusPx)
            setFloatUniform(ReferenceParityGlassShader.TOGGLE_PRESS_PROGRESS, frame.interactionProgress)
            setFloatUniform(ReferenceParityGlassShader.INTERACTION_PROGRESS, frame.interactionProgress)
            setFloatUniform(ReferenceParityGlassShader.INTERACTION_PROFILE, frame.referenceInteractionProfile.toFloat())
            setFloatUniform(ReferenceParityGlassShader.TOGGLE_USE_SOLID, if (frame.referenceToggleUseSolidBackdropColor) 1f else 0f)
            setFloatUniform(
                ReferenceParityGlassShader.TOGGLE_SOLID_COLOR,
                Color.red(frame.referenceToggleSolidBackdropColor) / 255f,
                Color.green(frame.referenceToggleSolidBackdropColor) / 255f,
                Color.blue(frame.referenceToggleSolidBackdropColor) / 255f,
                Color.alpha(frame.referenceToggleSolidBackdropColor) / 255f,
            )
            setFloatUniform(ReferenceParityGlassShader.DISPERSION, frame.dispersion.coerceIn(0f, 1f))
            setFloatUniform(ReferenceParityGlassShader.SATURATION, frame.saturation)
            setFloatUniform(ReferenceParityGlassShader.BRIGHTNESS, frame.brightness)
            setFloatUniform(ReferenceParityGlassShader.CONTRAST, frame.contrast)
            setFloatUniform(ReferenceParityGlassShader.DISPLACEMENT_ONLY, if (frame.displacementOnlyDebug) 1f else 0f)
            val textLightAngle = Math.toRadians(frame.lightAngleDegrees.toDouble())
            setFloatUniform(
                ReferenceParityGlassShader.TEXT_LIGHT,
                frame.highlightAlpha,
                frame.highlightWidthPx,
                cos(textLightAngle).toFloat(),
                sin(textLightAngle).toFloat(),
            )
            setFloatUniform(ReferenceParityGlassShader.PROGRESSIVE_BLUR_INTENSITY, frame.progressiveBlurIntensity)
            setFloatUniform(
                ReferenceParityGlassShader.TINT,
                Color.red(frame.tintColor) / 255f,
                Color.green(frame.tintColor) / 255f,
                Color.blue(frame.tintColor) / 255f,
                Color.alpha(frame.tintColor) / 255f,
            )
            setFloatUniform(ReferenceParityGlassShader.TINT_ALPHA, frame.tintAlpha)
            setFloatUniform(
                ReferenceParityGlassShader.SURFACE_COLOR,
                Color.red(frame.surfaceColor) / 255f,
                Color.green(frame.surfaceColor) / 255f,
                Color.blue(frame.surfaceColor) / 255f,
                Color.alpha(frame.surfaceColor) / 255f,
            )
            for (index in 0 until 10) {
                setFloatUniform(
                    ReferenceParityGlassShader.G2_POINTS[index],
                    cachedG2Points[index * 2],
                    cachedG2Points[index * 2 + 1],
                )
            }
        }
    }

    @RequiresApi(33)
    private fun finishReferenceParityEffect(
        shader: RuntimeShader,
        frame: GlassFrame,
        insets: GlassOpticalInsets,
        cacheKey: ParityEffectKey?,
    ): RenderEffect {
        val runtimeEffect = RenderEffect.createRuntimeShaderEffect(shader, ReferenceParityGlassShader.CONTENT).also {
            referenceParityEffect = it
            LiquidGlassPerfTelemetry.effectBuild()
            if (cacheKey != null) {
                putSharedParityEffect(cacheKey, it)
            }
        }
        // Saturation stays in the optical pass after the seven reference samples.
        // The backdrop pre-pass uses the pinned WebGL shader's 16-point Vogel disc,
        // including its 3-sigma support and normalized Gaussian weights.
        val prep = if (frame.backdropAlreadyBlurred) null else buildReferenceBackdropBlurEffect(frame, insets)
        if (prep == null) return runtimeEffect
        if (cachedChainEffect == null || cachedChainRuntimeEffect !== runtimeEffect || cachedChainPrep !== prep) {
            cachedChainRuntimeEffect = runtimeEffect
            cachedChainPrep = prep
            cachedChainEffect = RenderEffect.createChainEffect(runtimeEffect, prep).also {
                LiquidGlassPerfTelemetry.effectBuild()
            }
        }
        return cachedChainEffect!!
    }

    private fun computeReferenceParitySignature(frame: GlassFrame, insets: GlassOpticalInsets): Int {
        var result = insets.left.toBits()
        result = 31 * result + insets.top.toBits()
        result = 31 * result + frame.widthPx.toBits()
        result = 31 * result + frame.heightPx.toBits()
        result = 31 * result + frame.cornerRadiusPx.toBits()
        result = 31 * result + frame.refractionHeightPx.toBits()
        result = 31 * result + frame.refractionAmountPx.toBits()
        result = 31 * result + if (frame.referenceDepthEffect) 1 else 0
        result = 31 * result + frame.contentScaleX.toBits()
        result = 31 * result + frame.contentScaleY.toBits()
        result = 31 * result + frame.contentOffsetXPx.toBits()
        result = 31 * result + frame.contentOffsetYPx.toBits()
        result = 31 * result + frame.layerScaleX.toBits()
        result = 31 * result + frame.layerScaleY.toBits()
        result = 31 * result + frame.layerTranslationXPx.toBits()
        result = 31 * result + frame.layerTranslationYPx.toBits()
        result = 31 * result + if (frame.referenceToggleBackdropEnabled) 1 else 0
        result = 31 * result + frame.referenceToggleFraction.toBits()
        result = 31 * result + frame.referenceToggleTrackColorOff
        result = 31 * result + frame.referenceToggleTrackColorOn
        result = 31 * result + frame.referenceToggleTrackWidthPx.toBits()
        result = 31 * result + frame.referenceToggleTrackHeightPx.toBits()
        result = 31 * result + frame.densityScale.toBits()
        result = 31 * result + frame.blurRadiusPx.toBits()
        result = 31 * result + frame.interactionProgress.toBits()
        result = 31 * result + frame.referenceInteractionProfile
        result = 31 * result + if (frame.referenceToggleUseSolidBackdropColor) 1 else 0
        result = 31 * result + frame.referenceToggleSolidBackdropColor
        result = 31 * result + frame.dispersion.toBits()
        result = 31 * result + frame.saturation.toBits()
        result = 31 * result + frame.brightness.toBits()
        result = 31 * result + frame.contrast.toBits()
        result = 31 * result + if (frame.displacementOnlyDebug) 1 else 0
        result = 31 * result + frame.lightAngleDegrees.toBits()
        result = 31 * result + frame.highlightAlpha.toBits()
        result = 31 * result + frame.highlightWidthPx.toBits()
        result = 31 * result + frame.progressiveBlurIntensity.toBits()
        result = 31 * result + frame.tintColor
        result = 31 * result + frame.tintAlpha.toBits()
        result = 31 * result + frame.surfaceColor
        result = 31 * result + (frame.shapeMaskText?.hashCode() ?: 0)
        result = 31 * result + frame.shapeMaskFontSizePx.toBits()
        result = 31 * result + frame.shapeMaskFontWeight
        result = 31 * result + if (frame.backdropAlreadyBlurred) 1 else 0
        result = 31 * result + cachedG2Points.contentHashCode()
        return result
    }

    @RequiresApi(33)
    private fun buildReferenceBackdropBlurEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect? {
        // The pinned WebGL sampler bypasses blur below 0.5px. Small radii use
        // the 16-point Gaussian disc; large radii (>16px) fall back to separable
        // platform blur so sparse disc taps do not produce discrete ghost text.
        if (frame.blurRadiusPx < 0.5f) return null
        val width = kotlin.math.ceil(frame.widthPx + insets.left + insets.right).toFloat()
        val height = kotlin.math.ceil(frame.heightPx + insets.top + insets.bottom).toFloat()
        if (frame.blurRadiusPx > 16f) {
            val existing = referenceSystemBlurEffect
            if (existing != null && referenceBackdropBlurRadius == frame.blurRadiusPx && referenceBackdropBlur == null) {
                return existing
            }
            referenceBackdropBlur = null
            referenceBackdropBlurRadius = frame.blurRadiusPx
            referenceBackdropBlurWidth = width
            referenceBackdropBlurHeight = height
            return RenderEffect.createBlurEffect(
                frame.blurRadiusPx,
                frame.blurRadiusPx,
                Shader.TileMode.CLAMP,
            ).also {
                referenceSystemBlurEffect = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        }
        val blur = referenceBackdropBlur
        if (blur == null || referenceBackdropBlurRadius != frame.blurRadiusPx) {
            referenceSystemBlurEffect = null
            referenceBackdropBlurRadius = frame.blurRadiusPx
            referenceBackdropBlurWidth = width
            referenceBackdropBlurHeight = height
            val fresh = ReferenceGaussianDiscBackdropBlur.create(frame.blurRadiusPx, width, height).also {
                referenceBackdropBlur = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
            return fresh.effect
        }
        if (referenceBackdropBlurWidth != width || referenceBackdropBlurHeight != height) {
            referenceBackdropBlurWidth = width
            referenceBackdropBlurHeight = height
            blur.updateSize(width, height)
        }
        return blur.effect
    }

    @RequiresApi(33)
    private fun drawReferenceOuterShadow(
        canvas: Canvas, frame: GlassFrame, insets: GlassOpticalInsets, layerWidth: Int, layerHeight: Int,
    ) {
        val shader: RuntimeShader
        if (isUiThread() && frame.shapeMaskText.isNullOrBlank()) {
            val key = OuterShadowKey(
                insets.left.toBits(), insets.top.toBits(),
                frame.widthPx.toBits(), frame.heightPx.toBits(), frame.cornerRadiusPx.toBits(),
                frame.outerShadowAlpha.toBits(), frame.outerShadowRadiusPx.toBits(), frame.outerShadowOffsetYPx.toBits(),
            )
            shader = sharedOuterShadowCache[key] ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.OUTER_SHADOW_SOURCE)).also { s ->
                LiquidGlassPerfTelemetry.effectBuild()
                setReferenceGeometry(s, frame, insets, forceUpload = true)
                s.setFloatUniform(
                    ReferenceParityGlassShader.SHADOW_PARAMS,
                    frame.outerShadowAlpha,
                    frame.outerShadowRadiusPx,
                    frame.outerShadowOffsetYPx,
                    0f,
                )
                putSharedLightShader(sharedOuterShadowCache, key, s)
            }
        } else {
            shader = referenceOuterShadowShader
                ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.OUTER_SHADOW_SOURCE)).also {
                    referenceOuterShadowShader = it
                    LiquidGlassPerfTelemetry.effectBuild()
                }
            setReferenceGeometry(shader, frame, insets)
            shader.setFloatUniform(
                ReferenceParityGlassShader.SHADOW_PARAMS,
                frame.outerShadowAlpha,
                frame.outerShadowRadiusPx,
                frame.outerShadowOffsetYPx,
                0f,
            )
        }
        parityHighlightPaint.xfermode = null
        drawReferenceLightPass(canvas, shader, frame, insets, layerWidth, layerHeight, outerShadow = true)
    }

    @RequiresApi(33)
    private fun drawReferenceInnerShadow(
        canvas: Canvas, frame: GlassFrame, insets: GlassOpticalInsets, layerWidth: Int, layerHeight: Int,
    ) {
        // Upstream modulates the shadow's blur radius and offset as well as
        // its alpha for toggle, slider, and tab-indicator interaction.
        val shadowProgress = if (frame.referenceInteractionProfile in 1..3) {
            frame.interactionProgress.coerceIn(0f, 1f)
        } else {
            1f
        }
        val radius = 4f * frame.densityScale * shadowProgress
        val offsetY = 4f * frame.densityScale * shadowProgress
        val shader: RuntimeShader
        if (isUiThread() && frame.shapeMaskText.isNullOrBlank() && frame.referenceInteractionProfile !in 1..3) {
            val key = InnerShadowKey(
                insets.left.toBits(), insets.top.toBits(),
                frame.widthPx.toBits(), frame.heightPx.toBits(), frame.cornerRadiusPx.toBits(),
                frame.innerShadowStrength.toBits(), radius.toBits(), offsetY.toBits(),
            )
            shader = sharedInnerShadowCache[key] ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.INNER_SHADOW_SOURCE)).also { s ->
                LiquidGlassPerfTelemetry.effectBuild()
                setReferenceGeometry(s, frame, insets, forceUpload = true)
                s.setFloatUniform(
                    ReferenceParityGlassShader.INNER_SHADOW_PARAMS,
                    frame.innerShadowStrength,
                    radius,
                    offsetY,
                    0f,
                )
                putSharedLightShader(sharedInnerShadowCache, key, s)
            }
        } else {
            shader = referenceInnerShadowShader
                ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.INNER_SHADOW_SOURCE)).also {
                    referenceInnerShadowShader = it
                    LiquidGlassPerfTelemetry.effectBuild()
                }
            setReferenceGeometry(shader, frame, insets)
            shader.setFloatUniform(
                ReferenceParityGlassShader.INNER_SHADOW_PARAMS,
                frame.innerShadowStrength,
                radius,
                offsetY,
                0f,
            )
        }
        parityHighlightPaint.xfermode = null
        drawReferenceLightPass(canvas, shader, frame, insets, layerWidth, layerHeight)
    }

    @RequiresApi(33)
    private fun drawReferenceHighlight(
        canvas: Canvas, frame: GlassFrame, insets: GlassOpticalInsets, layerWidth: Int, layerHeight: Int,
    ) {
        val shader: RuntimeShader
        if (isUiThread() && frame.shapeMaskText.isNullOrBlank() && frame.referenceInteractionProfile !in 1..3) {
            val key = HighlightKey(
                insets.left.toBits(), insets.top.toBits(),
                frame.widthPx.toBits(), frame.heightPx.toBits(), frame.cornerRadiusPx.toBits(),
                frame.highlightAlpha.toBits(), frame.highlightWidthPx.toBits(), frame.lightAngleDegrees.toBits(),
                frame.referenceHighlightStyle, frame.referenceHighlightFalloff.toBits(), frame.referenceHighlightColor,
            )
            shader = sharedHighlightCache[key] ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.HIGHLIGHT_SOURCE)).also { s ->
                LiquidGlassPerfTelemetry.effectBuild()
                setReferenceGeometry(s, frame, insets, forceUpload = true)
                val angle = Math.toRadians(frame.lightAngleDegrees.toDouble())
                s.setFloatUniform(ReferenceParityGlassShader.HIGHLIGHT_PASS_PARAMS, frame.highlightAlpha, frame.highlightWidthPx, cos(angle).toFloat(), sin(angle).toFloat())
                s.setFloatUniform(ReferenceParityGlassShader.HIGHLIGHT_PASS_STYLE, frame.referenceHighlightStyle.toFloat())
                s.setFloatUniform(ReferenceParityGlassShader.HIGHLIGHT_PASS_FALLOFF, frame.referenceHighlightFalloff)
                s.setFloatUniform(
                    ReferenceParityGlassShader.HIGHLIGHT_PASS_COLOR,
                    Color.red(frame.referenceHighlightColor) / 255f,
                    Color.green(frame.referenceHighlightColor) / 255f,
                    Color.blue(frame.referenceHighlightColor) / 255f,
                    Color.alpha(frame.referenceHighlightColor) / 255f,
                )
                putSharedLightShader(sharedHighlightCache, key, s)
            }
        } else {
            shader = referenceHighlightShader
                ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.HIGHLIGHT_SOURCE)).also {
                    referenceHighlightShader = it
                    LiquidGlassPerfTelemetry.effectBuild()
                }
            setReferenceGeometry(shader, frame, insets)
            val angle = Math.toRadians(frame.lightAngleDegrees.toDouble())
            shader.setFloatUniform(ReferenceParityGlassShader.HIGHLIGHT_PASS_PARAMS, frame.highlightAlpha, frame.highlightWidthPx, cos(angle).toFloat(), sin(angle).toFloat())
            shader.setFloatUniform(ReferenceParityGlassShader.HIGHLIGHT_PASS_STYLE, frame.referenceHighlightStyle.toFloat())
            shader.setFloatUniform(ReferenceParityGlassShader.HIGHLIGHT_PASS_FALLOFF, frame.referenceHighlightFalloff)
            shader.setFloatUniform(
                ReferenceParityGlassShader.HIGHLIGHT_PASS_COLOR,
                Color.red(frame.referenceHighlightColor) / 255f,
                Color.green(frame.referenceHighlightColor) / 255f,
                Color.blue(frame.referenceHighlightColor) / 255f,
                Color.alpha(frame.referenceHighlightColor) / 255f,
            )
        }
        // The pinned WebGL renderer uses additive blending for Default and
        // Plain. Ambient is the only style composited with SrcOver.
        parityHighlightPaint.xfermode = if (frame.referenceHighlightStyle != 1) {
            PorterDuffXfermode(PorterDuff.Mode.ADD)
        } else {
            null
        }
        drawReferenceLightPass(canvas, shader, frame, insets, layerWidth, layerHeight)
    }

    @RequiresApi(33)
    private fun drawReferenceInteractiveOverlay(
        canvas: Canvas, frame: GlassFrame, insets: GlassOpticalInsets, layerWidth: Int, layerHeight: Int,
    ) {
        // Reference Toggle/Slider: solid white knob at rest, fading away when
        // the lens is pressed. Reference Tabs: 10% theme-aware idle overlay,
        // followed by 3% black during interaction. These are POST-body
        // SrcOver layers, not a tint inside the refracted sample.
        val baseAlpha = frame.referenceOverlayAlpha.coerceIn(0f, 1f)
        val blackAlpha = frame.referenceOverlayBlackAlpha.coerceIn(0f, 1f)
        val alpha = baseAlpha * (1f - blackAlpha) + blackAlpha
        if (alpha <= 0.001f) return
        val shader = referenceInteractiveOverlayShader
            ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.INTERACTIVE_OVERLAY_SOURCE)).also {
                referenceInteractiveOverlayShader = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        setReferenceGeometry(shader, frame, insets)
        val basePremul = baseAlpha * (1f - blackAlpha)
        shader.setFloatUniform(
            "interactiveOverlay",
            Color.red(frame.referenceOverlayColor) / 255f * basePremul,
            Color.green(frame.referenceOverlayColor) / 255f * basePremul,
            Color.blue(frame.referenceOverlayColor) / 255f * basePremul,
            alpha,
        )
        parityHighlightPaint.xfermode = null
        drawReferenceLightPass(canvas, shader, frame, insets, layerWidth, layerHeight)
    }

    @RequiresApi(33)
    private fun drawReferencePressGlow(
        canvas: Canvas, frame: GlassFrame, insets: GlassOpticalInsets, layerWidth: Int, layerHeight: Int,
    ) {
        val shader = referencePressGlowShader
            ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.PRESS_GLOW_SOURCE)).also {
                referencePressGlowShader = it
                LiquidGlassPerfTelemetry.effectBuild()
            }
        setReferenceGeometry(shader, frame, insets)
        val radius = min(frame.widthPx, frame.heightPx) * 1.5f
        shader.setFloatUniform(
            ReferenceParityGlassShader.PRESS_GLOW,
            frame.pressAmount.coerceIn(0f, 1f),
            radius,
            frame.pressX - frame.widthPx * 0.5f,
            frame.pressY - frame.heightPx * 0.5f,
        )
        parityHighlightPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        drawReferenceLightPass(canvas, shader, frame, insets, layerWidth, layerHeight)
    }

    /**
     * Highlight and shadow outputs depend only on local shape coordinates and
     * uniforms. They do not sample the backdrop, so replaying the Provider's
     * complete RenderNode through a RuntimeShader RenderEffect is unnecessary.
     */
    @RequiresApi(33)
    private fun drawReferenceLightPass(
        canvas: Canvas,
        shader: RuntimeShader,
        frame: GlassFrame,
        insets: GlassOpticalInsets,
        layerWidth: Int,
        layerHeight: Int,
        outerShadow: Boolean = false,
        paint: Paint = parityHighlightPaint,
    ) {
        // Restrict geometry-only passes to their true footprint: the backdrop
        // crop padding is not part of the highlight, inner shadow or press glow.
        val reach = if (outerShadow) {
            max(frame.outerShadowRadiusPx, 3f) + abs(frame.outerShadowOffsetYPx) + 1f
        } else 1f
        val left = if (outerShadow) insets.left - reach else max(0f, insets.left - reach)
        val top = if (outerShadow) insets.top - reach else max(0f, insets.top - reach)
        val right = if (outerShadow) insets.left + frame.widthPx + reach else min(layerWidth.toFloat(), insets.left + frame.widthPx + reach)
        val bottom = if (outerShadow) insets.top + frame.heightPx + reach else min(layerHeight.toFloat(), insets.top + frame.heightPx + reach)
        if (right <= left || bottom <= top) return
        paint.shader = shader
        val saveCount = canvas.save()
        canvas.translate(-insets.left, -insets.top)
        canvas.drawRect(left, top, right, bottom, paint)
        canvas.restoreToCount(saveCount)
        paint.shader = null
    }

    private fun referenceLightPassSource(source: String): String =
        source.removePrefix("uniform shader ${ReferenceParityGlassShader.CONTENT};\n")

    @RequiresApi(33)
    private fun setReferenceGeometry(
        shader: RuntimeShader,
        frame: GlassFrame,
        insets: GlassOpticalInsets,
        forceUpload: Boolean = false,
    ) {
        val text = frame.shapeMaskText?.takeIf { it.isNotBlank() }
        if (!forceUpload) {
            val key = cachedLightGeometry[shader]
            if (key != null &&
                key[0] == insets.left && key[1] == insets.top &&
                key[2] == frame.widthPx && key[3] == frame.heightPx &&
                key[4] == frame.cornerRadiusPx &&
                (text == null || text == cachedLightMaskText[shader])
            ) return
        }
        val textSdfSpreadPx = 8f * frame.densityScale
        val mask = if (text != null) {
            referenceG2MaskTexture?.takeIf {
                it.matchesText(frame.widthPx, frame.heightPx, text, frame.shapeMaskFontSizePx, frame.shapeMaskFontWeight, textSdfSpreadPx)
            } ?: ReferenceG2MaskTexture.obtainText(
                frame.widthPx,
                frame.heightPx,
                text,
                frame.shapeMaskFontSizePx,
                frame.shapeMaskFontWeight,
                textSdfSpreadPx,
            ).also { referenceG2MaskTexture = it }
        } else {
            referenceG2MaskTexture?.takeIf {
                it.matches(frame.widthPx, frame.heightPx, frame.cornerRadiusPx)
            } ?: ReferenceG2MaskTexture.obtain(frame.widthPx, frame.heightPx, frame.cornerRadiusPx).also {
                referenceG2MaskTexture = it
            }
        }
        shader.setInputBuffer(ReferenceParityGlassShader.G2_MASK, mask.shader)
        shader.setFloatUniform(
            ReferenceParityGlassShader.G2_MASK_TEXTURE_SIZE,
            mask.textureSize.toFloat(),
            mask.textureSize.toFloat(),
        )
        shader.setFloatUniform(
            ReferenceParityGlassShader.G2_MASK_ELEMENT_SIZE,
            frame.widthPx,
            frame.heightPx,
        )
        shader.setFloatUniform(
            ReferenceParityGlassShader.G2_MASK_ENABLED,
            if (text != null || frame.cornerRadiusPx > 0.001f) 1f else 0f,
        )
        shader.setFloatUniform(
            ReferenceParityGlassShader.G2_MASK_SDF_SCALE,
            if (text != null) mask.sdfScale else frame.cornerRadiusPx,
        )
        shader.setFloatUniform(
            ReferenceParityGlassShader.G2_MASK_TEXT_NORMALS,
            if (text != null) 1f else 0f,
        )
        updateG2Points(frame)
        shader.setFloatUniform(ReferenceParityGlassShader.ORIGIN, insets.left, insets.top)
        shader.setFloatUniform(ReferenceParityGlassShader.SIZE, frame.widthPx, frame.heightPx)
        shader.setFloatUniform(ReferenceParityGlassShader.RADIUS, frame.cornerRadiusPx)
        shader.setFloatUniform(ReferenceParityGlassShader.CONTENT_SCALE, 1f, 1f)
        for (index in 0 until 10) {
            shader.setFloatUniform(
                ReferenceParityGlassShader.G2_POINTS[index],
                cachedG2Points[index * 2],
                cachedG2Points[index * 2 + 1],
            )
        }
        if (!forceUpload) {
            cachedLightGeometry[shader] = floatArrayOf(insets.left, insets.top, frame.widthPx, frame.heightPx, frame.cornerRadiusPx)
            if (text != null) cachedLightMaskText[shader] = text else cachedLightMaskText.remove(shader)
        }
    }

    private fun updateG2Points(frame: GlassFrame) {
        if (cachedG2Width == frame.widthPx && cachedG2Height == frame.heightPx && cachedG2Radius == frame.cornerRadiusPx) return
        cachedG2Width = frame.widthPx
        cachedG2Height = frame.heightPx
        cachedG2Radius = frame.cornerRadiusPx
        cachedG2Points = G2RoundedRectangle.sdfControlPoints(frame.widthPx, frame.heightPx, frame.cornerRadiusPx)
    }

    @RequiresApi(33)
    private fun buildSdfScaleLensEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect {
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
    private fun buildBackdropPrepEffect(blurRadiusPx: Float, saturation: Float): RenderEffect? {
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

    private fun ensureSdfDisplacementBounds(frame: GlassFrame) {
        if (cachedSdfWidth == frame.widthPx && cachedSdfHeight == frame.heightPx) return
        cachedSdfWidth = frame.widthPx
        cachedSdfHeight = frame.heightPx
        cachedSdfMaxRawDisplacement = SdfScaleLensShader.maxRawDisplacementPx(frame.widthPx, frame.heightPx)
        val (maxX, maxY) = SdfScaleLensShader.maxSampleDisplacementAxesPx(frame.widthPx, frame.heightPx)
        cachedSdfMaxSampleDisplacementX = maxX
        cachedSdfMaxSampleDisplacementY = maxY
    }

    private fun shapePath(frame: GlassFrame): Path {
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

    private fun drawFill(canvas: Canvas, frame: GlassFrame, color: Int) {
        scrimPaint.shader = null
        scrimPaint.color = color
        canvas.drawPath(shapePath(frame), scrimPaint)
    }

    private fun drawRim(canvas: Canvas, frame: GlassFrame) {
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

    private companion object {
        private const val PARITY_EFFECT_CACHE_CAPACITY = 96
        private const val LIGHT_SHADER_CACHE_CAPACITY = 64
        private val ZERO_INSETS = GlassOpticalInsets(0f, 0f, 0f, 0f)

        private data class ParityEffectKey(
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

        private data class OuterShadowKey(
            val insetLeftBits: Int,
            val insetTopBits: Int,
            val widthBits: Int,
            val heightBits: Int,
            val radiusBits: Int,
            val alphaBits: Int,
            val shadowRadiusBits: Int,
            val offsetYBits: Int,
        )

        private data class InnerShadowKey(
            val insetLeftBits: Int,
            val insetTopBits: Int,
            val widthBits: Int,
            val heightBits: Int,
            val radiusBits: Int,
            val strengthBits: Int,
            val shadowRadiusBits: Int,
            val offsetYBits: Int,
        )

        private data class HighlightKey(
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

        private var sharedTemplateParityShader: RuntimeShader? = null
        private val sharedParityEffectCache = LinkedHashMap<ParityEffectKey, RenderEffect>(PARITY_EFFECT_CACHE_CAPACITY, 0.75f, true)
        private val sharedOuterShadowCache = LinkedHashMap<OuterShadowKey, RuntimeShader>(LIGHT_SHADER_CACHE_CAPACITY, 0.75f, true)
        private val sharedInnerShadowCache = LinkedHashMap<InnerShadowKey, RuntimeShader>(LIGHT_SHADER_CACHE_CAPACITY, 0.75f, true)
        private val sharedHighlightCache = LinkedHashMap<HighlightKey, RuntimeShader>(LIGHT_SHADER_CACHE_CAPACITY, 0.75f, true)

        private fun isUiThread(): Boolean = try {
            val main = Looper.getMainLooper()
            main != null && Looper.myLooper() === main
        } catch (_: Throwable) {
            false
        }

        private fun parityEffectKey(frame: GlassFrame, insets: GlassOpticalInsets): ParityEffectKey =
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

        private fun putSharedParityEffect(key: ParityEffectKey, effect: RenderEffect) {
            sharedParityEffectCache[key] = effect
            if (sharedParityEffectCache.size > PARITY_EFFECT_CACHE_CAPACITY) {
                val eldest = sharedParityEffectCache.entries.iterator().next()
                sharedParityEffectCache.remove(eldest.key)
            }
        }

        private fun <K> putSharedLightShader(cache: LinkedHashMap<K, RuntimeShader>, key: K, shader: RuntimeShader) {
            cache[key] = shader
            if (cache.size > LIGHT_SHADER_CACHE_CAPACITY) {
                val eldest = cache.entries.iterator().next()
                cache.remove(eldest.key)
            }
        }
    }
}
