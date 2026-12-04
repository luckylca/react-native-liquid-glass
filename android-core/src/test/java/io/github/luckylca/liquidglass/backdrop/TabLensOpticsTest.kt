package io.github.luckylca.liquidglass.backdrop

import android.graphics.Color
import android.view.View
import io.github.luckylca.liquidglass.backdrop.internal.GlassFrame
import io.github.luckylca.liquidglass.core.GlassOpticsModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class TabLensOpticsTest {
    @Test
    fun selection_is_undistorted_at_rest_and_opens_the_optics_on_press() {
        val view = View(RuntimeEnvironment.getApplication()).apply { layout(0, 0, 120, 56) }
        val density = view.resources.displayMetrics.density
        val controller = GlassViewController(view).apply {
            opticsModel = GlassOpticsModel.REFERENCE_PARITY
            referenceInteractionProfile = 3
            refractionHeightDp = 10f
            refractionAmountDp = -14f
            highlightAlpha = 0.5f
            referenceOuterShadowAlpha = 0.1f
            glassSurfaceColor = Color.argb(26, 0, 0, 0)
        }
        for (progress in listOf(0f, 0.5f, 1f, 0f)) {
            controller.interactionProgress = progress
            controller.engineHostForInstrumentation().motion.state.pressProgress = progress
            val frame = controller.buildFrame()
            assertEquals(10f * density * progress, frame.refractionHeightPx, 0.0001f)
            assertEquals(-14f * density * progress, frame.refractionAmountPx, 0.0001f)
            assertEquals(0.5f * progress, frame.highlightAlpha, 0.0001f)
            assertEquals(0.1f * progress, frame.outerShadowAlpha, 0.0001f)
            assertEquals(26f / 255f * (1f - progress), frame.referenceOverlayAlpha, 0.0001f)
            assertEquals(0.03f * progress, frame.referenceOverlayBlackAlpha, 0.0001f)
            assertEquals(0f, frame.blurRadiusPx, 0f)
        }
    }
}
