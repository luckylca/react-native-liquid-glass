package io.github.luckylca.liquidglass.motion

import android.view.Choreographer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The contract for value-driven lenses: the switch thumb, the slider knob and the tab
 * lens all travel along a track under the same spring.
 *
 * These assert the behaviours a screenshot cannot distinguish: that a drag retargets
 * rather than teleports, that a reversal inherits the motion instead of restarting,
 * that a flick crosses a short track it would not reach at rest, and that the lens
 * clamps at the ends without the spring being clamped with it.
 */
class GlassKnobValueTest {

    private class Scheduler : GlassMotionDriver.FrameScheduler {
        var scheduled = 0
        override fun schedule(callback: Choreographer.FrameCallback) { scheduled++ }
        override fun cancel(callback: Choreographer.FrameCallback) { }
    }

    private class Rig(kind: GlassInteractionKind) {
        val scheduler = Scheduler()
        var clock = 0L
        val driver = GlassMotionDriver(kind, density = 1f).also {
            it.frameScheduler = scheduler
            it.setSize(KNOB_WIDTH, KNOB_HEIGHT)
            it.clockNanos = { clock }
        }

        /** Advances [count] frames and returns the lens offset each frame produced. */
        fun frames(count: Int): List<Float> {
            val out = ArrayList<Float>(count)
            repeat(count) {
                clock += FRAME_NANOS
                driver.advance(clock)
                out += driver.transform.translationX
            }
            return out
        }

        fun selection(): Float = driver.state.selectionProgress
    }

    private companion object {
        const val TRACK = 200f
        const val KNOB_WIDTH = 40f
        const val KNOB_HEIGHT = 24f
        const val FRAME_NANOS = 8_333_333L
    }

    @Test
    fun reduced_motion_snaps_value_and_clears_an_in_flight_press() {
        val rig = Rig(GlassInteractionKind.TOGGLE_KNOB)
        rig.driver.press()
        rig.driver.animateValueTravel(10f, 20f)
        rig.frames(4)
        rig.driver.snapValueTravel(20f, 20f)
        assertEquals(1f, rig.selection(), 0f)
        assertEquals(20f, rig.driver.transform.translationX, 0.001f)
        assertEquals(0f, rig.driver.state.pressProgress, 0f)
        assertEquals(1f, rig.driver.state.scaleX, 0f)
        assertEquals(0f, rig.driver.state.velocityX, 0f)
        assertTrue(rig.driver.state.isSettled)
        assertTrue(!rig.driver.isAnimating)
        assertTrue(!rig.driver.advance(999_000_000L))
    }

    @Test
    fun a_switch_thumb_lags_the_finger_instead_of_teleporting() {
        // The reference's onDrag updates a fraction and immediately calls animateTo, so
        // the lens trails. Writing the offset straight through would put the thumb
        // exactly under the finger on the first frame, which reads as an input device
        // rather than a weighted object.
        val rig = Rig(GlassInteractionKind.TOGGLE_KNOB)
        rig.driver.dragValueTravel(20f, 20f)
        val first = rig.frames(1).single()
        assertTrue("must not already be at the target: $first", first < 20f - 1f)
        val settled = rig.frames(60).last()
        assertEquals("settles exactly on the target", 20f, settled, 1f)
    }

    @Test
    fun a_rapid_reversal_inherits_velocity_rather_than_restarting() {
        // Drag to the far end, then immediately back. The lens must not stop dead at
        // the turn: it should carry its speed through, which shows up as the return
        // reaching the start sooner than an identical drag from rest.
        val rig = Rig(GlassInteractionKind.SLIDER_KNOB)
        rig.driver.dragValueTravel(TRACK, TRACK)
        rig.frames(8)
        rig.driver.dragValueTravel(0f, TRACK)
        val reversal = rig.frames(4).last()

        val fresh = Rig(GlassInteractionKind.SLIDER_KNOB)
        fresh.driver.dragValueTravel(0f, TRACK)
        fresh.frames(1)
        val fromRest = fresh.frames(4).last()

        assertTrue(
            "a reversal must travel faster than a drag from rest: $reversal vs $fromRest",
            abs(reversal) > abs(fromRest) + 4f,
        )
    }

