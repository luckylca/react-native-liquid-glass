package io.github.luckylca.liquidglass.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic trace tests for the deformation laws and the velocity tracker.
 *
 * The interaction timeline below is the one the acceptance contract specifies:
 * down at (100,100), four moves, then up. The tests assert the *shape* of the
 * response — that translation saturates, that the button stretches along the
 * drag, that the knobs shear with velocity and not with position — because those
 * are the properties that distinguish the reference from a generic spring.
 */
class InteractionDeformationTest {

    @Test
    fun a_button_translation_saturates_at_its_own_size() {
        val state = GlassMotionState()
        val out = LayerTransform()
        // A drag far larger than the button: tanh must keep the body near, not
        // launch it across the screen.
        state.pointerX = 10_000f
        state.pointerY = 0f
        InteractionDeformation.apply(state, GlassInteractionKind.BUTTON, 160f, 48f, 1f, 0f, out)
        assertTrue("translation must stay within the surface size, was ${out.translationX}", out.translationX <= 48f)
        assertTrue("translation must be positive for a rightward drag", out.translationX > 0f)
    }

    @Test
    fun a_button_stretches_along_the_drag_direction_only() {
        val state = GlassMotionState()
        val out = LayerTransform()
        state.pressProgress = 1f
        state.pointerX = 40f
        state.pointerY = 0f
        InteractionDeformation.apply(state, GlassInteractionKind.BUTTON, 160f, 48f, 1f, 0f, out)
        assertTrue("horizontal drag must widen more than it heightens", out.scaleX > out.scaleY)

        state.pointerX = 0f
        state.pointerY = 40f
        InteractionDeformation.apply(state, GlassInteractionKind.BUTTON, 160f, 48f, 1f, 0f, out)
        assertTrue("vertical drag must heighten more than it widens", out.scaleY > out.scaleX)
    }

    @Test
    fun the_button_press_growth_matches_the_reference_four_dp() {
        val state = GlassMotionState()
        val out = LayerTransform()
        state.pressProgress = 1f
        // 4dp of growth on a 48px surface at density 1.
        InteractionDeformation.apply(state, GlassInteractionKind.BUTTON, 160f, 100f, 1f, 0f, out)
        assertEquals(1f + 4f / 100f, out.scaleX, 1e-4f)
    }

    @Test
    fun a_knob_shears_with_velocity_and_not_with_position() {
        val state = GlassMotionState()
        val out = LayerTransform()
        state.pressProgress = 1f

        // Two different travels, same velocity: the scale must be identical.
        InteractionDeformation.apply(state, GlassInteractionKind.SLIDER_KNOB, 40f, 24f, 1f, 0f, out)
        val atStart = out.scaleX
        InteractionDeformation.apply(state, GlassInteractionKind.SLIDER_KNOB, 40f, 24f, 1f, 120f, out)
        assertEquals(atStart, out.scaleX, 1e-6f)
        assertEquals(120f, out.translationX, 1e-6f)

        // Adding velocity must stretch the body along x and compress it on y.
        state.velocityX = 400f
        InteractionDeformation.apply(state, GlassInteractionKind.SLIDER_KNOB, 40f, 24f, 1f, 0f, out)
        assertTrue("positive velocity must widen the knob", out.scaleX > atStart)
        assertTrue("positive velocity must flatten the knob", out.scaleY < atStart)
    }

    @Test
    fun the_reference_knob_pressed_scale_is_one_and_a_half() {
        val state = GlassMotionState()
        val out = LayerTransform()
        state.pressProgress = 1f
        InteractionDeformation.apply(state, GlassInteractionKind.TOGGLE_KNOB, 40f, 24f, 1f, 0f, out)
        assertEquals(1.5f, out.scaleX, 1e-4f)
        InteractionDeformation.apply(state, GlassInteractionKind.TAB_LENS, 78f, 56f, 1f, 0f, out)
        assertEquals(78f / 56f, out.scaleX, 1e-4f)
    }

    @Test
    fun the_toggle_samples_a_flattened_track_at_rest() {
        // At rest the knob's backdrop has no vertical extent, which is why the
        // knob reads as a detached bubble rather than a window onto the track.
        val (scaleX, scaleY) = InteractionDeformation.toggleTrackSampleScale(0f)
        assertEquals(2f / 3f, scaleX, 1e-5f)
        assertEquals(0f, scaleY, 1e-5f)
        val (pressedX, pressedY) = InteractionDeformation.toggleTrackSampleScale(1f)
        assertEquals(0.75f, pressedX, 1e-5f)
        assertEquals(0.75f, pressedY, 1e-5f)
    }

    @Test
    fun the_slider_samples_a_full_track_when_pressed() {
        val (restX, restY) = InteractionDeformation.sliderTrackSampleScale(0f)
        assertEquals(2f / 3f, restX, 1e-5f)
        assertEquals(0f, restY, 1e-5f)
        val (pressedX, pressedY) = InteractionDeformation.sliderTrackSampleScale(1f)
        assertEquals(1f, pressedX, 1e-5f)
        assertEquals(1f, pressedY, 1e-5f)
    }
}

class PointerVelocityTrackerTest {

    @Test
    fun a_straight_line_drag_reports_its_exact_speed() {
        val tracker = PointerVelocityTracker()
        // 100 px in 100 ms => 1000 px/s.
        var t = 0L
        var x = 0f
        repeat(11) {
            tracker.add(t, x, 0f)
            t += 10L
            x += 10f
        }
        val (vx, _) = tracker.estimate()
        assertEquals(1000f, vx, 1f)
    }

