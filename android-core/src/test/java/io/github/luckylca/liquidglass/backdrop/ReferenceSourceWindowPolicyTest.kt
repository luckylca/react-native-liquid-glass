package io.github.luckylca.liquidglass.backdrop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceSourceWindowPolicyTest {
    @Test fun tabKeepsTheSameCompleteAccentSceneThroughoutItsPress() {
        for (press in listOf(0f, .0001f, .5f, 1f)) {
            assertTrue(ReferenceSourceWindowPolicy.requiresFullSource(3, press, 1f, 1f, 0f, 0f))
        }
    }

    @Test fun ordinaryUntransformedSurfacesAndSliderStillUseRegions() {
        for (profile in listOf(0, 2, 4)) {
            assertFalse(ReferenceSourceWindowPolicy.requiresFullSource(profile, 0f, 1f, 1f, 0f, 0f))
        }
    }

    @Test fun transformedOrPressedSourcesKeepTheirExtendedCoordinates() {
        assertTrue(ReferenceSourceWindowPolicy.requiresFullSource(1, 0f, 1f, 1f, 0f, 0f))
        assertTrue(ReferenceSourceWindowPolicy.requiresFullSource(4, .5f, 1f, 1f, 0f, 0f))
        assertTrue(ReferenceSourceWindowPolicy.requiresFullSource(2, 0f, 1.2f, 1f, 0f, 0f))
        assertTrue(ReferenceSourceWindowPolicy.requiresFullSource(0, 0f, 1f, 1f, 1f, 0f))
    }
}
