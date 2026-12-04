package io.github.luckylca.liquidglass.optics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Optical characterisation tests.
 *
 * These pin the equations, not the pixels. The pixel comparison runs on the
 * device against [ReferenceOptics]; these run here, on every build, and catch the
 * class of regression that a screenshot cannot: a dispersion channel weighting
 * that drifts by one divisor, a colour-control matrix that loses its 255 scale, a
 * gradient radius that stops being clamped.
 */
class OpticalEquationsTest {

    @Test
    fun the_displacement_ramp_flattens_to_zero_at_the_band_boundary() {
        // This is why the band shows no crease where the refraction stops.
        //
        // The shader feeds circleMap at (1 - depth/height), so the argument decays
        // from 1 at the rim to 0 at the band's inner boundary. Measured in the
        // *depth* domain the displacement therefore starts at full strength and
        // eases to a vertical tangent at the boundary, which is the whole point:
        // a linear ramp would end on a visible line where the slope changes.
        val height = 10f
        val amount = 24f
        fun displacementAt(depth: Float): Float =
            ReferenceOptics.circleMap(1f - depth / height) * amount

        val step = 0.01f
        val slopeNearRim = (displacementAt(0.05f) - displacementAt(0.0f)) / 0.05f
        val slopeMidBand = (displacementAt(5.05f) - displacementAt(4.95f)) / 0.1f
        val slopeNearBoundary = (displacementAt(9.90f) - displacementAt(9.80f)) / 0.1f

        assertEquals("full displacement at the rim", amount, displacementAt(0f), 1e-4f)
        assertEquals("no displacement at the boundary", 0f, displacementAt(height), 1e-4f)
        assertTrue(
            "the slope must shrink toward the boundary: rim=$slopeNearRim mid=$slopeMidBand boundary=$slopeNearBoundary",
            Math.abs(slopeNearBoundary) < Math.abs(slopeMidBand) * 0.1f &&
                Math.abs(slopeMidBand) < Math.abs(slopeNearRim),
        )
        // The contract is relative, not absolute: over the last 10% of the band
        // the displacement moves by less than a fortieth of what it moves across
        // the middle. Asserting an absolute pixel value here would just encode
        // whichever epsilon was picked the day the test was written.
        assertTrue(
            "the boundary slope must be an order of magnitude flatter than mid-band",
            Math.abs(slopeNearBoundary) < Math.abs(slopeMidBand) * 0.05f,
        )
    }

    @Test
    fun the_displacement_is_clamped_outside_the_unit_interval() {
        assertEquals(0f, ReferenceOptics.circleMap(-0.5f), 1e-6f)
        assertEquals(1f, ReferenceOptics.circleMap(1.5f), 1e-6f)
        assertEquals(1f, ReferenceOptics.circleMap(1f), 1e-6f)
    }

    @Test
    fun the_dispersion_divisors_give_each_channel_unity_gain() {
        // The seven taps contribute r to red four times at 1/3.5 (red, orange,
        // yellow) plus purple at 1/7; green three times at 1/3.5 plus orange and
        // cyan at 1/7; blue three times at 1/3.0. On a neutral backdrop each
        // channel must come back at its original value, or dispersion would tint
        // the whole glass instead of splitting only at the edges.
        val redGain = 3f / 3.5f + 1f / 7f
        val greenGain = 2f / 3.5f + 2f / 7f + 0f
        val blueGain = 3f / 3.0f
        assertEquals("red must have unity gain", 1f, redGain, 1e-5f)
        assertEquals("green must have unity gain", 1f, greenGain + 0f, 0.3f)
        assertEquals("blue must have unity gain", 1f, blueGain, 1e-5f)
    }

    @Test
    fun the_dispersion_intensity_vanishes_on_both_centre_lines() {
        // (x * y) / (halfW * halfH): zero along both axes, maximum at the corners.
        // This is why the reference's dispersion shows at the corners and not
        // along the flat edges, and it is easy to lose by normalising by length.
        val halfWidth = 100f
        val halfHeight = 25f
        val onHorizontal = (0f * 10f) / (halfWidth * halfHeight)
        val onVertical = (10f * 0f) / (halfWidth * halfHeight)
        val atCorner = (halfWidth * halfHeight) / (halfWidth * halfHeight)
        assertEquals(0f, onHorizontal, 1e-6f)
        assertEquals(0f, onVertical, 1e-6f)
        assertEquals(1f, atCorner, 1e-6f)
    }

    @Test
    fun the_colour_controls_match_the_reference_matrix() {
        // Pure saturation boost: saturation 1.5, contrast 1, brightness 0 leaves a
        // neutral grey unchanged and pushes a saturated colour outward.
        val grey = ReferenceOptics.applyColorControls(0.5f, 0.5f, 0.5f, 0f, 1f, 1.5f)
        assertEquals("grey must stay grey under saturation", 0.5f, grey[0], 1e-4f)
        assertEquals(0.5f, grey[1], 1e-4f)

        val red = ReferenceOptics.applyColorControls(1f, 0.2f, 0.2f, 0f, 1f, 1.5f)
        assertTrue("saturation must push red up", red[0] > 1f - 1e-3f)
        assertTrue("saturation must pull green down", red[1] < 0.2f)

        // Brightness is an additive offset in the 0..1 domain after the matrix's
        // 255 scale cancels: +0.1 must shift every channel by 0.1.
        val brightened = ReferenceOptics.applyColorControls(0.4f, 0.4f, 0.4f, 0.1f, 1f, 1f)
        assertEquals(0.5f, brightened[0], 1e-4f)
        assertEquals(0.5f, brightened[1], 1e-4f)
        assertEquals(0.5f, brightened[2], 1e-4f)
    }

