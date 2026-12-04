package io.github.luckylca.liquidglass.backdrop

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RenderNode
import android.os.Build
import android.view.MotionEvent
import android.view.View
import androidx.annotation.ColorInt
import io.github.luckylca.liquidglass.core.GlassRenderTier
import io.github.luckylca.liquidglass.core.GlassOpticsModel
import io.github.luckylca.liquidglass.core.SdfScaleLensConfig
import io.github.luckylca.liquidglass.backdrop.internal.GlassFrame
import io.github.luckylca.liquidglass.backdrop.internal.GlassViewRenderer
import io.github.luckylca.liquidglass.telemetry.LiquidGlassPerfTelemetry
import io.github.luckylca.liquidglass.telemetry.LiquidGlassTrace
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

internal const val DEFAULT_SCRIM_COLOR = 0x59FFFFFF.toInt() // white @ 35%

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
internal val passSampleAuditDone = java.util.Collections.synchronizedSet(HashSet<Int>())
internal var passSampleAuditTick = 0
internal const val PASS_SAMPLE_AUDIT = false

public class GlassViewController(internal val host: View) {

    internal val renderer = GlassViewRenderer()

    /** Native motion state, exposed for renderer instrumentation. */
    public fun engineHostForInstrumentation(): io.github.luckylca.liquidglass.rendering.GlassSurfaceHost = engine

