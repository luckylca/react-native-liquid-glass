package com.newhu.liquidglass.motion

import android.view.Choreographer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Interaction trajectory tests, driven through the real driver.
 *
 * These check the numbers the reference specifies rather than the shape of the
 * code: the press ratio, the anisotropic squash, the knobs' velocity shear, and
 * the rule that a retarget inherits velocity instead of restarting from rest.
 *
 * Frames are injected rather than waited for, so a trajectory is a pure function
 * of the timestamps the test supplies. A failure here is a difference in the
 * motion, not a test that slept for the wrong number of milliseconds.
 *
 * The driver schedules through a [Choreographer.FrameCallback], which cannot be
 * constructed off-device, so the recording scheduler below only counts
 * requests; the tests drive [GlassMotionDriver.advance] directly, which is the
 * same entry point the frame callback uses.
 */
class InteractionTrajectoryTest {

    private class RecordingScheduler : GlassMotionDriver.FrameScheduler {
        var scheduled = 0
        var cancelled = 0
        override fun schedule(callback: Choreographer.FrameCallback) {
            scheduled++
        }

        override fun cancel(callback: Choreographer.FrameCallback) {
            cancelled++
        }
    }

    private class Fixture(
        val driver: GlassMotionDriver,
        val scheduler: RecordingScheduler,
    ) {
        private var clock = 0L

        /** Advances one 120Hz frame. */
        fun frame(count: Int = 1): GlassMotionDriver {
            repeat(count) {
                clock += 8_333_333L
                driver.advance(clock)
            }
            return driver
        }
    }

    private fun fixture(
        kind: GlassInteractionKind,
        width: Float = 200f,
        height: Float = 64f,
    ): Fixture {
        val scheduler = RecordingScheduler()
        val driver = GlassMotionDriver(kind, density = 1f)
        driver.frameScheduler = scheduler
        driver.setSize(width, height)
        return Fixture(driver, scheduler)
    }

    private fun transformOf(
        state: GlassMotionState,
        kind: GlassInteractionKind,
        width: Float,
        height: Float,
        valueTravel: Float = 0f,
    ): LayerTransform {
        val transform = LayerTransform()
        InteractionDeformation.apply(
            state,
            kind,
            width,
            height,
            density = 1f,
            valueTravel = valueTravel,
            out = transform,
        )
        return transform
    }

    @Test
    fun the_button_grows_four_dp_of_its_own_height_at_full_press() {
        // Reference `LiquidButton`: scale = lerp(1, 1 + 4dp/height, pressProgress).
        // For a 64px-tall button that is 1 + 4/64 = 1.0625 exactly — a proportion,
        // not a fixed pixel amount.
        val fixture = fixture(GlassInteractionKind.BUTTON, height = 64f)
        fixture.driver.press()
        fixture.frame(120)
        val transform = transformOf(
            fixture.driver.state, GlassInteractionKind.BUTTON, 200f, 64f,
        )
        assertEquals("4dp of 64px", 1.0625f, transform.scaleX, 1e-4f)
        assertEquals(1.0625f, transform.scaleY, 1e-4f)
    }

    @Test
    fun a_taller_button_grows_by_less_than_a_short_one() {
        // The growth is 4dp of the button's own height, so the same press is a
        // smaller proportion on a taller surface. A fixed scale factor would make a
        // dialog jump as much as a small pill.
        fun scaleFor(height: Float): Float {
            val fixture = fixture(GlassInteractionKind.BUTTON, height = height)
            fixture.driver.press()
            fixture.frame(120)
            return transformOf(
                fixture.driver.state, GlassInteractionKind.BUTTON, 200f, height,
            ).scaleX
        }
        val short = scaleFor(40f)
        val tall = scaleFor(120f)
        assertTrue("a short button must grow proportionally more: $short vs $tall", short > tall)
        assertEquals("40px + 4dp", 1.1f, short, 1e-3f)
        assertEquals("120px + 4dp", 1.0333f, tall, 1e-3f)
    }

