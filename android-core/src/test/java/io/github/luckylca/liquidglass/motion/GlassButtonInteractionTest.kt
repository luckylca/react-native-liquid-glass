package io.github.luckylca.liquidglass.motion

import android.view.Choreographer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The end-to-end interaction contract for a GlassButton, driven through the real
 * driver on an injected clock.
 *
 * These are the behaviours that were previously absent, not merely untested:
 * a press that actually advances, a drag that displaces the body, a reversal that
 * keeps its speed, an interruption that continues instead of restarting, and a
 * release that returns to rest. Each is asserted as a trajectory, so a change in
 * the motion shows up as a failing number rather than a plausible screenshot.
 *
 * Frame times are 120Hz (8.333ms). Nothing sleeps.
 */
class GlassButtonInteractionTest {

    private class Scheduler : GlassMotionDriver.FrameScheduler {
        var scheduled = 0
        override fun schedule(callback: Choreographer.FrameCallback) { scheduled++ }
        override fun cancel(callback: Choreographer.FrameCallback) { }
    }

    private class Rig(private val kind: GlassInteractionKind = GlassInteractionKind.BUTTON) {
        val scheduler = Scheduler()
        var clock = 0L
        val driver = GlassMotionDriver(kind, density = 1f).also {
            it.frameScheduler = scheduler
            it.setSize(WIDTH, HEIGHT)
            // Retargets measure elapsed time on the driver's own clock. Left at the
            // default it would read wall time while frames advance an injected clock,
            // and every interruption would be evaluated at a nonsense elapsed value.
            it.clockNanos = { clock }
        }

        /** Advances [count] frames and returns the deformation each frame produced. */
        fun frames(count: Int): List<LayerTransform> {
            val out = ArrayList<LayerTransform>(count)
            repeat(count) {
                clock += FRAME_NANOS
                driver.advance(clock)
                out += applyOf(driver.state)
            }
            return out
        }

        fun applyOf(state: GlassMotionState): LayerTransform {
            val t = LayerTransform()
            InteractionDeformation.apply(state, kind, WIDTH, HEIGHT, 1f, 0f, t)
            return t
        }
    }

    private companion object {
        const val WIDTH = 300f
        const val HEIGHT = 48f
        const val FRAME_NANOS = 8_333_333L
    }

    @Test
    fun a_press_advances_the_body_rather_than_snapping_to_full() {
        // The defect this replaces: JS wrote progress=1 on down, so the first frame
        // was already fully pressed and no spring ever ran. A real press must move
        // over several frames and reach the reference's 4dp growth only at the end.
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)

        val first = rig.frames(1).single()
        val after60ms = rig.frames(7).last()
        val settled = rig.frames(120).last()

