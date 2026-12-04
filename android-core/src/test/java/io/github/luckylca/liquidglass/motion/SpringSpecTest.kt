package io.github.luckylca.liquidglass.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Motion tests.
 *
 * The deterministic-trace requirement is that the same input timeline produces
 * the same output timeline on any frame rate. These tests drive the springs by
 * elapsed time instead of by frame, which is exactly the property being checked:
 * a spring sampled at 60Hz and at 120Hz must agree at every shared instant.
 */
class SpringSpecTest {

    private val value = FloatArray(1)
    private val velocity = FloatArray(1)

    private fun sample(spec: SpringSpec, offset: Float, v0: Float, t: Float): Pair<Float, Float> {
        spec.evaluate(offset, v0, t, value, velocity)
        return Pair(value[0], velocity[0])
    }

    @Test
    fun a_critically_damped_spring_decays_without_overshoot() {
        val spec = SpringSpec(1f, 1000f, 0.0001f)
        var previous = 1f
        var t = 0f
        while (t < 0.4f) {
            val (offset, _) = sample(spec, 1f, 0f, t)
            assertTrue("critical damping must not overshoot at t=$t: $offset", offset <= 1f + 1e-5f)
            assertTrue("must decay monotonically at t=$t: $offset > $previous", offset <= previous + 1e-5f)
            previous = offset
            t += 0.004f
        }
        assertTrue("must reach rest", previous < 0.01f)
    }

    @Test
    fun an_under_damped_spring_overshoots() {
        // Toggle and slider knobs use 0.6-0.7; that overshoot is visible and is
        // part of the reference feel.
        val spec = SpringSpec(0.6f, 250f, 0.0001f)
        var minimum = 1f
        var t = 0f
        while (t < 0.6f) {
            val (offset, _) = sample(spec, 1f, 0f, t)
            if (offset < minimum) minimum = offset
            t += 0.002f
        }
        assertTrue("0.6 ratio must undershoot past zero, min was $minimum", minimum < -0.02f)
    }

    @Test
    fun an_over_damped_spring_approaches_rest_without_crossing() {
        val spec = SpringSpec(1.6f, 400f, 0.0001f)
        var t = 0f
        while (t < 0.8f) {
            val (offset, _) = sample(spec, 1f, 0f, t)
            assertTrue("over-damped must not cross zero at t=$t: $offset", offset >= -1e-4f)
            t += 0.004f
        }
    }

    @Test
    fun the_trajectory_is_independent_of_sample_rate() {
        val spec = SpringSpec(0.7f, 250f, 0.0f)
        // Sample the same analytic solution at two different frame rates and
        // compare at the instants they share.
        val coarse = (0..24).map { sample(spec, 1f, -0.5f, it / 60f) }
        val fine = (0..48).map { sample(spec, 1f, -0.5f, it / 120f) }
        for (index in coarse.indices) {
            val fineIndex = index * 2
            assertEquals(
                "value must agree at t=${index / 60f}",
                coarse[index].first,
                fine[fineIndex].first,
                1e-5f,
            )
            assertEquals(
                "velocity must agree at t=${index / 60f}",
                coarse[index].second,
                fine[fineIndex].second,
                1e-4f,
            )
        }
    }

    @Test
    fun an_inherited_velocity_changes_the_path() {
        val spec = SpringSpec(0.7f, 250f, 0.0f)
        val atRest = sample(spec, 1f, 0f, 0.05f).first
        val withVelocity = sample(spec, 1f, 6f, 0.05f).first
        assertTrue("release velocity must bend the curve, got $withVelocity vs $atRest", withVelocity > atRest)
    }

    @Test
    fun the_spring_reports_settled_and_zeroes_the_residual() {
        val spec = SpringSpec(1f, 1000f, 0.01f)
        val moving = spec.evaluate(1f, 0f, 0f, value, velocity)
        assertTrue(moving)
        val settled = spec.evaluate(1f, 0f, 2f, value, velocity)
        assertFalse(settled)
        assertEquals(0f, value[0], 0f)
        assertEquals(0f, velocity[0], 0f)
    }

    @Test
    fun the_reference_spring_table_has_distinct_control_feels() {
        // Guard against a future refactor collapsing every control onto one
        // spring, which is what the previous engine did.
        assertTrue(GlassSprings.scaleX.dampingRatio != GlassSprings.scaleY.dampingRatio)
        assertEquals(1f, GlassSprings.pressProgress.dampingRatio, 0f)
        assertTrue(GlassSprings.highlightProgress.dampingRatio < 1f)
        assertTrue(GlassSprings.tabPanelOffset.stiffness != GlassSprings.value(0.001f).stiffness)
    }
}