    internal val engine by lazy {
        io.github.luckylca.liquidglass.rendering.GlassSurfaceHost(host.resources.displayMetrics.density).also { engineHost ->
            // Each spring step must paint. Invalidate is a coalesced request on the
            // view, so several steps inside one frame still cost one traversal.
            engineHost.onMotionFrame = {
                val motionKind = engineHost.motion.kindOf()
                val travelling = motionKind == io.github.luckylca.liquidglass.motion.GlassInteractionKind.TOGGLE_KNOB ||
                    motionKind == io.github.luckylca.liquidglass.motion.GlassInteractionKind.SLIDER_KNOB ||
                    motionKind == io.github.luckylca.liquidglass.motion.GlassInteractionKind.TAB_LENS
                if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON || travelling) {
                    applyInteractionTransform()
                }
                host.invalidate()
            }
        }
    }

    internal val supportsNativeOptics: Boolean get() = Build.VERSION.SDK_INT >= 33
    internal val locationSelf = IntArray(2)
    internal val locationProvider = IntArray(2)
    internal val relativePosition = FloatArray(2)
    internal val parentToWindow = Matrix()
    internal val layoutOriginInWindow = FloatArray(2)
    internal val frame = GlassFrame()
    internal var pressAmount = 0f
    internal var pressX = 0f
    internal var pressY = 0f
    internal var forwardedPointerX = 0f
    internal var forwardedPointerY = 0f
    internal var interactionPointXDp = 0f
    internal var interactionPointYDp = 0f
    internal var pointerVelocityXDpPerSecond = 0f
    internal var pointerVelocityYDpPerSecond = 0f
    internal var externalButtonProgress = 0f
    internal var pressVelocity = 0f
    internal var pressTarget = 0f
    internal var pressStartedAtNanos = 0L
    internal var pressStartValue = 0f
    internal var pressStartVelocity = 0f
    internal var pointerDown = false
    internal var dragStartX = 0f
    internal var dragStartY = 0f
    internal var dragX = 0f
    internal var dragY = 0f
    internal var dragTargetX = 0f
    internal var dragTargetY = 0f
    internal var dragStartValueX = 0f
    internal var dragStartValueY = 0f
    internal var dragStartVelocityX = 0f
    internal var dragStartVelocityY = 0f
    internal var dragVelocityX = 0f
    internal var dragVelocityY = 0f
    internal var externalPressAwaitingPointerBaseline = false
    internal val pressAnimationFrame = object : Runnable {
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
    internal val externalPressPointerBaselineFrame = Runnable {
        if (!externalPressAwaitingPointerBaseline || !pointerDown || referenceInteractionProfile != 0) return@Runnable
        captureExternalPressPointerBaseline()
    }
    internal var previousRelativeX: Float? = null
    internal var previousRelativeY: Float? = null
    internal var previousMotionAtNanos = 0L
    internal var referenceSampleAuditLogged = false
    internal var cachedOpticalMaterial: io.github.luckylca.liquidglass.optics.GlassMaterial? = null
    internal var derivedMotionX = 0f
    internal var derivedMotionY = 0f
    internal var explicitMotionX: Float? = null
    internal var explicitMotionY: Float? = null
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
     * is reused. Enabled explicitly by diagnostic capture probes.
     */
    public var sharedSourceSampling: Boolean = false

    /**
     * Probe: capture the provider scene into a GPU texture once per frame and
     * discard it. Used to price the shared-texture design on device before the
     * sampling path is rebuilt around it.
     */
    public var sharedSceneCaptureProbe: Boolean = false
    internal var captureProbe: io.github.luckylca.liquidglass.backdrop.internal.SharedSceneCapture? = null
    internal var captureProbeBucket: Long = -1L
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
            // number, which reads as a doubled, stuttering response. When the native driver is
            // drawing it owns the animation, so the JS value is recorded but does not
            // command a second spring.
            if (supportsNativeOptics && (Build.VERSION.SDK_INT >= 33)) {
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

    /** 0=default, 1=toggle, 2=slider, 3=tab, 4=reference button. */
    public var referenceInteractionProfile: Int = 0
        set(value) {
            val next = value.coerceIn(0, 4)
            if (field == next) return
            field = next
            cachedOpticalMaterial = null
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
     * [io.github.luckylca.liquidglass.motion.GlassMotionDriver.applyPointerEvent] for why the
     * event, and not a progress value, crosses the bridge.
     */
    public fun forwardPointer(phase: Int, x: Float, y: Float, eventTimeMillis: Long) {
        if (!supportsNativeOptics) return
        if (!(Build.VERSION.SDK_INT >= 33)) return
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
    internal var pendingValueTravel = 0f
    internal var pendingValueTrackLength = 0f
    internal var pendingValueAnimate = true
    internal var pendingValueKeepPressed = false
    internal var pendingValueVelocity = 0f
    internal var pendingValueDirty = false
    internal var pendingValueSnap = false

    /**
     * Applies the last value the control reported, if a driver can take it yet.
     *
     * Separated from [forwardValue] because the two can arrive in either order: a
     * controlled slider publishes its value during layout, which happens before the
     * first draw installs the material that creates the driver.
     */
    internal fun applyPendingValue() {
        if (!pendingValueDirty) return
        val motion = engine.motion
        if (motion.kindOf() == io.github.luckylca.liquidglass.motion.GlassInteractionKind.STATIC) return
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
        if (!supportsNativeOptics) return
        if (!(Build.VERSION.SDK_INT >= 33)) return
        // Recorded unconditionally. A prop can arrive before the first draw has
        // installed the material, and the material is what gives the host a driver of
        // the right kind; applying the value to a STATIC driver would be dropped and
        // the control would open at rest and never correct itself. The pending value is
        // replayed by drawNativeOptics once a driver for a travelling kind exists.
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

    /** Observes (never consumes) touch for the gel press response. */
    public fun handleTouch(event: MotionEvent) {
        if (!isGlassInteractive) return
        // The native driver owns the motion on supported devices. Letting both run was the
        // defect the previous chain had: the JS layer set its progress instantly while
        // this controller ran its own spring, so two systems fought for the same
        // value and the surface visibly doubled its response. Only one may own it.
        if (supportsNativeOptics && (Build.VERSION.SDK_INT >= 33)) {
            if (handleNativeTouch(event)) return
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
     * Forwards a touch to the native motion driver.
     *
     * Returns false when the engine cannot run, so the caller falls through to the
     * compatibility path rather than the surface going inert.
     */
    internal fun handleNativeTouch(event: MotionEvent): Boolean {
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

    /** Draws the glass into [canvas]; call before the host's children draw. */
    /** Packs this surface's reference parameters for the shared multi-shape pass. */
    internal val sharedPassSnapshot = FloatArray(io.github.luckylca.liquidglass.core.SharedGlassPass.VALUE_COUNT)
    internal var sharedPassSnapshotReady = false

    /**
     * Recomputes this surface's shared-pass parameters without drawing anything.
     *
     * The pass needs the numbers before the surface has ever painted: on a page that
     * draws once, waiting for a draw means the first - and only - pass attempt finds
     * nothing and the page falls back to per-surface rendering for good.
     */
    fun refreshSharedPassSnapshot() {
        if (!io.github.luckylca.liquidglass.core.SharedGlassPass.ENABLED) return
        if (host.width <= 0 || host.height <= 0) return
        val built = buildFrame()
        if (built.widthPx <= 0f || built.heightPx <= 0f) return
        io.github.luckylca.liquidglass.core.shader.ReferenceGlassUniforms.fill(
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
        io.github.luckylca.liquidglass.core.shader.ReferenceGlassUniforms.fill(frame, insets, out)
        return true
    }

    internal fun sharedPassFrame(): Pair<GlassFrame, io.github.luckylca.liquidglass.core.GlassOpticalInsets>? {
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
                    " pass=${io.github.luckylca.liquidglass.core.SharedGlassPass.ENABLED}",
            )
        }
        LiquidGlassPerfTelemetry.consumerDraw()
        if (continuousBackdrop) provider?.requestCaptureFrame()
        val frame = buildFrame()
        val backdrop = provider
        val needsExtendedReferenceSource = frame.opticsModel == GlassOpticsModel.REFERENCE_PARITY &&
            ReferenceSourceWindowPolicy.requiresFullSource(
                frame.referenceInteractionProfile, frame.interactionProgress,
                frame.contentScaleX, frame.contentScaleY, frame.contentOffsetXPx, frame.contentOffsetYPx,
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

        io.github.luckylca.liquidglass.backdrop.internal.ReferenceTabSampling.rebase(frame)

        if (sharedSceneCaptureProbe && Build.VERSION.SDK_INT >= 29 && providerNode != null) {
            val bucket = System.nanoTime() / 8_000_000L
            if (bucket != captureProbeBucket) {
                captureProbeBucket = bucket
                val probe = captureProbe ?: io.github.luckylca.liquidglass.backdrop.internal.SharedSceneCapture("probe", scale = 3)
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

        // The native optical path returns false when it cannot run — an
        // API level below 33, a shader that failed to link, or no scene to sample
        // — and the older tiers below it stay as the compatibility path so a
        // device that cannot run AGSL still shows a plausible surface.
        if (canSample && supportsNativeOptics && drawNativeOptics(canvas, providerNode!!, frame, sceneRevision, sceneShader)) {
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
     * Draws through the native optical core.
     *
     * The controller still owns the coordinate story: it resolves where the
     * recorded scene's origin sits relative to this surface and hands that to the
     * engine. The engine never queries the ViewTree, so the window/provider/
     * recorded-origin/scroll-offset conversions stay in one place instead of being
     * re-derived in two.
     */
    internal fun drawNativeOptics(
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
        if (!(Build.VERSION.SDK_INT >= 33)) {
            return false
        }
        val density = frame.densityScale.coerceAtLeast(0.01f)
        engine.setSize(frame.widthPx, frame.heightPx)
        val effectiveRadiusDp = if (cornerRadiusDp < 0f) {
            io.github.luckylca.liquidglass.optics.GlassMaterial.RADIUS_CAPSULE
        } else {
            cornerRadiusDp
        }
        engine.setCornerRadiusDp(effectiveRadiusDp)
        val material = cachedOpticalMaterial ?: engine.materialFromProperties(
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
        ).also { cachedOpticalMaterial = it }
        engine.setMaterial(material)
        // A toggle or slider surface asks for the reference's own composite: one pass
        // that lerps the rail colour by the value, places the thumb by it, samples a
        // scaled copy of the rail and fades the idle white overlay. That pass already
        // exists in `ReferenceParityGlassShader`, and the core implements a generic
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
        // reference parity shader's layerScale / layerTranslation).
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

    internal fun resolveScrimColor(): Int =
        if (Color.alpha(glassTintColor) > 0) glassTintColor else fallbackScrimColor

    /** Closed-form spring; a second touch takes over the current velocity. */

    internal companion object {
        const val REFERENCE_PROFILE_BUTTON = 4
        const val BUTTON_SPRING_STIFFNESS = 300f
        const val BUTTON_SPRING_DAMPING = 0.5f
        const val CONTROL_SPRING_STIFFNESS = 1000f
        const val SPRING_SETTLE_THRESHOLD = 0.003f
    }

    internal inline fun <T> invalidating(
        old: T,
        new: T,
        kind: GlassDirtyKind = GlassDirtyKind.MATERIAL_DIRTY,
        assign: (T) -> Unit,
    ) {
        if (old != new) {
            assign(new)
            cachedOpticalMaterial = null
            when (kind) {
                GlassDirtyKind.SOURCE_CONTENT_DIRTY -> Unit
                GlassDirtyKind.CONSUMER_GEOMETRY_DIRTY -> reportConsumerDirty(GlassBackdropDirtyReason.CONSUMER_GEOMETRY)
                GlassDirtyKind.OPTICS_DIRTY -> reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
                GlassDirtyKind.MATERIAL_DIRTY -> reportConsumerDirty(GlassBackdropDirtyReason.MATERIAL)
            }
            host.invalidate()
        }
    }

    internal fun reportConsumerDirty(reason: GlassBackdropDirtyReason) {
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
