package io.github.luckylca.liquidglass.backdrop.internal

import org.junit.Assert.assertEquals
import org.junit.Test

class ReferenceTabSamplingTest {
    @Test fun eachTabSamplesItsOwnSourcePositionWithoutReadingBeyondTheCrop() {
        for (travel in listOf(0f, 156f, 312f, 468f)) {
            val frame = GlassFrame().apply {
                referenceInteractionProfile = 3
                relativeX = 4f
                relativeY = 8f
                widthPx = 156f
                heightPx = 56f
                layerTranslationXPx = travel
                layerTranslationYPx = 2f
            }
            ReferenceTabSampling.rebase(frame)
            assertEquals(4f + travel, frame.relativeX, 0f)
            assertEquals(10f, frame.relativeY, 0f)
            // The center is inside the consumer crop for every selection.
            assertEquals(78f, frame.widthPx / 2 + frame.layerTranslationXPx, 0f)
            assertEquals(0f, frame.layerTranslationYPx, 0f)
            ReferenceTabSampling.rebase(frame)
            assertEquals(4f + travel, frame.relativeX, 0f)
        }
    }

    @Test fun buttonAndToggleSamplingRetainTheirExistingTransformContract() {
        for (profile in listOf(0, 1, 2, 4)) {
            val frame = GlassFrame().apply {
                referenceInteractionProfile = profile
                relativeX = 12f
                layerTranslationXPx = 40f
            }
            ReferenceTabSampling.rebase(frame)
            assertEquals(12f, frame.relativeX, 0f)
            assertEquals(40f, frame.layerTranslationXPx, 0f)
        }
    }
}
