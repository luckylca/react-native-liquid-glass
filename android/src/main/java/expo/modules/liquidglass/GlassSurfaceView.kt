package expo.modules.liquidglass

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import io.github.luckylca.liquidglass.backdrop.BackdropConsumerView
import io.github.luckylca.liquidglass.backdrop.CORNER_RADIUS_CAPSULE
import io.github.luckylca.liquidglass.backdrop.GlassViewController
import io.github.luckylca.liquidglass.core.GlassOpticsModel
import io.github.luckylca.liquidglass.telemetry.LiquidGlassTrace
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import io.github.luckylca.liquidglass.core.SharedGlassPass

internal class GlassSurfaceView(
    context: Context,
    appContext: AppContext,
) : ExpoView(context, appContext), BackdropConsumerView {
    val glass = GlassViewController(this)
    // INVISIBLE preserves geometry and the renderer/display-list allocation. It
    // also makes isShown false, so dirty notifications and pre-draw sampling
    // stop without replacing the page's foreground subtree on every tab press.
    fun setRenderingEnabled(enabled: Boolean) {
        val next = if (enabled) View.VISIBLE else View.INVISIBLE
        if (visibility == next) return
        dirtyWhileOffscreen = true
        visibility = next
        if (enabled) invalidate()
    }

    var providerId: String = "default"
        set(value) {
            if (field == value && glass.provider != null) return
            field = value
            if (isAttachedToWindow) GlassRegistry.resolve(value, glass)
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
    private val preDrawPoints = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f)
    private val sourcePreDrawPoint = floatArrayOf(0f, 0f)
    private val viewportCheckMatrix = Matrix()
    private val viewportCheckCorners = floatArrayOf(0f, 0f, 0f, 0f)
    private var lastObservedRelX = Float.NaN
    private var lastObservedRelY = Float.NaN
    private var lastObservedAncestorScaleX = Float.NaN
    private var lastObservedAncestorScaleY = Float.NaN
    private var lastKnownOnscreen = true
    private var preDrawValidatedOnscreen = false
    private var dirtyWhileOffscreen = false
    private var hasRecordedGlassDisplayList = false
    private var preDrawObserver: ViewTreeObserver? = null

    private fun effectiveOverhangPx(): Float {
        val density = resources.displayMetrics.density
        val outer = if (glass.referenceOuterShadowAlpha > 0f) {
            glass.referenceOuterShadowRadiusDp * 3f +
                kotlin.math.abs(glass.referenceOuterShadowOffsetYDp)
        } else {
            0f
        }
        // Small 6dp lookahead beyond optical overhang: preDrawListener wakes newly
        // entering views synchronously before performDraw(), so far-offscreen rows cost 0.
        return (outer + glass.highlightWidthDp + 4f + 6f) * density
    }

    private fun isWithinWindowViewport(padPx: Float): Boolean {
        val root = rootView ?: return true
        val rootW = root.width
        val rootH = root.height
        if (rootW <= 0 || rootH <= 0 || width <= 0 || height <= 0) return true
        val parentView = parent as? View ?: return true
        viewportCheckMatrix.reset()
        parentView.transformMatrixToGlobal(viewportCheckMatrix)
        val originX = (left - parentView.scrollX).toFloat()
        val originY = (top - parentView.scrollY).toFloat()
        viewportCheckCorners[0] = originX
        viewportCheckCorners[1] = originY
        viewportCheckCorners[2] = originX + width.toFloat()
        viewportCheckCorners[3] = originY + height.toFloat()
        viewportCheckMatrix.mapPoints(viewportCheckCorners)
        val extraPad = padPx + kotlin.math.max(
            kotlin.math.abs(translationX),
            kotlin.math.abs(translationY),
        )
        val minX = kotlin.math.min(viewportCheckCorners[0], viewportCheckCorners[2])
        val maxX = kotlin.math.max(viewportCheckCorners[0], viewportCheckCorners[2])
        val minY = kotlin.math.min(viewportCheckCorners[1], viewportCheckCorners[3])
        val maxY = kotlin.math.max(viewportCheckCorners[1], viewportCheckCorners[3])
        return maxX >= -extraPad && minX <= rootW + extraPad &&
            maxY >= -extraPad && minY <= rootH + extraPad
    }

    override fun notifyBackdropDirty(): Boolean {
        if (!isAttachedToWindow || !isShown || !lastKnownOnscreen) {
            dirtyWhileOffscreen = true
            return false
        }
        return true
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        val backdrop = glass.provider ?: return@OnPreDrawListener true
        if (!isAttachedToWindow || !backdrop.sourceView.isAttachedToWindow ||
            width <= 0 || height <= 0 || !isShown ||
            sharedPassHandled || PassSurfaceSuppression.isSuppressed(this)
        ) {
            return@OnPreDrawListener true
        }
        val parentView = parent as? View ?: return@OnPreDrawListener true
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
        preDrawPoints[6] = originX + width.toFloat()
        preDrawPoints[7] = originY + height.toFloat()
        preDrawMatrix.mapPoints(preDrawPoints)
        val root = rootView
        val onscreen = if (root != null && root.width > 0 && root.height > 0) {
            val pad = effectiveOverhangPx() + kotlin.math.max(
                kotlin.math.abs(translationX),
                kotlin.math.abs(translationY),
            )
            val minX = kotlin.math.min(preDrawPoints[0], preDrawPoints[6])
            val maxX = kotlin.math.max(preDrawPoints[0], preDrawPoints[6])
            val minY = kotlin.math.min(preDrawPoints[1], preDrawPoints[7])
            val maxY = kotlin.math.max(preDrawPoints[1], preDrawPoints[7])
            maxX >= -pad && minX <= root.width + pad &&
                maxY >= -pad && minY <= root.height + pad
        } else {
            true
        }
        val wasOnscreen = lastKnownOnscreen
        lastKnownOnscreen = onscreen
        preDrawValidatedOnscreen = true
        if (!onscreen) {
            val justExited = wasOnscreen && hasRecordedGlassDisplayList
            dirtyWhileOffscreen = true
            if (justExited) invalidate()
            return@OnPreDrawListener true
        }

        sourcePreDrawMatrix.reset()
        backdrop.sourceView.transformMatrixToGlobal(sourcePreDrawMatrix)
        sourcePreDrawPoint[0] = 0f
        sourcePreDrawPoint[1] = 0f
        sourcePreDrawMatrix.mapPoints(sourcePreDrawPoint)
        val relX = preDrawPoints[0] - sourcePreDrawPoint[0]
        val relY = preDrawPoints[1] - sourcePreDrawPoint[1]
        val ancestorScaleX = kotlin.math.hypot(
            (preDrawPoints[2] - preDrawPoints[0]).toDouble(),
            (preDrawPoints[3] - preDrawPoints[1]).toDouble(),
        ).toFloat()
        val ancestorScaleY = kotlin.math.hypot(
            (preDrawPoints[4] - preDrawPoints[0]).toDouble(),
            (preDrawPoints[5] - preDrawPoints[1]).toDouble(),
        ).toFloat()

        val moved = lastObservedRelX.isNaN() ||
            kotlin.math.abs(relX - lastObservedRelX) > 0.5f ||
            kotlin.math.abs(relY - lastObservedRelY) > 0.5f ||
            kotlin.math.abs(ancestorScaleX - lastObservedAncestorScaleX) > 0.002f ||
            kotlin.math.abs(ancestorScaleY - lastObservedAncestorScaleY) > 0.002f
        val resumedFromOffscreen = dirtyWhileOffscreen || !wasOnscreen
        if (moved || resumedFromOffscreen) {
            val hadPrevious = !lastObservedRelX.isNaN()
            lastObservedRelX = relX
            lastObservedRelY = relY
            lastObservedAncestorScaleX = ancestorScaleX
            lastObservedAncestorScaleY = ancestorScaleY
            dirtyWhileOffscreen = false
            if (hadPrevious || resumedFromOffscreen) invalidate()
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
        GlassRegistry.resolve(providerId, glass)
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
        lastKnownOnscreen = true
        preDrawValidatedOnscreen = false
        dirtyWhileOffscreen = false
        hasRecordedGlassDisplayList = false
        applySiblingContentTransform(0f, 0f, 1f, 1f)
        GlassRegistry.cancelWaiting(glass)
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
        io.github.luckylca.liquidglass.core.SharedGlassPass.VALUE_COUNT,
    )
    private val sharedPassBounds = android.graphics.RectF()

    /**
     * Geometry plus the reference parameters for the shared multi-shape pass. The
     * values are the same numbers this surface would set as its own uniforms, so a
     * shared pass draws what the per-surface renderer would have drawn.
     */
    /** True only for surfaces the provider's multi-shape pass could ever composite. */
    private fun canJoinSharedPass(): Boolean =
        io.github.luckylca.liquidglass.core.SharedGlassPass.ENABLED &&
            glass.referenceInteractionProfile == 0 &&
            glass.highlightAlpha <= 0.001f &&
            glass.innerShadowStrength <= 0.001f &&
            glass.referenceOuterShadowAlpha <= 0.001f &&
            glass.shapeMaskText == null &&
            glass.progressiveBlurIntensity <= 0.001f

    fun sharedPassEntry(): io.github.luckylca.liquidglass.core.SharedGlassEntry? {
        if (!io.github.luckylca.liquidglass.core.SharedGlassPass.ENABLED) return null
        if (!isShown) return null
        // The multi-shape shader currently composites only each lens body. It does
        // not draw the reference highlight, inner/outer shadows, or interaction
        // overlays. Keep any surface that needs those layers on its own renderer;
        // otherwise a page with several glasses silently loses the very effects
        // that define the component (especially the travelling tab/switch/slider
        // lenses).
        if (!canJoinSharedPass()) return null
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
        return io.github.luckylca.liquidglass.core.SharedGlassEntry(
            bounds = android.graphics.RectF(sharedPassBounds),
            values = sharedPassValuesBuffer.copyOf(),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (canJoinSharedPass()) glass.refreshSharedPassSnapshot()
        if (changed) invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width != oldWidth || height != oldHeight) {
            if (canJoinSharedPass()) glass.refreshSharedPassSnapshot()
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
        // A pass that has painted owns those pixels for the rest of the frame.
        if (sharedPassHandled || PassSurfaceSuppression.isSuppressed(this)) {
            if (SharedGlassPassProbeLog.DEBUG_ENABLED) {
                SharedGlassPassProbeLog.tick("skip", providerId, branch() + (if (sharedPassHandled) "handled" else "suppressed"))
            }
            hasRecordedGlassDisplayList = false
            return
        }
        // Portal-hosted glass views can stay mounted while their settings/feed
        // rows have scrolled fully beyond the visible window viewport. Skip
        // off-screen draws completely so neither HWUI nor RenderThread allocates
        // or shades scratch FBOs for rows outside view; preDrawListener wakes
        // them as soon as they approach the viewport again.
        val overhangPx = effectiveOverhangPx()
        val onscreen = if (preDrawValidatedOnscreen) {
            preDrawValidatedOnscreen = false
            lastKnownOnscreen
        } else {
            isWithinWindowViewport(overhangPx)
        }
        if (width <= 0 || height <= 0 ||
            !onscreen ||
            canvas.quickReject(
                -overhangPx, -overhangPx,
                width.toFloat() + overhangPx, height.toFloat() + overhangPx,
            )
        ) {
            lastKnownOnscreen = false
            dirtyWhileOffscreen = true
            hasRecordedGlassDisplayList = false
            return
        }
        lastKnownOnscreen = true
        dirtyWhileOffscreen = false
        if (canJoinSharedPass()) glass.refreshSharedPassSnapshot()
        // Nothing has painted this surface's pixels yet. Ask the provider to run its pass
        // and keep out of the way: without this the pass draws once, the surface then
        // invalidates and redraws, and its own glass wins every frame after that.
        val passProvider = glass.provider as? GlassCaptureView
        if (passProvider != null && passProvider.passCovers(this)) {
            if (SharedGlassPassProbeLog.DEBUG_ENABLED) {
                SharedGlassPassProbeLog.tick("wait", providerId, branch() + "waiting for pass")
            }
            passProvider.invalidate()
            hasRecordedGlassDisplayList = false
            return
        }
        if (SharedGlassPassProbeLog.DEBUG_ENABLED) {
            SharedGlassPassProbeLog.tick("draw", providerId, branch() + "own renderer")
        }
        val tracing = LiquidGlassTrace.isEnabled()
        if (!tracing) {
            super.onDraw(canvas)
            glass.draw(canvas)
            hasRecordedGlassDisplayList = true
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
            hasRecordedGlassDisplayList = true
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
        glass.forwardValue(travel, trackLength, animate, velocity, keepPressed, snap = mode == 3)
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
