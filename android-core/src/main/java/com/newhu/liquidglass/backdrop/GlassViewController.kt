package com.newhu.liquidglass.backdrop

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RenderNode
import android.os.Build
import android.view.MotionEvent
import android.view.View
import androidx.annotation.ColorInt
import com.newhu.liquidglass.core.GlassRenderTier
import com.newhu.liquidglass.core.GlassOpticsModel
import com.newhu.liquidglass.core.SdfScaleLensConfig
import com.newhu.liquidglass.backdrop.internal.GlassFrame
import com.newhu.liquidglass.backdrop.internal.GlassViewRenderer
import com.newhu.liquidglass.telemetry.LiquidGlassPerfTelemetry
import com.newhu.liquidglass.telemetry.LiquidGlassTrace
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class GlassDirtyKind {
    SOURCE_CONTENT_DIRTY,
    CONSUMER_GEOMETRY_DIRTY,
    OPTICS_DIRTY,
    MATERIAL_DIRTY,
}

/** Sentinel corner radius: fully rounded capsule/circle. */
public const val CORNER_RADIUS_CAPSULE: Float = -1f

private const val DEFAULT_SCRIM_COLOR = 0x59FFFFFF.toInt() // white @ 35%

/**
 * The embeddable Liquid Glass engine for the View system.
 *
 * [LiquidGlassView] is a ready-made host, but any custom view (a React Native
 * view, a launcher widget host, ...) gains glass by owning a controller and
 * forwarding four calls:
 *
 * ```
 * private val glass = GlassViewController(this)   // setWillNotDraw(false)!
 * override fun onDraw(canvas: Canvas)      { super.onDraw(canvas); glass.draw(canvas) }
 * override fun onAttachedToWindow()        { super.onAttachedToWindow(); glass.onHostAttached() }
 * override fun onDetachedFromWindow()      { glass.onHostDetached(); super.onDetachedFromWindow() }
 * override fun dispatchTouchEvent(e: MotionEvent): Boolean { glass.handleTouch(e); return super.dispatchTouchEvent(e) }
 * ```
 *
 * All dimension properties are in dp; every property change invalidates the
 * host automatically. Rendering degrades through the same tiers as the Compose
 * artifact: full AGSL refraction on API 33+, frosted blur on 31–32, clipped
 * backdrop + scrim on 29–30, plain scrim + rim everywhere else.
 */
private val passSampleAuditDone = java.util.Collections.synchronizedSet(HashSet<Int>())
private var passSampleAuditTick = 0
private const val PASS_SAMPLE_AUDIT = false

public class GlassViewController(private val host: View) {

    private val renderer = GlassViewRenderer()

    /**
     * The v3 engine for this surface.
     *
     * Selected per surface rather than globally so a page can be migrated one
     * component at a time and an A/B run compares the two renderers on the same
     * content in the same APK. [useV3Engine] off keeps the previous chain, which
     * is what makes the performance comparison honest: the optimisation is
     * measured against the code it replaced, not against a remembered number.
     */
    /**
     * The v3 engine host for this surface.
     *
     * Exposed for instrumentation, not for product code: the measured question
     * "did this touch start an animation" can only be answered from the engine's own
     * state, and a screenshot cannot distinguish a pressed spring from a moved page.
     */
    public fun engineHostForInstrumentation(): com.newhu.liquidglass.rendering.GlassSurfaceHost = engine

