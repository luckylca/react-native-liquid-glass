package io.github.luckylca.liquidglass.motion

import android.os.SystemClock
import android.view.Choreographer

/**
 * The single owner of a surface's interaction animation.
 *
 * Responsibilities, in order:
 *  1. Accept pointer input and record it into a velocity tracker.
 *  2. Choose target values from the input and the interaction kind.
 *  3. Advance every spring under one timestamp.
 *  4. Publish a [GlassMotionState] and stop the frame callback when settled.
 *
 * The "one timestamp" rule is the point. Shape position, scale, press progress
 * and optical progress all advance from the same `frameTimeNanos`, so the
 * silhouette and the refraction that follows it can never be a frame apart. The
 * previous engine let Reanimated own `progress` on the UI runtime while the view
 * controller ran its own closed-form spring on the same quantity; two clocks
 * meant the rim light could be at full intensity while the body had not finished
 * squashing.
 *
 * This class deliberately knows nothing about rendering. It reports that state
 * changed and lets the caller invalidate, which keeps it testable without a View.
 */
public class GlassMotionDriver(
    private val kind: GlassInteractionKind,
    private val density: Float,
) {

    /** Which deformation this driver runs. Read-only; the host installs one per kind. */
    public fun kindOf(): GlassInteractionKind = kind


    public val state: GlassMotionState = GlassMotionState()

    /** Portable transform written by [evaluateTransform]. */
    public val transform: LayerTransform = LayerTransform()

    /** Called when a frame produced a new state that must be drawn. */
    public var onFrame: (() -> Unit)? = null

    /** Called once when the springs come to rest and the callback stops. */
    public var onSettled: (() -> Unit)? = null

    private val value = SpringState()
    private val press = SpringState()
    private val scaleX = SpringState()
    private val scaleY = SpringState()
    private val pointerX = SpringState()
    private val pointerY = SpringState()
    private val optical = SpringState()
    private val dragVelocity = SpringState()

    private val velocityTracker = PointerVelocityTracker()

    private var valueSpec: SpringSpec = GlassSprings.value(GlassSprings.REST_THRESHOLD)
    private var velocitySpec: SpringSpec = GlassSprings.velocity(GlassSprings.REST_THRESHOLD)
    private var pressSpec: SpringSpec = if (kind == GlassInteractionKind.BUTTON) {
        GlassSprings.highlightProgress
    } else {
        GlassSprings.pressProgress
    }
    private var scaleXSpec: SpringSpec = GlassSprings.scaleX
    private var scaleYSpec: SpringSpec = GlassSprings.scaleY
    private var pointerSpec: SpringSpec = GlassSprings.highlightPosition
    private var opticalSpec: SpringSpec = if (kind == GlassInteractionKind.BUTTON) {
        GlassSprings.highlightProgress
    } else {
        GlassSprings.pressProgress
    }

    private var valueTarget = 0f
    private var pressTarget = 0f
    private var opticalTarget = 0f
    private var scaleTarget = 1f
    private var pointerTargetX = 0f
    private var pointerTargetY = 0f

    private var valueStart = 0f
    private var valueVelocityStart = 0f
    private var pressStart = 0f
    private var pressVelocityStart = 0f
    private var scaleXStart = 1f
    private var scaleYStart = 1f
    private var scaleXVelocityStart = 0f
    private var scaleYVelocityStart = 0f
    private var pointerXStart = 0f
    private var pointerYStart = 0f
    private var pointerXVelocityStart = 0f
    private var pointerYVelocityStart = 0f
    private var opticalStart = 0f
    private var opticalVelocityStart = 0f
    private var dragVelocityTarget = 0f
    private var dragVelocityStart = 0f
    private var dragVelocityVelocityStart = 0f
    private var dragVelocityStartedAtNanos = -1L
    private var lastValueEventNanos = -1L

    private var startedAtNanos = 0L
    private var hasAnimation = false
    private var running = false
    private var width = 0f
    private var height = 0f

    /** Distance the lens has travelled along its track, px. Set by travelling kinds. */
    public var valueTravel: Float = 0f

    /** Full length of the track the lens travels along, px. 0 until a caller sets it. */
    public var trackLength: Float = 0f
        set(value) {
            field = value.coerceAtLeast(0f)
        }

    /**
     * Resting scale the press springs drive toward, per reference component.
     *
     * A button leaves this at 1.0: the reference's `LiquidButton` takes its body
     * scale from press progress inside `layerBlock`, not from a scale spring.
     * The knobs and the tab lens instead own dedicated scale springs aiming at
     * their pressed size (1.5 for both knobs, 78/56 for the tab lens), which is
     * why those overshoot and the button does not.
     */
    public var pressedScale: Float = 1f
        set(value) {
            val clamped = value.coerceAtLeast(0.01f)
            if (field == clamped) return
            field = clamped
            if (scaleTarget != 1f || pressTarget == 1f) {
                // Re-aim a press that is already in flight.
                scaleTarget = clamped
                retargetAll()
            }
        }

    private val evaluate = FloatArray(1)
    private val evaluateVelocity = FloatArray(1)

    /**
     * Frame source. Defaults to the real Choreographer; tests and headless
     * callers replace it with a driver that calls [advance] directly, which is
     * how the deterministic trace tests run without a device.
     */
    public var frameScheduler: FrameScheduler = ChoreographerFrameScheduler()

    /**
     * True while a spring is still moving and frames are being requested.
     *
     * Exposed because "is this surface still animating" is the question a renderer
     * and a test both need to ask, and the private flag is not it: a driver can have
     * a live animation with no frame pending (between `advance` and the next
     * schedule), so the flag alone under-reports.
     */
    public val isAnimating: Boolean get() = hasAnimation

    /**
     * Monotonic nanosecond clock used to seed and advance the springs.
     *
     * Injectable so tests drive a deterministic time base. The frame callback
     * passes the Choreographer's own timestamp to [advance], but a retarget that
     * happens between frames must be measured on the same clock or the elapsed
     * time comes out negative and the animation silently freezes.
     */
    public var clockNanos: () -> Long = { SystemClock.uptimeMillis() * 1_000_000L }

    private var frameScheduled = false

    /** Abstracts postFrameCallback so the driver is not bound to a live View tree. */
    public interface FrameScheduler {
        fun schedule(callback: Choreographer.FrameCallback)
        fun cancel(callback: Choreographer.FrameCallback)
    }

    private class ChoreographerFrameScheduler : FrameScheduler {
        private val choreographer: Choreographer by lazy { Choreographer.getInstance() }
        override fun schedule(callback: Choreographer.FrameCallback) {
            choreographer.postFrameCallback(callback)
        }

        override fun cancel(callback: Choreographer.FrameCallback) {
            choreographer.removeFrameCallback(callback)
        }
    }

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        frameScheduled = false
        if (!running) return@FrameCallback
        // advance() already published, so the callback only has to decide
        // whether to keep going.
        val advanced = advance(frameTimeNanos)
        if (advanced) {
            onFrame?.invoke()
            scheduleFrame()
        } else {
            running = false
            hasAnimation = false
            state.isSettled = true
            onFrame?.invoke()
            onSettled?.invoke()
        }
    }

    /** The surface size in px; needed by the button deformation law. */
    public fun setSize(width: Float, height: Float) {
        if (this.width == width && this.height == height) return
        this.width = width
        this.height = height
    }

    /**
     * Replaces the spring table for this surface. Used when a material selects
     * a different interaction feel; identity-equal specs are ignored so a
     * per-frame property write does not restart the animation.
     */
    public fun configureSprings(
        press: SpringSpec? = null,
        scaleX: SpringSpec? = null,
        scaleY: SpringSpec? = null,
        pointer: SpringSpec? = null,
        optical: SpringSpec? = null,
    ) {
        if (press != null && press != pressSpec) pressSpec = press
        if (scaleX != null && scaleX != scaleXSpec) scaleXSpec = scaleX
        if (scaleY != null && scaleY != scaleYSpec) scaleYSpec = scaleY
        if (pointer != null && pointer != pointerSpec) pointerSpec = pointer
        if (optical != null && optical != opticalSpec) opticalSpec = optical
    }

    /** True while the driver is advancing frames. */
    public val isRunning: Boolean get() = running

    /**
     * True once a pointer or a programmatic press has driven this surface.
     *
     * The renderer needs to distinguish "this surface animates itself" from "this
     * surface is a slave to a value coming from JS" — a toggle's lens is positioned
     * by its selection fraction, not by a pointer. Before any input arrives the
     * driver holds nothing authoritative, so the caller may seed it.
     */
    public var hasInput: Boolean = false
        private set

    /**
     * Pointer down. Records the down point as the shape-local origin of the
     * drag, clears stale velocity and retargets press + scale.
     *
     * The pointer offset reported to the deformation is measured *from the down
     * point*, matching the reference's `InteractiveHighlight.offset`, which is
     * `position - startPosition`. Using the absolute local coordinate instead
     * would displace the body toward the screen corner on every press.
     */
    public fun onPointerDown(localX: Float, localY: Float, eventTimeMillis: Long) {
        syncToNow()
        hasInput = true
        velocityTracker.reset()
        velocityTracker.add(eventTimeMillis, localX, localY)
        downX = localX
        downY = localY
        pointerTargetX = 0f
        pointerTargetY = 0f
        state.pointerX = 0f
        state.pointerY = 0f
        state.velocityX = 0f
        state.velocityY = 0f
        pointerX.value = 0f
        pointerY.value = 0f
        pointerX.velocity = 0f
        pointerY.velocity = 0f
        pressTarget = 1f
        opticalTarget = 1f
        scaleTarget = pressedScale
        pointerHeld = true
        retargetAll()
    }

    private var downX = 0f
    private var downY = 0f

    /**
     * True while the finger owns the pointer offset.
     *
     * During a drag the offset is written straight through to the pointer, so the
     * pointer springs must not also advance: `advance` would overwrite the live
     * position with an evaluation of the previous press's start values, and the
     * body would fight the finger and keep a velocity it should not have at release.
     */
    private var pointerHeld = false

    /** Pointer moved. Updates the offset and the velocity estimate immediately. */
    public fun onPointerMove(localX: Float, localY: Float, eventTimeMillis: Long) {
        syncToNow()
        velocityTracker.add(eventTimeMillis, localX, localY)
        val velocity = velocityTracker.estimate()
        state.velocityX = velocity.first
        state.velocityY = velocity.second
        pointerTargetX = localX - downX
        pointerTargetY = localY - downY
        // While the finger is down the offset must track it exactly; a spring
        // here would make the body lag the finger and read as input delay.
        pointerX.value = pointerTargetX
        pointerY.value = pointerTargetY
        pointerX.velocity = velocity.first
        pointerY.velocity = velocity.second
        publish()
        onFrame?.invoke()
    }

    /**
     * Pointer up.
     *
     * The reference's `InteractiveHighlight` snaps the offset to the pointer on
     * every drag event, and `snapTo` resets the Animatable's velocity to zero, so
     * its release spring starts from rest rather than carrying the drag velocity.
     * The offset therefore springs home from where the finger left it with no
     * extra throw. Inheriting the drag velocity here made the body overshoot past
     * its resting place, which the reference never does for a button.
     *
     * The tracked velocity is still reported on the state: it is what a knob
     * consumes for its shear, and dropping it entirely would leave the toggle and
     * slider without their velocity response.
     */
    public fun onPointerUp(eventTimeMillis: Long) {
        syncToNow()
        velocityTracker.add(eventTimeMillis, downX + state.pointerX, downY + state.pointerY)
        val velocity = velocityTracker.estimate()
        state.velocityX = velocity.first
        state.velocityY = velocity.second
        pressTarget = 0f
        opticalTarget = 0f
        scaleTarget = 1f
        // Release ownership first: the offset springs home from where the finger
        // left it, so the spring's start value must be the live offset and not a
        // re-evaluation of the drag's own start point.
        pointerHeld = false
        pointerTargetX = 0f
        pointerTargetY = 0f
        pointerX.velocity = 0f
        pointerY.velocity = 0f
        retargetAll()
    }

    /**
     * Applies a pointer event forwarded from the JS touch source.
     *
     * The surface's native view does not own the hit target in a portal layout —
     * the control that draws is composited above the page while the pressable that
     * accepts input lives in the page tree. So the JS side is an *event source*
     * only: it reports where and when the finger is, and this driver remains the
     * one and only place a spring is evaluated. Forwarding a progress value instead
     * would put a second spring on the JS runtime and reintroduce the double
     * animation this engine exists to remove.
     */
    public fun applyPointerEvent(phase: Int, localX: Float, localY: Float, eventTimeMillis: Long) {
        when (phase) {
            0 -> onPointerDown(localX, localY, eventTimeMillis)
            1 -> if (hasInput) onPointerMove(localX, localY, eventTimeMillis)
            2 -> if (hasInput) onPointerUp(eventTimeMillis)
            3 -> onPointerCancel()
        }
    }

    /** Gesture cancelled — identical to up except the velocity is dropped. */
    public fun onPointerCancel() {
        syncToNow()
        pointerHeld = false
        velocityTracker.reset()
        state.velocityX = 0f
        state.velocityY = 0f
        pressTarget = 0f
        opticalTarget = 0f
        scaleTarget = 1f
        pointerTargetX = 0f
        pointerTargetY = 0f
        pointerX.velocity = 0f
        pointerY.velocity = 0f
        retargetAll()
    }

    /** True while the control is pressed or springing toward the pressed state. */
    public val isPressEngaged: Boolean
        get() = hasInput && pressTarget > 0.5f

    /** Programmatic press for controls that animate without a pointer (a tap). */
    public fun press() {
        syncToNow()
        if (hasInput && pressTarget == 1f && opticalTarget == 1f && scaleTarget == pressedScale) return
        hasInput = true
        pressTarget = 1f
        opticalTarget = 1f
        scaleTarget = pressedScale
        retargetAll()
    }

    public fun release() {
        syncToNow()
        if (!hasInput && pressTarget == 0f && opticalTarget == 0f && scaleTarget == 1f) return
        if (pressTarget == 0f && opticalTarget == 0f && scaleTarget == 1f && pointerTargetX == 0f && pointerTargetY == 0f) return
        pressTarget = 0f
        opticalTarget = 0f
        scaleTarget = 1f
        pointerTargetX = 0f
        pointerTargetY = 0f
        retargetAll()
    }

    /**
     * Retarget the value spring while a finger owns the control.
     *
     * The reference does not write the dragged value straight through: its `onDrag`
     * updates a fraction and `updateValue` immediately calls `animateTo` with the
     * value spring, so the lens trails the finger by a few frames. That is the
     * behaviour the class is named for (`DampedDragAnimation`), and replicating it
     * matters because a write-through lens reads as a raw input device rather than
     * as a weighted object. The spring is fast (ratio 1.0, stiffness 1000) so the
     * trail is short, and each retarget keeps its inherited velocity, which is what
     * makes a rapid reversal feel continuous instead of restarting.
     */
    public fun dragValueTravel(travel: Float, trackLength: Float) {
        // Track smoothed normalized velocity across discrete drag packets.
        animateValueTravel(travel, trackLength, velocity = 0f, isDrag = true)
    }

    /**
     * Set the lens travel and spring to it: a release, a tap, or a programmatic change.
     *
     * [velocity] is the finger's own value velocity at the moment of release, used to
     * continue past the point it stopped. Pass 0 for a drag retarget.
     */
    public fun animateValueTravel(
        travel: Float,
        trackLength: Float,
        velocity: Float = 0f,
    ) {
        animateValueTravel(travel, trackLength, velocity, isDrag = false)
    }

    private fun animateValueTravel(
        travel: Float,
        trackLength: Float,
        velocity: Float,
        isDrag: Boolean,
    ) {
        syncToNow()
        val now = clockNanos()
        val previousTarget = valueTarget
        this.trackLength = trackLength
        val target = if (trackLength > 0f) (travel / trackLength).coerceIn(0f, 1f) else 0f
        val arriving = kotlin.math.abs(target - valueTarget) < 1e-6f
        valueTarget = target
        if (isDrag) {
            val dt = if (lastValueEventNanos >= 0L && now > lastValueEventNanos) {
                ((now - lastValueEventNanos) / 1e9f).coerceIn(1f / 120f, 0.08f)
            } else {
                0f
            }
            val nextVelocityTarget = if (dt > 0f && !arriving) {
                ((target - previousTarget) / dt).coerceIn(-25f, 25f)
            } else {
                0f
            }
            retargetDragVelocity(nextVelocityTarget, now)
            lastValueEventNanos = now
        } else {
            lastValueEventNanos = -1L
            if (velocity != 0f) {
                valueVelocityStart = velocity
                value.velocity = velocity
                dragVelocity.value = velocity
                dragVelocity.velocity = 0f
            }
            retargetDragVelocity(0f, now)
        }
        hasInput = true
        val velocityMoving = kotlin.math.abs(dragVelocity.value - dragVelocityTarget) > GlassSprings.REST_THRESHOLD ||
            kotlin.math.abs(dragVelocity.velocity) > GlassSprings.REST_THRESHOLD
        if (arriving && !valueMoving() && !velocityMoving) {
            publish()
            return
        }
        retargetAll()
    }

    private fun retargetDragVelocity(target: Float, now: Long) {
        dragVelocityStart = dragVelocity.value
        dragVelocityVelocityStart = dragVelocity.velocity
        dragVelocityTarget = target
        dragVelocityStartedAtNanos = now
    }

    private fun valueMoving(): Boolean =
        hasAnimation && kotlin.math.abs(value.value - valueTarget) > GlassSprings.REST_THRESHOLD

    /**
     * Legacy entry point: sets the travel and lets the caller decide. Kept because
     * surfaces driven from JS props (a controlled switch re-rendered by its parent)
     * have no gesture of their own and simply publish the value they were given.
     */
    public fun setValueTravel(travel: Float, trackLength: Float) {
        if (valueTravel == travel && valueTarget ==
            (if (trackLength > 0f) (travel / trackLength).coerceIn(0f, 1f) else 0f)
        ) return
        animateValueTravel(travel, trackLength)
    }

    /** Reduced-motion values retain the same material and geometry without springs. */
    public fun snapValueTravel(travel: Float, trackLength: Float) {
        stop()
        hasInput = true
        this.trackLength = trackLength
        val fraction = if (trackLength > 0f) (travel / trackLength).coerceIn(0f, 1f) else 0f
        value.value = fraction
        value.velocity = 0f
        valueTarget = fraction
        valueStart = fraction
        valueTravel = fraction * this.trackLength
        press.value = 0f
        press.velocity = 0f
        pressTarget = 0f
        optical.value = 0f
        optical.velocity = 0f
        opticalTarget = 0f
        scaleX.value = 1f
        scaleY.value = 1f
        scaleX.velocity = 0f
        scaleY.velocity = 0f
        scaleTarget = 1f
        dragVelocity.value = 0f
        dragVelocity.velocity = 0f
        dragVelocityTarget = 0f
        dragVelocityStartedAtNanos = -1L
        lastValueEventNanos = -1L
        velocityTracker.reset()
        state.velocityX = 0f
        state.velocityY = 0f
        state.isSettled = true
        publish()
        onFrame?.invoke()
    }

    private fun retargetAll() {
        // A static surface has nothing to animate. Requesting frames for it would
        // make every ornament on a page invalidate itself on every touch, which is
        // exactly the kind of cost that makes a page feel heavy without looking any
        // different.
        if (kind == GlassInteractionKind.STATIC) {
            hasAnimation = false
            running = false
            state.isSettled = true
            return
        }
        val now = clockNanos()
        // The caller has already synced to this instant, so the new targets take
        // over from the position the user is actually looking at and inherit the
        // velocity that was already moving.
        captureCurrent(now)
        startedAtNanos = now
        hasAnimation = true
        running = true
        scheduleFrame()
    }

    /**
     * Advances the springs to the current instant under the *old* targets.
     *
     * Every input handler calls this before it writes a new target. Without it the
     * subsequent capture mixes a fresh target with the previous segment's start
     * values, and the spring evaluates a segment it never actually travelled —
     * which is why an interrupting tap teleported the body to its full press size
     * and a rapid sequence lost the press entirely.
     */
    private fun syncToNow() {
        val now = clockNanos()
        if (!hasAnimation) return
        if (now > startedAtNanos) advance(now)
    }

    private fun captureCurrent(nowNanos: Long) {
        // The state is already current: syncToNow() ran before the targets moved.
        valueStart = value.value
        valueVelocityStart = value.velocity
        pressStart = press.value
        pressVelocityStart = press.velocity
        scaleXStart = scaleX.value
        scaleYStart = scaleY.value
        scaleXVelocityStart = scaleX.velocity
        scaleYVelocityStart = scaleY.velocity
        pointerXStart = pointerX.value
        pointerYStart = pointerY.value
        pointerXVelocityStart = pointerX.velocity
        pointerYVelocityStart = pointerY.velocity
        opticalStart = optical.value
        opticalVelocityStart = optical.velocity
    }

    private fun scheduleFrame() {
        if (frameScheduled) return
        frameScheduled = true
        frameScheduler.schedule(frameCallback)
    }

    /** Stops the callback without changing the current state. */
    public fun stop() {
        running = false
        startedAtNanos = 0L
        hasAnimation = false
        if (frameScheduled) {
            frameScheduler.cancel(frameCallback)
            frameScheduled = false
        }
    }

    /**
     * Advances every spring to [nowNanos] and returns true if any is still
     * moving. One elapsed value per spring, all taken from the same clock.
     */
    public fun advance(nowNanos: Long): Boolean {
        if (!hasAnimation) return false
        val elapsed = ((nowNanos - startedAtNanos).coerceAtLeast(0L) / 1e9f)
        val valueMoving = valueSpec.evaluate(
            valueStart - valueTarget,
            valueVelocityStart,
            elapsed,
            evaluate,
            evaluateVelocity,
        )
        value.value = valueTarget + evaluate[0]
        value.velocity = evaluateVelocity[0]

        val pressMoving = pressSpec.evaluate(
            pressStart - pressTarget,
            pressVelocityStart,
            elapsed,
            evaluate,
            evaluateVelocity,
        )
        press.value = pressTarget + evaluate[0]
        press.velocity = evaluateVelocity[0]

        val scaleXMoving = scaleXSpec.evaluate(
            scaleXStart - scaleTarget,
            scaleXVelocityStart,
            elapsed,
            evaluate,
            evaluateVelocity,
        )
        scaleX.value = scaleTarget + evaluate[0]
        scaleX.velocity = evaluateVelocity[0]

        val scaleYMoving = scaleYSpec.evaluate(
            scaleYStart - scaleTarget,
            scaleYVelocityStart,
            elapsed,
            evaluate,
            evaluateVelocity,
        )
        scaleY.value = scaleTarget + evaluate[0]
        scaleY.velocity = evaluateVelocity[0]

        val pointerXMoving: Boolean
        val pointerYMoving: Boolean
        if (pointerHeld) {
            // The finger is the authority on where the press is. There is nothing
            // to spring toward, and pretending otherwise would move the body off
            // the pointer it is supposed to be following.
            pointerX.value = pointerTargetX
            pointerY.value = pointerTargetY
            pointerX.velocity = 0f
            pointerY.velocity = 0f
            pointerXMoving = false
            pointerYMoving = false
        } else {
            pointerXMoving = pointerSpec.evaluate(
                pointerXStart - pointerTargetX,
                pointerXVelocityStart,
                elapsed,
                evaluate,
                evaluateVelocity,
            )
            pointerX.value = pointerTargetX + evaluate[0]
            pointerX.velocity = evaluateVelocity[0]

            pointerYMoving = pointerSpec.evaluate(
                pointerYStart - pointerTargetY,
                pointerYVelocityStart,
                elapsed,
                evaluate,
                evaluateVelocity,
            )
            pointerY.value = pointerTargetY + evaluate[0]
            pointerY.velocity = evaluateVelocity[0]
        }

        val opticalMoving = opticalSpec.evaluate(
            opticalStart - opticalTarget,
            opticalVelocityStart,
            elapsed,
            evaluate,
            evaluateVelocity,
        )
        optical.value = opticalTarget + evaluate[0]
        optical.velocity = evaluateVelocity[0]

        if (lastValueEventNanos >= 0L && dragVelocityTarget != 0f && nowNanos - lastValueEventNanos > 55_000_000L) {
            retargetDragVelocity(0f, nowNanos)
        }
        val dragVelocityElapsed = if (dragVelocityStartedAtNanos >= 0L) {
            ((nowNanos - dragVelocityStartedAtNanos).coerceAtLeast(0L) / 1e9f)
        } else {
            elapsed
        }
        val dragVelocityMoving = velocitySpec.evaluate(
            dragVelocityStart - dragVelocityTarget,
            dragVelocityVelocityStart,
            dragVelocityElapsed,
            evaluate,
            evaluateVelocity,
        )
        dragVelocity.value = dragVelocityTarget + evaluate[0]
        dragVelocity.velocity = evaluateVelocity[0]

        if (!valueMoving && !dragVelocityMoving && !pressMoving && !scaleXMoving && !scaleYMoving &&
            !pointerXMoving && !pointerYMoving && !opticalMoving
        ) {
            state.isSettled = true
            startedAtNanos = 0L
            dragVelocityStartedAtNanos = -1L
            hasAnimation = false
            publish()
            return false
        }
        state.isSettled = false
        publish()
        return true
    }

    /** Copies the springs into [state] and evaluates the layer transform. */
    public fun publish() {
        // Reference buttons feed the raw under-damped spring into their layer transform.
        state.pressProgress = if (kind == GlassInteractionKind.BUTTON) {
            press.value
        } else {
            press.value.coerceIn(0f, 1f)
        }
        state.scaleX = scaleX.value
        state.scaleY = scaleY.value
        state.pointerX = pointerX.value
        state.pointerY = pointerY.value
        state.opticalProgress = optical.value.coerceIn(0f, 1f)
        // The travelling kinds position themselves from the value spring. Publishing
        // the travel and the value's own velocity here keeps the lens geometry and the
        // velocity shear that deforms it on the same clock — the reference reads both
        // from one DampedDragAnimation for exactly this reason.
        state.selectionProgress = value.value.coerceIn(0f, 1f)

        if (kind == GlassInteractionKind.TOGGLE_KNOB ||
            kind == GlassInteractionKind.SLIDER_KNOB ||
            kind == GlassInteractionKind.TAB_LENS
        ) {
            // InteractionDeformation divides normalized value velocity (fraction/s)
            // by 50 (toggle) or 10 (slider/tab); multiplying by px trackLength or
            // inverting sign saturated shear to +-0.2 and flipped X/Y axes mid-drag.
            val activeVelocity = kotlin.math.max(
                kotlin.math.abs(dragVelocity.value),
                if (lastValueEventNanos < 0L) kotlin.math.abs(value.velocity) else 0f,
            )
            state.velocityX = activeVelocity
        }
        // The knob's sampled backdrop is a scaled copy of the track, not the scene.
        // Publishing the scale here is what makes the thumb read as a detached bubble
        // at rest and as a window into a magnified track while pressed. Derived from
        // the same press spring that drives the silhouette, so the sample cannot widen
        // while the shape stays put.
        if (kind == GlassInteractionKind.TOGGLE_KNOB) {
            val sample = InteractionDeformation.toggleTrackSampleScale(press.value)
            state.trackSampleScaleX = sample.first
            state.trackSampleScaleY = sample.second
        } else if (kind == GlassInteractionKind.SLIDER_KNOB) {
            val sample = InteractionDeformation.sliderTrackSampleScale(press.value)
            state.trackSampleScaleX = sample.first
            state.trackSampleScaleY = sample.second
        }
        evaluateTransform()
        // The deformation's own translation is what the renderer moves the node by.
        // Publishing it here is what makes the geometry and the optics one state:
        // the shader reads the same pointer offsets and the same press progress that
        // produced this translation.
        state.translationX = transform.translationX
        state.translationY = transform.translationY
        state.deformationScaleX = transform.scaleX
        state.deformationScaleY = transform.scaleY
    }

    private fun evaluateTransform() {
        InteractionDeformation.apply(
            state = state,
            kind = kind,
            width = width,
            height = height,
            density = density,
            valueTravel = when (kind) {
                GlassInteractionKind.BUTTON, GlassInteractionKind.STATIC -> valueTravel
                // Reference `LiquidSlider` centres its knob on the value rather than
                // insetting it from the start, so its offset is half a knob behind the
                // value's own position.
                GlassInteractionKind.SLIDER_KNOB -> value.value * trackLength - width / 2f
                else -> value.value * trackLength
            },
            out = transform,
            trackLength = trackLength,
        )
    }

    /** Snapshot of the springs for the deterministic trace tests. */
    public fun snapshot(): String = buildString {
        append("press=").append(press.value)
        append(" scaleX=").append(scaleX.value)
        append(" scaleY=").append(scaleY.value)
        append(" pointerX=").append(pointerX.value)
        append(" pointerY=").append(pointerY.value)
        append(" optical=").append(optical.value)
        append(" velocityX=").append(state.velocityX)
        append(" velocityY=").append(state.velocityY)
    }
}
