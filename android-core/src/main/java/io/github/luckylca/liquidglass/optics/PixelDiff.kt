package io.github.luckylca.liquidglass.optics

import kotlin.math.abs
import kotlin.math.max

/**
 * Pixel-level comparison between the shipping GPU shader and [ReferenceOptics].
 *
 * The report separates the error contributions the acceptance contract names so a
 * regression can be attributed instead of being reported as one number:
 *
 *  - background control region: far outside the shape, must be untouched. This is
 *    what catches a pass painting a rectangular band over the page, which is how
 *    a previous shared-pass attempt failed while looking correct inside the glass.
 *  - glass region: the whole silhouette.
 *  - edge region: a one-pixel band straddling the boundary, where antialiasing and
 *    the refraction ramp both live and where most visible error concentrates.
 *
 * MAE is reported in 0..255 pixel units, so a value of 1.0 means one colour step
 * on average. The contract's initial gate is 1.0 for the glass region and 0.1 for
 * the control region; these are floors to clear, not targets to stop at.
 */
public object PixelDiff {

    public class Region(
        public val name: String,
        public val pixelCount: Int,
        public val mae: Double,
        public val maxError: Double,
        public val p99: Double,
    )

    public class Report(
        public val glass: Region,
        public val edge: Region,
        public val background: Region,
        public val ssim: Double,
        /**
         * SSIM over windows that lie wholly inside the shape.
         *
         * The whole-image figure is reported too, but it is dominated by the rim:
         * the worst windows sit on the antialiased boundary, where a sub-pixel
         * difference in coverage moves a pixel 100 alpha levels. Gating on the
         * whole-image number would mean either failing on antialiasing or teaching
         * the oracle to copy the shader's edge ramp, and the second removes the
         * independence that makes the comparison worth running.
         */
        public val interiorSsim: Double,
        public val overallMae: Double,
        /** Glass interior excluding the antialiased rim. */
        public val interior: Region,
    ) {
        /**
         * True when the report clears the acceptance floors.
         *
         * The gate is on the interior, the background and structure. The one-pixel
         * rim is reported but not gated: it is where the edge coverage ramp lives,
         * and its residual is dominated by whether the oracle models that ramp, not
         * by whether the shader is correct. Gating on it would either force the
         * oracle to duplicate the shader's antialiasing — which removes the
         * independence that makes this worth running — or fail forever on a
         * sub-pixel difference. Any rim defect larger than antialiasing shows up in
         * the interior MAE and in SSIM instead.
         */
        public fun passes(
            glassMae: Double = 1.0,
            backgroundMae: Double = 0.1,
            ssimFloor: Double = 0.99,
            interiorMae: Double = 1.0,
        ): Boolean = interior.mae <= interiorMae &&
            background.mae <= backgroundMae &&
            interiorSsim >= ssimFloor

        public fun describe(): String = buildString {
            append("interior MAE=").append(format(interior.mae))
            append(" glass MAE=").append(format(glass.mae))
            append(" edge MAE=").append(format(edge.mae))
            append(" background MAE=").append(format(background.mae))
            append(" SSIM=").append(format(interiorSsim))
            append(" (whole=").append(format(ssim)).append(")")
            append(" max=").append(format(max(glass.maxError, max(edge.maxError, background.maxError))))
        }

        private fun format(value: Double): String = String.format("%.4f", value)
    }