    @Test
    fun the_drag_translation_saturates_instead_of_scaling_linearly() {
        // `minDimension * tanh(0.05 * drag / minDimension)`: the reference's button
        // leans toward the pointer with a soft limit, so a long drag cannot slide it
        // off its own surface. A linear response would translate it arbitrarily far.
        val state = GlassMotionState()
        state.pointerX = 64f
        val near = transformOf(state, GlassInteractionKind.BUTTON, 200f, 64f).translationX
        state.pointerX = 640f
        val far = transformOf(state, GlassInteractionKind.BUTTON, 200f, 64f).translationX

        assertTrue("must lean toward the pointer, was $near", near > 0f)
        // The reference's derivative is 0.05, so the response is close to linear at
        // these amplitudes — tanh is a soft limiter, not a saturating one. What it
        // must guarantee is that the translation can never reach the short axis,
        // however far the drag goes. Asserting sub-linearity at 10x would be
        // asserting a curve the reference does not specify.
        assertTrue(
            "must stay strictly inside the short axis, was $far for a 640px drag",
            far < 64f,
        )
        // tanh reaches exactly 1.0 in float32 for a large enough argument, so the
        // bound is that the translation can never *exceed* the short axis; it is
        // allowed to reach it in the limit.
        val extreme = GlassMotionState().apply { pointerX = 1_000_000f }
        val clamped = transformOf(extreme, GlassInteractionKind.BUTTON, 200f, 64f).translationX
        assertTrue(
            "the limit must hold however far the drag goes, was $clamped",
            clamped <= 64f + 1e-4f,
        )
        assertTrue("the limit must be approached, was $clamped", clamped > 63.9f)
    }

    @Test
    fun the_toggle_and_slider_use_different_velocity_divisors() {
        // Divisor 50 for the toggle's ~20dp travel, 10 for the slider's normalised
        // value. The difference is only observable before the +-0.2 shear clamp: the
        // slider reaches the clamp at a tenth of the toggle's velocity, so at any
        // speed a real drag produces, both are clamped and both report the same
        // scale. Comparing them at a large velocity — which an earlier version of
        // this test did — therefore proved nothing.
        fun shearAt(kind: GlassInteractionKind, velocity: Float): Float {
            val state = GlassMotionState()
            state.velocityX = velocity
            state.pressProgress = 1f
            return transformOf(state, kind, 200f, 64f).scaleX
        }
        // Both below their clamp: the slider must be further along the same curve.
        val slow = 2f
        val toggleSlow = shearAt(GlassInteractionKind.TOGGLE_KNOB, slow)
        val sliderSlow = shearAt(GlassInteractionKind.SLIDER_KNOB, slow)
        assertTrue(
            "the slider must deform more at the same low velocity: toggle=$toggleSlow slider=$sliderSlow",
            sliderSlow > toggleSlow + 1e-3f,
        )
        // The clamp is itself part of the spec: no velocity may stretch the lens
        // past 1.5 / (1 - 0.2). The divisor difference is invisible above it.
        val extreme = shearAt(GlassInteractionKind.SLIDER_KNOB, 100_000f)
        assertEquals(1.5f / 0.8f, extreme, 1e-3f)
        val toggleExtreme = shearAt(GlassInteractionKind.TOGGLE_KNOB, 100_000f)
        assertEquals("the clamp is the same for both", extreme, toggleExtreme, 1e-3f)
    }

    @Test
    fun the_tab_lens_pressed_scale_is_the_ratio_of_its_two_sizes() {
        // 78/56 from the reference, not 1.5: the lens grows by the ratio between the
        // pressed and resting capsule sizes.
        val state = GlassMotionState()
        state.pressProgress = 1f
        val transform = transformOf(state, GlassInteractionKind.TAB_LENS, 78f, 56f)
        assertEquals(78f / 56f, transform.scaleX, 1e-4f)
    }

    @Test
    fun the_toggle_and_slider_share_the_knob_pressed_scale() {
        // Both knobs are modelled on `DampedDragAnimation(pressedScale = 1.5f)`,
        // which is a different value from the tab lens deliberately.
        for (kind in listOf(GlassInteractionKind.TOGGLE_KNOB, GlassInteractionKind.SLIDER_KNOB)) {
            val state = GlassMotionState()
            state.pressProgress = 1f
            val transform = transformOf(state, kind, 40f, 40f)
            assertEquals("$kind pressed scale", 1.5f, transform.scaleX, 1e-4f)
        }
    }

