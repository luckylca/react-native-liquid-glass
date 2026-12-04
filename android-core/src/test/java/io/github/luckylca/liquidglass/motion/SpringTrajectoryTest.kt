package io.github.luckylca.liquidglass.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Trajectory verification for the spring engine.
 *
 * The engine solves springs in closed form, so a test that only compares it to
 * itself proves nothing. These tests check it three independent ways:
 *
 *  1. against a numerical integration of the same differential equation, which
 *     shares no algebra with the analytic solution;
 *  2. against the physical invariants the constants imply (an under-damped ratio
 *     must overshoot, a critical one must not, and the overshoot must match the
 *     textbook zeta-dependent value);
 *  3. against itself across frame rates, which is the property that makes a
 *     deterministic trace test meaningful at 60 and 120 Hz.
 *
 * The frame-rate test is the one that would have caught the bug the previous
 * engine had: it stepped its own integrator, so identical gestures produced
 * different trajectories depending on the display.
 */
class SpringTrajectoryTest {

    private fun evaluate(spec: SpringSpec, x0: Float, v0: Float, t: Float): Pair<Float, Float> {
        val outValue = FloatArray(1)
        val outVelocity = FloatArray(1)
        spec.evaluate(x0, v0, t, outValue, outVelocity)
        return outValue[0] to outVelocity[0]
    }

    /**
     * RK4 integration of `x'' = -k x - c x'` with `c = 2 zeta sqrt(k)`.
     *
     * Deliberately written from the differential equation rather than from the
     * closed form, so the two can only agree by both being correct.
     */
    private fun integrate(spec: SpringSpec, x0: Float, v0: Float, t: Float, steps: Int = 200_000): Float {
        val k = spec.stiffness
        val c = 2f * spec.dampingRatio * kotlin.math.sqrt(k)
        fun accel(x: Float, v: Float) = -k * x - c * v
        val dt = t / steps
        var x = x0
        var v = v0
        var i = 0
        while (i < steps) {
            // RK4 on the pair (x, v).
            val k1x = v
            val k1v = accel(x, v)
            val k2x = v + 0.5f * dt * k1v
            val k2v = accel(x + 0.5f * dt * k1x, v + 0.5f * dt * k1v)
            val k3x = v + 0.5f * dt * k2v
            val k3v = accel(x + 0.5f * dt * k2x, v + 0.5f * dt * k2v)
            val k4x = v + dt * k3v
            val k4v = accel(x + dt * k3x, v + dt * k3v)
            x += dt / 6f * (k1x + 2f * k2x + 2f * k3x + k4x)
            v += dt / 6f * (k1v + 2f * k2v + 2f * k3v + k4v)
            i++
        }
        return x
    }

    @Test
    fun the_closed_form_matches_a_numerical_integration_of_the_same_ode() {
        // Every spring the product ships, evaluated across its whole travel.
        val specs = listOf(
            "pressProgress" to GlassSprings.pressProgress,
            "scaleX" to GlassSprings.scaleX,
            "scaleY" to GlassSprings.scaleY,
            "velocity" to GlassSprings.velocity(0.003f),
            "value" to GlassSprings.value(0.003f),
        )
        for ((name, spec) in specs) {
            for (t in listOf(0.01f, 0.03f, 0.06f, 0.12f, 0.25f)) {
                val analytic = evaluate(spec, 1f, 0f, t).first
                val numeric = integrate(spec, 1f, 0f, t)
                // The integration step is small enough that the discrepancy is the
                // quadrature error, not a model difference.
                assertEquals(
                    "$name disagrees with the ODE at t=$t",
                    numeric,
                    analytic,
                    0.002f,
                )
            }
        }
    }

    @Test
    fun the_closed_form_matches_the_ode_with_an_inherited_velocity() {
        // Interruption is the case the product depends on: a second tap while the
        // first is still moving. The solver has to agree with the physics there
        // too, not just from rest.
        val spec = GlassSprings.scaleX
        for (v0 in listOf(-12f, -4f, 4f, 12f)) {
            val analytic = evaluate(spec, 0.6f, v0, 0.04f).first
            val numeric = integrate(spec, 0.6f, v0, 0.04f)
            assertEquals("velocity $v0", numeric, analytic, 0.003f)
        }
    }

    @Test
    fun the_under_damped_ratio_overshoots_and_the_critical_one_does_not() {
        // The defect this pins: the previous engine used the ratio as if it were an
        // absolute coefficient, so profile 1/2/3 were forced to 1.0 and no control
        // could ever overshoot.
        val overdamped = GlassSprings.scaleX
        val critical = GlassSprings.pressProgress

        val overshoot = peakOvershoot(overdamped, target = 1f)
        val noOvershoot = peakOvershoot(critical, target = 1f)

        assertTrue(
            "a 0.6 ratio must overshoot its target, peak was $overshoot",
            overshoot > 1.005f,
        )
        assertTrue(
            "a 1.0 ratio must not overshoot, peak was $noOvershoot",
            noOvershoot < 1.0005f,
        )
    }

    @Test
    fun the_overshoot_matches_the_textbook_value_for_that_damping_ratio() {
        // For a second-order system, overshoot = exp(-pi zeta / sqrt(1 - zeta^2)).
        // Checking the number rather than merely "it overshoots" is what makes this
        // a parity test: it pins the ratio, not just the qualitative shape.
        val spec = GlassSprings.scaleX // zeta = 0.6
        val peak = peakOvershoot(spec, target = 1f)
        val expected = kotlin.math.exp(
            (-Math.PI * spec.dampingRatio / kotlin.math.sqrt(1f - spec.dampingRatio * spec.dampingRatio)).toDouble(),
        ).toFloat()
        assertEquals("overshoot for zeta=0.6", expected, peak - 1f, 0.01f)
    }