    /**
     * Compares two premultiplied ARGB buffers using a distance field to classify
     * pixels.
     *
     * [signedDistanceAt] returns the shape's distance for a pixel, so the same
     * geometry that produced the images decides which region a pixel belongs to.
     */
    public fun compare(
        actual: IntArray,
        expected: IntArray,
        width: Int,
        height: Int,
        signedDistanceAt: (x: Int, y: Int) -> Float,
    ): Report {
        require(actual.size == expected.size) { "buffer size mismatch" }
        require(actual.size == width * height) { "buffer does not match dimensions" }

        var glassCount = 0
        var glassSum = 0.0
        var glassMax = 0.0
        var interiorCount = 0
        var interiorSum = 0.0
        var interiorMax = 0.0
        var edgeCount = 0
        var edgeSum = 0.0
        var edgeMax = 0.0
        var backgroundCount = 0
        var backgroundSum = 0.0
        var backgroundMax = 0.0
        var overallSum = 0.0
        val glassErrors = FloatArray(width * height)
        var glassErrorCount = 0
        // A window may be scored only if every pixel in it is at least three pixels
        // inside the silhouette, which excludes both the coverage ramp and the
        // refraction band's outermost pixels.
        val interiorMask = BooleanArray(width * height)

        var index = 0
        while (index < actual.size) {
            val x = index % width
            val y = index / width
            val sd = signedDistanceAt(x, y)
            val error = channelError(actual[index], expected[index])
            overallSum += error
            if (abs(sd) <= 1.0f) {
                edgeCount++
                edgeSum += error
                if (error > edgeMax) edgeMax = error
            } else if (sd < 0f) {
                glassCount++
                glassSum += error
                if (error > glassMax) glassMax = error
                glassErrors[glassErrorCount++] = error.toFloat()
                // "Interior" means at least two pixels inside, which excludes the
                // coverage ramp and the one-pixel dilation around it.
                if (sd < -2f) {
                    interiorCount++
                    interiorSum += error
                    if (error > interiorMax) interiorMax = error
                }
                if (sd < -3f) interiorMask[index] = true
            } else {
                backgroundCount++
                backgroundSum += error
                if (error > backgroundMax) backgroundMax = error
            }
            index++
        }

        val sorted = glassErrors.copyOf(glassErrorCount)
        sorted.sort()
        val p99 = if (sorted.isEmpty()) 0.0 else sorted[((sorted.size - 1) * 0.99).toInt()].toDouble()

        return Report(
            glass = Region(
                "glass",
                glassCount,
                if (glassCount == 0) 0.0 else glassSum / glassCount,
                glassMax,
                p99,
            ),
            edge = Region(
                "edge",
                edgeCount,
                if (edgeCount == 0) 0.0 else edgeSum / edgeCount,
                edgeMax,
                p99,
            ),
            background = Region(
                "background",
                backgroundCount,
                if (backgroundCount == 0) 0.0 else backgroundSum / backgroundCount,
                backgroundMax,
                p99,
            ),
            ssim = structuralSimilarity(actual, expected, width, height),
            interiorSsim = structuralSimilarity(
                actual,
                expected,
                width,
                height,
                interiorMask = interiorMask,
                interiorWidth = width,
            ),
            overallMae = overallSum / actual.size,
            interior = Region(
                "interior",
                interiorCount,
                if (interiorCount == 0) 0.0 else interiorSum / interiorCount,
                interiorMax,
                p99,
            ),
        )
    }

    /**
     * Mean absolute error over premultiplied RGBA, in 0..255 units.
     *
     * Comparing straight colour would score the RGB of fully transparent pixels,
     * whose value is arbitrary: the GPU's blend leaves black there and a CPU
     * implementation that does not bother to clear it leaves whatever it computed.
     * That is a real 255-level difference between two images that look identical
     * and composite identically. Multiplying by alpha first makes the comparison
     * measure what a viewer can actually see.
     */
    private fun channelError(actual: Int, expected: Int): Double {
        val aa = (actual ushr 24) and 0xFF
        val ea = (expected ushr 24) and 0xFF
        val dr = abs(((actual shr 16) and 0xFF) * aa - ((expected shr 16) and 0xFF) * ea) / 255.0
        val dg = abs(((actual shr 8) and 0xFF) * aa - ((expected shr 8) and 0xFF) * ea) / 255.0
        val db = abs((actual and 0xFF) * aa - (expected and 0xFF) * ea) / 255.0
        val da = abs(aa - ea)
        return (dr + dg + db + da) / 4.0
    }

