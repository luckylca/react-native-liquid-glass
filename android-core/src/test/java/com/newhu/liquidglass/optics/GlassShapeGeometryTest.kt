package com.newhu.liquidglass.optics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Geometry tests.
 *
 * These are the checks that a screenshot cannot make. A refraction that is one
 * pixel off at the rim is visible as a bright seam but is very hard to attribute;
 * asserting the distance field directly says which term moved.
 */
class GlassShapeGeometryTest {

    private val epsilon = 0.75f

    @Test
    fun a_rectangle_has_no_corner_points() {
        val geometry = GlassShapeGeometry.of(200f, 100f, 0f)
        assertTrue("zero radius must take the analytic path", geometry.isRect)
        assertFalse(geometry.usesContinuousCurvature)
    }

    @Test
    fun a_square_with_half_side_radius_is_a_circle() {
        val geometry = GlassShapeGeometry.of(80f, 80f, 40f)
        assertTrue(geometry.isCircle)
        assertFalse("a circle is exact, do not run the corner solve", geometry.usesContinuousCurvature)
    }

    @Test
    fun a_capsule_resolves_to_half_the_short_axis() {
        val geometry = GlassShapeGeometry.of(200f, 48f, GlassMaterial.RADIUS_CAPSULE)
        assertEquals("capsule radius is half the short axis", 24f, geometry.radiusPx, 0.001f)
        assertTrue(geometry.usesContinuousCurvature)
        // A G2 corner is deliberately wider than its own radius: the first
        // control point sits `extendedFraction * radius` back along the straight
        // edge from the nominal tangent point. Clamping it to the tangent point
        // would make the curvature jump at the seam, which is the whole thing the
        // construction exists to avoid.
        val extendedFraction = 2f / 3f
        val tangentPoint = geometry.halfWidth - geometry.radiusPx
        assertEquals(
            "the corner cell must extend back along the edge by 2/3 of the radius",
            tangentPoint - extendedFraction * geometry.radiusPx,
            geometry.controlPoints[0],
            0.001f,
        )
        assertTrue("the corner must start inside the straight run", geometry.controlPoints[0] > 0f)
        assertTrue("the corner must not reach the shape centre", geometry.controlPoints[0] < tangentPoint)
        // The corner cell is mapped from the unit square by
        //   x = halfWidth  - radius + ux * radius
        //   y = halfHeight - uy * radius
        // in centre-origin, y-down local space. The final point (uy = 1) is where
        // the corner hands back to the straight edge, so it must sit one radius
        // inside the rim. On a capsule with radius = half the short axis that is
        // the centre line, which is exactly right: the curve spans the whole half.
        assertEquals(
            "the corner must end one radius inside the rim",
            geometry.halfHeight - geometry.radiusPx,
            geometry.controlPoints[19],
            0.001f,
        )
        assertEquals(
            "the corner must start on the rim",
            geometry.halfHeight,
            geometry.controlPoints[1],
            0.001f,
        )
    }

    @Test
    fun the_distance_field_is_negative_inside_and_positive_outside() {
        val geometry = GlassShapeGeometry.of(200f, 100f, 24f)
        assertTrue(geometry.signedDistance(0f, 0f) < 0f)
        assertTrue(geometry.signedDistance(99f, 0f) < 0f)
        assertTrue(geometry.signedDistance(101f, 0f) > 0f)
        assertTrue(geometry.signedDistance(0f, 51f) > 0f)
    }

    @Test
    fun the_boundary_distance_is_near_zero_on_the_silhouette() {
        val geometry = GlassShapeGeometry.of(200f, 100f, 24f)
        // Midpoint of the right edge: exactly on the silhouette.
        assertTrue(
            "edge midpoint must sit on the boundary, was " + geometry.signedDistance(100f, 0f),
            kotlin.math.abs(geometry.signedDistance(100f, 0f)) < epsilon,
        )
        assertTrue(
            "top edge midpoint must sit on the boundary",
            kotlin.math.abs(geometry.signedDistance(0f, -50f)) < epsilon,
        )
    }

