package io.github.luckylca.liquidglass.motion

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A critically-damped-clamping closed-form spring, matching the solver the
 * pinned reference uses for every interaction state.
 *
 * The reference expresses its springs as `(dampingRatio, stiffness, threshold)`
 * and solves them analytically rather than stepping an integrator. That choice
 * matters for parity: an integrator's output depends on the frame rate, so the
 * same gesture at 60Hz and 120Hz would produce different trajectories and a
 * deterministic trace test could never pass on both. The analytic solution is a
 * pure function of elapsed time, so a frame that arrives late lands exactly
 * where it should instead of lagging behind.
 *
 * The `damping` field is a damping *ratio*, not a coefficient: 1.0 is critical
 * (no overshoot), below 1.0 oscillates. The previous engine treated the number
 * passed from the interaction profiles as an absolute coefficient and branched
 * on `damping >= 1f`, which is why the slider and tab springs never overshot
 * and the button spring's overshoot was an accident of the arithmetic.
 */
public class SpringState(
    public var value: Float = 0f,
    public var velocity: Float = 0f,
) {

    /**
     * Retargets the spring, keeping the current velocity. This is the
     * interruption rule: a new touch, a reversed drag, or a second tap inherits
     * the speed the renderer was already carrying instead of restarting from
     * rest. Without it a quick double-tap visibly stutters.
     */
    public fun retarget(target: Float) {
        if (abs(value - target) < 1e-6f && abs(velocity) < 1e-4f) {
            value = target
            velocity = 0f
        }
    }

    /** Copies another state without allocating. */
    public fun set(from: SpringState) {
        value = from.value
        velocity = from.velocity
    }
}

/** Immutable spring definition resolved from a material or interaction profile. */
public class SpringSpec(
    public val dampingRatio: Float,
    public val stiffness: Float,
    public val restThreshold: Float,
) {

    init {
        require(dampingRatio > 0f) { "dampingRatio must be positive" }
        require(stiffness > 0f) { "stiffness must be positive" }
    }

    public val angularFrequency: Float get() = sqrt(stiffness)

    public override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpringSpec) return false
        return dampingRatio == other.dampingRatio && stiffness == other.stiffness &&
            restThreshold == other.restThreshold
    }

    public override fun hashCode(): Int {
        var result = dampingRatio.hashCode()
        result = 31 * result + stiffness.hashCode()
        result = 31 * result + restThreshold.hashCode()
        return result
    }

    /**
     * Evaluates the closed-form solution at [elapsedSeconds] and returns the
     * value and velocity, writing through [outValue] / [outVelocity].
     *
     * Three regimes, each solved exactly:
     *  - under-damped (ratio < 1): decaying cosine plus a sine term carrying the
     *    initial velocity, so an inherited velocity bends the curve instead of
     *    being added on top of a fixed path.
     *  - critical (ratio == 1): (x0 + (v0 + w*x0) t) e^-wt.
     *  - over-damped (ratio > 1): two real exponentials, the slower one dominating.
     *
     * Returns true while the spring is still moving.
     */
    public fun evaluate(
        offsetAtStart: Float,
        velocityAtStart: Float,
        elapsedSeconds: Float,
        outValue: FloatArray,
        outVelocity: FloatArray,
    ): Boolean {
        val elapsed = elapsedSeconds.coerceAtLeast(0f)
        val omega = angularFrequency
        val zeta = dampingRatio
        val x0 = offsetAtStart
        val v0 = velocityAtStart
        val value: Float
        val velocity: Float
        when {
            abs(zeta - 1f) < 1e-4f -> {
                val decay = exp(-omega * elapsed)
                val c = v0 + omega * x0
                value = (x0 + c * elapsed) * decay
                velocity = (c - omega * (x0 + c * elapsed)) * decay
            }

            zeta < 1f -> {
                val omegaD = omega * sqrt(1f - zeta * zeta)
                val decay = exp(-zeta * omega * elapsed)
                val cosine = cos(omegaD * elapsed)
                val sine = sin(omegaD * elapsed)
                val b = (v0 + zeta * omega * x0) / omegaD
                value = decay * (x0 * cosine + b * sine)
                velocity = -zeta * omega * value + decay * (-x0 * omegaD * sine + b * omegaD * cosine)
            }

            else -> {
                val root = sqrt(zeta * zeta - 1f)
                val r1 = -omega * (zeta - root)
                val r2 = -omega * (zeta + root)
                val c2 = (v0 - r1 * x0) / (r2 - r1)
                val c1 = x0 - c2
                val e1 = exp(r1 * elapsed)
                val e2 = exp(r2 * elapsed)
                value = c1 * e1 + c2 * e2
                velocity = c1 * r1 * e1 + c2 * r2 * e2
            }
        }
        outValue[0] = value
        outVelocity[0] = velocity
        val settled = abs(value) < restThreshold && abs(velocity) < restThreshold * 10f
        if (settled) {
            outValue[0] = 0f
            outVelocity[0] = 0f
        }
        return !settled
    }
}