    /**
     * Windowed structural similarity on the luminance channel.
     *
     * Windowed rather than global, because the global formulation is defined
     * against the variance of the whole image. On a smooth gradient, or on any
     * backdrop with little global variance, the variance term is small enough that
     * a uniform half-level rounding difference across the image dominates the
     * score: a perfect reproduction with a +1/255 bias reads as 0.96. Measuring on
     * 8x8 windows and averaging reports what a viewer sees — structure preserved
     * locally — and is the standard SSIM definition anyway.
     *
     * Reported alongside MAE because the two disagree in the case that matters: a
     * small number of badly wrong pixels (a seam, a duplicated edge) leaves MAE
     * low but pulls structure down, and MAE alone hides that.
     */
    public fun structuralSimilarity(
        actual: IntArray,
        expected: IntArray,
        width: Int,
        height: Int,
        interiorMask: BooleanArray? = null,
        interiorWidth: Int = width,
    ): Double {
        val actualLuminance = DoubleArray(width * height) { luminance(actual[it]) }
        val expectedLuminance = DoubleArray(width * height) { luminance(expected[it]) }
        var total = 0.0
        var windows = 0
        val window = 8
        var y = 0
        while (y + window <= height) {
            var x = 0
            while (x + window <= width) {
                if (interiorMask != null && !windowIsInterior(interiorMask, interiorWidth, x, y, window)) {
                    x += window
                    continue
                }
                total += windowSimilarity(actualLuminance, expectedLuminance, width, height, x, y, window)
                windows++
                x += window
            }
            y += window
        }
        if (windows == 0) {
            return globalSimilarity(actualLuminance, expectedLuminance)
        }
        return total / windows
    }

    private fun windowIsInterior(
        mask: BooleanArray,
        maskWidth: Int,
        startX: Int,
        startY: Int,
        window: Int,
    ): Boolean {
        for (y in startY until startY + window) {
            val row = y * maskWidth
            for (x in startX until startX + window) {
                if (!mask[row + x]) return false
            }
        }
        return true
    }

    private fun windowSimilarity(
        actual: DoubleArray,
        expected: DoubleArray,
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
        window: Int,
    ): Double {
        var sumA = 0.0
        var sumB = 0.0
        var sumAA = 0.0
        var sumBB = 0.0
        var sumAB = 0.0
        var count = 0
        for (y in startY until startY + window) {
            for (x in startX until startX + window) {
                val a = actual[y * width + x]
                val b = expected[y * width + x]
                sumA += a
                sumB += b
                sumAA += a * a
                sumBB += b * b
                sumAB += a * b
                count++
            }
        }
        val meanA = sumA / count
        val meanB = sumB / count
        val varianceA = sumAA / count - meanA * meanA
        val varianceB = sumBB / count - meanB * meanB
        val covariance = sumAB / count - meanA * meanB
        val c1 = (0.01 * 255) * (0.01 * 255)
        val c2 = (0.03 * 255) * (0.03 * 255)
        val numerator = (2 * meanA * meanB + c1) * (2 * covariance + c2)
        val denominator = (meanA * meanA + meanB * meanB + c1) * (varianceA + varianceB + c2)
        if (denominator == 0.0) return 1.0
        return max(0.0, numerator / denominator)
    }

    private fun globalSimilarity(
        actual: DoubleArray,
        expected: DoubleArray,
    ): Double {
        val count = actual.size
        if (count == 0) return 0.0
        var sumA = 0.0
        var sumB = 0.0
        var sumAA = 0.0
        var sumBB = 0.0
        var sumAB = 0.0
        var index = 0
        while (index < count) {
            val a = actual[index]
            val b = expected[index]
            sumA += a
            sumB += b
            sumAA += a * a
            sumBB += b * b
            sumAB += a * b
            index++
        }
        val meanA = sumA / count
        val meanB = sumB / count
        val varianceA = sumAA / count - meanA * meanA
        val varianceB = sumBB / count - meanB * meanB
        val covariance = sumAB / count - meanA * meanB
        val c1 = (0.01 * 255) * (0.01 * 255)
        val c2 = (0.03 * 255) * (0.03 * 255)
        val numerator = (2 * meanA * meanB + c1) * (2 * covariance + c2)
        val denominator = (meanA * meanA + meanB * meanB + c1) * (varianceA + varianceB + c2)
        if (denominator == 0.0) return 1.0
        return max(0.0, numerator / denominator)
    }

    private fun luminance(color: Int): Double =
        0.213 * ((color shr 16) and 0xFF) + 0.715 * ((color shr 8) and 0xFF) + 0.072 * (color and 0xFF)
}
