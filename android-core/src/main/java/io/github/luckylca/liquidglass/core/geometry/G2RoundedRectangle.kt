package io.github.luckylca.liquidglass.core.geometry

import android.graphics.Path
import kotlin.math.acos
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Builds the same three-cubic, G2-continuous rounded rectangle used by
 * Kyant0/Shapes 1.2.1. The curve solver follows that project's corner builder;
 * this Android Path wrapper is adapted for the native glass geometry cache.
 *
 * Source: https://github.com/Kyant0/Shapes/tree/ad83e4ad9ca6219cb0091fdc75d9b349865bf12b
 * License: Apache-2.0 (see project/react-native-liquid-glass/THIRD_PARTY_NOTICES.md).
 */
internal object G2RoundedRectangle {
    /**
     * Three cubic segments for the top-right corner, in positive quadrant
     * coordinates relative to the shape center. The other corners are exact
     * reflections of these points. This is the same control-point solution
     * used by the Path builder below and is uploaded only when geometry changes.
     */
    fun sdfControlPoints(width: Float, height: Float, cornerRadius: Float): FloatArray {
        val w = width.coerceAtLeast(0f).toDouble()
        val h = height.coerceAtLeast(0f).toDouble()
        val r = cornerRadius.coerceIn(0f, minOf(width, height) * 0.5f).toDouble()
        if (r <= 0.0001 || (w == h && r >= minOf(w, h) * 0.5)) return FloatArray(20)
        val tW = ((w * 0.5 - r) / r).coerceIn(0.0, 1.0)
        val tH = ((h * 0.5 - r) / r).coerceIn(0.0, 1.0)
        val local = CornerBuilder().points(tW, tH)
        return FloatArray(20) { i ->
            val value = if (i % 2 == 0) {
                w * 0.5 - r + local[i] * r
            } else {
                h * 0.5 - local[i] * r
            }
            value.toFloat()
        }
    }

    fun path(width: Float, height: Float, cornerRadius: Float): Path {
        val w = width.coerceAtLeast(0f).toDouble()
        val h = height.coerceAtLeast(0f).toDouble()
        val r = cornerRadius.coerceIn(0f, minOf(width, height) * 0.5f).toDouble()
        return Path().apply {
            when {
                w <= 0.0 || h <= 0.0 -> return@apply
                r <= 0.0001 -> addRect(0f, 0f, width, height, Path.Direction.CW)
                w == h && r >= minOf(w, h) * 0.5 -> addCircle(
                    (w * 0.5).toFloat(),
                    (h * 0.5).toFloat(),
                    r.toFloat(),
                    Path.Direction.CW,
                )
                else -> {
                    val tW = ((w * 0.5 - r) / r).coerceIn(0.0, 1.0)
                    val tH = ((h * 0.5 - r) / r).coerceIn(0.0, 1.0)
                    val p = CornerBuilder().points(tW, tH)
                    var x = w - r
                    var y = 0.0
                    moveTo((x + p[0] * r).toFloat(), (y + p[1] * r).toFloat())
                    cubicTo((x + p[2] * r).toFloat(), (y + p[3] * r).toFloat(), (x + p[4] * r).toFloat(), (y + p[5] * r).toFloat(), (x + p[6] * r).toFloat(), (y + p[7] * r).toFloat())
                    cubicTo((x + p[8] * r).toFloat(), (y + p[9] * r).toFloat(), (x + p[10] * r).toFloat(), (y + p[11] * r).toFloat(), (x + p[12] * r).toFloat(), (y + p[13] * r).toFloat())
                    cubicTo((x + p[14] * r).toFloat(), (y + p[15] * r).toFloat(), (x + p[16] * r).toFloat(), (y + p[17] * r).toFloat(), (x + p[18] * r).toFloat(), (y + p[19] * r).toFloat())

                    x = w - r
                    y = h
                    lineTo((x + p[18] * r).toFloat(), (y - p[19] * r).toFloat())
                    cubicTo((x + p[16] * r).toFloat(), (y - p[17] * r).toFloat(), (x + p[14] * r).toFloat(), (y - p[15] * r).toFloat(), (x + p[12] * r).toFloat(), (y - p[13] * r).toFloat())
                    cubicTo((x + p[10] * r).toFloat(), (y - p[11] * r).toFloat(), (x + p[8] * r).toFloat(), (y - p[9] * r).toFloat(), (x + p[6] * r).toFloat(), (y - p[7] * r).toFloat())
                    cubicTo((x + p[4] * r).toFloat(), (y - p[5] * r).toFloat(), (x + p[2] * r).toFloat(), (y - p[3] * r).toFloat(), (x + p[0] * r).toFloat(), (y - p[1] * r).toFloat())

                    x = r
                    y = h
                    lineTo((x - p[0] * r).toFloat(), (y - p[1] * r).toFloat())
                    cubicTo((x - p[2] * r).toFloat(), (y - p[3] * r).toFloat(), (x - p[4] * r).toFloat(), (y - p[5] * r).toFloat(), (x - p[6] * r).toFloat(), (y - p[7] * r).toFloat())
                    cubicTo((x - p[8] * r).toFloat(), (y - p[9] * r).toFloat(), (x - p[10] * r).toFloat(), (y - p[11] * r).toFloat(), (x - p[12] * r).toFloat(), (y - p[13] * r).toFloat())
                    cubicTo((x - p[14] * r).toFloat(), (y - p[15] * r).toFloat(), (x - p[16] * r).toFloat(), (y - p[17] * r).toFloat(), (x - p[18] * r).toFloat(), (y - p[19] * r).toFloat())

                    x = r
                    y = 0.0
                    lineTo((x - p[18] * r).toFloat(), (y + p[19] * r).toFloat())
                    cubicTo((x - p[16] * r).toFloat(), (y + p[17] * r).toFloat(), (x - p[14] * r).toFloat(), (y + p[15] * r).toFloat(), (x - p[12] * r).toFloat(), (y + p[13] * r).toFloat())
                    cubicTo((x - p[10] * r).toFloat(), (y + p[11] * r).toFloat(), (x - p[8] * r).toFloat(), (y + p[9] * r).toFloat(), (x - p[6] * r).toFloat(), (y + p[7] * r).toFloat())
                    cubicTo((x - p[4] * r).toFloat(), (y + p[5] * r).toFloat(), (x - p[2] * r).toFloat(), (y + p[3] * r).toFloat(), (x - p[0] * r).toFloat(), (y + p[1] * r).toFloat())
                    close()
                }
            }
        }
    }

