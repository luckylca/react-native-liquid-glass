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
