package io.github.luckylca.liquidglass.backdrop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StableSceneTexturePolicyTest {
    @Test
    fun static_live_source_is_shared_only_after_a_stable_revision() {
        val policy = StableSceneTexturePolicy(stableForNs = 32)
        assertFalse(policy.allows("live", 1, 100, false))
        assertFalse(policy.allows("live", 1, 131, false))
        assertTrue(policy.allows("live", 1, 132, false))
        assertTrue(policy.allows("live", 1, 200, false))
    }

    @Test
    fun animated_source_never_reuses_a_previous_texture_revision() {
        val policy = StableSceneTexturePolicy(stableForNs = 32)
        for (frame in 1L..120L) {
            assertFalse(policy.allows("live", frame, frame * 8, false))
        }
        assertTrue(policy.allows("live", 120, 120 * 8 + 32, false))
        assertFalse(policy.allows("live", 121, 120 * 8 + 33, false))
    }

    @Test
    fun dirty_and_frozen_sources_revoke_promotion_even_before_recording_changes() {
        val policy = StableSceneTexturePolicy(stableForNs = 32)
        assertFalse(policy.allows("live", 1, 0, false))
        assertTrue(policy.allows("live", 1, 32, false))
        assertFalse(policy.allows("live", 1, 40, true))
        assertFalse(policy.allows("live", 1, 41, false))
        assertTrue(policy.allows("live", 1, 73, false))
        assertFalse(policy.allows("frozen", 1, 100, false))
        assertFalse(policy.allows("live", 1, 101, false))
    }

    @Test
    fun reset_and_clock_restart_cannot_promote_an_unobserved_recording() {
        val policy = StableSceneTexturePolicy(stableForNs = 32)
        assertTrue(policy.allows("static", 1, 100, false))
        assertFalse(policy.allows("oneShotPassThrough", 1, 100, false))
        assertFalse(policy.allows("live", 1, 100, false))
        assertTrue(policy.allows("live", 1, 132, false))
        assertFalse(policy.allows("live", 1, 1, false))
        policy.reset()
        assertFalse(policy.allows("live", 1, 200, false))
    }

    @Test
    fun retained_scene_motion_revokes_a_texture_even_without_a_new_recording_revision() {
        val policy = StableSceneTexturePolicy(stableForNs = 32)
        assertFalse(policy.allows("live", 7, 0, false))
        assertTrue(policy.allows("live", 7, 32, false))
        for (time in 40L..160L step 8) {
            assertFalse(policy.allows("live", 7, time, false, sourceMoving = true))
        }
        assertFalse(policy.allows("live", 7, 168, false))
        assertFalse(policy.allows("live", 7, 199, false))
        assertTrue(policy.allows("live", 7, 200, false))
    }

    @Test
    fun pass_through_scenes_cannot_freeze_retained_child_properties_into_a_texture() {
        val policy = StableSceneTexturePolicy(stableForNs = 32)
        for (mode in listOf("oneShotPassThrough", "livePassThrough")) {
            for (frame in 1L..120L) {
                assertFalse(policy.allows(mode, frame, frame * 8, false))
            }
            assertFalse(policy.allows(mode, 120, 120 * 8 + 32, false))
            assertFalse(policy.allows(mode, 120, 120 * 8 + 3200, false))
        }
    }
}