    @Test
    fun the_window_drops_old_samples() {
        val tracker = PointerVelocityTracker(windowMillis = 100L)
        // A fast flick, then a long pause, then a slow nudge: the pause must
        // age out the flick rather than letting it dominate the release.
        var t = 0L
        repeat(5) {
            tracker.add(t, it * 40f, 0f)
            t += 8L
        }
        t += 500L
        repeat(5) {
            tracker.add(t, 200f + it * 2f, 0f)
            t += 10L
        }
        val (vx, _) = tracker.estimate()
        assertTrue("stale flick must not dominate, got $vx", vx < 400f)
        assertTrue("nudge must still be forward", vx > 0f)
    }

    @Test
    fun a_reversal_reports_the_new_direction() {
        val tracker = PointerVelocityTracker()
        var t = 0L
        var x = 100f
        repeat(6) {
            tracker.add(t, x, 0f)
            t += 8L
            x -= 12f
        }
        val (vx, _) = tracker.estimate()
        assertTrue("a reverse drag must report negative velocity, got $vx", vx < -100f)
    }

    @Test
    fun a_single_sample_reports_no_velocity() {
        val tracker = PointerVelocityTracker()
        tracker.add(0L, 10f, 10f)
        assertEquals(0f, tracker.estimate().first, 0f)
        assertEquals(0f, tracker.estimate().second, 0f)
    }

    @Test
    fun duplicate_timestamps_do_not_blow_up_the_fit() {
        val tracker = PointerVelocityTracker()
        tracker.add(0L, 0f, 0f)
        tracker.add(0L, 0f, 0f)
        tracker.add(0L, 0f, 0f)
        assertEquals(0f, tracker.estimate().first, 0f)
    }

    @Test
    fun the_ring_never_grows_past_capacity() {
        val tracker = PointerVelocityTracker(capacity = 20)
        repeat(200) { tracker.add(it * 4L, it.toFloat(), 0f) }
        assertTrue("ring must stay bounded, was ${tracker.size}", tracker.size <= 20)
    }
}

class GlassMotionDriverTest {

    /**
     * A frame source that records scheduling instead of touching a Choreographer.
     * The driver still runs its real settle logic; only the clock is borrowed.
     */
    private class HeadlessScheduler : GlassMotionDriver.FrameScheduler {
        var scheduled = false
        override fun schedule(callback: android.view.Choreographer.FrameCallback) {
            scheduled = true
        }
        override fun cancel(callback: android.view.Choreographer.FrameCallback) {
            scheduled = false
        }
    }

    /** A driver whose clock the test advances by hand. */
    private class Harness(kind: GlassInteractionKind) {
        var nowNanos = 0L
        val driver: GlassMotionDriver = GlassMotionDriver(kind, 1f).apply {
            frameScheduler = HeadlessScheduler()
            clockNanos = { nowNanos }
        }
    }

    @Test
    fun a_press_and_release_leaves_the_driver_settled() {
        val harness = Harness(GlassInteractionKind.BUTTON)
        val driver = harness.driver
        driver.setSize(160f, 48f)
        harness.nowNanos = 0L
        driver.onPointerDown(80f, 24f, 0L)
        harness.nowNanos = 30_000_000L
        driver.onPointerUp(30L)
        // Advance well past the slowest spring's settle time.
        var settled = false
        var t = 30_000_000L
        while (t < 2_000_000_000L) {
            settled = !driver.advance(t)
            t += 8_333_333L
            if (settled) break
        }
        assertTrue("driver must come to rest", settled)
        assertTrue("state must be flagged settled", driver.state.isSettled)
        assertEquals(0f, driver.state.pressProgress, 0.01f)
        assertEquals(0f, driver.state.opticalProgress, 0.01f)
    }

    @Test
    fun the_pointer_offset_is_measured_from_the_down_point() {
        // Pressing at (80,24) and not moving must produce zero offset, not an
        // offset of (80,24) toward the shape centre.
        val driver = Harness(GlassInteractionKind.BUTTON).driver
        driver.setSize(160f, 48f)
        driver.onPointerDown(80f, 24f, 0L)
        assertEquals(0f, driver.state.pointerX, 1e-4f)
        assertEquals(0f, driver.state.pointerY, 1e-4f)
        driver.onPointerMove(120f, 24f, 50L)
        assertEquals(40f, driver.state.pointerX, 1e-3f)
        assertEquals(0f, driver.state.pointerY, 1e-3f)
    }

    @Test
    fun a_cancel_drops_the_velocity_instead_of_flinging() {
        val driver = Harness(GlassInteractionKind.SLIDER_KNOB).driver
        driver.setSize(40f, 24f)
        driver.onPointerDown(20f, 12f, 0L)
        driver.onPointerMove(60f, 12f, 16L)
        driver.onPointerCancel()
        assertEquals(0f, driver.state.velocityX, 1e-4f)
        assertEquals(0f, driver.state.velocityY, 1e-4f)
    }

    @Test
    fun an_interrupted_press_keeps_its_velocity() {
        val harness = Harness(GlassInteractionKind.BUTTON)
        val driver = harness.driver
        driver.setSize(160f, 48f)
        harness.nowNanos = 0L
        driver.onPointerDown(80f, 24f, 0L)
        // Let the press spring build up speed before interrupting it.
        driver.advance(20_000_000L)
        val progressMidPress = driver.state.pressProgress
        assertTrue("press must have started, got $progressMidPress", progressMidPress > 0.05f)

        // Retarget mid-flight at t=20ms: the release must inherit the velocity the
        // body already had rather than restarting from rest.
        harness.nowNanos = 20_000_000L
        driver.onPointerUp(20L)
        driver.advance(24_000_000L)
        assertFalse("a release mid-press must still be animating", driver.state.isSettled)
        assertTrue(
            "progress must be continuous across the interruption",
            kotlin.math.abs(driver.state.pressProgress - progressMidPress) < 0.5f,
        )
    }
}