    private class CornerBuilder(
        extendedFraction: Double = 2.0 / 3.0,
        arcFraction: Double = 0.5,
    ) {
        private val theta = (1.0 - arcFraction) * PI_OVER_FOUR
        private val cosTheta = cos(theta)
        private val sinTheta = sin(theta)
        private val cotTheta = 1.0 / tan(theta)
        private val cos2 = cosTheta * cosTheta
        private val sin2 = sinTheta * sinTheta
        private val sin3 = sin2 * sinTheta
        private val k0 = 27.0 * (SQRT_2 - 6.0 * cosTheta + 6.0 * SQRT_2 * cos2 - 4.0 * cos2 * cosTheta) * cotTheta +
            2.0 * sinTheta * (-9.0 + 2.0 * (SQRT_2 - 2.0 * sinTheta) * sin2 * sinTheta + 2.0 * SQRT_2 * cosTheta * (9.0 + sin2) - 2.0 * cos2 * (9.0 + 2.0 * sin2))
        private val k1 = -81.0 * (-2.0 + SQRT_2 + 4.0 * (-1.0 + SQRT_2) * cosTheta + 2.0 * (-2.0 + SQRT_2) * cos2) * cotTheta -
            4.0 * sinTheta * (-9.0 + 9.0 * SQRT_2 + SQRT_2 * sin2 * sinTheta + (-2.0 + SQRT_2) * cosTheta * (9.0 + sin2))
        private val k2 = 9.0 * (9.0 * (-4.0 + 3.0 * SQRT_2 + (-6.0 + 4.0 * SQRT_2) * cosTheta) * cotTheta + (-6.0 + 4.0 * SQRT_2) * sinTheta)
        private val k3 = 27.0 * (10.0 - 7.0 * SQRT_2) * cotTheta
        private val extension = extendedFraction

        fun points(tH: Double, tV: Double): DoubleArray = if (tH == tV) even(tH) else uneven(tH, tV)

        private fun even(t: Double): DoubleArray {
            val k = extension * t
            val kappa = solveCubic(k3, k2, k1 + 8.0 * (-k) * sin3 * sinTheta, k0)
            val x3 = INV_SQRT_2 + (-INV_SQRT_2 + sinTheta) / kappa
            val y3 = 1.0 - INV_SQRT_2 + (INV_SQRT_2 - cosTheta) / kappa
            val x2 = x3 - y3 * cotTheta
            val x1 = x2 - 1.5 * kappa * y3 * y3 / sin3
            val x0 = -k
            val x6 = 1.0 - y3
            val y6 = 1.0 - x3
            val y7 = 1.0 - x2
            val y8 = 1.0 - x1
            val y9 = 1.0 - x0
            val a = 1.5 * kappa
            val g = cos2 - sin2
            val x36 = x6 - x3
            val y36 = y6 - y3
            val c = -(cosTheta * y36 - sinTheta * x36)
            val lambda = (-g + sqrt(g * g - 4.0 * a * c)) / (2.0 * a)
            val x4 = x3 + lambda * cosTheta
            val y4 = y3 + lambda * sinTheta
            val x5 = x6 - lambda * sinTheta
            val y5 = y6 - lambda * cosTheta
            return doubleArrayOf(x0, 0.0, x1, 0.0, x2, 0.0, x3, y3, x4, y4, x5, y5, x6, y6, 1.0, y7, 1.0, y8, 1.0, y9)
        }

        private fun uneven(tH: Double, tV: Double): DoubleArray {
            val kH = extension * tH
            val kV = extension * tV
            val kappa3 = solveCubic(k3, k2, k1 + 8.0 * (-kH) * sin3 * sinTheta, k0)
            val kappa6 = solveCubic(k3, k2, k1 + 8.0 * (-kV) * sin3 * sinTheta, k0)
            val x3 = INV_SQRT_2 + (-INV_SQRT_2 + sinTheta) / kappa3
            val y3 = 1.0 - INV_SQRT_2 + (INV_SQRT_2 - cosTheta) / kappa3
            val x2 = x3 - y3 * cotTheta
            val x1 = x2 - 1.5 * kappa3 * y3 * y3 / sin3
            val x0 = -kH
            val x3p = INV_SQRT_2 + (-INV_SQRT_2 + sinTheta) / kappa6
            val y3p = 1.0 - INV_SQRT_2 + (INV_SQRT_2 - cosTheta) / kappa6
            val x2p = x3p - y3p * cotTheta
            val x1p = x2p - 1.5 * kappa6 * y3p * y3p / sin3
            val x0p = -kV
            val x6 = 1.0 - y3p
            val y6 = 1.0 - x3p
            val y7 = 1.0 - x2p
            val y8 = 1.0 - x1p
            val y9 = 1.0 - x0p
            val a = 1.5 * kappa3
            val b = 1.5 * kappa6
            val g = cos2 - sin2
            val x36 = x6 - x3
            val y36 = y6 - y3
            val c = -(cosTheta * y36 - sinTheta * x36)
            val d = sinTheta * y36 - cosTheta * x36
            val p = 2.0 * (d / b)
            val q = g * g * g / (a * b * b)
            val r = (a * d * d + c * g * g) / (a * b * b)
            val lambda6 = solveQuartic(p, q, r)
            val lambda3 = (-d - b * lambda6 * lambda6) / g
            val x4 = x3 + lambda3 * cosTheta
            val y4 = y3 + lambda3 * sinTheta
            val x5 = x6 - lambda6 * sinTheta
            val y5 = y6 - lambda6 * cosTheta
            return doubleArrayOf(x0, 0.0, x1, 0.0, x2, 0.0, x3, y3, x4, y4, x5, y5, x6, y6, 1.0, y7, 1.0, y8, 1.0, y9)
        }
    }