    @Test
    fun the_corner_meets_the_straight_edges_without_a_seam() {
        // The property that makes G2 worth solving: at the tangent points where
        // the corner meets the flat edge, the distance field must be continuous.
        // A solver regression shows up here as a step of a pixel or more, which
        // is exactly what appears on screen as a visible seam near the corners.
        val geometry = GlassShapeGeometry.of(200f, 120f, 32f)
        val tangentX = geometry.controlPoints[0]
        val tangentY = geometry.halfHeight
        val onEdge = geometry.signedDistance(tangentX, tangentY)
        val justLeft = geometry.signedDistance(tangentX - 2f, tangentY)
        assertTrue("tangent point must be on the boundary, was $onEdge", kotlin.math.abs(onEdge) < 0.5f)
        assertTrue(
            "the field must not jump across the tangent point",
            kotlin.math.abs(onEdge - justLeft) < 1.0f,
        )
    }

    @Test
    fun the_corner_distance_is_single_valued_along_a_ray() {
        // Walking outward along the corner diagonal, the distance must rise
        // monotonically. A wrong branch or a bad root shows up as a fold, and a
        // folded distance field refracts content back on itself.
        val geometry = GlassShapeGeometry.of(200f, 200f, 48f)
        var previous = Float.NEGATIVE_INFINITY
        var step = 0.5f
        while (step < 90f) {
            val value = geometry.signedDistance(step, -step)
            assertTrue("distance must increase along the diagonal at $step, was $value then $previous", value >= previous - 1e-3f)
            previous = value
            step += 0.5f
        }
        assertTrue("the diagonal must leave the shape", previous > 0f)
    }

    @Test
    fun control_points_are_monotonic_across_the_corner() {
        val geometry = GlassShapeGeometry.of(240f, 120f, 28f)
        val points = geometry.controlPoints
        // The first three x values run along the top edge, so x must increase.
        assertTrue(points[0] < points[2])
        assertTrue(points[2] < points[4])
        // The last three points sit on the right edge, all at max x.
        assertEquals(points[14], points[16], 0.001f)
        assertEquals(points[16], points[18], 0.001f)
        // The corner must end at the top of the shape, not below it.
        assertEquals(geometry.halfHeight, points[1], 0.001f)
        assertEquals(geometry.halfHeight, points[3], 0.001f)
        assertEquals(geometry.halfHeight, points[5], 0.001f)
    }

    @Test
    fun the_corner_solver_matches_the_reference_builder_for_the_even_case() {
        // Reference `ContinuousCurvatureRoundedRectangleCornerBuilder` with
        // tH = tV = 1, i.e. a square corner cell. Values reproduced from the
        // published construction; a regression in the cubic/quartic solve shows
        // up here immediately.
        val points = G2Corner.controlPoints(1.0, 1.0)
        assertEquals(-2.0 / 3.0, points[0], 1e-6)
        assertEquals(0.0, points[1], 1e-6)
        assertEquals(1.0, points[14], 1e-6)
        for (index in 6 until 10) {
            assertEquals("control point x$index must lie on the quarter turn", points[index * 2] > 0.0, true)
            assertTrue("control point x$index must stay inside the unit cell", points[index * 2] <= 1.0 + 1e-9)
        }
    }

    @Test
    fun the_uneven_case_keeps_both_axis_fractions() {
        // A short wide pill: horizontal 1.0, vertical 0.0.
        val points = G2Corner.controlPoints(1.0, 0.0)
        assertEquals(-2.0 / 3.0, points[0], 1e-6)
        // Vertical fraction 0 pins the final y to the shape's own edge.
        assertTrue(points[19] <= 1.0 + 1e-9)
        assertTrue(points[19] >= 0.0)
    }

    @Test
    fun geometry_equality_drives_the_corner_cache() {
        val a = GlassShapeGeometry.of(200f, 100f, 24f)
        val b = GlassShapeGeometry.of(200f, 100f, 24f)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertFalse(a == GlassShapeGeometry.of(200f, 100f, 25f))
    }
}
