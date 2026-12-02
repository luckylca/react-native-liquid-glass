package expo.modules.newhuliquidglass

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.newhu.liquidglass.backdrop.CORNER_RADIUS_CAPSULE
import com.newhu.liquidglass.backdrop.GlassViewController
import com.newhu.liquidglass.core.GlassOpticsModel
import com.newhu.liquidglass.telemetry.LiquidGlassTrace
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import com.newhu.liquidglass.core.SharedGlassPass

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

    var syncContentTransform: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                applySiblingContentTransform(translationX, translationY, scaleX, scaleY)
            } else {
                applySiblingContentTransform(0f, 0f, 1f, 1f)
            }
        }

    private val preDrawMatrix = Matrix()
    private val sourcePreDrawMatrix = Matrix()
    private val preDrawPoints = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
    private val sourcePreDrawPoint = floatArrayOf(0f, 0f)
    private var lastObservedRelX = Float.NaN
    private var lastObservedRelY = Float.NaN
    private var lastObservedAncestorScaleX = Float.NaN
    private var lastObservedAncestorScaleY = Float.NaN
    private var preDrawObserver: ViewTreeObserver? = null

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        val backdrop = glass.provider ?: return@OnPreDrawListener true
        if (!isAttachedToWindow || !backdrop.sourceView.isAttachedToWindow ||
            width <= 0 || height <= 0 || !isShown ||
            sharedPassHandled || PassSurfaceSuppression.isSuppressed(this)
        ) {
            return@OnPreDrawListener true
        }
        val parentView = parent as? View
        val relX: Float
        val relY: Float
        val ancestorScaleX: Float
        val ancestorScaleY: Float
        if (parentView != null) {
            preDrawMatrix.reset()
            parentView.transformMatrixToGlobal(preDrawMatrix)
            val originX = (left - parentView.scrollX).toFloat()
            val originY = (top - parentView.scrollY).toFloat()
            preDrawPoints[0] = originX
            preDrawPoints[1] = originY
            preDrawPoints[2] = originX + 1f
            preDrawPoints[3] = originY
            preDrawPoints[4] = originX
            preDrawPoints[5] = originY + 1f
            preDrawMatrix.mapPoints(preDrawPoints)
            sourcePreDrawMatrix.reset()
            backdrop.sourceView.transformMatrixToGlobal(sourcePreDrawMatrix)
            sourcePreDrawPoint[0] = 0f
            sourcePreDrawPoint[1] = 0f
            sourcePreDrawMatrix.mapPoints(sourcePreDrawPoint)
            relX = preDrawPoints[0] - sourcePreDrawPoint[0]
            relY = preDrawPoints[1] - sourcePreDrawPoint[1]
            ancestorScaleX = kotlin.math.hypot(
                (preDrawPoints[2] - preDrawPoints[0]).toDouble(),
                (preDrawPoints[3] - preDrawPoints[1]).toDouble(),
            ).toFloat()
            ancestorScaleY = kotlin.math.hypot(
                (preDrawPoints[4] - preDrawPoints[0]).toDouble(),
                (preDrawPoints[5] - preDrawPoints[1]).toDouble(),
            ).toFloat()
        } else {
            return@OnPreDrawListener true
        }
        val moved = lastObservedRelX.isNaN() ||
            kotlin.math.abs(relX - lastObservedRelX) > 0.5f ||
            kotlin.math.abs(relY - lastObservedRelY) > 0.5f ||
            kotlin.math.abs(ancestorScaleX - lastObservedAncestorScaleX) > 0.002f ||
            kotlin.math.abs(ancestorScaleY - lastObservedAncestorScaleY) > 0.002f
        if (moved) {
            val hadPrevious = !lastObservedRelX.isNaN()
            lastObservedRelX = relX
            lastObservedRelY = relY
            lastObservedAncestorScaleX = ancestorScaleX
            lastObservedAncestorScaleY = ancestorScaleY
            if (hadPrevious) invalidate()
        }
        true
    }

    init {
        setWillNotDraw(false)
        glass.onInteractionTransformUpdated = { tx, ty, sx, sy ->
            if (syncContentTransform) applySiblingContentTransform(tx, ty, sx, sy)
        }
    }

    private fun applySiblingContentTransform(tx: Float, ty: Float, sx: Float, sy: Float) {
        val group = parent as? ViewGroup ?: return
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child !== this) {
                child.translationX = tx
                child.translationY = ty
                child.scaleX = sx
                child.scaleY = sy
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CoreLiquidGlassRegistry.resolve(providerId, glass)
        glass.onHostAttached()
        val observer = viewTreeObserver
        if (preDrawObserver == null && observer.isAlive) {
            observer.addOnPreDrawListener(preDrawListener)
            preDrawObserver = observer
        }
    }

    override fun onDetachedFromWindow() {
        val observer = preDrawObserver
        if (observer != null && observer.isAlive) {
            observer.removeOnPreDrawListener(preDrawListener)
        } else if (viewTreeObserver.isAlive) {
            viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        }
        preDrawObserver = null
        lastObservedRelX = Float.NaN
        lastObservedRelY = Float.NaN
        lastObservedAncestorScaleX = Float.NaN
        lastObservedAncestorScaleY = Float.NaN
        applySiblingContentTransform(0f, 0f, 1f, 1f)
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

    /** Mirrors the React portal wrapper's ordering for the provider's batch. */
    var sharedPassOrder: Int = 0
    var sharedPassZIndex: Int = 1


    private val sharedPassValuesBuffer = FloatArray(
        com.newhu.liquidglass.core.SharedGlassPass.VALUE_COUNT,
    )
    private val sharedPassBounds = android.graphics.RectF()

    /**
     * Geometry plus the reference parameters for the shared multi-shape pass. The
     * values are the same numbers this surface would set as its own uniforms, so a
     * shared pass draws what the per-surface renderer would have drawn.
     */
    fun sharedPassEntry(): com.newhu.liquidglass.core.SharedGlassEntry? {
        if (!com.newhu.liquidglass.core.SharedGlassPass.ENABLED) return null
        // The multi-shape shader currently composites only each lens body. It does
        // not draw the reference highlight, inner/outer shadows, or interaction
        // overlays. Keep any surface that needs those layers on its own renderer;
        // otherwise a page with several glasses silently loses the very effects
        // that define the component (especially the travelling tab/switch/slider
        // lenses).
        if (glass.referenceInteractionProfile != 0 ||
            glass.highlightAlpha > 0.001f ||
            glass.innerShadowStrength > 0.001f ||
            glass.referenceOuterShadowAlpha > 0.001f ||
            glass.shapeMaskText != null ||
            glass.progressiveBlurIntensity > 0.001f
        ) return null
        if (width <= 0 || height <= 0) return null
        glass.refreshSharedPassSnapshot()
        if (!glass.sharedPassValues(sharedPassValuesBuffer)) return null
        val location = IntArray(2)
        getLocationInWindow(location)
        sharedPassBounds.set(
            location[0].toFloat(),
            location[1].toFloat(),
            (location[0] + width).toFloat(),
            (location[1] + height).toFloat(),
        )
        return com.newhu.liquidglass.core.SharedGlassEntry(
            bounds = android.graphics.RectF(sharedPassBounds),
            values = sharedPassValuesBuffer.copyOf(),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        glass.refreshSharedPassSnapshot()
        if (changed) invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width != oldWidth || height != oldHeight) {
            glass.refreshSharedPassSnapshot()
            glass.provider?.onConsumerGeometryChanged(this)
            invalidate()
        }
    }

    private fun branch(): String {
        val loc = IntArray(2)
        getLocationInWindow(loc)
        return "at=" + loc[0] + "," + loc[1] + " " + width + "x" + height + " "
    }

    override fun onDraw(canvas: Canvas) {
        glass.refreshSharedPassSnapshot()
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
        // A pass that has painted owns those pixels for the rest of the frame.
        if (sharedPassHandled || PassSurfaceSuppression.isSuppressed(this)) {
            SharedGlassPassProbeLog.tick("skip", providerId, branch() + (if (sharedPassHandled) "handled" else "suppressed"))
            return
        }
        // Nothing has painted this surface's pixels yet. Ask the provider to run its pass
        // and keep out of the way: without this the pass draws once, the surface then
        // invalidates and redraws, and its own glass wins every frame after that.
        val passProvider = glass.provider as? ExpoGlassProviderCoreView
        if (passProvider != null && passProvider.passCovers(this)) {
            SharedGlassPassProbeLog.tick("wait", providerId, branch() + "waiting for pass")
            passProvider.invalidate()
            return
        }
        SharedGlassPassProbeLog.tick("draw", providerId, branch() + "own renderer")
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
    fun setShapeMaskText(value: String?) { glass.shapeMaskText = value?.take(64) }
    fun setShapeMaskFontSize(value: Float?) { glass.shapeMaskFontSizeDp = value ?: 0f }
    fun setShapeMaskFontWeight(value: Int?) { glass.shapeMaskFontWeight = value ?: 700 }
    fun setProgressiveBlurIntensity(value: Float?) { glass.progressiveBlurIntensity = value ?: 0f }
    fun setBlurRadius(radius: Float?) { glass.blurRadiusDp = radius ?: 20f }
    fun setRefractionHeight(value: Float?) { glass.refractionHeightDp = value ?: 10f }
    fun setRefractionAmount(value: Float?) { glass.refractionAmountDp = value ?: 12f }
    fun setDepthEffect(value: Boolean?) { glass.referenceDepthEffect = value ?: false }
    fun setBodyRefractionAmount(value: Float?) { glass.bodyRefractionAmountDp = value ?: 2.5f }
    fun setInteractionProgress(value: Float?) { glass.interactionProgress = value ?: 0f }

    /**
     * Touch forwarded from the JS touch source, as "phase,x,y,timeMillis".
     *
     * One string rather than four numeric props because the four values are only
     * meaningful together: the bridge delivers props independently, and a phase that
     * arrives before its coordinates would place the press at the previous point.
     */
    private var lastPropValueEvent: String? = null
    private var lastPropPointerEvent: String? = null

    /**
     * Prop delivery channel for [forwardValue]. React re-renders replay unchanged
     * string props whenever sibling props (like `interacting` or controlled
     * UI state) commit, which would otherwise clobber active JSI drag packets.
     */
    fun forwardValueProp(payload: String?) {
        if (payload == lastPropValueEvent) return
        lastPropValueEvent = payload
        forwardValue(payload)
    }

    /** Prop delivery channel for [forwardPointer]; ignores unchanged React replays. */
    fun forwardPointerProp(payload: String?) {
        if (payload == lastPropPointerEvent) return
        lastPropPointerEvent = payload
        forwardPointer(payload)
    }

    /**
     * Knob value channel, as "travel,trackLength,animate,velocity[,seq]".
     *
     * One string for the same reason as [forwardPointer]: the values are only
     * meaningful together, and a travel arriving before the track length it is
     * relative to would place the lens using the previous track.
     */
    fun forwardValue(payload: String?) {
        if (payload == null) return
        val parts = payload.split(',')
        if (parts.size !in 4..5) return
        // React Native reports layout in dp; the motion driver works in pixels, like
        // every other geometry value it receives. Mixing the two put a slider's track at
        // 272px when the rail on screen was 1016px wide, so the knob's travel was a
        // quarter of what the value implied and its offset never matched the rail fill.
        val density = resources.displayMetrics.density
        val travel = (parts[0].toFloatOrNull() ?: return) * density
        val trackLength = (parts[1].toFloatOrNull() ?: return) * density
        val mode = parts[2].toIntOrNull() ?: 0
        val animate = mode >= 1
        val keepPressed = mode == 2
        // Velocity is already normalized to track fractions per second in JS;
        // unlike travel and track length (dp), it is not a screen-space distance.
        val velocity = parts[3].toFloatOrNull() ?: 0f
        glass.forwardValue(travel, trackLength, animate, velocity, keepPressed)
    }

    fun forwardPointer(payload: String?) {
        if (payload == null) return
        val parts = payload.split(',')
        if (parts.size != 4) return
        val phase = parts[0].toIntOrNull() ?: return
        val x = parts[1].toFloatOrNull() ?: return
        val y = parts[2].toFloatOrNull() ?: return
        val time = parts[3].toLongOrNull() ?: return
        // React Native's locationX/locationY are in dp, while the native motion
        // driver and the surface geometry are both in physical pixels.
        val density = resources.displayMetrics.density
        glass.forwardPointer(phase, x * density, y * density, time)
    }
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
            "button" -> 4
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
    }
    fun setCaptureProbe(value: Boolean?) {
        glass.sharedSceneCaptureProbe = value ?: false
    }
}