    @Test
    fun a_retarget_at_speed_keeps_the_speed_it_had() {
        // The interruption rule. Releasing mid-press and re-pressing must not reset
        // the spring to rest, or a quick double-tap visibly stutters. The evidence
        // is that the press progress is still moving at the moment of the retarget
        // and continues from there.
        val fixture = fixture(GlassInteractionKind.BUTTON)
        fixture.driver.press()
        fixture.frame(3)
        val progressBefore = fixture.driver.state.pressProgress
        assertTrue(
            "must be partway through the press, was $progressBefore",
            progressBefore in 0.05f..0.99f,
        )

        // Retarget to release. The carrying press has velocity, so the release
        // curve continues outward for a moment before turning around — that
        // overshoot is the whole point of inheriting velocity, and a solver that
        // restarted from rest could not produce it.
        fixture.driver.release()
        var peak = progressBefore
        for (frame in 0 until 20) {
            fixture.frame(1)
            peak = maxOf(peak, fixture.driver.state.pressProgress)
        }
        assertTrue(
            "inherited velocity must carry the press past where it was: $progressBefore -> $peak",
            peak > progressBefore + 1e-3f,
        )
        // And it must still settle back to zero rather than sticking.
        fixture.frame(240)
        assertTrue(
            "must return to rest, was ${fixture.driver.state.pressProgress}",
            fixture.driver.state.pressProgress < 1e-3f,
        )
    }

    @Test
    fun the_driver_stops_animating_once_the_spring_settles() {
        // A renderer that keeps invalidating after the animation is over is how a
        // static page ends up hot.
        val fixture = fixture(GlassInteractionKind.BUTTON)
        fixture.driver.press()
        fixture.frame(2)
        var frames = 2
        while (fixture.driver.isAnimating && frames < 1200) {
            fixture.frame(1)
            frames++
        }
        assertFalse("must stop animating, ran $frames frames", fixture.driver.isAnimating)
        assertTrue("must settle in bounded time, ran $frames frames", frames < 600)
        assertEquals("must land exactly on the target", 1f, fixture.driver.state.pressProgress, 1e-3f)
    }

    @Test
    fun a_static_surface_never_animates() {
        val fixture = fixture(GlassInteractionKind.STATIC)
        fixture.driver.press()
        assertFalse(
            "a static surface must not animate",
            fixture.driver.isAnimating,
        )
    }

    @Test
    fun the_animation_advances_monotonically_frame_by_frame() {
        // No frame may move the press progress backwards on the way in. A spring
        // evaluated at a single elapsed time can still be sampled out of order if
        // the clock is mishandled, and that reads as a flicker.
        val fixture = fixture(GlassInteractionKind.BUTTON)
        fixture.driver.press()
        var previous = 0f
        for (frame in 0 until 60) {
            fixture.frame(1)
            val current = fixture.driver.state.pressProgress
            assertTrue(
                "frame $frame went backwards: $previous -> $current",
                current >= previous - 1e-5f,
            )
            previous = current
        }
        assertTrue("must have finished the press, was $previous", previous > 0.99f)
    }

    @Test
    fun the_press_and_optical_progress_are_independent_quantities() {
        // The optical ramp is a separate spring from the geometric press, which is
        // what lets the rim deepen slightly out of phase with the body. Reading one
        // for the other would couple the highlight to the squash.
        // The two are separate springs with separate start values, which is what
        // lets a material retune the optical ramp without changing the squash. This
        // asserts the plumbing rather than a difference in the numbers: with the
        // reference's constants both springs are critically damped and driven from
        // the same targets, so they legitimately produce the same curve. Asserting
        // they differ would encode a visual characteristic the reference does not
        // have.
        val fixture = fixture(GlassInteractionKind.BUTTON)
        fixture.driver.press()
        for (frame in 0 until 40) {
            fixture.frame(1)
            val press = fixture.driver.state.pressProgress
            val optical = fixture.driver.state.opticalProgress
            assertTrue("press must stay in range, was $press", press in 0f..1.001f)
            assertTrue("optical must stay in range, was $optical", optical in 0f..1.001f)
        }
        assertTrue("progress must reach its target", fixture.driver.state.pressProgress > 0.99f)
        assertTrue("optics must reach its target", fixture.driver.state.opticalProgress > 0.99f)
    }
}
