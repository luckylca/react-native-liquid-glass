package expo.modules.newhuliquidglass

import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import com.newhu.liquidglass.backdrop.CORNER_RADIUS_CAPSULE
import com.newhu.liquidglass.backdrop.GlassViewController
import com.newhu.liquidglass.core.GlassOpticsModel
import com.newhu.liquidglass.telemetry.LiquidGlassTrace
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView

internal class ExpoGlassSurfaceCoreView(
    context: Context,
    appContext: AppContext,
) : ExpoView(context, appContext) {
    val glass = GlassViewController(this)
    var providerId: String = "default"
        set(value) {
            if (field == value && glass.provider != null) return
            field = value
            if (isAttachedToWindow) CoreLiquidGlassRegistry.resolve(value, glass)
        }

    init {
        setWillNotDraw(false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CoreLiquidGlassRegistry.resolve(providerId, glass)
        glass.onHostAttached()
    }

    override fun onDetachedFromWindow() {
        CoreLiquidGlassRegistry.cancelWaiting(glass)
        glass.onHostDetached()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE && isAttachedToWindow) {
            glass.onHostBecameVisible()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        glass.handleTouch(event)
        return super.dispatchTouchEvent(event)
    }

    /**
     * Set by the provider for the duration of one draw when this surface was
     * already composited by the shared pass, so it must not paint itself again.
     */
    var sharedPassHandled = false


    fun sharedPassShape(): com.newhu.liquidglass.core.SharedGlassShape? {
        if (!com.newhu.liquidglass.core.SharedGlassPass.ENABLED) return null
        if (width <= 0 || height <= 0) return null
        val density = resources.displayMetrics.density
        val radiusPx = glass.cornerRadiusDp * density
        // Only plain rounded rectangles: capsules, circles and the G2 corner
        // family keep the exact per-surface renderer.
        // A capsule is just a rounded rectangle whose radius reaches half the
        // short side, so the shared shader covers it; the shader clamps radius
        // itself. Nothing shape-specific is excluded here.
        val location = IntArray(2)
        getLocationInWindow(location)
        val surface = glass.glassSurfaceColor
        return com.newhu.liquidglass.core.SharedGlassShape(
            left = location[0].toFloat(),
            top = location[1].toFloat(),
            right = location[0].toFloat() + width,
            bottom = location[1].toFloat() + height,
            radiusPx = radiusPx,
            refractionHeightPx = glass.refractionHeightDp * density,
            refractionAmountPx = glass.refractionAmountDp * density,
            dispersion = glass.chromaticAberration,
            surfaceRed = android.graphics.Color.red(surface) / 255f,
            surfaceGreen = android.graphics.Color.green(surface) / 255f,
            surfaceBlue = android.graphics.Color.blue(surface) / 255f,
            tintAlpha = (android.graphics.Color.alpha(surface) / 255f) * glass.tintAlpha,
            highlightAlpha = glass.highlightAlpha,
            highlightWidthPx = glass.highlightWidthDp * density,
            saturation = glass.saturation,
        )
    }

    override fun onDraw(canvas: Canvas) {
        // Portal-hosted glass views can stay mounted while their settings/feed
        // rows have scrolled fully beyond the visible Canvas clip. An opaque
        // empty intersection cannot contribute pixels, so avoid building and
        // submitting a costly backdrop RenderEffect for that view entirely.
        // Include the worst-case material overhang; the outer-shadow pass
        // may paint outside the nominal View rectangle. Without the guard,
        // a barely off-screen glass could lose its visible shadow pixels.
        val overhangPx = if (glass.referenceOuterShadowAlpha > 0f) {
            (glass.referenceOuterShadowRadiusDp * 3f +
                kotlin.math.abs(glass.referenceOuterShadowOffsetYDp) +
                glass.highlightWidthDp + 4f) * resources.displayMetrics.density
        } else {
            (glass.highlightWidthDp + 4f) * resources.displayMetrics.density
        }
        if (sharedPassHandled) return
        if (width <= 0 || height <= 0 ||
            canvas.quickReject(
                -overhangPx, -overhangPx,
                width.toFloat() + overhangPx, height.toFloat() + overhangPx,
            )
        ) return
        val tracing = LiquidGlassTrace.isEnabled()
        if (!tracing) {
            super.onDraw(canvas)
            glass.draw(canvas)
            return
        }
        LiquidGlassTrace.beginSection("Consumer.onDraw")
        try {
            val backdrop = glass.provider
            LiquidGlassTrace.counter("consumerViewId", System.identityHashCode(this).toLong())
            LiquidGlassTrace.counter("consumerTop", top.toLong())
            LiquidGlassTrace.counter("consumerScrollSampleOriginY", backdrop?.recordedOriginYFor(this)?.toLong() ?: -1L)
            LiquidGlassTrace.counter("consumerHasSourceRecording", if (backdrop?.hasRecording == true) 1L else 0L)
            super.onDraw(canvas)
            glass.draw(canvas)
        } finally {
            LiquidGlassTrace.endSection()
        }
    }

    fun setCornerRadius(radius: Float?) { glass.cornerRadiusDp = radius ?: CORNER_RADIUS_CAPSULE }
    fun setBlurRadius(radius: Float?) { glass.blurRadiusDp = radius ?: 20f }
    fun setRefractionHeight(value: Float?) { glass.refractionHeightDp = value ?: 10f }
    fun setRefractionAmount(value: Float?) { glass.refractionAmountDp = value ?: 12f }
    fun setDepthEffect(value: Boolean?) { glass.referenceDepthEffect = value ?: false }
    fun setBodyRefractionAmount(value: Float?) { glass.bodyRefractionAmountDp = value ?: 2.5f }
    fun setInteractionProgress(value: Float?) { glass.interactionProgress = value ?: 0f }
    fun setToggleFraction(value: Float?) { glass.referenceToggleFraction = value ?: 0f }
    fun setToggleTrackColorOff(value: Int?) { glass.referenceToggleTrackColorOff = value }
    fun setToggleTrackColorOn(value: Int?) { glass.referenceToggleTrackColorOn = value }
    fun setToggleTrackWidth(value: Float?) { glass.referenceToggleTrackWidthDp = value ?: 0f }
    fun setToggleTrackHeight(value: Float?) { glass.referenceToggleTrackHeightDp = value ?: 0f }
    fun setToggleSolidBackdropColor(value: Int?) { glass.referenceToggleSolidBackdropColor = value }
    fun setInteractionPointX(value: Float?) { glass.interactionPointX = value ?: 0f }
    fun setInteractionPointY(value: Float?) { glass.interactionPointY = value ?: 0f }
    fun setInteractionVelocityX(value: Float?) { glass.interactionVelocityXDpPerSecond = value ?: 0f }
    fun setInteractionVelocityY(value: Float?) { glass.interactionVelocityYDpPerSecond = value ?: 0f }
    fun setSaturation(value: Float?) { glass.saturation = value ?: 1.5f }
    fun setTint(value: Int?) { glass.glassTintColor = value ?: 0 }
    fun setSurfaceColor(value: Int?) { glass.glassSurfaceColor = value ?: 0 }
    fun setHighlightColor(value: Int?) { glass.referenceHighlightColor = value ?: android.graphics.Color.WHITE }
    fun setTintAlpha(value: Float?) { glass.tintAlpha = value ?: 1f }
    fun setChromaticAberration(value: Float?) { glass.chromaticAberration = (value ?: 0f).coerceIn(0f, 1f) }
    fun setNoiseAlpha(value: Float?) { glass.noiseAlpha = (value ?: 0.015f).coerceIn(0f, 1f) }
    fun setHighlightAlpha(value: Float?) { glass.highlightAlpha = (value ?: 0.45f).coerceIn(0f, 1f) }
    fun setSpecularStrength(value: Float?) { glass.specularStrength = (value ?: 1f).coerceIn(0f, 2f) }
    fun setFresnelStrength(value: Float?) { glass.fresnelStrength = (value ?: 0.85f).coerceIn(0f, 2f) }
    fun setInnerShadowStrength(value: Float?) { glass.innerShadowStrength = (value ?: 0.18f).coerceIn(0f, 1f) }
    fun setShadowOpacity(value: Float?) { glass.referenceOuterShadowAlpha = (value ?: 0f).coerceIn(0f, 1f) }
    fun setShadowRadius(value: Float?) { glass.referenceOuterShadowRadiusDp = (value ?: 0f).coerceAtLeast(0f) }
    fun setShadowOffsetY(value: Float?) { glass.referenceOuterShadowOffsetYDp = value ?: 0f }
    fun setHighlightWidth(value: Float?) { glass.highlightWidthDp = value ?: 2f }
    fun setLightAngle(value: Float?) { glass.lightAngleDegrees = value ?: 245f }
    fun setInteractive(value: Boolean?) { glass.isGlassInteractive = value ?: false }
    fun setMotionX(value: Float?) { glass.motionX = value }
    fun setMotionY(value: Float?) { glass.motionY = value }
    fun setDisplacementOnlyDebug(value: Boolean?) { glass.displacementOnlyDebug = value ?: false }
    fun setSdfDisplacementMapDebug(value: Boolean?) { glass.sdfDisplacementMapDebug = value ?: false }
    fun setOpticsModel(value: String?) {
        glass.opticsModel = when (value?.lowercase()) {
            "sdfscalelens" -> GlassOpticsModel.SDF_SCALE_LENS
            "referenceparity" -> GlassOpticsModel.REFERENCE_PARITY
            else -> GlassOpticsModel.HEIGHT_FIELD
        }
    }
    fun setHighlightStyle(value: String?) {
        glass.referenceHighlightStyle = when (value?.lowercase()) {
            "ambient" -> 1
            "plain" -> 2
            else -> 0
        }
    }
    fun setInteractionProfile(value: String?) {
        glass.referenceInteractionProfile = when (value?.lowercase()) {
            "toggle" -> 1
            "slider" -> 2
            "tab" -> 3
            else -> 0
        }
    }
    fun setContentScaleX(value: Float?) { glass.referenceContentScaleX = value ?: 1f }
    fun setContentScaleY(value: Float?) { glass.referenceContentScaleY = value ?: 1f }
    fun setSampleOffsetX(value: Float?) { glass.referenceSampleOffsetXDp = value ?: 0f }
    fun setSampleOffsetY(value: Float?) { glass.referenceSampleOffsetYDp = value ?: 0f }
    fun setBrightness(value: Float?) { glass.brightness = value ?: 0f }
    fun setContrast(value: Float?) { glass.contrast = value ?: 1f }
    fun setHighlightFalloff(value: Float?) { glass.referenceHighlightFalloff = (value ?: 1f).coerceAtLeast(0f) }
    fun setSdfContrast(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(contrast = value ?: 1.2f) }
    fun setSdfBrightness(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(brightness = value ?: 1.05f) }
    fun setSdfSaturation(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(saturation = value ?: 1.1f) }
    fun setSdfOuterShadowAlpha(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(outerShadowAlpha = value ?: 0.25f) }
    fun setSdfOuterShadowBlurRadius(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(outerShadowBlurRadiusDp = value ?: 8f) }
    fun setSdfOuterShadowOffsetY(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(outerShadowOffsetYDp = value ?: 4f) }
    fun setSdfInnerShadowAlpha(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(innerShadowAlpha = value ?: 0.15f) }
    fun setSdfInnerShadowExtent(value: Float?) { glass.sdfScaleLens = glass.sdfScaleLens.copy(innerShadowExtentDp = value ?: 25f) }
    fun setContinuous(value: Boolean?) { glass.continuousBackdrop = value ?: false }
    fun setSharedSource(value: Boolean?) {
        glass.sharedSourceSampling = value ?: false
        android.util.Log.i("LiquidGlassCapture", "prop sharedSource=$value")
    }
    fun setCaptureProbe(value: Boolean?) {
        glass.sharedSceneCaptureProbe = value ?: false
        android.util.Log.i("LiquidGlassCapture", "prop captureProbe=$value")
    }
}