    private fun solveCubic(a: Double, b: Double, c: Double, d: Double): Double {
        val f = ((3.0 * c / a) - (b * b) / (a * a)) / 3.0
        val g = ((2.0 * b * b * b) / (a * a * a) - (9.0 * b * c) / (a * a) + (27.0 * d) / a) / 27.0
        val h = g * g / 4.0 + f * f * f / 27.0
        val sqrtH = sqrt(h)
        return cbrt(-g / 2.0 + sqrtH) + cbrt(-g / 2.0 - sqrtH) - b / (3.0 * a)
    }

    private fun solveQuartic(p: Double, q: Double, r: Double): Double {
        val b = -p / 2.0
        val c = -r
        val d = r * p / 2.0 - q * q / 8.0
        val f = (3.0 * c - b * b) / 3.0
        val g = (2.0 * b * b * b - 9.0 * b * c + 27.0 * d) / 27.0
        val radius = sqrt(-f * f * f / 27.0)
        val phi = acos((-g / (2.0 * radius)).coerceIn(-1.0, 1.0))
        val y = 2.0 * sqrt(-f / 3.0) * cos(phi / 3.0)
        val z = y - b / 3.0
        val u = sqrt(2.0 * z - p)
        return (u - sqrt(u * u - 4.0 * (z + q / (2.0 * u)))) / 2.0
    }

    private const val SQRT_2 = 1.4142135623730951
    private const val PI_OVER_FOUR = 0.7853981633974483
    private const val INV_SQRT_2 = 0.7071067811865476
}