    private val engine by lazy {
        com.newhu.liquidglass.rendering.GlassSurfaceHost(host.resources.displayMetrics.density).also { engineHost ->
            // Each spring step must paint. Invalidate is a coalesced request on the
            // view, so several steps inside one frame still cost one traversal.
            engineHost.onMotionFrame = {
                val motionKind = engineHost.motion.kindOf()
                val travelling = motionKind == com.newhu.liquidglass.motion.GlassInteractionKind.TOGGLE_KNOB ||
                    motionKind == com.newhu.liquidglass.motion.GlassInteractionKind.SLIDER_KNOB ||
                    motionKind == com.newhu.liquidglass.motion.GlassInteractionKind.TAB_LENS
                if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON || travelling) {
                    applyInteractionTransform()
                }
                host.invalidate()
            }
        }
    }

    /** True when this surface draws through the v3 optical core. */
    public var useV3Engine: Boolean = com.newhu.liquidglass.rendering.GlassEngineSelection.useV3
        set(value) {
            if (field == value) return
            field = value
            if (!value) engine.release()
            host.invalidate()
        }
    private val locationSelf = IntArray(2)
    private val locationProvider = IntArray(2)
    private val relativePosition = FloatArray(2)
    private val parentToWindow = Matrix()
    private val layoutOriginInWindow = FloatArray(2)
    private val frame = GlassFrame()
    private var pressAmount = 0f
    private var pressX = 0f
    private var pressY = 0f
    private var forwardedPointerX = 0f
    private var forwardedPointerY = 0f
    private var interactionPointXDp = 0f
    private var interactionPointYDp = 0f
    private var pointerVelocityXDpPerSecond = 0f
    private var pointerVelocityYDpPerSecond = 0f
    private var externalButtonProgress = 0f
    private var pressVelocity = 0f
    private var pressTarget = 0f
    private var pressStartedAtNanos = 0L
    private var pressStartValue = 0f
    private var pressStartVelocity = 0f
    private var pointerDown = false
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragX = 0f
    private var dragY = 0f
    private var dragTargetX = 0f
    private var dragTargetY = 0f
    private var dragStartValueX = 0f
    private var dragStartValueY = 0f
    private var dragStartVelocityX = 0f
    private var dragStartVelocityY = 0f
    private var dragVelocityX = 0f
    private var dragVelocityY = 0f
    private var externalPressAwaitingPointerBaseline = false
    private val pressAnimationFrame = object : Runnable {
        override fun run() {
            val stillAnimating = advancePressAnimation(System.nanoTime())
            applyInteractionTransform()
            reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
            host.invalidate()
            if (stillAnimating) host.postOnAnimation(this)
        }
    }
    /**
     * Reanimated updates the progress and pointer coordinates as separate
     * native props. Establish the initial press point on the next frame so a
     * progress-first delivery cannot turn the pointer's initial position into
     * a synthetic drag.
     */
    private val externalPressPointerBaselineFrame = Runnable {
        if (!externalPressAwaitingPointerBaseline || !pointerDown || referenceInteractionProfile != 0) return@Runnable
        captureExternalPressPointerBaseline()
    }
    private var previousRelativeX: Float? = null
    private var previousRelativeY: Float? = null
    private var previousMotionAtNanos = 0L
    private var referenceSampleAuditLogged = false
    private var cachedV3Material: com.newhu.liquidglass.optics.GlassMaterial? = null
    private var derivedMotionX = 0f
    private var derivedMotionY = 0f
    private var explicitMotionX: Float? = null
    private var explicitMotionY: Float? = null
    /** Called whenever the surface transform changes for interaction deformation. */
    public var onInteractionTransformUpdated: ((Float, Float, Float, Float) -> Unit)? = null

    /** The backdrop this glass refracts. Must be drawn below the host. */
    public var provider: LiquidGlassBackdropSource? = null
        set(value) {
            if (field === value) return
            field?.unregisterConsumer(host)
            field = value
            if (host.isAttachedToWindow) value?.registerConsumer(host)
            host.invalidate()
        }

    /** Corner radius in dp, or [CORNER_RADIUS_CAPSULE] for a capsule/circle. */
    public var cornerRadiusDp: Float = CORNER_RADIUS_CAPSULE
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Optional bitmap SDF text silhouette used by custom text-glass shapes. */
    public var shapeMaskText: String? = null
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var shapeMaskFontSizeDp: Float = 0f
        set(value) = invalidating(field, value.coerceAtLeast(0f), GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var shapeMaskFontWeight: Int = 700
        set(value) = invalidating(field, value.coerceIn(100, 900), GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var progressiveBlurIntensity: Float = 0f
        set(value) = invalidating(field, value.coerceIn(0f, 1f), GlassDirtyKind.OPTICS_DIRTY) { field = it }

    public var opticsModel: GlassOpticsModel = GlassOpticsModel.HEIGHT_FIELD
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    public var sdfScaleLens: SdfScaleLensConfig = SdfScaleLensConfig()
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Backdrop blur radius in dp — the frostiness of the glass. */
    public var blurRadiusDp: Float = 20f
        set(value) = invalidating(field, value) { field = it }

    /** Width of the refracting band along the rim, in dp. */
    public var refractionHeightDp: Float = 10f
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Peak refraction displacement in dp along the outward normal; negative samples inward. */
    public var refractionAmountDp: Float = 12f
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** WebGL radial depth normal blended with the rounded-rect lens normal. */
    public var referenceDepthEffect: Boolean = false
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /**
     * Sample the provider's single shared recording instead of a per-consumer
     * crop. Region crops are re-recorded whenever a consumer moves, so a scrolling
     * page pays one recording per visible surface per frame; the shared recording
     * is reused. Experimental until a visual A/B proves it equivalent.
     */
    public var sharedSourceSampling: Boolean = false

    /**
     * Probe: capture the provider scene into a GPU texture once per frame and
     * discard it. Used to price the shared-texture design on device before the
     * sampling path is rebuilt around it.
     */
    public var sharedSceneCaptureProbe: Boolean = false
    private var captureProbe: com.newhu.liquidglass.backdrop.internal.SharedSceneCapture? = null
    private var captureProbeBucket: Long = -1L
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Full-body rounded-rect coordinate remapping in dp, separate from the rim bend. */
    public var bodyRefractionAmountDp: Float = 2.5f
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Backdrop-space mapping for independent lens magnification. */
    public var referenceContentScaleX: Float = 1f
        set(value) = invalidating(field, value.coerceIn(0.1f, 4f), GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var referenceContentScaleY: Float = 1f
        set(value) = invalidating(field, value.coerceIn(0.1f, 4f), GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var referenceSampleOffsetXDp: Float = 0f
        set(value) = invalidating(field, value.coerceIn(-2000f, 2000f), GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var referenceSampleOffsetYDp: Float = 0f
        set(value) = invalidating(field, value.coerceIn(-2000f, 2000f), GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** 0..1 animated material morph from idle to pressed/dragged optics. */
    public var interactionProgress: Float = 0f
        set(value) {
            val next = value.coerceIn(0f, 1f)
            // Single owner. The JS layer sets progress to 1 or 0 instantly on
            // press-in/press-out and feeds velocity separately; the engine runs its
            // own spring from the same touch. Letting both write the animated value
            // is the old chain's defining defect — two systems fighting for one
            // number, which reads as a doubled, stuttering response. When v3 is
            // drawing it owns the animation, so the JS value is recorded but does not
            // command a second spring.
            if (useV3Engine && com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT)) {
                field = next
                return
            }
            if (referenceInteractionProfile != 0) {
                invalidating(field, next, GlassDirtyKind.OPTICS_DIRTY) { field = it }
                return
            }
            // Fabric can deliver progress before interactionProfile. Retain
            // its value so a later profile switch sees the correct state.
            // The optics read this value directly (both body shaders scale their
            // displacement with it), so a change has to repaint even without a
            // profile: without the dirty mark a one-shot progress set produced
            // byte-identical frames at 0.25 and 0.5.
            invalidating(field, next, GlassDirtyKind.OPTICS_DIRTY) { field = it }
            val previous = externalButtonProgress
            if (previous == next) return
            externalButtonProgress = next
            when {
                previous <= 0.5f && next > 0.5f -> beginExternalButtonPress()
                previous > 0.5f && next <= 0.5f -> endExternalButtonPress()
            }
        }

    /** UI-thread point in local dp, supplied by the actual RN gesture target. */
    public var interactionPointX: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            interactionPointXDp = value
            updateExternalButtonPointer()
        }

    /** UI-thread point in local dp, supplied by the actual RN gesture target. */
    public var interactionPointY: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            interactionPointYDp = value
            updateExternalButtonPointer()
        }

    /** UI-thread pointer velocity in local dp/s, supplied by the RN velocity tracker. */
    public var interactionVelocityXDpPerSecond: Float = 0f
        set(value) {
            field = value.coerceIn(-12_000f, 12_000f)
            pointerVelocityXDpPerSecond = field
        }

    /** UI-thread pointer velocity in local dp/s, supplied by the RN velocity tracker. */
    public var interactionVelocityYDpPerSecond: Float = 0f
        set(value) {
            field = value.coerceIn(-12_000f, 12_000f)
            pointerVelocityYDpPerSecond = field
        }

    /** Backdrop saturation boost; 1 leaves color untouched. */
    public var saturation: Float = 1.5f
        set(value) = invalidating(field, value) { field = it }

    public var brightness: Float = 0f
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    public var contrast: Float = 1f
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Surface tint; the alpha channel is the blend strength. */
    @setparam:ColorInt
    public var glassTintColor: Int = Color.TRANSPARENT
        set(value) = invalidating(field, value) { field = it }

    /** Surface-color overlay used by the pinned reference path, after Hue tint. */
    @setparam:ColorInt
    public var glassSurfaceColor: Int = Color.TRANSPARENT
        set(value) = invalidating(field, value) { field = it }

    /** 0=Default/Plus, 1=Ambient/SrcOver, 2=Plain/Plus. */
    public var referenceHighlightStyle: Int = 0
        set(value) = invalidating(field, value.coerceIn(0, 2), GlassDirtyKind.MATERIAL_DIRTY) { field = it }

    public var referenceHighlightFalloff: Float = 1f
        set(value) = invalidating(field, value.coerceAtLeast(0f), GlassDirtyKind.MATERIAL_DIRTY) { field = it }

    @setparam:ColorInt
    public var referenceHighlightColor: Int = Color.WHITE
        set(value) = invalidating(field, value, GlassDirtyKind.MATERIAL_DIRTY) { field = it }

    /** 0=legacy/default, 1=toggle, 2=slider, 3=tab, 4=reference button. */
    public var referenceInteractionProfile: Int = 0
        set(value) {
            val next = value.coerceIn(0, 4)
            if (field == next) return
            field = next
            cachedV3Material = null
            resetNativePress()
            reportConsumerDirty(GlassBackdropDirtyReason.MATERIAL)
            host.invalidate()
        }

    /** Animated thumb fraction used to place the independently scaled toggle track. */
    public var referenceToggleFraction: Float = 0f
        set(value) = invalidating(field, value.coerceIn(0f, 1f), GlassDirtyKind.OPTICS_DIRTY) { field = it }

    @setparam:ColorInt
    public var referenceToggleTrackColorOff: Int? = null
        set(value) = invalidating(field, value, GlassDirtyKind.MATERIAL_DIRTY) { field = it }

    @setparam:ColorInt
    public var referenceToggleTrackColorOn: Int? = null
        set(value) = invalidating(field, value, GlassDirtyKind.MATERIAL_DIRTY) { field = it }

    public var referenceToggleTrackWidthDp: Float = 0f
        set(value) = invalidating(field, value.coerceAtLeast(0f), GlassDirtyKind.CONSUMER_GEOMETRY_DIRTY) { field = it }

    public var referenceToggleTrackHeightDp: Float = 0f
        set(value) = invalidating(field, value.coerceAtLeast(0f), GlassDirtyKind.CONSUMER_GEOMETRY_DIRTY) { field = it }

    @setparam:ColorInt
    public var referenceToggleSolidBackdropColor: Int? = null
        set(value) = invalidating(field, value, GlassDirtyKind.MATERIAL_DIRTY) { field = it }

    /** Material-specific multiplier applied to the RGBA tint alpha. */
    public var tintAlpha: Float = 1f
        set(value) = invalidating(field, value.coerceIn(0f, 1f)) { field = it }

    /** 0..1 RGB dispersion along the lens edge. */
    public var chromaticAberration: Float = 0f
        set(value) = invalidating(field, value) { field = it }

    /** Strength of the anti-banding grain. */
    public var noiseAlpha: Float = 0.015f
        set(value) = invalidating(field, value) { field = it }

    /** 0..1 intensity of the specular rim highlight. */
    public var highlightAlpha: Float = 0.45f
        set(value) = invalidating(field, value) { field = it }

    /** Gain for the half-vector specular lobe. */
    public var specularStrength: Float = 1f
        set(value) = invalidating(field, value) { field = it }

    /** Gain for the height-field Fresnel edge response. */
    public var fresnelStrength: Float = 0.85f
        set(value) = invalidating(field, value) { field = it }

    /** Gain for the thin inner compression shadow near the rounded edge. */
    public var innerShadowStrength: Float = 0.18f
        set(value) = invalidating(field, value) { field = it }

    public var referenceOuterShadowAlpha: Float = 0f
        set(value) = invalidating(field, value.coerceIn(0f, 1f), GlassDirtyKind.MATERIAL_DIRTY) { field = it }
    public var referenceOuterShadowRadiusDp: Float = 0f
        set(value) = invalidating(field, value.coerceAtLeast(0f), GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var referenceOuterShadowOffsetYDp: Float = 0f
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Thickness of the specular rim in dp. */
    public var highlightWidthDp: Float = 2f
        set(value) = invalidating(field, value) { field = it }

    /** Screen-space angle the rim light comes from, in degrees. */
    public var lightAngleDegrees: Float = 245f
        set(value) = invalidating(field, value) { field = it }

    /** Scrim color used by the lowest tiers. */
    @setparam:ColorInt
    public var fallbackScrimColor: Int = DEFAULT_SCRIM_COLOR
        set(value) = invalidating(field, value) { field = it }

    /** When true the glass answers touch with the gel press response. */
    public var isGlassInteractive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) resetNativePress()
        }

    /**
     * Touch forwarded from the JS source: phase (0 down, 1 move, 2 up, 3 cancel)
     * and the pointer position in this view's px. See
     * [com.newhu.liquidglass.motion.GlassMotionDriver.applyPointerEvent] for why the
     * event, and not a progress value, crosses the bridge.
     */
    public fun forwardPointer(phase: Int, x: Float, y: Float, eventTimeMillis: Long) {
        if (!useV3Engine) return
        if (!com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT)) return
        forwardedPointerX = x
        forwardedPointerY = y
        engine.motion.applyPointerEvent(phase, x, y, eventTimeMillis)
        if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) applyInteractionTransform()
        host.invalidate()
    }

    /**
     * Knob value channel: travel along the track in px, and the track length.
     *
     * A switch or slider's lens is positioned by a value, not by where a pointer is,
     * so it cannot use [forwardPointer]'s offset. The driver springs to the target
     * and the renderer reads the result, which keeps the value's motion in the same
     * integrator as the press and the shear.
     */
    private var pendingValueTravel = 0f
    private var pendingValueTrackLength = 0f
    private var pendingValueAnimate = true
    private var pendingValueKeepPressed = false
    private var pendingValueVelocity = 0f
    private var pendingValueDirty = false
    private var pendingValueSnap = false

    /**
     * Applies the last value the control reported, if a driver can take it yet.
     *
     * Separated from [forwardValue] because the two can arrive in either order: a
     * controlled slider publishes its value during layout, which happens before the
     * first draw installs the material that creates the driver.
     */
    private fun applyPendingValue() {
        if (!pendingValueDirty) return
        val motion = engine.motion
        if (motion.kindOf() == com.newhu.liquidglass.motion.GlassInteractionKind.STATIC) return
        pendingValueDirty = false
        when {
            pendingValueSnap -> motion.snapValueTravel(pendingValueTravel, pendingValueTrackLength)
            pendingValueAnimate && pendingValueKeepPressed -> {
                motion.press()
                motion.animateValueTravel(pendingValueTravel, pendingValueTrackLength, pendingValueVelocity)
            }
            pendingValueAnimate -> {
                motion.release()
                motion.animateValueTravel(pendingValueTravel, pendingValueTrackLength, pendingValueVelocity)
            }
            else -> {
                motion.press()
                motion.dragValueTravel(pendingValueTravel, pendingValueTrackLength)
            }
        }
    }

    public fun forwardValue(
        travel: Float,
        trackLength: Float,
        animate: Boolean,
        velocity: Float = 0f,
        keepPressed: Boolean = false,
        snap: Boolean = false,
    ) {
        if (!useV3Engine) return
        if (!com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT)) return
        // Recorded unconditionally. A prop can arrive before the first draw has
        // installed the material, and the material is what gives the host a driver of
        // the right kind; applying the value to a STATIC driver would be dropped and
        // the control would open at rest and never correct itself. The pending value is
        // replayed by drawWithV3Engine once a driver for a travelling kind exists.
        pendingValueTravel = travel
        pendingValueTrackLength = trackLength
        pendingValueAnimate = animate
        pendingValueKeepPressed = keepPressed
        pendingValueVelocity = velocity
        pendingValueDirty = true
        pendingValueSnap = snap
        applyPendingValue()
        host.invalidate()
    }

    /** Keep a cropped backdrop region current while an interactive lens is mounted. */
    public var continuousBackdrop: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            host.invalidate()
            if (value) provider?.requestCaptureFrame()
        }

    /** Optional UI-thread velocity overrides, normalized to -1..1. */
    public var motionX: Float? = null
        set(value) = invalidating(field, value?.coerceIn(-1f, 1f), GlassDirtyKind.OPTICS_DIRTY) { field = it }
    public var motionY: Float? = null
        set(value) = invalidating(field, value?.coerceIn(-1f, 1f), GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Development-only view of the displaced backdrop without material lighting. */
    public var displacementOnlyDebug: Boolean = false
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    public var sdfDisplacementMapDebug: Boolean = false
        set(value) = invalidating(field, value, GlassDirtyKind.OPTICS_DIRTY) { field = it }

    /** Optional fidelity cap (accessibility, battery, tests). */
    public var tierOverride: GlassRenderTier? = null
        set(value) = invalidating(field, value) { field = it }

    public fun onHostAttached() {
        provider?.registerConsumer(host)
    }

    /** Rebuild host-linked RenderNode and RenderEffect state after window resume. */
    public fun onHostBecameVisible() {
        renderer.invalidateHostAttachment()
        host.invalidate()
    }

    public fun onHostDetached() {
        provider?.unregisterConsumer(host)
        resetNativePress()
        renderer.release()
        engine.release()
    }

    private fun resetNativePress() {
        host.removeCallbacks(pressAnimationFrame)
        host.removeCallbacks(externalPressPointerBaselineFrame)
        externalPressAwaitingPointerBaseline = false
        pressStartedAtNanos = 0L
        pointerDown = false
        externalButtonProgress = 0f
        pressAmount = 0f
        pressVelocity = 0f
        pressTarget = 0f
        pressStartValue = 0f
        pressStartVelocity = 0f
        dragX = 0f
        dragY = 0f
        dragTargetX = 0f
        dragTargetY = 0f
        dragStartValueX = 0f
        dragStartValueY = 0f
        dragStartVelocityX = 0f
        dragStartVelocityY = 0f
        dragVelocityX = 0f
        dragVelocityY = 0f
        pointerVelocityXDpPerSecond = 0f
        pointerVelocityYDpPerSecond = 0f
        applyInteractionTransform()
        host.invalidate()
    }

    /** Observes (never consumes) touch for the gel press response. */
    public fun handleTouch(event: MotionEvent) {
        if (!isGlassInteractive) return
        // The v3 engine owns the motion when it is drawing. Letting both run was the
        // defect the previous chain had: the JS layer set its progress instantly while
        // this controller ran its own spring, so two systems fought for the same
        // value and the surface visibly doubled its response. Only one may own it.
        if (useV3Engine && com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT)) {
            if (handleTouchWithV3Engine(event)) return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointerDown = true
                pressX = event.x
                pressY = event.y
                if (referenceInteractionProfile == 0) {
                    // The reference snaps the press position to the new
                    // pointer on down; only the later release springs home.
                    dragStartX = event.x
                    dragStartY = event.y
                    dragX = 0f
                    dragY = 0f
                    dragTargetX = 0f
                    dragTargetY = 0f
                    dragVelocityX = 0f
                    dragVelocityY = 0f
                }
                animatePress(target = 1f)
            }
            MotionEvent.ACTION_MOVE -> {
                pressX = event.x
                pressY = event.y
                if (pointerDown && referenceInteractionProfile == 0) {
                    // InteractiveHighlight follows the finger directly while
                    // pressed. Its positional spring is only used on release.
                    dragX = event.x - dragStartX
                    dragY = event.y - dragStartY
                    dragTargetX = dragX
                    dragTargetY = dragY
                    dragVelocityX = 0f
                    dragVelocityY = 0f
                    applyInteractionTransform()
                    reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
                    host.invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pointerDown = false
                animatePress(target = 0f)
            }
        }
    }

    /**
     * Drives the v3 motion driver from a touch.
     *
     * Returns false when the engine cannot run, so the caller falls through to the
     * compatibility path rather than the surface going inert.
     */
    private fun handleTouchWithV3Engine(event: MotionEvent): Boolean {
        val driver = engine.motion
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                driver.setSize(host.width.toFloat(), host.height.toFloat())
                driver.onPointerDown(event.x, event.y, event.eventTime)
            }
            MotionEvent.ACTION_MOVE -> driver.onPointerMove(event.x, event.y, event.eventTime)
            MotionEvent.ACTION_UP -> driver.onPointerUp(event.eventTime)
            MotionEvent.ACTION_CANCEL -> driver.onPointerCancel()
            else -> return false
        }
        // The driver advances on its own Choreographer callback and calls back here
        // per frame; invalidating once per touch event keeps the surface live without
        // making the traversal the animation clock.
        host.invalidate()
        return true
    }

    private fun beginExternalButtonPress() {
        host.removeCallbacks(externalPressPointerBaselineFrame)
        externalPressAwaitingPointerBaseline = true
        dragX = 0f
        dragY = 0f
        dragTargetX = 0f
        dragTargetY = 0f
        dragVelocityX = 0f
        dragVelocityY = 0f
        pointerVelocityXDpPerSecond = 0f
        pointerVelocityYDpPerSecond = 0f
        pointerDown = true
        // Keep the initial press stationary until the current Reanimated
        // coordinates have both had a chance to reach the native view.
        pressX = 0f
        pressY = 0f
        host.postOnAnimation(externalPressPointerBaselineFrame)
        animatePress(1f)
    }

    private fun captureExternalPressPointerBaseline() {
        externalPressAwaitingPointerBaseline = false
        val density = host.resources.displayMetrics.density
        pressX = interactionPointXDp * density
        pressY = interactionPointYDp * density
        dragStartX = pressX
        dragStartY = pressY
        dragX = 0f
        dragY = 0f
        dragTargetX = 0f
        dragTargetY = 0f
        dragVelocityX = 0f
        dragVelocityY = 0f
        pointerVelocityXDpPerSecond = 0f
        pointerVelocityYDpPerSecond = 0f
        applyInteractionTransform()
        reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
        host.invalidate()
    }

    private fun endExternalButtonPress() {
        if (!pointerDown) return
        if (externalPressAwaitingPointerBaseline) {
            host.removeCallbacks(externalPressPointerBaselineFrame)
            captureExternalPressPointerBaseline()
        }
        pointerDown = false
        // The pinned reference snaps the pointer position during movement and
        // releases it to a 300/0.5 spring with zero inherited pointer speed.
        animatePress(target = 0f)
    }

    private fun updateExternalButtonPointer() {
        if (!pointerDown || referenceInteractionProfile != 0) return
        if (externalPressAwaitingPointerBaseline) return
        val density = host.resources.displayMetrics.density
        pressX = interactionPointXDp * density
        pressY = interactionPointYDp * density
        dragX = pressX - dragStartX
        dragY = pressY - dragStartY
        dragTargetX = dragX
        dragTargetY = dragY
        applyInteractionTransform()
        reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
        host.invalidate()
    }

    /** Draws the glass into [canvas]; call before the host's children draw. */
    /** Packs this surface's reference parameters for the shared multi-shape pass. */
    private val sharedPassSnapshot = FloatArray(com.newhu.liquidglass.core.SharedGlassPass.VALUE_COUNT)
    private var sharedPassSnapshotReady = false

    /**
     * Recomputes this surface's shared-pass parameters without drawing anything.
     *
     * The pass needs the numbers before the surface has ever painted: on a page that
     * draws once, waiting for a draw means the first - and only - pass attempt finds
     * nothing and the page falls back to per-surface rendering for good.
     */
    fun refreshSharedPassSnapshot() {
        if (!com.newhu.liquidglass.core.SharedGlassPass.ENABLED) return
        if (host.width <= 0 || host.height <= 0) return
        val built = buildFrame()
        if (built.widthPx <= 0f || built.heightPx <= 0f) return
        com.newhu.liquidglass.core.shader.ReferenceGlassUniforms.fill(
            built,
            renderer.opticalInsets(built),
            sharedPassSnapshot,
        )
        sharedPassSnapshotReady = true
    }

    fun sharedPassValues(out: FloatArray): Boolean {
        if (sharedPassSnapshotReady) {
            sharedPassSnapshot.copyInto(out)
            return true
        }
        val frame = renderer.lastFrame ?: return false
        val insets = renderer.lastInsets ?: return false
        com.newhu.liquidglass.core.shader.ReferenceGlassUniforms.fill(frame, insets, out)
        return true
    }

    internal fun sharedPassFrame(): Pair<GlassFrame, com.newhu.liquidglass.core.GlassOpticalInsets>? {
        val frame = renderer.lastFrame ?: return null
        val insets = renderer.lastInsets ?: return null
        return frame to insets
    }

    public fun draw(canvas: Canvas) {
        if (host.width < 1 || host.height < 1) return
        if (PASS_SAMPLE_AUDIT && passSampleAuditDone.add(System.identityHashCode(host))) {
            host.getLocationInWindow(locationSelf)
            android.util.Log.i(
                "GlassPassAudit",
                "host=${locationSelf[0]},${locationSelf[1]} ${host.width}x${host.height}" +
                    " provider=${provider != null} recording=${provider?.hasRecording}" +
                    " scene=${provider?.contentRenderNode?.width}x${provider?.contentRenderNode?.height}" +
                    " region=${provider?.renderNodeFor(host)?.width}x${provider?.renderNodeFor(host)?.height}" +
                    " origin=${provider?.recordedOriginXFor(host)},${provider?.recordedOriginYFor(host)}" +
                    " pass=${com.newhu.liquidglass.core.SharedGlassPass.ENABLED}",
            )
        }
        LiquidGlassPerfTelemetry.consumerDraw()
        if (continuousBackdrop) provider?.requestCaptureFrame()
        val frame = buildFrame()
        val backdrop = provider
        val needsExtendedReferenceSource = frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY && (
            frame.referenceInteractionProfile == 1 ||
                ((frame.referenceInteractionProfile == 0 || frame.referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) && frame.interactionProgress > 0.001f) ||
                abs(frame.contentScaleX - 1f) > 0.001f || abs(frame.contentScaleY - 1f) > 0.001f ||
                abs(frame.contentOffsetXPx) > 0.5f || abs(frame.contentOffsetYPx) > 0.5f
            )
        if (LiquidGlassTrace.isEnabled() && !referenceSampleAuditLogged && needsExtendedReferenceSource && backdrop?.hasRecording == true && backdrop.contentRenderNode != null) {
            host.getLocationInWindow(locationSelf)
            backdrop?.sourceView?.getLocationInWindow(locationProvider)
            android.util.Log.i(
                "GlassSampleAudit",
                "host=${locationSelf[0]},${locationSelf[1]} ${host.width}x${host.height} provider=${locationProvider[0]},${locationProvider[1]} " +
                    "${backdrop?.sourceView?.width}x${backdrop?.sourceView?.height} recording=${backdrop.hasRecording} origin=${backdrop.recordedOriginXFor(host)},${backdrop.recordedOriginYFor(host)} " +
                    "frame=${frame.relativeX},${frame.relativeY} size=${frame.widthPx}x${frame.heightPx} " +
                    "contentScale=${frame.contentScaleX},${frame.contentScaleY} layerScale=${frame.layerScaleX},${frame.layerScaleY} " +
                    "hostScale=${host.scaleX},${host.scaleY} pressAmount=$pressAmount progress=${frame.interactionProgress} " +
                    "offsetPx=${frame.contentOffsetXPx},${frame.contentOffsetYPx} " +
                    "region=${backdrop?.renderNodeFor(host)?.width}x${backdrop?.renderNodeFor(host)?.height} " +
                    "full=${backdrop?.contentRenderNode?.width}x${backdrop?.contentRenderNode?.height}"
            )
            referenceSampleAuditLogged = true
        }
        val referenceBlurRequest =
            Build.VERSION.SDK_INT >= 33 && frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY
        if (LiquidGlassTrace.isEnabled()) {
            LiquidGlassTrace.counter("referenceBlurOpticsModel", if (frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY) 1L else 0L)
            LiquidGlassTrace.counter("referenceBlurRequestEnabled", if (referenceBlurRequest) 1L else 0L)
            LiquidGlassTrace.counter("referenceBlurProviderPresent", if (backdrop != null) 1L else 0L)
            LiquidGlassTrace.counter("referenceBlurRadiusMilliDp", (frame.blurRadiusPx / frame.densityScale * 1000f).toLong())
        }
        val sharedBlurredSource = if (referenceBlurRequest) {
            backdrop?.referenceBlurredSourceFor(host, frame.blurRadiusPx)
        } else {
            null
        }
        if (LiquidGlassTrace.isEnabled()) {
            LiquidGlassTrace.counter("referenceBlurSourceAvailable", if (sharedBlurredSource != null) 1L else 0L)
        }
        if (sharedBlurredSource != null) {
            frame.relativeX = relativePosition[0] - sharedBlurredSource.originX
            frame.relativeY = relativePosition[1] - sharedBlurredSource.originY
            frame.backdropAlreadyBlurred = true
            if (PASS_SAMPLE_AUDIT && passSampleAuditTick++ % 30 == 0) {
                android.util.Log.i(
                    "GlassPassAudit",
                    "blur host=${host.width}x${host.height} rel=${relativePosition[0].toInt()},${relativePosition[1].toInt()} " +
                        "srcOrigin=${sharedBlurredSource.originX},${sharedBlurredSource.originY} " +
                        "src=${sharedBlurredSource.node.width}x${sharedBlurredSource.node.height} " +
                        "recOriginY=" + (provider?.recordedOriginYFor(host) ?: -1),
                )
            }
        }
        // CombinedBackdrop controls and explicit optical sample transforms can
        // read outside a consumer-sized crop. Use the shared provider recording
        // for those cases, with frame coordinates anchored to that node.
        if (PASS_SAMPLE_AUDIT && sharedBlurredSource == null && passSampleAuditTick++ % 30 == 0) {
            android.util.Log.i(
                "GlassPassAudit",
                "noblur host=${host.width}x${host.height} recording=${provider?.hasRecording} " +
                    "scene=${provider?.contentRenderNode?.width}x${provider?.contentRenderNode?.height} " +
                    "region=${provider?.renderNodeFor(host)?.width}x${provider?.renderNodeFor(host)?.height} " +
                    "fullRef=" + (needsExtendedReferenceSource || sharedSourceSampling),
            )
        }
        val useFullReferenceSource = sharedBlurredSource == null && (needsExtendedReferenceSource || sharedSourceSampling)
        if (useFullReferenceSource) {
            frame.relativeX = relativePosition[0] - (backdrop?.recordedOriginX ?: 0)
            frame.relativeY = relativePosition[1] - (backdrop?.recordedOriginY ?: 0)
        }
        var providerNode = when {
            sharedBlurredSource != null -> sharedBlurredSource.node
            Build.VERSION.SDK_INT < 29 -> null
            useFullReferenceSource -> backdrop?.contentRenderNode
            else -> backdrop?.renderNodeFor(host)
        }
        val sceneRevision = when {
            sharedBlurredSource != null -> sharedBlurredSource.revision
            else -> backdrop?.renderRevisionFor(host) ?: -1L
        }
        // GPU texture of the already-recorded scene: when it is ready the glass is
        // drawn by one direct shader pass (no RenderNode re-record, no offscreen
        // RenderEffect layers). Fall back silently to the node path otherwise.
        var sceneShader: android.graphics.BitmapShader? = sharedBlurredSource?.shader
        if (sceneShader == null && sharedBlurredSource == null && Build.VERSION.SDK_INT >= 33 &&
            backdrop != null && frame.blurRadiusPx <= 0.05f && frame.shapeMaskText == null &&
            frame.progressiveBlurIntensity <= 0.001f
        ) {
            val contentShader = backdrop.contentShaderFor(host)
            val fullNode = backdrop.contentRenderNode
            if (contentShader != null && fullNode != null) {
                sceneShader = contentShader
                providerNode = fullNode
                frame.relativeX = relativePosition[0] - backdrop.contentOriginXFor(host)
                frame.relativeY = relativePosition[1] - backdrop.contentOriginYFor(host)
            }
        }

        if (sharedSceneCaptureProbe && Build.VERSION.SDK_INT >= 29 && providerNode != null) {
            val bucket = System.nanoTime() / 8_000_000L
            if (bucket != captureProbeBucket) {
                captureProbeBucket = bucket
                val probe = captureProbe ?: com.newhu.liquidglass.backdrop.internal.SharedSceneCapture("probe", scale = 3)
                    .also {
                        captureProbe = it
                        android.util.Log.i("LiquidGlassCapture", "probe created, node=${providerNode.width}x${providerNode.height}")
                    }
                probe.capture(providerNode, providerNode.width, providerNode.height)
                if (captureProbeBucket % 120L == 0L) {
                    android.util.Log.i(
                        "LiquidGlassCapture",
                        "probe captured=${probe.captured} empty=${probe.emptyCaptures} ready=${probe.isReady}",
                    )
                }
            }
        }
        val tier = GlassRenderTier.select(Build.VERSION.SDK_INT, tierOverride)
        val canSample = canvas.isHardwareAccelerated &&
            backdrop?.hasRecording == true && providerNode != null
        if (canSample) LiquidGlassPerfTelemetry.backdropSample()

        // The v3 engine is tried first. It returns false when it cannot run — an
        // API level below 33, a shader that failed to link, or no scene to sample
        // — and the older tiers below it stay as the compatibility path so a
        // device that cannot run AGSL still shows a plausible surface.
        if (canSample && useV3Engine && drawWithV3Engine(canvas, providerNode!!, frame, sceneRevision, sceneShader)) {
            return
        }

        when {
            canSample && tier == GlassRenderTier.SHADER && Build.VERSION.SDK_INT >= 33 ->
                renderer.drawEffectGlass(canvas, providerNode!!, frame, useShader = true, sceneShader = sceneShader)
            canSample && tier != GlassRenderTier.SCRIM && Build.VERSION.SDK_INT >= 31 ->
                renderer.drawEffectGlass(canvas, providerNode!!, frame, useShader = false)
            canSample && Build.VERSION.SDK_INT >= 29 ->
                renderer.drawBackdropScrim(canvas, providerNode!!, frame, resolveScrimColor())
            else ->
                renderer.drawPlainScrim(canvas, frame, resolveScrimColor())
        }
    }

    /**
     * Draws through the v3 optical core.
     *
     * The controller still owns the coordinate story: it resolves where the
     * recorded scene's origin sits relative to this surface and hands that to the
     * engine. The engine never queries the ViewTree, so the window/provider/
     * recorded-origin/scroll-offset conversions stay in one place instead of being
     * re-derived in two.
     */
    private fun drawWithV3Engine(
        canvas: Canvas,
        providerNode: RenderNode,
        frame: GlassFrame,
        sceneRevision: Long,
        sceneShader: android.graphics.BitmapShader? = null,
    ): Boolean {
        // The optical core currently renders only its analytic capsule/rounded
        // rectangle geometry. Custom text masks are rasterized by the reference
        // shader path below; letting the core claim this frame silently paints
        // the enclosing rectangle instead of the glyph silhouette.
        if (frame.shapeMaskText != null || frame.progressiveBlurIntensity > 0.001f) return false
        if (!com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT)) {
            return false
        }
        val density = frame.densityScale.coerceAtLeast(0.01f)
        engine.setSize(frame.widthPx, frame.heightPx)
        val effectiveRadiusDp = if (cornerRadiusDp < 0f) {
            com.newhu.liquidglass.optics.GlassMaterial.RADIUS_CAPSULE
        } else {
            cornerRadiusDp
        }
        engine.setCornerRadiusDp(effectiveRadiusDp)
        val material = cachedV3Material ?: engine.materialFromLegacy(
            cornerRadiusDp = effectiveRadiusDp,
            blurRadiusDp = blurRadiusDp,
            refractionHeightDp = refractionHeightDp,
            refractionAmountDp = refractionAmountDp,
            depthEffect = referenceDepthEffect,
            chromaticAberration = chromaticAberration > 0.5f,
            saturation = saturation,
            brightness = brightness,
            contrast = contrast,
            tintColor = glassTintColor,
            surfaceColor = glassSurfaceColor,
            highlightStyle = referenceHighlightStyle,
            highlightColor = referenceHighlightColor,
            highlightFalloff = referenceHighlightFalloff,
            highlightWidthDp = highlightWidthDp,
            highlightAlpha = highlightAlpha,
            innerShadowAlpha = innerShadowStrength,
            innerShadowRadiusDp = 4f,
            outerShadowAlpha = referenceOuterShadowAlpha,
            outerShadowRadiusDp = referenceOuterShadowRadiusDp,
            outerShadowOffsetYDp = referenceOuterShadowOffsetYDp,
            interactionProfile = referenceInteractionProfile,
        ).also { cachedV3Material = it }
        engine.setMaterial(material)
        // A toggle or slider surface asks for the reference's own composite: one pass
        // that lerps the rail colour by the value, places the thumb by it, samples a
        // scaled copy of the rail and fades the idle white overlay. That pass already
        // exists in `ReferenceParityGlassShader`, and the v3 core implements a generic
        // single-shape optic with no notion of a value or a second layer.
        //
        // The material has been installed above on purpose: installing it is what
        // creates this host's motion driver with the travelling kind, so the springs
        // that animate the value and the press are already running by the time the
        // parity shader reads them. Only the drawing is delegated.
        if (frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY && frame.referenceInteractionProfile in 1..3) {
            applyPendingValue()
            return false
        }
        engine.setContentScale(frame.contentScaleX, frame.contentScaleY)
        engine.setContentOffset(frame.contentOffsetXPx, frame.contentOffsetYPx)
        val isButton = frame.referenceInteractionProfile == REFERENCE_PROFILE_BUTTON
        // A reference button's View is scaled/translated by Android; the sampled scene
        // must stay fixed on screen, so compensate inside the shader (same law as the
        // legacy parity shader's layerScale / layerTranslation).
        if (isButton) {
            engine.setSceneScale(frame.layerScaleX, frame.layerScaleY)
            engine.setPressGlow(frame.pressAmount, frame.pressX, frame.pressY)
        } else {
            engine.setSceneScale(1f, 1f)
            engine.setPressGlow(0f, 0f, 0f)
        }
        engine.setScene(
            providerNode,
            frame.relativeX + if (isButton) frame.layerTranslationXPx else 0f,
            frame.relativeY + if (isButton) frame.layerTranslationYPx else 0f,
            backdropAlreadyBlurred = frame.backdropAlreadyBlurred,
            sceneRevision = sceneRevision,
            sceneShader = sceneShader,
        )

        // The engine's motion driver is the single owner of interaction state when
        // it is running. Overwriting its state from the controller's own springs — as
        // this method used to — meant the driver advanced correct values every frame
        // and they were discarded before the draw, so the AGSL path never saw its own
        // animation and the frame progress came from a second spring elsewhere.
        //
        // The controller's values are only used as a seed when the driver has never
        // been touched, which is the case for surfaces driven purely from JS props
        // (toggles, sliders, tab lenses) rather than from native touch.
        val driver = engine.motion
        if (!driver.hasInput) {
            val motionState = driver.state
            motionState.pressProgress = frame.interactionProgress.coerceIn(0f, 1f)
            motionState.opticalProgress = frame.interactionProgress.coerceIn(0f, 1f)
            motionState.pointerX = dragX / density
            motionState.pointerY = dragY / density
            motionState.velocityX = dragVelocityX / density
            motionState.velocityY = dragVelocityY / density
        }
        // The driver resolves the deformation (button tanh translation plus the
        // directional stretch, or the knob shear). Its scale is what the layer must
        // draw with so the silhouette matches the band and the highlight the shader
        // computes from the same press progress.
        // The canvas owns the deformation transform, so the shader must see an
        // unscaled layer or it would divide the scale out a second time and the
        // squash would cancel itself.
        engine.setLayerScale(1f, 1f)

        val beforeCreations = engine.chainEffectCreations
        engine.drawShadow(canvas)
        val drew = engine.draw(canvas)
        if (drew && engine.chainEffectCreations != beforeCreations) {
            LiquidGlassPerfTelemetry.effectBuild()
        }
        return drew
    }

    private fun buildFrame(): GlassFrame {
        val density = host.resources.displayMetrics.density
        val width = host.width.toFloat()
        val height = host.height.toFloat()
        val maxRadius = min(width, height) / 2f
        val cornerRadiusPx = if (cornerRadiusDp < 0f) {
            maxRadius
        } else {
            min(cornerRadiusDp * density, maxRadius)
        }
        val relative = relativeToProvider()
        updateMotion(relative)
        val backdrop = provider
        val recordedOriginX = backdrop?.recordedOriginXFor(host) ?: 0
        val recordedOriginY = backdrop?.recordedOriginYFor(host) ?: 0
        frame.widthPx = width
        frame.heightPx = height
        frame.cornerRadiusPx = cornerRadiusPx
        frame.shapeMaskText = shapeMaskText
        frame.shapeMaskFontSizePx = shapeMaskFontSizeDp * density
        frame.shapeMaskFontWeight = shapeMaskFontWeight
        frame.progressiveBlurIntensity = progressiveBlurIntensity
        frame.densityScale = density
        frame.opticsModel = opticsModel
        frame.dispersion = chromaticAberration
        frame.sdfScaleLens = sdfScaleLens
        frame.blurRadiusPx = blurRadiusDp * density
        frame.backdropAlreadyBlurred = false
        frame.refractionHeightPx = refractionHeightDp * density
        frame.refractionAmountPx = refractionAmountDp * density
        frame.referenceDepthEffect = referenceDepthEffect
        frame.bodyRefractionAmountPx = bodyRefractionAmountDp * density
        frame.contentScaleX = referenceContentScaleX
        frame.contentScaleY = referenceContentScaleY
        frame.contentOffsetXPx = referenceSampleOffsetXDp * density
        frame.contentOffsetYPx = referenceSampleOffsetYDp * density
        // For a value-driven control the press belongs to the motion driver, which
        // integrates it alongside the value. Reading the controller's own press
        // spring here as well would give the same quantity two authors and make the
        // thumb's scale disagree with the rail it magnifies.
        val driverOwnsPress = useV3Engine &&
            com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT) &&
            referenceInteractionProfile != 0 && engine.motion.hasInput
        frame.interactionProgress = if (driverOwnsPress) {
            engine.motion.state.pressProgress
        } else {
            maxOf(interactionProgress, pressAmount)
        }
        val buttonDriverOwnsMotion = hasReferenceButtonMotion()
        val interactionScale = if (buttonDriverOwnsMotion) {
            Pair(engine.motion.state.deformationScaleX, engine.motion.state.deformationScaleY)
        } else {
            interactionScale()
        }
        if (buttonDriverOwnsMotion) applyInteractionTransform()
        frame.layerScaleX = interactionScale.first
        frame.layerScaleY = interactionScale.second
        // A travelling knob's offset belongs to the motion state, which is the single
        // writer of the value. Reading it here rather than trusting host.translationX
        // means a knob that was never touched still opens at its value: a controlled
        // slider publishes a value during layout, before any gesture exists.
        val motionKind = engine.motion.kindOf()
        // TAB_LENS belongs here with the other travelling knobs: its View moves by the
        // same motion state, and leaving it out pinned the tab lens to the first tab
        // forever — measured on device, native received travel=820.5 while the lens
        // stayed put and the accent copy showed through a glass parked at tab 0.
        val travels = motionKind == com.newhu.liquidglass.motion.GlassInteractionKind.SLIDER_KNOB ||
            motionKind == com.newhu.liquidglass.motion.GlassInteractionKind.TOGGLE_KNOB ||
            motionKind == com.newhu.liquidglass.motion.GlassInteractionKind.TAB_LENS
        if (travels && useV3Engine) {
            host.translationX = engine.motion.state.translationX
            host.translationY = engine.motion.state.translationY
        }
        frame.layerTranslationXPx = host.translationX
        frame.layerTranslationYPx = host.translationY
        frame.saturation = saturation
        frame.brightness = brightness
        frame.contrast = contrast
        frame.tintColor = glassTintColor
        frame.tintAlpha = tintAlpha
        frame.surfaceColor = glassSurfaceColor
        frame.referenceHighlightStyle = referenceHighlightStyle
        frame.referenceHighlightFalloff = referenceHighlightFalloff
        frame.referenceHighlightColor = referenceHighlightColor
        frame.referenceInteractionProfile = referenceInteractionProfile
        // The rail's colour, the thumb's offset and the magnified track all read this
        // one fraction. Taking it from the motion driver keeps them on the same spring
        // as the press: previously the fraction came from a JS shared value and the
        // press from a native spring, so a release animated the two independently and
        // the colour arrived before the thumb.
        frame.referenceToggleFraction = if (useV3Engine &&
            com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT) &&
            referenceInteractionProfile != 0 && engine.motion.hasInput
        ) {
            engine.motion.state.selectionProgress
        } else {
            referenceToggleFraction
        }
        frame.referenceToggleTrackColorOff = referenceToggleTrackColorOff ?: Color.TRANSPARENT
        frame.referenceToggleTrackColorOn = referenceToggleTrackColorOn ?: Color.TRANSPARENT
        frame.referenceToggleTrackWidthPx = referenceToggleTrackWidthDp * density
        frame.referenceToggleTrackHeightPx = referenceToggleTrackHeightDp * density
        frame.referenceToggleUseSolidBackdropColor = referenceToggleSolidBackdropColor != null
        frame.referenceToggleSolidBackdropColor = referenceToggleSolidBackdropColor ?: Color.TRANSPARENT
        frame.referenceToggleBackdropEnabled = referenceInteractionProfile == 1 &&
            referenceToggleTrackColorOff != null && referenceToggleTrackColorOn != null &&
            referenceToggleTrackWidthDp > 0f && referenceToggleTrackHeightDp > 0f
        frame.referenceOverlayColor = Color.TRANSPARENT
        frame.referenceOverlayAlpha = 0f
        frame.referenceOverlayBlackAlpha = 0f
        frame.chromaticAberration = chromaticAberration
        frame.noiseAlpha = noiseAlpha
        frame.highlightAlpha = if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) {
            highlightAlpha
        } else {
            highlightAlpha * (1f + pressAmount * 0.4f)
        }
        frame.specularStrength = specularStrength
        frame.fresnelStrength = fresnelStrength
        frame.innerShadowStrength = innerShadowStrength
        frame.outerShadowAlpha = referenceOuterShadowAlpha
        frame.outerShadowRadiusPx = referenceOuterShadowRadiusDp * density
        frame.outerShadowOffsetYPx = referenceOuterShadowOffsetYDp * density
        frame.highlightWidthPx = highlightWidthDp * density
        if (opticsModel == GlassOpticsModel.REFERENCE_PARITY) {
            val progress = frame.interactionProgress.coerceIn(0f, 1f)
            when (referenceInteractionProfile) {
                1, 2 -> {
                    // Toggle and slider backdrops remain at scene coordinates;
                    // the reference shader composites their optional scaled
                    // track layer independently around the current thumb.
                    frame.contentScaleX = 1f
                    frame.contentScaleY = 1f
                    frame.blurRadiusPx = blurRadiusDp * density * (1f - progress)
                    frame.refractionHeightPx *= progress
                    frame.refractionAmountPx *= progress
                    frame.highlightAlpha = highlightAlpha * progress
                    frame.innerShadowStrength *= progress
                    // The reference body has surfaceAlpha=0. Its solid white
                    // idle pebble is a POST-body SrcOver overlay, fading to
                    // zero while pressed, after any backdrop/inner shadow.
                    frame.referenceOverlayColor = Color.WHITE
                    frame.referenceOverlayAlpha = 1f - progress
                    frame.surfaceColor = Color.TRANSPARENT
                }
                3 -> {
                    // Both pinned references multiply lens depth/amount by
                    // press progress. Full refraction at rest pulled a second
                    // copy of the selected glyph into the capsule's top edge.
                    frame.blurRadiusPx = 0f
                    frame.refractionHeightPx *= progress
                    frame.refractionAmountPx *= progress
                    frame.highlightAlpha = highlightAlpha * progress
                    frame.innerShadowStrength *= progress
                    frame.outerShadowAlpha *= progress
                    // Reference indicator: 10% theme-aware idle dim overlay
                    // fades out, with a 3% black wash fading in on press.
                    frame.referenceOverlayColor = glassSurfaceColor
                    frame.referenceOverlayAlpha = Color.alpha(glassSurfaceColor) / 255f * (1f - progress)
                    frame.referenceOverlayBlackAlpha = 0.03f * progress
                    frame.surfaceColor = Color.TRANSPARENT
                }
            }
        }
        frame.displacementOnlyDebug = displacementOnlyDebug
        frame.sdfDisplacementMapDebug = sdfDisplacementMapDebug
        frame.lightAngleDegrees = lightAngleDegrees
        frame.pressAmount = if (buttonDriverOwnsMotion) engine.motion.state.pressProgress else pressAmount
        frame.pressX = if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) forwardedPointerX else pressX
        frame.pressY = if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) forwardedPointerY else pressY
        frame.relativeX = relative[0] - recordedOriginX
        frame.relativeY = relative[1] - recordedOriginY
        frame.motionX = motionX ?: derivedMotionX
        frame.motionY = motionY ?: derivedMotionY
        return frame
    }

    private fun updateMotion(relative: FloatArray) {
        val now = System.nanoTime()
        val previousX = previousRelativeX
        val previousY = previousRelativeY
        val elapsedSeconds = (now - previousMotionAtNanos) / 1_000_000_000f
        if (previousX != null && previousY != null &&
            (abs(relative[0] - previousX) > 0.5f || abs(relative[1] - previousY) > 0.5f)
        ) {
            // Cropped providers need a new recording when the consumer moves.
            // Full-scene providers (the Expo/RN host) only need new sampling
            // coordinates, so avoid an otherwise redundant full-page re-record.
            val backdrop = provider
            if (!continuousBackdrop && backdrop?.requiresCaptureOnConsumerMovement == true) {
                backdrop.requestCaptureFrame()
            }
        }
        if (previousX != null && previousY != null && elapsedSeconds in 0.004f..0.12f) {
            val density = host.resources.displayMetrics.density.coerceAtLeast(1f)
            val targetX = (((relative[0] - previousX) / density) / elapsedSeconds / 1800f).coerceIn(-1f, 1f)
            val targetY = (((relative[1] - previousY) / density) / elapsedSeconds / 1800f).coerceIn(-1f, 1f)
            derivedMotionX = derivedMotionX * 0.62f + targetX * 0.38f
            derivedMotionY = derivedMotionY * 0.62f + targetY * 0.38f
        } else if (elapsedSeconds > 0.12f || previousX == null) {
            derivedMotionX = 0f
            derivedMotionY = 0f
        }
        previousRelativeX = relative[0]
        previousRelativeY = relative[1]
        previousMotionAtNanos = now
    }

    private fun relativeToProvider(): FloatArray {
        val backdrop = provider
        if (backdrop == null) {
            relativePosition[0] = 0f
            relativePosition[1] = 0f
            return relativePosition
        }
        val previousX = relativePosition[0]
        val previousY = relativePosition[1]
        LiquidGlassPerfTelemetry.geometryLookup()
        // Keep the consumer's layout origin separate from its own optical
        // press matrix. The shader maps samples through that matrix itself so
        // the sampled scene stays fixed while the glass layer grows.
        locationInWindowWithoutHostTransform(host, locationSelf)
        LiquidGlassPerfTelemetry.geometryLookup()
        backdrop.getCachedSourceWindowOrigin(locationProvider)
        relativePosition[0] = (locationSelf[0] - locationProvider[0]).toFloat()
        relativePosition[1] = (locationSelf[1] - locationProvider[1]).toFloat()
        if (previousX != relativePosition[0] || previousY != relativePosition[1]) {
            if (!continuousBackdrop) {
                backdrop.onConsumerGeometryChanged(
                    host,
                    relativePosition[0].toInt(),
                    relativePosition[1].toInt(),
                )
            }
        }
        return relativePosition
    }

    private fun locationInWindowWithoutHostTransform(view: View, out: IntArray) {
        val parent = view.parent as? View
        if (parent == null) {
            view.getLocationInWindow(out)
            return
        }
        parentToWindow.reset()
        parent.transformMatrixToGlobal(parentToWindow)
        layoutOriginInWindow[0] = (view.left - parent.scrollX).toFloat()
        layoutOriginInWindow[1] = (view.top - parent.scrollY).toFloat()
        parentToWindow.mapPoints(layoutOriginInWindow)
        out[0] = kotlin.math.round(layoutOriginInWindow[0]).toInt()
        out[1] = kotlin.math.round(layoutOriginInWindow[1]).toInt()
    }

    private fun resolveScrimColor(): Int =
        if (Color.alpha(glassTintColor) > 0) glassTintColor else fallbackScrimColor

    private fun animatePress(target: Float, releaseDragVelocityX: Float? = null, releaseDragVelocityY: Float? = null) {
        val now = System.nanoTime()
        advancePressAnimation(now)
        host.removeCallbacks(pressAnimationFrame)
        pressTarget = target
        pressStartValue = pressAmount
        pressStartVelocity = pressVelocity
        pressStartedAtNanos = now
        if (referenceInteractionProfile == 0 && !pointerDown) {
            dragTargetX = 0f
            dragTargetY = 0f
        }
        dragStartValueX = dragX
        dragStartValueY = dragY
        dragStartVelocityX = releaseDragVelocityX ?: dragVelocityX
        dragStartVelocityY = releaseDragVelocityY ?: dragVelocityY
        dragVelocityX = dragStartVelocityX
        dragVelocityY = dragStartVelocityY
        val pressSettled = abs(pressStartValue - target) < SPRING_SETTLE_THRESHOLD && abs(pressVelocity) < SPRING_SETTLE_THRESHOLD
        val dragSettled = referenceInteractionProfile != 0 || (
            abs(dragStartValueX - dragTargetX) < SPRING_SETTLE_THRESHOLD &&
                abs(dragStartValueY - dragTargetY) < SPRING_SETTLE_THRESHOLD &&
                abs(dragVelocityX) < SPRING_SETTLE_THRESHOLD &&
                abs(dragVelocityY) < SPRING_SETTLE_THRESHOLD
            )
        if (pressSettled && dragSettled) {
            pressAmount = target
            pressVelocity = 0f
            pressStartedAtNanos = 0L
            if (referenceInteractionProfile == 0 && !pointerDown) {
                dragX = dragTargetX
                dragY = dragTargetY
                dragVelocityX = 0f
                dragVelocityY = 0f
            }
            applyInteractionTransform()
            reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
            host.invalidate()
            return
        }
        host.postOnAnimation(pressAnimationFrame)
    }

    /** Closed-form spring; a second touch takes over the current velocity. */
    private fun advancePressAnimation(nowNanos: Long): Boolean {
        if (pressStartedAtNanos == 0L) return false
        val elapsed = ((nowNanos - pressStartedAtNanos).coerceAtLeast(0L) / 1_000_000_000.0).toFloat()
        val (stiffness, damping) = when (referenceInteractionProfile) {
            1, 2, 3 -> Pair(CONTROL_SPRING_STIFFNESS, 1f)
            else -> Pair(BUTTON_SPRING_STIFFNESS, BUTTON_SPRING_DAMPING)
        }
        val omega = sqrt(stiffness)
        val x0 = pressStartValue - pressTarget
        val v0 = pressStartVelocity
        val offset: Float
        val velocity: Float
        if (damping >= 1f) {
            val decay = exp(-omega * elapsed)
            offset = x0 * decay + (v0 + omega * x0) * elapsed * decay
            velocity = -omega * x0 * decay + (v0 + omega * x0) * (decay - omega * elapsed * decay)
        } else {
            val omegaD = omega * sqrt(1f - damping * damping)
            val decay = exp(-damping * omega * elapsed)
            val cosWd = cos(omegaD * elapsed)
            val sinWd = sin(omegaD * elapsed)
            val b0 = (v0 + damping * omega * x0) / omegaD
            offset = x0 * decay * cosWd + b0 * decay * sinWd
            velocity = -damping * omega * offset + decay * (-x0 * omegaD * sinWd + b0 * omegaD * cosWd)
        }
        pressAmount = pressTarget + offset
        pressVelocity = velocity
        var dragXSettled = true
        var dragYSettled = true
        if (referenceInteractionProfile == 0) {
            if (pointerDown) {
                // The reference snaps both axes to the active pointer. Do not
                // let the press spring's clock pull the drag point back toward
                // the stale down position while the finger is moving.
                dragX = dragTargetX
                dragY = dragTargetY
                dragVelocityX = 0f
                dragVelocityY = 0f
            } else {
                val dragXResult = springValue(
                    dragStartValueX,
                    dragStartVelocityX,
                    dragTargetX,
                    elapsed,
                    BUTTON_SPRING_DAMPING,
                )
                dragX = dragXResult.first
                dragVelocityX = dragXResult.second
                val dragYResult = springValue(
                    dragStartValueY,
                    dragStartVelocityY,
                    dragTargetY,
                    elapsed,
                    BUTTON_SPRING_DAMPING,
                )
                dragY = dragYResult.first
                dragVelocityY = dragYResult.second
                dragXSettled = abs(dragX - dragTargetX) < SPRING_SETTLE_THRESHOLD && abs(dragVelocityX) < SPRING_SETTLE_THRESHOLD
                dragYSettled = abs(dragY - dragTargetY) < SPRING_SETTLE_THRESHOLD && abs(dragVelocityY) < SPRING_SETTLE_THRESHOLD
            }
        }
        val pressSettled = abs(offset) < SPRING_SETTLE_THRESHOLD && abs(velocity) < SPRING_SETTLE_THRESHOLD
        if (pressSettled && dragXSettled && dragYSettled) {
            pressAmount = pressTarget
            pressVelocity = 0f
            if (referenceInteractionProfile == 0) {
                dragX = dragTargetX
                dragY = dragTargetY
                dragVelocityX = 0f
                dragVelocityY = 0f
            }
            pressStartedAtNanos = 0L
            return false
        }
        return true
    }

    private fun applyInteractionTransform() {
        if (hasReferenceButtonMotion()) {
            val motion = engine.motion.state
            host.translationX = motion.translationX
            host.translationY = motion.translationY
            host.scaleX = motion.deformationScaleX
            host.scaleY = motion.deformationScaleY
            onInteractionTransformUpdated?.invoke(
                host.translationX,
                host.translationY,
                host.scaleX,
                host.scaleY,
            )
            return
        }
        val interactionScale = interactionScale()
        if (referenceInteractionProfile == 0) {
            val width = host.width.toFloat().coerceAtLeast(1f)
            val height = host.height.toFloat().coerceAtLeast(1f)
            val minDimension = min(width, height)
            val safeDimension = minDimension.coerceAtLeast(1f)
            host.translationX = minDimension * kotlin.math.tanh(0.05f * dragX / safeDimension)
            host.translationY = minDimension * kotlin.math.tanh(0.05f * dragY / safeDimension)
            host.scaleX = interactionScale.first
            host.scaleY = interactionScale.second
        } else {
            // A knob's position is the motion state's, not a fixed zero. This branch
            // used to clear the translation every frame, which is correct for a glass
            // that stays where layout put it and wrong for one that travels: the value,
            // the rail fill and the label all advanced while the lens stayed at the
            // rail's start, because this line rewrote what the spring had produced.
            val kindNow = engine.motion.kindOf()
            val travelling = kindNow == com.newhu.liquidglass.motion.GlassInteractionKind.SLIDER_KNOB ||
                kindNow == com.newhu.liquidglass.motion.GlassInteractionKind.TOGGLE_KNOB ||
                kindNow == com.newhu.liquidglass.motion.GlassInteractionKind.TAB_LENS
            if (travelling && useV3Engine) {
                host.translationX = engine.motion.state.translationX
                host.translationY = engine.motion.state.translationY
            } else {
                host.translationX = 0f
                host.translationY = 0f
            }
            host.scaleX = interactionScale.first
            host.scaleY = interactionScale.second
        }
        onInteractionTransformUpdated?.invoke(
            host.translationX,
            host.translationY,
            host.scaleX,
            host.scaleY,
        )
    }

    private fun hasReferenceButtonMotion(): Boolean =
        referenceInteractionProfile == REFERENCE_PROFILE_BUTTON &&
            useV3Engine &&
            com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT) &&
            engine.motion.hasInput

    /** Matches the View graphics-layer transform in applyInteractionTransform(). */
    private fun interactionScale(): Pair<Float, Float> {
        if (referenceInteractionProfile in 1..3) {
            // Toggle/slider (pressedScale = 1.5) and tab lens (78/56) share the
            // native DampedDragAnimation / VelocityTracker deformation spring.
            // Reading it keeps both the View layer and the shader sample map in sync.
            if (useV3Engine &&
                com.newhu.liquidglass.rendering.GlassEngineSelection.supportsEngine(Build.VERSION.SDK_INT) &&
                engine.motion.hasInput
            ) {
                return Pair(engine.motion.state.deformationScaleX, engine.motion.state.deformationScaleY)
            }
            val progress = maxOf(interactionProgress, pressAmount).coerceIn(0f, 1f)
            val maxScale = if (referenceInteractionProfile == 3) 78f / 56f else 1.5f
            val scale = 1f + (maxScale - 1f) * progress
            return Pair(scale, scale)
        }
        if (referenceInteractionProfile != 0) {
            val scale = 1f + 0.025f * pressAmount
            return Pair(scale, scale)
        }
        val width = host.width.toFloat().coerceAtLeast(1f)
        val height = host.height.toFloat().coerceAtLeast(1f)
        val maxDimension = maxOf(width, height)
        val pressScaleRatio = 4f / 48f
        val scale = 1f + pressScaleRatio * pressAmount
        val distance = sqrt(dragX * dragX + dragY * dragY)
        val angle = kotlin.math.atan2(dragY, dragX)
        val widthHeightCap = min(width / height, 1f)
        val heightWidthCap = min(height / width, 1f)
        return Pair(
            scale + pressScaleRatio * abs(kotlin.math.cos(angle) * distance / maxDimension) * widthHeightCap,
            scale + pressScaleRatio * abs(kotlin.math.sin(angle) * distance / maxDimension) * heightWidthCap,
        )
    }

    private fun springValue(
        start: Float,
        startVelocity: Float,
        target: Float,
        elapsed: Float,
        damping: Float,
    ): Pair<Float, Float> {
        val omega = sqrt(BUTTON_SPRING_STIFFNESS)
        val omegaD = omega * sqrt(1f - damping * damping)
        val decay = exp(-damping * omega * elapsed)
        val cosWd = cos(omegaD * elapsed)
        val sinWd = sin(omegaD * elapsed)
        val x0 = start - target
        val b0 = (startVelocity + damping * omega * x0) / omegaD
        val offset = x0 * decay * cosWd + b0 * decay * sinWd
        val velocity = -damping * omega * offset + decay * (-x0 * omegaD * sinWd + b0 * omegaD * cosWd)
        return Pair(target + offset, velocity)
    }

    private companion object {
        const val REFERENCE_PROFILE_BUTTON = 4
        const val BUTTON_SPRING_STIFFNESS = 300f
        const val BUTTON_SPRING_DAMPING = 0.5f
        const val CONTROL_SPRING_STIFFNESS = 1000f
        const val SPRING_SETTLE_THRESHOLD = 0.003f
    }

    private inline fun <T> invalidating(
        old: T,
        new: T,
        kind: GlassDirtyKind = GlassDirtyKind.MATERIAL_DIRTY,
        assign: (T) -> Unit,
    ) {
        if (old != new) {
            assign(new)
            cachedV3Material = null
            when (kind) {
                GlassDirtyKind.SOURCE_CONTENT_DIRTY -> Unit
                GlassDirtyKind.CONSUMER_GEOMETRY_DIRTY -> reportConsumerDirty(GlassBackdropDirtyReason.CONSUMER_GEOMETRY)
                GlassDirtyKind.OPTICS_DIRTY -> reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
                GlassDirtyKind.MATERIAL_DIRTY -> reportConsumerDirty(GlassBackdropDirtyReason.MATERIAL)
            }
            host.invalidate()
        }
    }

    private fun reportConsumerDirty(reason: GlassBackdropDirtyReason) {
        val backdrop = provider
        if (backdrop != null) {
            backdrop.onConsumerDirty(host, reason)
            return
        }
        when (reason) {
            GlassBackdropDirtyReason.CONSUMER_GEOMETRY -> LiquidGlassPerfTelemetry.consumerGeometryDirty()
            GlassBackdropDirtyReason.OPTICS -> LiquidGlassPerfTelemetry.opticsDirty()
            GlassBackdropDirtyReason.MATERIAL -> LiquidGlassPerfTelemetry.materialDirty()
            else -> Unit
        }
    }
}