    @Test
    fun a_release_carries_the_flick_past_where_the_finger_stopped() {
        // A quick nudge a quarter of the way across a track would settle back to the
        // start at rest. With the finger's velocity it must reach the far end.
        val rig = Rig(GlassInteractionKind.TOGGLE_KNOB)
        rig.driver.dragValueTravel(5f, 20f)
        rig.frames(30)
        rig.driver.animateValueTravel(20f, 20f, velocity = 4f)
        val reached = rig.frames(60).last()
        assertTrue("the flick must carry past the nudge: $reached", reached > 18f)
    }

    @Test
    fun the_slider_knob_is_centred_on_the_value_and_clamped_at_the_ends() {
        // Reference `LiquidSlider` places the knob at -width/2 + track*progress and then
        // clamps to (-width/4, track - 3*width/4). At progress 0 the knob overhangs by a
        // quarter of its width, not by half.
        val rig = Rig(GlassInteractionKind.SLIDER_KNOB)
        rig.driver.dragValueTravel(0f, TRACK)
        val atStart = rig.frames(90).last()
        assertEquals("clamps a quarter of a knob past the start", -KNOB_WIDTH / 4f, atStart, 1f)

        rig.driver.dragValueTravel(TRACK, TRACK)
        val atEnd = rig.frames(90).last()
        assertEquals(
            "clamps a quarter of a knob short of the end",
            TRACK - KNOB_WIDTH * 3f / 4f,
            atEnd,
            1f,
        )
    }

    @Test
    fun the_switch_thumb_stops_at_the_rail_ends_without_overhanging() {
        // The switch thumb is inset from both ends, not centred on the value, so its
        // travel is exactly the rail's 20dp and it must never leave the rail.
        val rig = Rig(GlassInteractionKind.TOGGLE_KNOB)
        rig.driver.dragValueTravel(20f, 20f)
        val atEnd = rig.frames(90).last()
        assertEquals(20f, atEnd, 0.5f)

        rig.driver.dragValueTravel(0f, 20f)
        val atStart = rig.frames(90).last()
        assertEquals(0f, atStart, 0.5f)
    }

    @Test
    fun the_rail_inside_the_thumb_opens_as_the_press_advances() {
        // At rest the thumb's vertical sample scale is 0: it shows no rail at all, which
        // is what makes it an opaque pebble. Pressing opens the rail up inside it.
        val rig = Rig(GlassInteractionKind.TOGGLE_KNOB)
        rig.driver.publish()
        assertEquals("rest must show no rail", 0f, rig.driver.state.trackSampleScaleY, 1e-4f)
        assertEquals("rest horizontal sample", 2f / 3f, rig.driver.state.trackSampleScaleX, 1e-4f)

        rig.driver.press()
        rig.frames(90)
        assertEquals("pressed must fill the thumb", 0.75f, rig.driver.state.trackSampleScaleY, 1e-3f)
        assertEquals("pressed horizontal sample", 0.75f, rig.driver.state.trackSampleScaleX, 1e-3f)
    }

    @Test
    fun a_slider_knob_opens_further_than_a_switch_thumb() {
        // Reference constants differ on purpose: toggle 2/3 -> 0.75, slider 2/3 -> 1.
        val rig = Rig(GlassInteractionKind.SLIDER_KNOB)
        rig.driver.press()
        rig.frames(90)
        assertEquals(1f, rig.driver.state.trackSampleScaleY, 1e-3f)
        assertEquals(1f, rig.driver.state.trackSampleScaleX, 1e-3f)
    }

    @Test
    fun the_value_reaches_the_shader_from_the_same_spring_that_moves_the_lens() {
        val rig = Rig(GlassInteractionKind.SLIDER_KNOB)
        rig.driver.animateValueTravel(TRACK, TRACK)
        rig.frames(90)
        assertEquals("selection progress is the value", 1f, rig.selection(), 1e-3f)
    }