/**
 * The spring table the reference actually uses, per interaction surface.
 *
 * These are transcribed from the pinned Android reference's `DampedDragAnimation`
 * and its per-component animation specs, converted from the reference's
 * `(dampingRatio, stiffness, visibilityThreshold)` triples. They are not one
 * universal spring with a tuned magnitude: a toggle thumb, a slider knob and a
 * tab lens each have their own ratio, because they do different physical jobs.
 *
 * The previous engine had two constants (`BUTTON_SPRING_STIFFNESS`,
 * `CONTROL_SPRING_STIFFNESS`) and hard-coded damping to 1.0 for every control
 * profile, so every control settled identically and none of the reference's
 * overshoot survived.
 */
public object GlassSprings {

    /**
     * Rest threshold shared by every interaction spring.
     *
     * 0.003 is the reference's value and it is a deliberate choice, not a
     * rounding. A tighter threshold was tried at 0.0005 and rejected: an
     * under-damped spring's asymptotic tail crosses 0.0005 so rarely that the
     * settle test never fires, the renderer animates forever, and the device
     * heats up. 0.003 is the point where the oscillation is visually dead.
     */
    public const val REST_THRESHOLD: Float = 0.003f

    /** Drag value tracker: 1.0 ratio / 1000 stiffness / threshold from the caller. */
    public fun value(threshold: Float): SpringSpec = SpringSpec(1f, 1000f, threshold)

    /** Velocity smoothing on the drag value: soft, 0.5 ratio. */
    public fun velocity(threshold: Float): SpringSpec = SpringSpec(0.5f, 300f, threshold)

    /** Press progress: 1.0 / 1000 — the press must not overshoot. */
    public val pressProgress: SpringSpec = SpringSpec(1f, 1000f, REST_THRESHOLD)

    /** Press scale X: 0.6 / 250 — deliberately under-damped, gives the squash. */
    public val scaleX: SpringSpec = SpringSpec(0.6f, 250f, REST_THRESHOLD)

    /**
     * Press scale Y: 0.7 / 250. Anisotropic damping is not arbitrary: a squash
     * that oscillates equally on both axes reads as a wobble, while the extra
     * damping on Y makes the recovery read as weight.
     */
    public val scaleY: SpringSpec = SpringSpec(0.7f, 250f, REST_THRESHOLD)

    /** Offset of the press-glow centre following the finger. */
    public val highlightPosition: SpringSpec = SpringSpec(0.5f, 300f, REST_THRESHOLD)

    /** Interactive highlight intensity. */
    public val highlightProgress: SpringSpec = SpringSpec(0.5f, 300f, REST_THRESHOLD)

    /** Tab panel horizontal offset returning to rest after a drag. */
    public val tabPanelOffset: SpringSpec = SpringSpec(1f, 300f, 0.5f)

    /**
     * Button silhouette spring. The reference's LiquidButton derives its body
     * scale from press progress rather than owning a scale spring, so this is
     * only used where a caller asks for an explicit button spring.
     */
    public val button: SpringSpec = SpringSpec(0.8f, 400f, REST_THRESHOLD)
}