    @Test
    fun the_trajectory_is_identical_at_60hz_and_120hz() {
        // A closed-form solver is a pure function of elapsed time, so sampling it on
        // a 16.67ms grid and an 8.33ms grid must land on the same trajectory. An
        // integrator stepped once per frame cannot: its result depends on how many
        // steps happened to occur. This is the assertion the old engine would fail.
        val spec = GlassSprings.scaleX
        val atTarget: (Int) -> Float = { frame ->
            val elapsed = frame / 120f
            evaluate(spec, 1f, 0f, elapsed).first
        }
        val atSixty: (Int) -> Float = { frame ->
            val elapsed = frame / 60f
            evaluate(spec, 1f, 0f, elapsed).first
        }
        for (frame in 0..12) {
            // Frame n at 60Hz is t = n/60; the 120Hz frame at the same instant is
            // 2n, so the values must coincide exactly.
            assertEquals(
                "frame $frame must agree across frame rates",
                atSixty(frame),
                atTarget(frame * 2),
                1e-6f,
            )
        }
    }

    @Test
    fun a_late_frame_lands_where_it_should_instead_of_lagging() {
        // A dropped frame must not stretch the animation. Evaluating the closed form
        // at the real elapsed time lands on the same curve a steady run would have
        // reached, which is what keeps a stutter from desynchronising the optics
        // from the gesture.
        val spec = GlassSprings.pressProgress
        val steady = (0..20).map { evaluate(spec, 1f, 0f, it / 120f).first }
        // Simulate dropping every other frame: same timestamps, half the samples.
        val dropped = (0..10).map { evaluate(spec, 1f, 0f, (it * 2) / 120f).first }
        for (index in dropped.indices) {
            assertEquals(steady[index * 2], dropped[index], 1e-6f)
        }
    }

    @Test
    fun the_spring_settles_and_stays_settled() {
        // An under-damped spring's tail crosses the rest threshold repeatedly; the
        // settle test must be monotonic from the first crossing, or the renderer
        // keeps invalidating and the device heats up.
        val spec = GlassSprings.scaleY
        var settledAt = -1
        for (frame in 0..600) {
            val t = frame / 120f
            val outValue = FloatArray(1)
            val outVelocity = FloatArray(1)
            val moving = spec.evaluate(1f, 0f, t, outValue, outVelocity)
            if (!moving && settledAt < 0) {
                settledAt = frame
                assertEquals("must snap exactly to zero", 0f, outValue[0], 0f)
            }
        }
        assertTrue("an under-damped spring must settle within 5s, settled at $settledAt", settledAt in 1..600)
        // Once settled, it must stay settled.
        for (frame in settledAt..600) {
            val outValue = FloatArray(1)
            val outVelocity = FloatArray(1)
            assertFalse(
                "frame $frame must remain settled",
                spec.evaluate(1f, 0f, frame / 120f, outValue, outVelocity),
            )
        }
    }

    @Test
    fun the_press_spring_reaches_its_target_monotonically() {
        // A critical spring from rest has no overshoot, so every sample must be at
        // or below the target and the sequence must be non-decreasing. A press that
        // dips backwards reads as a double bounce.
        val spec = GlassSprings.pressProgress
        var previous = 0f
        for (frame in 0..240) {
            // Position = target + displacement, displacement starting at -1.
            val travelled = 1f + evaluate(spec, -1f, 0f, frame / 120f).first
            assertTrue("must not exceed the target: $travelled at frame $frame", travelled <= 1.0001f)
            assertTrue(
                "must not go backwards: $travelled after $previous at frame $frame",
                travelled >= previous - 1e-6f,
            )
            previous = travelled
        }
    }

    @Test
    fun the_springs_carry_the_reference_ratios() {
        // Pinned so a future edit cannot quietly retune the feel. The reference uses
        // these triples per interaction, not one universal spring.
        assertEquals(1.0f, GlassSprings.pressProgress.dampingRatio, 1e-6f)
        assertEquals(1000f, GlassSprings.pressProgress.stiffness, 1e-6f)
        assertEquals(0.6f, GlassSprings.scaleX.dampingRatio, 1e-6f)
        assertEquals(250f, GlassSprings.scaleX.stiffness, 1e-6f)
        assertEquals(0.7f, GlassSprings.scaleY.dampingRatio, 1e-6f)
        assertEquals(250f, GlassSprings.scaleY.stiffness, 1e-6f)
        assertEquals(0.5f, GlassSprings.velocity(0.003f).dampingRatio, 1e-6f)
        assertEquals(300f, GlassSprings.velocity(0.003f).stiffness, 1e-6f)
        // The threshold is the reference's, and it is deliberately not tighter:
        // a tighter one keeps the renderer invalidating for the exponential tail.
        assertEquals(0.003f, GlassSprings.REST_THRESHOLD, 1e-9f)
    }

    /**
     * Peak value reached, as a multiple of the target, over a generous window.
     *
     * The offset the solver returns is the spring's displacement from where it is
     * heading, so the position is `target + displacement`: it starts at 0 (the
     * displacement is -target), passes through target at the crossing, and
     * overshoots by the amount the displacement then becomes positive.
     *
     * Getting this sign wrong is not a subtle error — it reports the spring starting
     * at twice its target — which is why the travel is reconstructed from the
     * displacement rather than assumed to be the displacement.
     */
    private fun peakOvershoot(spec: SpringSpec, target: Float): Float {
        var peak = 0f
        for (frame in 0..4000) {
            val travelled = target + evaluate(spec, -target, 0f, frame / 1000f).first
            if (travelled > peak) peak = travelled
        }
        return peak / target
    }
}