        val target = 1f + 4f / HEIGHT
        assertTrue("first frame must not already be at target: ${first.scaleX}", first.scaleX < target - 1e-3f)
        assertTrue("press must make progress: ${first.scaleX}", first.scaleX > 1f)
        assertTrue("60ms must be closer to target than the first frame", after60ms.scaleX > first.scaleX)
        assertEquals("settles at 4dp of 48px", target, settled.scaleX, 1e-3f)
    }

    @Test
    fun the_reference_press_spring_has_a_small_overshoot() {
        // The WebGL reference uses InteractiveHighlight's spring(0.5f, 300f).
        // Its first peak is deliberately above the 4dp target before settling.
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
        val peak = rig.frames(120).maxOf { it.scaleX }
        val target = 1f + 4f / HEIGHT
        assertTrue("the reference press should overshoot: peak=$peak target=$target", peak > target + 0.005f)
        assertTrue("the reference overshoot should stay small: peak=$peak target=$target", peak < target + 0.02f)
    }

    @Test
    fun a_drag_displaces_the_body_and_tanh_saturates_it() {
        // Reference: translationX = minDim * tanh(0.05 * offsetX / minDim).
        // A small drag is nearly linear; a large one saturates well below the drag
        // distance, which is what stops a hard fling from hurling the button away.
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
        rig.frames(20)

        rig.driver.onPointerMove(WIDTH / 2f + 20f, HEIGHT / 2f, 1_050L)
        val small = rig.applyOf(rig.driver.state).translationX

        rig.driver.onPointerMove(WIDTH / 2f + 400f, HEIGHT / 2f, 1_100L)
        val large = rig.applyOf(rig.driver.state).translationX

        assertTrue("a drag must displace the body: $small", small > 0.5f)
        assertTrue("displacement must grow with the drag", large > small)
        // minDim is 48; tanh saturates at 48 no matter how far the finger goes.
        assertTrue("displacement must saturate below minDim: $large", large < HEIGHT)
        assertTrue("400px of drag must not reach half of 48px saturation", large < HEIGHT * 0.55f)
    }

    @Test
    fun a_reversal_keeps_the_body_moving_with_the_finger() {
        // Dragging right then back left must pass through the origin and end up on
        // the other side, with no stall at the turn — the offset tracks the pointer
        // exactly while the finger is down.
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
        rig.frames(10)

        rig.driver.onPointerMove(WIDTH / 2f + 120f, HEIGHT / 2f, 1_050L)
        val right = rig.applyOf(rig.driver.state).translationX
        rig.driver.onPointerMove(WIDTH / 2f - 120f, HEIGHT / 2f, 1_100L)
        val left = rig.applyOf(rig.driver.state).translationX

        assertTrue("must move right first: $right", right > 0.5f)
        assertTrue("must cross to the other side: $left", left < -0.5f)
        assertEquals("reversal is antisymmetric", -right, left, 1e-3f)
    }

    @Test
    fun a_release_returns_the_body_to_rest() {
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
        rig.frames(20)
        rig.driver.onPointerMove(WIDTH / 2f + 150f, HEIGHT / 2f, 1_050L)
        assertTrue(rig.applyOf(rig.driver.state).translationX > 1f)

        rig.driver.onPointerUp(1_060L)
        val rest = rig.frames(180).last()

        assertEquals("body returns home", 0f, rest.translationX, 1e-3f)
        assertEquals("shape returns to unit scale", 1f, rest.scaleX, 1e-3f)
        assertTrue("must actually settle", rig.driver.state.isSettled)
    }

    @Test
    fun a_release_spring_homes_to_rest_and_its_overshoot_is_speed_independent() {
        // The reference's position spring is `spring(0.5f, 300f)` — damping ratio
        // 0.5, so it *does* swing past the resting point on the way home; that
        // settle is the button's bounce. What must not happen is the overshoot
        // depending on how fast the finger was moving, because the reference snaps
        // its position Animatable on every move and snapTo clears the velocity.
        // So: slow drag and fast drag must produce the same returning trajectory.
        fun releaseFrom(dragMillis: Long): List<Float> {
            val rig = Rig()
            rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
            rig.frames(10)
            rig.driver.onPointerMove(WIDTH / 2f + 80f, HEIGHT / 2f, 1_010L)
            rig.driver.onPointerMove(WIDTH / 2f + 140f, HEIGHT / 2f, 1_010L + dragMillis)
            rig.driver.onPointerUp(1_011L + dragMillis)
            return rig.frames(120).map { it.translationX }
        }
        val slow = releaseFrom(200L)
        val fast = releaseFrom(2L)
        assertEquals(slow.size, fast.size)
        for (i in slow.indices) {
            assertEquals("frame $i must not depend on drag speed", slow[i], fast[i], 1e-4f)
        }
        // And it does come home.
        assertEquals(0f, slow.last(), 1e-3f)
    }

    @Test
    fun an_interrupting_second_press_continues_the_motion() {
        // Tapping again during the release must inherit the current state, not
        // restart the press from rest. Restarting is what makes rapid taps stutter.
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
        rig.frames(20)
        rig.driver.onPointerUp(1_100L)
        val midRelease = rig.frames(3).last()
        val progressAtInterrupt = midRelease.scaleX

        rig.driver.onPointerDown(WIDTH / 2f + 30f, HEIGHT / 2f, 1_130L)
        val next = rig.frames(1).single()

        assertTrue(
            "second press must continue from ${progressAtInterrupt}, got ${next.scaleX}",
            abs(next.scaleX - progressAtInterrupt) < 0.02f,
        )
    }

    @Test
    fun rapid_taps_accumulate_instead_of_restarting() {
        // Five taps inside 300ms. Each down must inherit the previous motion, so the
        // body never fully returns to rest between them. A restart-per-tap engine
        // produces a visible sawtooth.
        val rig = Rig()
        var time = 1_000L
        var minimumDuringTaps = Float.MAX_VALUE
        repeat(5) {
            rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, time)
            minimumDuringTaps = minOf(minimumDuringTaps, rig.frames(4).minOf { t -> t.scaleX })
            time += 40
            rig.driver.onPointerUp(time)
            minimumDuringTaps = minOf(minimumDuringTaps, rig.frames(4).minOf { t -> t.scaleX })
            time += 20
        }
        assertTrue(
            "press must stay engaged across rapid taps: min=$minimumDuringTaps",
            minimumDuringTaps > 1.0005f,
        )
    }

    @Test
    fun a_cancel_drops_the_velocity_and_returns_home() {
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
        rig.frames(10)
        rig.driver.onPointerMove(WIDTH / 2f + 200f, HEIGHT / 2f, 1_020L)
        rig.driver.onPointerMove(WIDTH / 2f + 260f, HEIGHT / 2f, 1_030L)
        rig.driver.onPointerCancel()

        val rest = rig.frames(180).last()
        assertEquals(0f, rest.translationX, 1e-3f)
        assertEquals(1f, rest.scaleX, 1e-3f)
    }

    @Test
    fun the_pointer_event_channel_drives_the_same_spring_as_a_real_touch() {
        // The portal layout means touch arrives as a forwarded event, not as a
        // MotionEvent on the native view. Both entry points must produce identical
        // trajectories or the drawn animation would differ from the tested one.
        val direct = Rig()
        direct.driver.onPointerDown(150f, 24f, 1_000L)
        val directTrace = direct.frames(30).map { it.scaleX }

        val forwarded = Rig()
        forwarded.driver.applyPointerEvent(0, 150f, 24f, 1_000L)
        val forwardedTrace = forwarded.frames(30).map { it.scaleX }

        assertEquals(directTrace.size, forwardedTrace.size)
        for (i in directTrace.indices) {
            assertEquals("frame $i", directTrace[i], forwardedTrace[i], 1e-5f)
        }
    }

    @Test
    fun a_forwarded_move_before_any_down_does_not_move_the_body() {
        // A move with no preceding down must be ignored, or a stray hover would
        // displace a button that was never touched.
        val rig = Rig()
        rig.driver.applyPointerEvent(1, 10f, 10f, 1_000L)
        assertTrue(!rig.driver.hasInput)
        assertEquals(0f, rig.applyOf(rig.driver.state).translationX, 1e-5f)
    }

    @Test
    fun optical_progress_clamps_the_press_overshoot_without_a_second_spring() {
        // Both channels use the reference press spring. The body keeps its small
        // underdamped overshoot while optical intensity clamps at full strength.
        val rig = Rig()
        rig.driver.onPointerDown(150f, 24f, 1_000L)
        repeat(30) {
            rig.clock += FRAME_NANOS
            rig.driver.advance(rig.clock)
            val state = rig.driver.state
            assertEquals("optical progress is the bounded press progress", state.pressProgress.coerceIn(0f, 1f), state.opticalProgress, 1e-6f)
        }
    }

    @Test
    fun the_shape_and_its_transform_share_one_state() {
        // The published deformation must be what the renderer draws. If the renderer
        // recomputed the transform from different inputs the silhouette could lead
        // or lag the refraction band by a frame.
        val rig = Rig()
        rig.driver.onPointerDown(150f, 24f, 1_000L)
        rig.frames(10)
        rig.driver.onPointerMove(260f, 40f, 1_050L)
        rig.frames(2)

        val state = rig.driver.state
        val recomputed = rig.applyOf(state)
        assertEquals(recomputed.translationX, state.translationX, 1e-5f)
        assertEquals(recomputed.translationY, state.translationY, 1e-5f)
        assertEquals(recomputed.scaleX, state.deformationScaleX, 1e-5f)
        assertEquals(recomputed.scaleY, state.deformationScaleY, 1e-5f)
    }

    @Test
    fun vertical_drag_and_release_stretches_vertically_then_returns_home() {
        val rig = Rig()
        rig.driver.onPointerDown(WIDTH / 2f, HEIGHT / 2f, 1_000L)
        rig.frames(10)
        rig.driver.onPointerMove(WIDTH / 2f, HEIGHT / 2f - 120f, 1_040L)
        val dragged = rig.applyOf(rig.driver.state)
        assertTrue("upward drag must produce negative translationY, was ${dragged.translationY}", dragged.translationY < -3f)
        assertTrue("vertical drag must stretch scaleY >= scaleX", dragged.scaleY >= dragged.scaleX)

        rig.driver.onPointerUp(1_060L)
        val midReturn = rig.frames(15).last()
        assertTrue("release must move back toward zero", abs(midReturn.translationY) < abs(dragged.translationY))
        val settled = rig.frames(165).last()
        assertEquals(0f, settled.translationY, 1e-3f)
        assertEquals(1f, settled.scaleY, 1e-3f)
    }
}
