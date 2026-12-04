package io.github.luckylca.liquidglass.optics

import kotlin.math.acos
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Continuous-curvature (G2) rounded-rectangle corner solver.
 *
 * Every visual layer of the engine — mask, refraction distance field, highlight
 * stroke, shadow shape and hit area — is derived from these same twenty control
 * values, so the silhouette and the optics can never disagree.
 *
 * The corner is three cubic Beziers that meet the straight edges with matching
 * tangent *and* curvature. A circular arc cannot do that: it jumps from zero
 * curvature on the edge to 1/r on the arc, which is visible on a large capsule
 * as a flat-to-round seam. This is the reason the engine does not approximate
 * G2 with `roundedRect` corners.
 *
 * Derivation follows the three-cubic construction published in Kyant0/Shapes
 * (Apache-2.0, pinned at ad83e4ad9ca6219cb0091fdc75d9b349865bf12b), which is
 * the same geometry used by the pinned Android Liquid Glass reference. The
 * solver here is written against those equations and kept free of Android types
 * so it can be unit tested on the JVM.
 *
 * Coordinates are a unit corner cell scaled by the corner radius: x runs 0..1
 * across the corner, y runs 0..1 down it, and the control points deliberately
 * extend to -extendedFraction and 1 + extendedFraction because a G2 corner is
 * wider than its radius. Callers place the cell, they do not clamp it.
 */
public object G2Corner {

    /** Number of doubles returned by [controlPoints]: ten (x, y) pairs. */
    public const val POINT_COUNT: Int = 10

    /** Number of doubles in the returned array. */
    public const val VALUE_COUNT: Int = POINT_COUNT * 2

    private const val SQRT_2 = 1.4142135623730951
    private const val FRAC_PI_4 = 0.7853981633974483
    private const val FRAC_1_SQRT_2 = 0.7071067811865476

    /**
     * Control points for the top-right corner of a rounded rectangle.
     *
     * [horizontalFraction] and [verticalFraction] are how much of the corner
     * radius the adjacent edge still has left (`(halfWidth - radius) / radius`,
     * clamped to 0..1). They are separate because a capsule on one axis has no
     * straight edge left on that axis, and forcing both to the smaller value
     * would round the other axis too early.
     *
     * Returns (x0,y0 … x9,y9) with y0..y2 on the top edge, and the last three
     * x values pinned to 1.0 so the curve meets the right edge vertically.
     */
    public fun controlPoints(
        horizontalFraction: Double,
        verticalFraction: Double,
    ): DoubleArray {
        val tH = horizontalFraction.coerceIn(0.0, 1.0)
        val tV = verticalFraction.coerceIn(0.0, 1.0)
        return if (tH == tV) even(tH) else uneven(tH, tV)
    }

    /** Convenience: the square corner used when both axes have equal slack. */
    public fun controlPoints(fraction: Double): DoubleArray = controlPoints(fraction, fraction)

    private fun even(t: Double): DoubleArray {
        val k = EXTENDED_FRACTION * t
        val kappa = solveCubic(k3, k2, k1 + 8.0 * (-k) * SIN3 * SIN, K0)
        val x3 = FRAC_1_SQRT_2 + (-FRAC_1_SQRT_2 + SIN) / kappa
        val y3 = 1.0 - FRAC_1_SQRT_2 + (FRAC_1_SQRT_2 - COS) / kappa
        val x2 = x3 - y3 * COT
        val x1 = x2 - 1.5 * kappa * y3 * y3 / SIN3
        val x0 = -k

        val x6 = 1.0 - y3
        val y6 = 1.0 - x3
        val y7 = 1.0 - x2
        val y8 = 1.0 - x1
        val y9 = 1.0 - x0

        val a = 1.5 * kappa
        val g = COS2 - SIN2
        val x36 = x6 - x3
        val y36 = y6 - y3
        val c = -(COS * y36 - SIN * x36)
        val lambda = (-g + sqrt(g * g - 4.0 * a * c)) / (2.0 * a)
        val x4 = x3 + lambda * COS
        val y4 = y3 + lambda * SIN
        val x5 = x6 - lambda * SIN
        val y5 = y6 - lambda * COS

        return doubleArrayOf(x0, 0.0, x1, 0.0, x2, 0.0, x3, y3, x4, y4, x5, y5, x6, y6, 1.0, y7, 1.0, y8, 1.0, y9)
    }

