package io.github.luckylca.liquidglass.nativebenchmark

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.luckylca.liquidglass.core.SharedGlassEntry
import io.github.luckylca.liquidglass.core.SharedGlassPass
import io.github.luckylca.liquidglass.optics.GlassMaterial
import io.github.luckylca.liquidglass.optics.GlassParityProbe
import io.github.luckylca.liquidglass.optics.GlassShapeGeometry
import io.github.luckylca.liquidglass.optics.PixelDiff
import io.github.luckylca.liquidglass.optics.ReferenceOptics
import java.io.File
import kotlin.math.max

/**
 * Optical acceptance harness.
 *
 * Renders every shape × backdrop case through the shipping AGSL program on this
 * device, evaluates the same case with the CPU reference, and reports the error
 * per region. The report is written to the app's external files directory so it
 * can be pulled off the device without a screenshot round trip, and a summary is
 * logged for the on-device console.
 *
 * The measurement is only meaningful if the two sides agree on the input, so both
 * evaluate the identical synthetic backdrop, shape, material and light angle. That
 * is stated here because the previous verification effort compared two Android
 * builds against each other and could not answer this question at all.
 */
internal class OpticsParityActivity : Activity() {

    private lateinit var output: TextView
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 48)
            setBackgroundColor(Color.WHITE)
        }
        output = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.BLACK)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val run = Button(this).apply {
            text = "Run optical parity"
            setOnClickListener { startRun() }
        }
        container.addView(run)
        container.addView(output)
        scroll.addView(container)
        setContentView(scroll)
        output.text = "Running. API ${Build.VERSION.SDK_INT}, ${Build.MODEL}"
        // Keep the screen awake: a long parity run on a screen that dims will be
        // interrupted by the lock screen and the run silently lost.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Run automatically so an unattended measurement does not depend on
        // whether a synthetic tap landed on the button.
        container.post { startRun() }
    }

    /** Runs the harness on a background thread and publishes the result. */
    private fun startRun() {
        output.text = "Running…"
        Thread {
            val text = runCatching { runParityInternal() }
                .onFailure { Log.e("OpticsParity", "run failed", it) }
                .getOrElse { "run failed: ${it.message}" }
            runOnUiThread { output.text = text }
        }.start()
    }

    private fun runParityInternal(): String {
        if (Build.VERSION.SDK_INT < 33) {
            return "RuntimeShader needs API 33; this device is API ${Build.VERSION.SDK_INT}"
        }
        val report = StringBuilder()
        report.append(measureSharedPassBand())
        val canvas = Canvas()
        val cases = buildCases()
        val results = mutableListOf<Pair<String, PixelDiff.Report>>()

        for ((index, case) in cases.withIndex()) {
            // One backdrop, scaled up, consumed by both sides.
            val backdrop = buildBackdrop(case.width * 3, case.height * 3, case.pattern)
            val gpuResult = GlassParityProbe.render(
                widthPx = case.width,
                heightPx = case.height,
                cornerRadiusPx = case.radiusPx,
                material = case.material,
                pattern = case.pattern,
                debugStage = 0f,
                density = 1f,
                backdropScale = 3f,
                backdropOverride = backdrop,
            )
            if (gpuResult == null) {
                report.append(case.name).append(": GPU probe unavailable\n")
                continue
            }
            if (!gpuResult.hardwareAccelerated) {
                // A software canvas silently skips RenderNode effects, so the
                // pixels would be the bare backdrop. Report it as unmeasured
                // rather than as a zero-error pass.
                report.append(case.name).append(": no hardware canvas, unmeasured\n")
                continue
            }
            val gpu = gpuResult.bitmap
            val reference = renderReference(case)
            val geometry = GlassShapeGeometry.of(
                case.width.toFloat(),
                case.height.toFloat(),
                case.radiusPx,
            )
            val gpuPixels = IntArray(case.width * case.height)
            gpu.getPixels(gpuPixels, 0, case.width, 0, 0, case.width, case.height)
            val referencePixels = IntArray(case.width * case.height)
            reference.getPixels(referencePixels, 0, case.width, 0, 0, case.width, case.height)

            val diff = PixelDiff.compare(gpuPixels, referencePixels, case.width, case.height) { x, y ->
                geometry.signedDistanceAtPixel(x, y)
            }
            results.add(case.name to diff)
            report.append(case.name)
                .append("  ").append(diff.describe())
                .append(if (diff.passes()) "  PASS" else "  FAIL")
                .append('\n')

            // Persist the pair so a failure can be looked at rather than guessed at.
            savePng(gpu, "gpu_${case.slug}.png")
            savePng(reference, "cpu_${case.slug}.png")
        }

        val summary = buildSummary(results)
        report.insert(0, summary)
        saveText(report.toString(), "optics-parity.txt")
        Log.i("OpticsParity", summary)
        return report.toString()
    }

    private fun buildSummary(results: List<Pair<String, PixelDiff.Report>>): String {
        if (results.isEmpty()) return "no cases ran\n"
        val worstGlass = results.maxByOrNull { it.second.glass.mae }!!
        val worstSsim = results.minByOrNull { it.second.ssim }!!
        val failing = results.count { !it.second.passes() }
        return buildString {
            append("cases=").append(results.size)
            append(" pass=").append(results.size - failing)
            append(" fail=").append(failing).append('\n')
            append("worst glass MAE=").append(String.format("%.4f", worstGlass.second.glass.mae))
            append(" (").append(worstGlass.first).append(")\n")
            append("worst SSIM=").append(String.format("%.5f", worstSsim.second.ssim))
            append(" (").append(worstSsim.first).append(")\n")
            append("max background MAE=")
                .append(String.format("%.4f", results.maxOf { it.second.background.mae }))
                .append('\n')
            append("max edge MAE=")
                .append(String.format("%.4f", results.maxOf { it.second.edge.mae }))
                .append('\n')
            append('\n')
        }
    }

    private class Case(
        val name: String,
        val slug: String,
        val width: Int,
        val height: Int,
        val radiusPx: Float,
        val material: GlassMaterial,
        val pattern: Int,
    )

    /**
     * One material for both sides of the comparison.
     *
     * The radius belongs to the geometry, not to the material preset, so it is
     * passed in per case. Blur is kept at the same value the GPU receives and is
     * applied by the reference too, so the report isolates the optics instead of
     * measuring a blur difference on top of them.
     */
    private fun materialFor(radiusPx: Float): GlassMaterial = GlassMaterial(
        cornerRadiusDp = radiusPx,
        blurRadiusPx = 2f,
        refractionHeightPx = 12f,
        refractionAmountPx = -24f,
        depthEffect = false,
        chromaticAberration = false,
        saturation = 1.5f,
        highlightStyle = io.github.luckylca.liquidglass.optics.GlassHighlight.Default(),
        highlightWidthPx = 0.5f,
        interaction = io.github.luckylca.liquidglass.optics.GlassInteractionKindSpec.Button,
    )

    private fun buildCases(): List<Case> {
        val shapes = listOf(
            Triple("capsule-small", 120 to 36, 18f),
            Triple("capsule-long", 260 to 40, 20f),
            Triple("capsule-wide", 180 to 64, 32f),
            Triple("circle", 96 to 96, 48f),
            Triple("rounded", 200 to 120, 24f),
            Triple("dialog", 320 to 200, 40f),
        )
        val patterns = listOf(
            GlassParityProbe.PATTERN_STRIPES to "stripes",
            GlassParityProbe.PATTERN_CHESS to "chess",
            GlassParityProbe.PATTERN_GRID to "grid",
            GlassParityProbe.PATTERN_GRADIENT to "gradient",
            GlassParityProbe.PATTERN_TEXT to "text",
        )
        val cases = mutableListOf<Case>()
        // Every shape on the most sensitive backdrop, then every backdrop on one
        // shape. That covers the shape axis and the content axis without a
        // thirty-case run on a phone.
        for ((name, size, radius) in shapes) {
            cases.add(
                Case(
                    name = "$name/stripes",
                    slug = name.replace('-', '_') + "_stripes",
                    width = size.first,
                    height = size.second,
                    radiusPx = radius,
                    material = materialFor(radius),
                    pattern = GlassParityProbe.PATTERN_STRIPES,
                ),
            )
        }
        for ((pattern, patternName) in patterns) {
            cases.add(
                Case(
                    name = "rounded/$patternName",
                    slug = "rounded_$patternName",
                    width = 200,
                    height = 120,
                    radiusPx = 24f,
                    material = materialFor(radiusPx = 24f),
                    pattern = pattern,
                ),
            )
        }
        return cases
    }

    /**
     * Runs the CPU reference over the same case.
     *
     * The blur is applied here too, with the same Gaussian the shader receives
     * from `RenderEffect.createBlurEffect`, so the comparison isolates the optics
     * rather than measuring a blur difference on top of it.
     */
    private fun renderReference(case: Case): Bitmap {
        val width = case.width
        val height = case.height
        val scale = 3
        // Pre-blur, because that is the order the GPU actually runs.
        //
        // `RenderEffect.createChainEffect(outer, inner)` applies `inner` first, so
        // `createChainEffect(shaderEffect, blurEffect)` means blur-the-content then
        // shade — not shade then blur. The content node draws the oversized
        // backdrop 1:1 and merely cropped, so a radius of N is N pixels in both the
        // backdrop and the surface; there is no scale factor to correct for.
        //
        // This was measured, not assumed: post-blurring the reference output
        // instead moved the capsule cases from 1.3 to 18 levels of error, which is
        // the signature of blurring on the wrong side of the shader.
        val backdropPixels = ReferenceOptics.gaussianBlurRgb(
            buildBackdrop(width * scale, height * scale, case.pattern),
            width * scale,
            height * scale,
            case.material.blurRadiusPx,
        )
        val geometry = GlassShapeGeometry.of(width.toFloat(), height.toFloat(), case.radiusPx)
        val pixels = IntArray(width * height)
        val sample = FloatArray(4)
        // Use the probe's own mapping so the two sides cannot drift apart again,
        // and sample bilinearly.
        //
        // A runtime shader's `content.eval()` is a hardware texture fetch, so the
        // GPU filters between texels. Sampling nearest-neighbour here instead
        // quantises every refraction offset to a whole pixel, which inside the band
        // — where the offset varies continuously — flattens runs of pixels onto the
        // same value. That is a 15-level error in the band and zero everywhere else,
        // which is exactly the signature that was measured.
        val sampler = { x: Float, y: Float, out: FloatArray ->
            val mapped = GlassParityProbe.backdropCoordinate(
                surfaceX = x + width * 0.5f,
                surfaceY = y + height * 0.5f,
                surfaceWidth = width,
                surfaceHeight = height,
                backdropWidth = width * scale,
                backdropHeight = height * scale,
            )
            val backdropWidthPx = width * scale
            val backdropHeightPx = height * scale
            val fx = (mapped[0] - 0.5f).coerceIn(0f, backdropWidthPx - 1f)
            val fy = (mapped[1] - 0.5f).coerceIn(0f, backdropHeightPx - 1f)
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = (x0 + 1).coerceAtMost(backdropWidthPx - 1)
            val y1 = (y0 + 1).coerceAtMost(backdropHeightPx - 1)
            val tx = fx - x0
            val ty = fy - y0
            val c00 = backdropPixels[y0 * backdropWidthPx + x0]
            val c10 = backdropPixels[y0 * backdropWidthPx + x1]
            val c01 = backdropPixels[y1 * backdropWidthPx + x0]
            val c11 = backdropPixels[y1 * backdropWidthPx + x1]
            // channel 0..3 -> red, green, blue, alpha. Working in ARGB words, red
            // is the 16-bit field and alpha the 24-bit one; indexing them as if the
            // array were RGBA read the wrong bytes for every channel.
            for (channel in 0 until 4) {
                val shift = when (channel) {
                    0 -> 16
                    1 -> 8
                    2 -> 0
                    else -> 24
                }
                val v00 = ((c00 ushr shift) and 0xFF).toFloat()
                val v10 = ((c10 ushr shift) and 0xFF).toFloat()
                val v01 = ((c01 ushr shift) and 0xFF).toFloat()
                val v11 = ((c11 ushr shift) and 0xFF).toFloat()
                val top = v00 + (v10 - v00) * tx
                val bottom = v01 + (v11 - v01) * tx
                out[channel] = (top + (bottom - top) * ty) / 255f
            }
        }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val localX = x + 0.5f - width * 0.5f
                val localY = y + 0.5f - height * 0.5f
                val pixel = ReferenceOptics.evaluate(
                    localX,
                    localY,
                    geometry,
                    case.material,
                    0f,
                    sampler,
                )
                val a = (pixel.alpha * 255f).toInt().coerceIn(0, 255)
                val r = if (pixel.alpha > 1e-4f) {
                    (pixel.red / pixel.alpha * 255f).toInt().coerceIn(0, 255)
                } else {
                    0
                }
                val g = if (pixel.alpha > 1e-4f) {
                    (pixel.green / pixel.alpha * 255f).toInt().coerceIn(0, 255)
                } else {
                    0
                }
                val b = if (pixel.alpha > 1e-4f) {
                    (pixel.blue / pixel.alpha * 255f).toInt().coerceIn(0, 255)
                } else {
                    0
                }
                pixels[y * width + x] = Color.argb(a, r, g, b)
                sample[0] = 0f
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /**
     * The deterministic backdrops both sides consume.
     *
     * Built here rather than inside [GlassParityProbe] so the GPU probe and the CPU
     * reference are provably fed identical bytes; a difference between the two
     * backdrops would be indistinguishable from an optics difference in the report.
     */
    internal fun buildBackdrop(width: Int, height: Int, pattern: Int): IntArray {
        val cell = max(width / 24, 2)
        val array = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                array[y * width + x] = when (pattern) {
                    GlassParityProbe.PATTERN_STRIPES ->
                        if ((x / cell) % 2 == 0) Color.WHITE else Color.BLACK

                    GlassParityProbe.PATTERN_CHESS ->
                        if (((x / cell) + (y / cell)) % 2 == 0) Color.WHITE else Color.BLACK

                    GlassParityProbe.PATTERN_GRID ->
                        if (x % cell < max(cell / 6, 1) || y % cell < max(cell / 6, 1)) {
                            Color.WHITE
                        } else {
                            Color.BLACK
                        }

                    GlassParityProbe.PATTERN_GRADIENT -> Color.rgb(
                        255 * x / width.coerceAtLeast(1),
                        255 * y / height.coerceAtLeast(1),
                        128,
                    )

                    else -> {
                        // A text-like backdrop: dark field with bright horizontal
                        // bars, which is what exposes vertical refraction error.
                        if ((y / max(cell / 2, 1)) % 3 == 0) {
                            Color.rgb(235, 240, 250)
                        } else {
                            Color.rgb(18, 24, 38)
                        }
                    }
                }
            }
        }
        return array
    }

    /**
     * Measures the band the shared pass used to paint over the page.
     *
     * This is the defect that forced the shared pass off: inside its shapes it
     * matched the per-surface renderer (MAE 0.41), but outside them it shifted the
     * page by 45/255, so a rectangular tone change was visible around every glass
     * element.
     *
     * The test is direct rather than visual. A flat backdrop is drawn, the pass is
     * composited over it, and every pixel outside every shape is compared with the
     * flat colour. A correct additive pass leaves those pixels bit-identical; the
     * old one could not.
     */
    private fun measureSharedPassBand(): String {
        if (Build.VERSION.SDK_INT < 33) return "shared pass: needs API 33\n"
        val width = 320
        val height = 220
        val backdrop = Color.rgb(64, 128, 192)

        val sceneBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(sceneBitmap).drawColor(backdrop)
        val scene = android.graphics.RenderNode("BandScene")
        scene.setPosition(0, 0, width, height)
        val sceneRecording = scene.beginRecording(width, height)
        try {
            sceneRecording.drawBitmap(sceneBitmap, 0f, 0f, null)
        } finally {
            scene.endRecording()
        }

        // Two shapes, which is the minimum the pass accepts, carrying a real
        // material rather than zeros.
        //
        // This matters: with an all-zero uniform block the shader's own coverage
        // test rejects every pixel, the pass emits transparent black, and SrcOver
        // and Plus then produce the *same* result — so a probe built on zeros
        // reports a clean band even with the defect reintroduced. It was verified
        // by mutating the blend back to SrcOver and watching the measurement stay
        // at zero, which is what a test that cannot fail looks like.
        val entries = listOf(
            SharedGlassPass.testEntry(RectF(30f, 30f, 150f, 90f)),
            SharedGlassPass.testEntry(RectF(170f, 120f, 300f, 180f)),
        )

        val previousEnabled = SharedGlassPass.ENABLED
        val result = runCatching {
            GlassParityProbe.renderHardware(width, height) { canvas ->
                canvas.drawColor(backdrop)
                SharedGlassPass.setEnabled(true)
                SharedGlassPass.draw(canvas, width, height, scene, entries)
            }
        }.onFailure { Log.e("OpticsParity", "band probe failed", it) }
            .getOrNull()
        SharedGlassPass.setEnabled(previousEnabled)

        if (result == null) return "shared pass: probe unavailable\n"
        if (!result.hardwareAccelerated) return "shared pass: no hardware canvas, unmeasured\n"

        val pixels = IntArray(width * height)
        result.bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        var worst = 0
        var outside = 0
        var insideMax = 0
        var clipped = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val pixel = pixels[y * width + x]
                val delta = maxOf(
                    kotlin.math.abs(Color.red(pixel) - Color.red(backdrop)),
                    kotlin.math.abs(Color.green(pixel) - Color.green(backdrop)),
                    kotlin.math.abs(Color.blue(pixel) - Color.blue(backdrop)),
                )
                if (insideAnyShape(x.toFloat(), y.toFloat(), entries)) {
                    if (delta > insideMax) insideMax = delta
                    // The glass carries the scene it sampled, so it must not read as
                    // light added on top of the scene. A saturated channel here means
                    // the pass is compositing additively and the glass has gone white.
                    if (Color.red(pixel) >= 255 || Color.green(pixel) >= 255 || Color.blue(pixel) >= 255) {
                        clipped++
                    }
                } else {
                    outside++
                    if (delta > worst) worst = delta
                }
            }
        }
        savePng(result.bitmap, "shared_pass_band.png")
        // Both halves are required. A pass that draws nothing has a clean band and
        // no glass, so measuring only the band would report success for a node the
        // driver silently dropped — which is exactly how the first version of this
        // probe passed a mutated build.
        val bandClean = worst <= 1
        val drewGlass = insideMax > 8
        // Additive compositing shows up as clipped white inside the shapes.
        val notAdditive = clipped == 0
        val verdict = if (bandClean && drewGlass && notAdditive) "PASS" else "FAIL"
        return "shared pass band: outside=$outside worst=$worst/255 insideMax=$insideMax " +
            "clipped=$clipped band=${if (bandClean) "clean" else "dirty"} " +
            "glass=${if (drewGlass) "drawn" else "absent"} " +
            "composite=${if (notAdditive) "over" else "additive"} $verdict\n"
    }

    private fun insideAnyShape(x: Float, y: Float, entries: List<SharedGlassEntry>): Boolean =
        entries.any { x >= it.bounds.left - 1f && x <= it.bounds.right + 1f && y >= it.bounds.top - 1f && y <= it.bounds.bottom + 1f }

    private fun savePng(bitmap: Bitmap, name: String) {
        runCatching {
            val directory = File(getExternalFilesDir(null) ?: filesDir, "optics").apply { mkdirs() }
            File(directory, name).outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }.onFailure { Log.w("OpticsParity", "failed to save $name", it) }
    }

    private fun saveText(text: String, name: String) {
        runCatching {
            val directory = File(getExternalFilesDir(null) ?: filesDir, "optics").apply { mkdirs() }
            File(directory, name).writeText(text)
        }.onFailure { Log.w("OpticsParity", "failed to save $name", it) }
    }

    companion object {
        fun intent(activity: Activity): Intent = Intent(activity, OpticsParityActivity::class.java)
    }
}
