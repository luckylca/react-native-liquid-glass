package io.github.luckylca.liquidglass.rendering

import android.app.Activity
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.view.View
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ScrollView
import android.os.Looper
import io.github.luckylca.liquidglass.backdrop.LiquidGlassProviderLayout
import io.github.luckylca.liquidglass.backdrop.internal.GlassFrame
import io.github.luckylca.liquidglass.backdrop.internal.ReferenceTabSampling
import io.github.luckylca.liquidglass.optics.GlassMaterial
import io.github.luckylca.liquidglass.optics.GlassSurfaceDescriptor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RetainedBackdropLayerTest {
    @Test
    fun travellingTabCropContainsTheSelectedCellAtBothEnds() {
        val source = RenderNode("two-tab-accent-scene").apply {
            setPosition(0, 0, 400, 64)
            val canvas = beginRecording(400, 64)
            val paint = Paint()
            paint.color = Color.RED
            canvas.drawRect(0f, 0f, 200f, 64f, paint)
            paint.color = Color.BLUE
            canvas.drawRect(200f, 0f, 400f, 64f, paint)
            endRecording()
        }
        val layer = RetainedBackdropLayer("travelling-tab")
        for ((travel, expected) in listOf(0f to Color.RED, 200f to Color.BLUE)) {
            val frame = GlassFrame(widthPx = 200f, heightPx = 64f).apply {
                referenceInteractionProfile = 3
                layerTranslationXPx = travel
            }
            ReferenceTabSampling.rebase(frame)
            val crop = layer.update(source, 200, 64, -frame.relativeX, -frame.relativeY)
            assertEquals(expected, pixels(crop, 200, 64)[32 * 200 + 100])
            assertEquals(0f, frame.layerTranslationXPx, 0f)
        }
    }

    private fun pixels(node: RenderNode, width: Int, height: Int): IntArray {
        // Hidden framework API is used only by the host test to rasterize HWUI
        // nodes. Production code uses public Android APIs exclusively.
        val create = HardwareRenderer::class.java.getDeclaredMethod(
            "createHardwareBitmap", RenderNode::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val hardware = create.invoke(null, node, width, height) as Bitmap
        val bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false)
        return IntArray(width * height).also {
            bitmap.getPixels(it, 0, width, 0, 0, width, height)
            bitmap.recycle()
            hardware.recycle()
        }
    }

    private fun scene(width: Int = 1080, height: Int = 2400): RenderNode =
        RenderNode("test-scene").apply {
            setPosition(0, 0, width, height)
            beginRecording(width, height).drawColor(Color.RED)
            endRecording()
        }

    @Test
    fun scrolling_reuses_both_wrappers_and_keeps_the_scene_live() {
        val scene = scene()
        val layer = RetainedBackdropLayer("test-glass")
        val node = layer.update(scene, 320, 96, -40f, -200f)
        assertTrue(node.hasDisplayList())
        assertEquals(2L, layer.displayListRecordings)

        repeat(120) { offset ->
            assertSame(node, layer.update(scene, 320, 96, -40.25f, -200f - offset * 0.5f))
        }
        // A descendant paint/revision updates the referenced node. It must not
        // require a new wrapper recording or freeze the source into a bitmap.
        scene.beginRecording(1080, 2400).drawColor(Color.BLUE)
        scene.endRecording()
        assertSame(node, layer.update(scene, 320, 96, 4f, -260f))
        assertEquals(2L, layer.displayListRecordings)
        assertEquals(320, node.width)
        assertEquals(96, node.height)
    }

    @Test
    fun source_replacement_and_viewport_resize_refresh_only_the_necessary_wrapper() {
        val scene = scene()
        val layer = RetainedBackdropLayer("test-glass")
        val node = layer.update(scene, 320, 96, 0f, 0f)
        val replacement = scene(800, 1600)
        assertSame(node, layer.update(replacement, 320, 96, -20f, -50f))
        assertEquals(3L, layer.displayListRecordings)

        assertSame(node, layer.update(replacement, 480, 128, -20f, -50f))
        assertEquals(4L, layer.displayListRecordings)
        assertEquals(480, node.width)
        assertEquals(128, node.height)
    }

    @Test
    fun attachment_invalidation_and_release_cannot_reuse_a_discarded_recording() {
        val scene = scene()
        val layer = RetainedBackdropLayer("test-glass")
        val node = layer.update(scene, 320, 96, 0f, 0f)
        layer.invalidate()
        assertSame(node, layer.update(scene, 320, 96, 0f, -60f))
        assertEquals(4L, layer.displayListRecordings)

        layer.release()
        assertFalse(node.hasDisplayList())
        val next = layer.update(scene, 320, 96, 0f, -60f)
        assertNotSame(node, next)
        assertTrue(next.hasDisplayList())
        assertTrue("release must not discard the provider-owned scene", scene.hasDisplayList())
        assertEquals(6L, layer.displayListRecordings)
    }

    @Test
    fun translated_live_scene_matches_canvas_translation_pixels_including_blur_edges() {
        val scene = scene(192, 256)
        fun paintScene(color: Int) {
            val canvas = scene.beginRecording(192, 256)
            canvas.drawColor(Color.YELLOW)
            val paint = Paint().apply { this.color = color }
            for (y in 0 until 256 step 16) {
                canvas.drawRect(0f, y.toFloat(), 192f, y + 8f, paint)
            }
            scene.endRecording()
        }
        val layer = RetainedBackdropLayer("retained")
        val baseline = RenderNode("canvas-translation").apply { setPosition(0, 0, 64, 48) }
        val blur = RenderEffect.createBlurEffect(4f, 4f, Shader.TileMode.CLAMP)
        for (effect in listOf(null, blur)) {
            for (color in listOf(Color.RED, Color.BLUE)) {
                paintScene(color)
                for (translation in listOf(-48f to -80f, -48.25f to -96.5f, 3f to 2f)) {
                    val canvas = baseline.beginRecording(64, 48)
                    canvas.translate(translation.first, translation.second)
                    canvas.drawRenderNode(scene)
                    baseline.endRecording()
                    baseline.setRenderEffect(effect)
                    val retained = layer.update(scene, 64, 48, translation.first, translation.second)
                    retained.setRenderEffect(effect)
                    val expected = pixels(baseline, 64, 48)
                    assertTrue("rasterizer must return actual nontransparent scene pixels", expected.any { Color.alpha(it) > 0 })
                    assertArrayEquals(expected, pixels(retained, 64, 48))
                }
            }
        }
        assertEquals("scroll and source paint must not re-record the wrappers", 2L, layer.displayListRecordings)
        layer.release()
        baseline.discardDisplayList()
        scene.discardDisplayList()
    }

    @Test
    fun provider_presents_changed_scroll_content_while_reusing_its_sampling_recording() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val provider = LiquidGlassProviderLayout(activity)
        val scroll = ScrollView(activity)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            for (color in listOf(Color.RED, Color.BLUE)) {
                addView(View(activity).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(64, 64))
            }
        }
        scroll.addView(content)
        provider.addView(scroll)
        activity.setContentView(FrameLayout(activity).apply {
            addView(provider, FrameLayout.LayoutParams(64, 64))
        })
        val exact = View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY)
        provider.measure(exact, exact)
        provider.layout(0, 0, 64, 64)
        // The consumer only activates recording; it is not part of the scene.
        provider.registerConsumer(View(activity))
        val screen = RenderNode("provider-screen").apply { setPosition(0, 0, 64, 64) }
        fun presentedPixel(): Int {
            val canvas = screen.beginRecording(64, 64)
            provider.draw(canvas)
            screen.endRecording()
            return pixels(screen, 64, 64)[32 * 64 + 32]
        }
        assertEquals(Color.RED, presentedPixel())
        scroll.scrollTo(0, 64)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
        assertEquals("must have a real scroll range", 64, scroll.scrollY)
        assertEquals("offset changes must update visible pixels", Color.BLUE, presentedPixel())
        screen.discardDisplayList()
        controller.pause().stop().destroy()
    }

    @Test
    fun retained_view_recording_keeps_native_scroll_and_stationary_underlay_in_one_coordinate_space() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val provider = FrameLayout(activity).apply { setBackgroundColor(Color.GREEN) }
        val scroll = ScrollView(activity)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            for (color in listOf(Color.RED, Color.BLUE)) {
                addView(View(activity).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(32, 64))
            }
        }
        scroll.addView(content)
        provider.addView(scroll, FrameLayout.LayoutParams(32, 64).apply { leftMargin = 32 })
        activity.setContentView(provider)
        val exact = View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY)
        provider.measure(exact, exact)
        provider.layout(0, 0, 64, 64)
        val source = RenderNode("retained-view-scene").apply { setPosition(0, 0, 64, 64) }
        provider.draw(source.beginRecording(64, 64))
        source.endRecording()
        assertEquals(Color.RED, pixels(source, 64, 64)[32 * 64 + 48])
        scroll.scrollTo(0, 64)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
        val screen = RenderNode("normal-screen").apply { setPosition(0, 0, 64, 64) }
        provider.draw(screen.beginRecording(64, 64))
        screen.endRecording()
        val sampled = pixels(source, 64, 64)
        assertEquals("the retained child RenderNodes already carry native scrolling", Color.BLUE, sampled[32 * 64 + 48])
        assertEquals("the stationary underlay must not receive a scroll translation", Color.GREEN, sampled[32 * 64 + 16])
        screen.discardDisplayList()
        source.discardDisplayList()
        controller.pause().stop().destroy()
    }

    @Test
    fun direct_shader_receives_geometry_after_the_effect_shader_used_the_same_size() {
        // Robolectric's CPU SkSL backend does not support child shader .eval.
        // A constant scene isolates this regression: geometry upload must be
        // specific to each shader even when one binder sees identical sizes.
        val optics = io.github.luckylca.liquidglass.optics.GlassOpticsShader
        val shaderSource = optics.SOURCE
            .replace("uniform shader ${optics.CONTENT};",
                "float4 sampleScene(float2 coord) { return float4(0.2, 0.5, 0.8, 1.0); }")
            .replace("${optics.CONTENT}.eval(", "sampleScene(")
        val effectShader = android.graphics.RuntimeShader(shaderSource)
        val directShader = android.graphics.RuntimeShader(shaderSource)
        val descriptor = GlassSurfaceDescriptor(
            widthPx = 64f, heightPx = 48f, cornerRadiusDp = 12f, density = 1f,
            material = GlassMaterial(blurRadiusPx = 0f, refractionHeightPx = 10f, refractionAmountPx = -6f),
        )
        val binder = io.github.luckylca.liquidglass.optics.GlassUniformBinder()
        binder.bind(effectShader, descriptor, 0f, 0f)
        assertEquals(1L, binder.controlPointUploadCount)
        binder.bind(directShader, descriptor, 0f, 0f)
        assertEquals("a second shader needs its own geometry upload", 2L, binder.controlPointUploadCount)
        binder.bind(directShader, descriptor, 0f, 0f)
        assertEquals("unchanged geometry on the same shader is reused", 2L, binder.controlPointUploadCount)
        binder.invalidate()
        binder.bind(effectShader, descriptor, 0f, 0f)
        assertEquals(3L, binder.controlPointUploadCount)
    }
}