    private fun uneven(tH: Double, tV: Double): DoubleArray {
        val kH = EXTENDED_FRACTION * tH
        val kV = EXTENDED_FRACTION * tV

        val kappa3 = solveCubic(k3, k2, k1 + 8.0 * (-kH) * SIN3 * SIN, K0)
        val kappa6 = solveCubic(k3, k2, k1 + 8.0 * (-kV) * SIN3 * SIN, K0)

        val x3 = FRAC_1_SQRT_2 + (-FRAC_1_SQRT_2 + SIN) / kappa3
        val y3 = 1.0 - FRAC_1_SQRT_2 + (FRAC_1_SQRT_2 - COS) / kappa3
        val x2 = x3 - y3 * COT
        val x1 = x2 - 1.5 * kappa3 * y3 * y3 / SIN3
        val x0 = -kH

        val x3p = FRAC_1_SQRT_2 + (-FRAC_1_SQRT_2 + SIN) / kappa6
        val y3p = 1.0 - FRAC_1_SQRT_2 + (FRAC_1_SQRT_2 - COS) / kappa6
        val x2p = x3p - y3p * COT
        val x1p = x2p - 1.5 * kappa6 * y3p * y3p / SIN3
        val x0p = -kV

        val x6 = 1.0 - y3p
        val y6 = 1.0 - x3p
        val y7 = 1.0 - x2p
        val y8 = 1.0 - x1p
        val y9 = 1.0 - x0p

        val a = 1.5 * kappa3
        val b = 1.5 * kappa6
        val g = COS2 - SIN2
        val x36 = x6 - x3
        val y36 = y6 - y3
        val c = -(COS * y36 - SIN * x36)
        val d = SIN * y36 - COS * x36
        val p = 2.0 * (d / b)
        val q = g * g * g / (a * b * b)
        val r = (a * d * d + c * g * g) / (a * b * b)
        val lambda6 = solveDepressedQuartic(p, q, r)
        val lambda3 = (-d - b * lambda6 * lambda6) / g
        val x4 = x3 + lambda3 * COS
        val y4 = y3 + lambda3 * SIN
        val x5 = x6 - lambda6 * SIN
        val y5 = y6 - lambda6 * COS

        return doubleArrayOf(x0, 0.0, x1, 0.0, x2, 0.0, x3, y3, x4, y4, x5, y5, x6, y6, 1.0, y7, 1.0, y8, 1.0, y9)
    }

    private fun solveCubic(a: Double, b: Double, c: Double, d: Double): Double {
        val f = ((3.0 * c / a) - (b * b) / (a * a)) / 3.0
        val g = ((2.0 * b * b * b) / (a * a * a) - (9.0 * b * c) / (a * a) + (27.0 * d) / a) / 27.0
        val h = g * g / 4.0 + f * f * f / 27.0
        val sqrtH = sqrt(h)
        return cbrt(-g / 2.0 + sqrtH) + cbrt(-g / 2.0 - sqrtH) - b / (3.0 * a)
    }

    private fun solveDepressedQuartic(p: Double, q: Double, r: Double): Double {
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

    // theta = (1 - arcFraction) * PI/4 with arcFraction = 1/2, i.e. the published
    // default: half the corner is a true arc, half is the blend region.
    private const val EXTENDED_FRACTION = 2.0 / 3.0
    private const val ARC_FRACTION = 0.5
    private val THETA = (1.0 - ARC_FRACTION) * FRAC_PI_4
    private val COS = cos(THETA)
    private val SIN = sin(THETA)
    private val COT = 1.0 / tan(THETA)
    private val COS2 = COS * COS
    private val SIN2 = SIN * SIN
    private val COS3 = COS2 * COS
    private val SIN3 = SIN2 * SIN

    private val K0 =
        27.0 * (SQRT_2 - 6.0 * COS + 6.0 * SQRT_2 * COS2 - 4.0 * COS3) * COT +
            2.0 * SIN * (
                -9.0 + 2.0 * (SQRT_2 - 2.0 * SIN) * SIN3 + 2.0 * SQRT_2 * COS * (9.0 + SIN2) -
                    2.0 * COS2 * (9.0 + 2.0 * SIN2)
                )

    private val k1 =
        -81.0 * (-2.0 + SQRT_2 + 4.0 * (-1.0 + SQRT_2) * COS + 2.0 * (-2.0 + SQRT_2) * COS2) * COT -
            4.0 * SIN * (-9.0 + 9.0 * SQRT_2 + SQRT_2 * SIN3 + (-2.0 + SQRT_2) * COS * (9.0 + SIN2))

    private val k2 =
        9.0 * (9.0 * (-4.0 + 3.0 * SQRT_2 + (-6.0 + 4.0 * SQRT_2) * COS) * COT + (-6.0 + 4.0 * SQRT_2) * SIN)

    private val k3 = 27.0 * (10.0 - 7.0 * SQRT_2) * COT
}
