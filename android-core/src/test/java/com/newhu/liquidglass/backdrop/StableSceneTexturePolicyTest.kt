package com.newhu.liquidglass.backdrop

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
        assertFalse(policy.allows("livePassThrough", 1, 0, false))
        assertTrue(policy.allows("livePassThrough", 1, 32, false))
        assertFalse(policy.allows("livePassThrough", 1, 40, true))
        assertFalse(policy.allows("livePassThrough", 1, 41, false))
        assertTrue(policy.allows("livePassThrough", 1, 73, false))
        assertFalse(policy.allows("frozen", 1, 100, false))
        assertFalse(policy.allows("livePassThrough", 1, 101, false))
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
    fun scrolling_pass_through_windows_wait_for_the_same_revision_to_settle() {
        val policy = StableSceneTexturePolicy(stableForNs = 32)
        for (frame in 1L..120L) {
            assertFalse(policy.allows("oneShotPassThrough", frame, frame * 8, false))
        }
        assertTrue(policy.allows("oneShotPassThrough", 120, 120 * 8 + 32, false))
        assertFalse(policy.allows("oneShotPassThrough", 120, 120 * 8 + 33, true))
    }
}
