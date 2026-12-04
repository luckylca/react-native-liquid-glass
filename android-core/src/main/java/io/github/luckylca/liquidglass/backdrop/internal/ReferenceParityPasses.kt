package io.github.luckylca.liquidglass.backdrop.internal
import io.github.luckylca.liquidglass.backdrop.internal.GlassViewRenderer.Companion.ParityEffectKey
import io.github.luckylca.liquidglass.backdrop.internal.GlassViewRenderer.Companion.OuterShadowKey
import io.github.luckylca.liquidglass.backdrop.internal.GlassViewRenderer.Companion.InnerShadowKey
import io.github.luckylca.liquidglass.backdrop.internal.GlassViewRenderer.Companion.HighlightKey
import io.github.luckylca.liquidglass.backdrop.internal.GlassViewRenderer.Companion.putSharedLightShader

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

/** Package-internal interaction and rendering helpers; state remains owned by the host. */
@RequiresApi(33)
internal fun GlassViewRenderer.drawReferencePostPasses(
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
internal fun GlassViewRenderer.drawDirectParity(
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
    val zeroInsets = GlassViewRenderer.ZERO_INSETS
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

@RequiresApi(33)
internal fun GlassViewRenderer.buildReferenceParityEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect {
    updateG2Points(frame)
    val signature = computeReferenceParitySignature(frame, insets)
    val existingEffect = referenceParityEffect
    if (hasReferenceParitySignature && signature == referenceParitySignature && existingEffect != null) {
        return existingEffect
    }

    val uiThread = GlassViewRenderer.isUiThread()
    val canUseGlobalCache = uiThread &&
        frame.backdropAlreadyBlurred &&
        frame.interactionProgress == 0f &&
        !frame.displacementOnlyDebug &&
        !frame.referenceToggleBackdropEnabled &&
        (frame.referenceInteractionProfile == 0 || frame.referenceInteractionProfile == 4) &&
        frame.shapeMaskText.isNullOrBlank()
    val cacheKey = if (canUseGlobalCache) GlassViewRenderer.parityEffectKey(frame, insets) else null
    if (cacheKey != null) {
        GlassViewRenderer.sharedParityEffectCache[cacheKey]?.let { cached ->
            referenceParitySignature = signature
            hasReferenceParitySignature = true
            referenceParityEffect = cached
            return cached
        }
    }

    val shader = if (uiThread) {
        GlassViewRenderer.sharedTemplateParityShader ?: RuntimeShader(ReferenceParityGlassShader.SOURCE).also {
            GlassViewRenderer.sharedTemplateParityShader = it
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
internal fun GlassViewRenderer.bindReferenceParityUniforms(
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
internal fun GlassViewRenderer.finishReferenceParityEffect(
    shader: RuntimeShader,
    frame: GlassFrame,
    insets: GlassOpticalInsets,
    cacheKey: GlassViewRenderer.Companion.ParityEffectKey?,
): RenderEffect {
    val runtimeEffect = RenderEffect.createRuntimeShaderEffect(shader, ReferenceParityGlassShader.CONTENT).also {
        referenceParityEffect = it
        LiquidGlassPerfTelemetry.effectBuild()
        if (cacheKey != null) {
            GlassViewRenderer.putSharedParityEffect(cacheKey, it)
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

internal fun GlassViewRenderer.computeReferenceParitySignature(frame: GlassFrame, insets: GlassOpticalInsets): Int {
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
internal fun GlassViewRenderer.buildReferenceBackdropBlurEffect(frame: GlassFrame, insets: GlassOpticalInsets): RenderEffect? {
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
internal fun GlassViewRenderer.drawReferenceOuterShadow(
    canvas: Canvas, frame: GlassFrame, insets: GlassOpticalInsets, layerWidth: Int, layerHeight: Int,
) {
    val shader: RuntimeShader
    if (GlassViewRenderer.isUiThread() && frame.shapeMaskText.isNullOrBlank()) {
        val key = GlassViewRenderer.Companion.OuterShadowKey(
            insets.left.toBits(), insets.top.toBits(),
            frame.widthPx.toBits(), frame.heightPx.toBits(), frame.cornerRadiusPx.toBits(),
            frame.outerShadowAlpha.toBits(), frame.outerShadowRadiusPx.toBits(), frame.outerShadowOffsetYPx.toBits(),
        )
        shader = GlassViewRenderer.sharedOuterShadowCache[key] ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.OUTER_SHADOW_SOURCE)).also { s ->
            LiquidGlassPerfTelemetry.effectBuild()
            setReferenceGeometry(s, frame, insets, forceUpload = true)
            s.setFloatUniform(
                ReferenceParityGlassShader.SHADOW_PARAMS,
                frame.outerShadowAlpha,
                frame.outerShadowRadiusPx,
                frame.outerShadowOffsetYPx,
                0f,
            )
            putSharedLightShader(GlassViewRenderer.sharedOuterShadowCache, key, s)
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
internal fun GlassViewRenderer.drawReferenceInnerShadow(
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
    if (GlassViewRenderer.isUiThread() && frame.shapeMaskText.isNullOrBlank() && frame.referenceInteractionProfile !in 1..3) {
        val key = GlassViewRenderer.Companion.InnerShadowKey(
            insets.left.toBits(), insets.top.toBits(),
            frame.widthPx.toBits(), frame.heightPx.toBits(), frame.cornerRadiusPx.toBits(),
            frame.innerShadowStrength.toBits(), radius.toBits(), offsetY.toBits(),
        )
        shader = GlassViewRenderer.sharedInnerShadowCache[key] ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.INNER_SHADOW_SOURCE)).also { s ->
            LiquidGlassPerfTelemetry.effectBuild()
            setReferenceGeometry(s, frame, insets, forceUpload = true)
            s.setFloatUniform(
                ReferenceParityGlassShader.INNER_SHADOW_PARAMS,
                frame.innerShadowStrength,
                radius,
                offsetY,
                0f,
            )
            putSharedLightShader(GlassViewRenderer.sharedInnerShadowCache, key, s)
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
internal fun GlassViewRenderer.drawReferenceHighlight(
    canvas: Canvas, frame: GlassFrame, insets: GlassOpticalInsets, layerWidth: Int, layerHeight: Int,
) {
    val shader: RuntimeShader
    if (GlassViewRenderer.isUiThread() && frame.shapeMaskText.isNullOrBlank() && frame.referenceInteractionProfile !in 1..3) {
        val key = GlassViewRenderer.Companion.HighlightKey(
            insets.left.toBits(), insets.top.toBits(),
            frame.widthPx.toBits(), frame.heightPx.toBits(), frame.cornerRadiusPx.toBits(),
            frame.highlightAlpha.toBits(), frame.highlightWidthPx.toBits(), frame.lightAngleDegrees.toBits(),
            frame.referenceHighlightStyle, frame.referenceHighlightFalloff.toBits(), frame.referenceHighlightColor,
        )
        shader = GlassViewRenderer.sharedHighlightCache[key] ?: RuntimeShader(referenceLightPassSource(ReferenceParityGlassShader.HIGHLIGHT_SOURCE)).also { s ->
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
            putSharedLightShader(GlassViewRenderer.sharedHighlightCache, key, s)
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
internal fun GlassViewRenderer.drawReferenceInteractiveOverlay(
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
internal fun GlassViewRenderer.drawReferencePressGlow(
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

@RequiresApi(33)
internal fun GlassViewRenderer.drawReferenceLightPass(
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

internal fun GlassViewRenderer.referenceLightPassSource(source: String): String =
    source.removePrefix("uniform shader ${ReferenceParityGlassShader.CONTENT};\n")

@RequiresApi(33)
internal fun GlassViewRenderer.setReferenceGeometry(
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

internal fun GlassViewRenderer.updateG2Points(frame: GlassFrame) {
    if (cachedG2Width == frame.widthPx && cachedG2Height == frame.heightPx && cachedG2Radius == frame.cornerRadiusPx) return
    cachedG2Width = frame.widthPx
    cachedG2Height = frame.heightPx
    cachedG2Radius = frame.cornerRadiusPx
    cachedG2Points = G2RoundedRectangle.sdfControlPoints(frame.widthPx, frame.heightPx, frame.cornerRadiusPx)
}