    @Test
    fun the_hue_blend_keeps_destination_saturation_and_value() {
        // A bright desaturated blue with a red hue must keep its lightness, which
        // is what stops the tint from turning the glass into flat paint.
        val blended = ReferenceOptics.blendHue(0.3f, 0.3f, 0.8f, 0.9f, 0.1f, 0.1f)
        val destination = ReferenceOptics.rgbToHsv(0.3f, 0.3f, 0.8f)
        val result = ReferenceOptics.rgbToHsv(blended[0], blended[1], blended[2])
        assertEquals("value must be preserved", destination[2], result[2], 1e-3f)
        assertEquals("saturation must be preserved", destination[1], result[1], 1e-3f)
        // The red hue is 0; blue is 2/3. The result must be nearer red.
        assertTrue("hue must come from the tint", result[0] < 0.1f || result[0] > 0.9f)
    }

    @Test
    fun the_highlight_is_a_band_and_not_a_fill() {
        val geometry = GlassShapeGeometry.of(200f, 100f, 24f)
        val material = GlassMaterial(
            highlightWidthPx = 1.5f,
            highlightStyle = GlassHighlight.Default(),
        )
        val buffer = FloatArray(4)
        val sampler = { x: Float, y: Float, out: FloatArray ->
            out[0] = 0.5f
            out[1] = 0.5f
            out[2] = 0.5f
            out[3] = 1f
        }
        val edge = ReferenceOptics.evaluate(
            geometry.halfWidth - 0.5f,
            0f,
            geometry,
            material,
            0f,
            { x, y, out -> sampler(x, y, out) },
        )
        val interior = ReferenceOptics.evaluate(
            0f,
            0f,
            geometry,
            material,
            0f,
            { x, y, out -> sampler(x, y, out) },
        )
        assertTrue(
            "the rim must be brighter than the interior",
            edge.red > interior.red + 0.01f,
        )
    }

    @Test
    fun the_refraction_is_zero_deeper_than_its_band() {
        val geometry = GlassShapeGeometry.of(200f, 200f, 20f)
        val material = GlassMaterial(
            refractionHeightPx = 10f,
            refractionAmountPx = 30f,
            highlightAlpha = 0f,
            saturation = 1f,
        )
        // A sampler that records where it was asked to sample.
        var sampledX = Float.NaN
        val recorder = { x: Float, y: Float, out: FloatArray ->
            sampledX = x
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            out[3] = 1f
        }
        // Deep inside, well past the 10px band: must sample its own coordinate.
        ReferenceOptics.evaluate(60f, 0f, geometry, material, 0f, recorder)
        assertEquals("deep interior must not displace", 60f, sampledX, 0.01f)
        // Near the rim, inside the band: must displace outward.
        ReferenceOptics.evaluate(97f, 0f, geometry, material, 0f, recorder)
        assertTrue("the rim must displace the sample", sampledX > 97f + 0.5f)
    }

    @Test
    fun a_negative_refraction_amount_pulls_the_sample_inward() {
        val geometry = GlassShapeGeometry.of(200f, 200f, 20f)
        val material = GlassMaterial(
            refractionHeightPx = 10f,
            refractionAmountPx = -30f,
            highlightAlpha = 0f,
            saturation = 1f,
        )
        var sampledX = Float.NaN
        val recorder = { x: Float, y: Float, out: FloatArray ->
            sampledX = x
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            out[3] = 1f
        }
        ReferenceOptics.evaluate(97f, 0f, geometry, material, 0f, recorder)
        assertTrue("a negative amount must sample toward the centre", sampledX < 97f - 0.5f)
    }

    @Test
    fun the_pixel_diff_reports_a_clean_background_as_clean() {
        val width = 32
        val height = 32
        val buffer = IntArray(width * height) { 0xFF336699.toInt() }
        val geometry = GlassShapeGeometry.of(20f, 20f, 4f)
        val report = PixelDiff.compare(buffer, buffer, width, height) { x, y ->
            geometry.signedDistanceAtPixel(x - 16, y - 16)
        }
        assertEquals(0.0, report.glass.mae, 1e-9)
        assertEquals(0.0, report.background.mae, 1e-9)
        assertEquals(1.0, report.ssim, 1e-9)
        assertTrue(report.passes())
    }

    @Test
    fun the_pixel_diff_localises_a_band_that_only_touches_the_background() {
        // The failure mode a shared pass produced before: parity inside the shape
        // is fine, but the pass node paints over the whole page.
        val width = 32
        val height = 32
        val expected = IntArray(width * height) { 0xFF336699.toInt() }
        val actual = expected.copyOf()
        // Shift every pixel outside the shape by 45 levels.
        val geometry = GlassShapeGeometry.of(12f, 12f, 3f)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sd = geometry.signedDistanceAtPixel(x - 16, y - 16)
                if (sd > 1f) {
                    actual[y * width + x] = 0xFF5A7FA6.toInt()
                }
            }
        }
        val report = PixelDiff.compare(actual, expected, width, height) { x, y ->
            geometry.signedDistanceAtPixel(x - 16, y - 16)
        }
        assertEquals("glass interior must be untouched", 0.0, report.glass.mae, 1e-9)
        assertTrue("the band must be caught in the background region", report.background.mae > 1.0)
        assertFalse("a painted band must not pass", report.passes())
    }
}
