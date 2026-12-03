package com.newhu.liquidglass.backdrop

import android.graphics.Color
import android.view.View
import com.newhu.liquidglass.backdrop.internal.GlassFrame
import com.newhu.liquidglass.core.GlassOpticsModel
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
            useV3Engine = false // Drive the same public progress prop without a frame clock.
            opticsModel = GlassOpticsModel.REFERENCE_PARITY
            referenceInteractionProfile = 3
            refractionHeightDp = 10f
            refractionAmountDp = -14f
            highlightAlpha = 0.5f
            referenceOuterShadowAlpha = 0.1f
            glassSurfaceColor = Color.argb(26, 0, 0, 0)
        }
        val build = GlassViewController::class.java.getDeclaredMethod("buildFrame").apply { isAccessible = true }
        for (progress in listOf(0f, 0.5f, 1f, 0f)) {
            controller.interactionProgress = progress
            val frame = build.invoke(controller) as GlassFrame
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