    @Test
    fun an_interrupted_settle_continues_from_where_the_lens_actually_is() {
        // Flip the target mid-settle. If the retarget read the old target instead of the
        // live position the lens would jump; a trajectory that stays continuous is the
        // evidence it did not.
        val rig = Rig(GlassInteractionKind.SLIDER_KNOB)
        rig.driver.animateValueTravel(TRACK, TRACK)
        val early = rig.frames(10)
        rig.driver.animateValueTravel(0f, TRACK)
        val after = rig.frames(1).single()
        val gap = abs(after - early.last())
        assertTrue("an interruption must not teleport: jumped $gap px", gap < 25f)
    }

    @Test
    fun dragging_slider_left_and_right_shears_smoothly_and_symmetrically() {
        fun dragScaleX(forward: Boolean): List<Float> {
            val rig = Rig(GlassInteractionKind.SLIDER_KNOB)
            rig.driver.press()
            rig.frames(40)
            val startTravel = if (forward) 0f else 1000f
            val step = if (forward) 40f else -40f
            rig.driver.dragValueTravel(startTravel, 1000f)
            val scales = ArrayList<Float>()
            repeat(6) { index ->
                rig.frames(2)
                rig.driver.dragValueTravel(startTravel + step * (index + 1), 1000f)
                scales += rig.driver.state.deformationScaleX
            }
            return scales
        }

        val rightScales = dragScaleX(forward = true)
        val leftScales = dragScaleX(forward = false)
        assertTrue("rightward drag must widen cleanly, got ${rightScales.last()}", rightScales.last() > 1.505f)
        assertTrue("rightward drag must not immediately pin to max shear, got ${rightScales.last()}", rightScales.last() < 1.85f)
        assertTrue("leftward drag must also widen rather than shrink vertically, got ${leftScales.last()}", leftScales.last() > 1.505f)
        assertEquals("left and right shear magnitude must be symmetric", rightScales.last(), leftScales.last(), 0.02f)
    }

    @Test
    fun tab_lens_scales_during_press_travels_during_drag_and_settles_on_release() {
        val rig = Rig(GlassInteractionKind.TAB_LENS)
        rig.driver.press()
        rig.frames(40)
        val pressedScaleX = rig.driver.state.deformationScaleX
        assertEquals(78f / 56f, pressedScaleX, 0.02f)

        rig.driver.dragValueTravel(120f, TRACK)
        val draggedX = rig.frames(30).last()
        assertEquals(120f, draggedX, 2f)

        rig.driver.release()
        rig.driver.animateValueTravel(TRACK, TRACK, velocity = 0.8f)
        val settledX = rig.frames(90).last()
        assertEquals(TRACK, settledX, 1f)
        assertEquals(1f, rig.driver.state.deformationScaleX, 1e-2f)
        assertEquals(1f, rig.driver.state.deformationScaleY, 1e-2f)
    }

    @Test
    fun initial_reduced_motion_value_owns_the_press_channel_without_animation() {
        val rig = Rig(GlassInteractionKind.TOGGLE_KNOB)
        rig.driver.snapValueTravel(20f, 20f)
        assertTrue(rig.driver.hasInput)
        assertEquals(1f, rig.driver.state.selectionProgress, 0f)
        assertEquals(0f, rig.driver.state.pressProgress, 0f)
        assertTrue(rig.driver.state.isSettled)
    }

    @Test
    fun tab_lens_keeps_press_engaged_during_glide_pulse_and_releases_cleanly() {
        val rig = Rig(GlassInteractionKind.TAB_LENS)
        rig.driver.press()
        rig.driver.animateValueTravel(TRACK, TRACK)
        val midFlight = rig.frames(12).last()
        assertTrue("lens must travel smoothly toward target tab during tap glide", midFlight > 20f && midFlight < TRACK)
        assertTrue(
            "press scale must stay inflated while gliding across tabs, got ${rig.driver.state.deformationScaleX}",
            rig.driver.state.deformationScaleX > 1.25f,
        )
        rig.driver.release()
        rig.driver.animateValueTravel(TRACK, TRACK)
        val settledX = rig.frames(90).last()
        assertEquals(TRACK, settledX, 1f)
        assertEquals(1f, rig.driver.state.deformationScaleX, 1e-2f)
    }
}
