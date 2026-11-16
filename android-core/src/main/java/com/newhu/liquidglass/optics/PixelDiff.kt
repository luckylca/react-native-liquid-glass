package com.newhu.liquidglass.optics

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
        public val overallMae: Double,
    ) {
        /** True when the report clears the acceptance floors. */
        public fun passes(glassMae: Double = 1.0, backgroundMae: Double = 0.1, ssimFloor: Double = 0.99): Boolean =
            glass.mae <= glassMae && background.mae <= backgroundMae && ssim >= ssimFloor

        public fun describe(): String = buildString {
            append("glass MAE=").append(format(glass.mae))
            append(" edge MAE=").append(format(edge.mae))
            append(" background MAE=").append(format(background.mae))
            append(" SSIM=").append(format(ssim))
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
        var edgeCount = 0
        var edgeSum = 0.0
        var edgeMax = 0.0
        var backgroundCount = 0
        var backgroundSum = 0.0
        var backgroundMax = 0.0
        var overallSum = 0.0
        val glassErrors = FloatArray(width * height)
        var glassErrorCount = 0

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
            overallMae = overallSum / actual.size,
        )
    }

    /** Mean absolute error over RGBA, in 0..255 units. */
    private fun channelError(actual: Int, expected: Int): Double {
        val dr = abs(((actual shr 16) and 0xFF) - ((expected shr 16) and 0xFF))
        val dg = abs(((actual shr 8) and 0xFF) - ((expected shr 8) and 0xFF))
        val db = abs((actual and 0xFF) - (expected and 0xFF))
        val da = abs(((actual ushr 24) and 0xFF) - ((expected ushr 24) and 0xFF))
        return (dr + dg + db + da) / 4.0
    }

    /**
     * Global structural similarity on the luminance channel.
     *
     * Reported alongside MAE because the two disagree in the case that matters: a
     * small number of badly wrong pixels (a seam, a duplicated edge) leaves MAE
     * low but pulls structure down. MAE alone can hide a visible defect.
     */
    public fun structuralSimilarity(
        actual: IntArray,
        expected: IntArray,
        width: Int,
        height: Int,
    ): Double {
        val count = width * height
        if (count == 0) return 0.0
        var sumA = 0.0
        var sumB = 0.0
        var sumAA = 0.0
        var sumBB = 0.0
        var sumAB = 0.0
        var index = 0
        while (index < count) {
            val a = luminance(actual[index])
            val b = luminance(expected[index])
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
