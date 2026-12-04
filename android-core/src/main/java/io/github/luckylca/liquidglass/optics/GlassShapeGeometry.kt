package io.github.luckylca.liquidglass.optics

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Resolved geometry for one glass surface, in shape-local pixels with the
 * origin at the shape centre.
 *
 * The same instance feeds the mask, the refraction field, the highlight stroke
 * and the shadow, so those four can never drift apart. The G2 control points are
 * baked in absolute local pixels here rather than being recomputed per frame in
 * the shader, because a corner only changes when the shape changes.
 *
 * [radiusPx] is the *declared* corner radius, clamped the way a rounded rect
 * clamps it. For a capsule it equals half the short axis. [isCircle] and
 * [isRect] short-circuit the continuous-curvature path where it is degenerate.
 */
public class GlassShapeGeometry private constructor(
    public val width: Float,
    public val height: Float,
    public val radiusPx: Float,
    public val isRect: Boolean,
    public val isCircle: Boolean,
    /** Ten (x, y) control points for the top-right corner, absolute local px. */
    public val controlPoints: FloatArray,
) {

    public val halfWidth: Float get() = width * 0.5f

    public val halfHeight: Float get() = height * 0.5f

    /** Maximum-radius non-square round rect: the reference's standard capsule. */
    public val isCapsule: Boolean
        get() = !isRect && !isCircle && radiusPx >= min(width, height) * 0.5f - 0.001f

    /** True when the shader should take the G2 branch rather than the analytic one. */
    public val usesContinuousCurvature: Boolean
        get() = !isRect && !isCircle && radiusPx > 0.001f &&
            radiusPx < min(width, height) * 0.5f - 0.001f

    /**
     * CPU signed distance to the silhouette, negative inside.
     *
     * Exact for the analytic cases and numerically solved on the three Bezier
     * segments otherwise. Used by the shadow mask, hit testing and the parity
     * tests; the GPU path evaluates the same construction in AGSL.
     */
    public fun signedDistance(x: Float, y: Float): Float {
        if (isRect) {
            val dx = abs(x) - halfWidth
            val dy = abs(y) - halfHeight
            val outsideX = max(dx, 0f)
            val outsideY = max(dy, 0f)
            return sqrt(outsideX * outsideX + outsideY * outsideY) + min(max(dx, dy), 0f)
        }
        if (isCircle) {
            val length = sqrt(x * x + y * y)
            return length - radiusPx
        }
        val qx = abs(x)
        val qy = abs(y)
        // The pinned WebGL reference uses the analytic circular-arc SDF for a
        // maximum-radius capsule. G2 is reserved for the dialog shape that opts
        // into continuous curvature; applying the G2 corner to a pill changes
        // its refraction distance even though the outline looks nearly identical.
        if (!usesContinuousCurvature) return roundedRectDistance(qx, qy)
        // The corner cell lives at the far corner of the mirrored quadrant,
        // because |x| and |y| both grow toward it. A point that is inside on
        // *either* axis is on a flat edge, where the analytic rectangle is exact;
        // only the region beyond both thresholds needs the Bezier solve.
        //
        // Getting this test backwards sends every flat-edge sample through a
        // cubic and quartic root, which is both slower and wrong: the corner
        // curve does not exist on the straight run.
        val cornerMinX = controlPoints[0]
        val cornerMinY = controlPoints[19]
        if (qx <= cornerMinX || qy <= cornerMinY) return roundedRectDistance(qx, qy)
        var best = Float.MAX_VALUE
        var inside = true
        var index = 0
        while (index < 9) {
            val ax = controlPoints[index * 2]
            val ay = controlPoints[index * 2 + 1]
            val bx = controlPoints[index * 2 + 2]
            val by = controlPoints[index * 2 + 3]
            val cx = controlPoints[index * 2 + 4]
            val cy = controlPoints[index * 2 + 5]
            val dx = controlPoints[index * 2 + 6]
            val dy = controlPoints[index * 2 + 7]
            val nearest = CubicBezier.nearest(qx, qy, ax, ay, bx, by, cx, cy, dx, dy)
            if (nearest.distanceSquared < best) {
                best = nearest.distanceSquared
                inside = nearest.inside
            }
            index += 3
        }
        val distance = sqrt(max(best, 0f))
        return if (inside) -distance else distance
    }

    private fun roundedRectDistance(qx: Float, qy: Float): Float {
        val cx = qx - halfWidth + radiusPx
        val cy = qy - halfHeight + radiusPx
        val outsideX = max(cx, 0f)
        val outsideY = max(cy, 0f)
        val outside = sqrt(outsideX * outsideX + outsideY * outsideY) - radiusPx
        val inside = min(max(cx, cy), 0f)
        return outside + inside
    }

    /**
     * Distance at a pixel centre, given the pixel's integer coordinates and the
     * shape's top-left corner. The half-pixel offset matters: sampling at integer
     * corners makes the whole field a half pixel off, which shows up in the edge
     * region as a uniform bias rather than as noise.
     */
    public fun signedDistanceAtPixel(pixelX: Int, pixelY: Int): Float =
        signedDistance(
            pixelX + 0.5f - halfWidth,
            pixelY + 0.5f - halfHeight,
        )

    /** The four control points as uniform floats, see `GlassUniforms`. */
    /**
     * The outline as a [android.graphics.Path].
     *
     * The corner is the same three cubic Beziers the shader solves its distance
     * field against, mirrored into four quadrants. Deriving the shadow's path from
     * the shader's own control points is what keeps the two silhouettes identical;
     * approximating the corner with `addRoundRect` would put a squarer curve under a
     * rounder shape.
     */
    public fun toPath(path: android.graphics.Path = android.graphics.Path()): android.graphics.Path {
        path.reset()
        if (!usesContinuousCurvature) {
            path.addRoundRect(
                0f, 0f, width, height, radiusPx, radiusPx,
                android.graphics.Path.Direction.CW,
            )
            return path
        }
        val cx = width * 0.5f
        val cy = height * 0.5f
        // points[0..9] are the corner curve in the positive quadrant, starting at the
        // tangent point on the top edge and ending on the right edge.
        fun px(i: Int) = controlPoints[i * 2]
        fun py(i: Int) = controlPoints[i * 2 + 1]
        path.moveTo(cx, 0f)
        // top-right
        path.cubicTo(px(1), py(1), px(2), py(2), px(3), py(3))
        path.cubicTo(px(4), py(4), px(5), py(5), px(6), py(6))
        path.cubicTo(px(7), py(7), px(8), py(8), px(9), py(9))
        // right-bottom, mirrored about the horizontal centre line
        path.cubicTo(px(8), 2 * cy - py(8), px(7), 2 * cy - py(7), px(6), 2 * cy - py(6))
        path.cubicTo(px(5), 2 * cy - py(5), px(4), 2 * cy - py(4), px(3), 2 * cy - py(3))
        path.cubicTo(px(2), 2 * cy - py(2), px(1), 2 * cy - py(1), cx, height)
        // bottom-left
        path.cubicTo(2 * cx - px(1), 2 * cy - py(1), 2 * cx - px(2), 2 * cy - py(2), 2 * cx - px(3), 2 * cy - py(3))
        path.cubicTo(2 * cx - px(4), 2 * cy - py(4), 2 * cx - px(5), 2 * cy - py(5), 2 * cx - px(6), 2 * cy - py(6))
        path.cubicTo(2 * cx - px(7), 2 * cy - py(7), 2 * cx - px(8), 2 * cy - py(8), 2 * cx - px(9), 2 * cy - py(9))
        // top-left
        path.cubicTo(2 * cx - px(8), py(8), 2 * cx - px(7), py(7), 2 * cx - px(6), py(6))
        path.cubicTo(2 * cx - px(5), py(5), 2 * cx - px(4), py(4), 2 * cx - px(3), py(3))
        path.cubicTo(2 * cx - px(2), py(2), 2 * cx - px(1), py(1), cx, 0f)
        path.close()
        return path
    }

    public fun copyControlPointsInto(out: FloatArray) {
        controlPoints.copyInto(out, 0, 0, min(out.size, controlPoints.size))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GlassShapeGeometry) return false
        return width == other.width && height == other.height && radiusPx == other.radiusPx &&
            isRect == other.isRect && isCircle == other.isCircle &&
            controlPoints.contentEquals(other.controlPoints)
    }

    override fun hashCode(): Int {
        var result = width.hashCode()
        result = 31 * result + height.hashCode()
        result = 31 * result + radiusPx.hashCode()
        result = 31 * result + controlPoints.contentHashCode()
        return result
    }

    public companion object {

        private const val GEOMETRY_CACHE_CAPACITY = 64

        private data class GeometryKey(val widthBits: Int, val heightBits: Int, val radiusBits: Int)

        private val geometryCache = LinkedHashMap<GeometryKey, GlassShapeGeometry>(GEOMETRY_CACHE_CAPACITY, 0.75f, true)

        /** A shape with the given size and corner radius, resolved once per size change. */
        public fun of(width: Float, height: Float, radius: Float): GlassShapeGeometry {
            val w = width.coerceAtLeast(0f)
            val h = height.coerceAtLeast(0f)
            if (w <= 0f || h <= 0f) {
                return GlassShapeGeometry(w, h, 0f, true, false, FloatArray(G2Corner.VALUE_COUNT))
            }
            val maxRadius = min(w, h) * 0.5f
            // A negative radius is the capsule sentinel, not a clamp to zero: a
            // capsule has no straight edge on its short axis, so the radius is
            // half the short side. Letting this fall through to 0 would render
            // every pill as a sharp rectangle.
            val r = if (radius < 0f) maxRadius else radius.coerceIn(0f, maxRadius)
            val key = GeometryKey(w.toBits(), h.toBits(), r.toBits())
            synchronized(geometryCache) {
                geometryCache[key]?.let { return it }
            }
            val isRect = r <= 0.001f
            val isCircle = abs(w - h) <= 0.001f && r >= maxRadius - 0.001f
            val resolved = if (isRect) {
                GlassShapeGeometry(w, h, r, true, false, FloatArray(G2Corner.VALUE_COUNT))
            } else {
                // The corner cell is expressed as a fraction of the radius; a
                // capsule has no straight edge left on its short axis, so that
                // fraction is zero and the two axes must be solved separately.
                val horizontalFraction = ((w * 0.5 - r) / r).toDouble()
                val verticalFraction = ((h * 0.5 - r) / r).toDouble()
                val local = G2Corner.controlPoints(horizontalFraction, verticalFraction)
                val points = FloatArray(G2Corner.VALUE_COUNT)
                for (index in 0 until G2Corner.POINT_COUNT) {
                    // Unit cell -> absolute pixels, relative to the shape centre.
                    // x runs right from the top-right corner's start, y runs down.
                    val ux = local[index * 2]
                    val uy = local[index * 2 + 1]
                    points[index * 2] = (w * 0.5 - r + ux * r).toFloat()
                    points[index * 2 + 1] = (h * 0.5 - uy * r).toFloat()
                }
                GlassShapeGeometry(w, h, r, false, isCircle, points)
            }
            synchronized(geometryCache) {
                geometryCache[key] = resolved
                if (geometryCache.size > GEOMETRY_CACHE_CAPACITY) {
                    val eldest = geometryCache.entries.iterator().next()
                    geometryCache.remove(eldest.key)
                }
            }
            return resolved
        }
    }
}

/** Cubic Bezier helpers shared by the CPU distance solve. */
public object CubicBezier {

    public class Nearest(
        public val distanceSquared: Float,
        public val inside: Boolean,
    )

    /**
     * Newton iteration from the chord projection, five steps, then a sign test
     * from the cross product of the tangent and the offset.
     */
    public fun nearest(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float,
        dx: Float,
        dy: Float,
    ): Nearest {
        val chordX = dx - ax
        val chordY = dy - ay
        val chordLengthSquared = chordX * chordX + chordY * chordY
        var t = if (chordLengthSquared > 1e-5f) {
            ((px - ax) * chordX + (py - ay) * chordY) / chordLengthSquared
        } else {
            0f
        }
        t = t.coerceIn(0f, 1f)
        var qx = 0f
        var qy = 0f
        var d1x = 0f
        var d1y = 0f
        repeat(5) {
            val u = 1f - t
            val uu = u * u
            val tt = t * t
            qx = uu * u * ax + 3f * uu * t * bx + 3f * u * tt * cx + tt * t * dx - px
            qy = uu * u * ay + 3f * uu * t * by + 3f * u * tt * cy + tt * t * dy - py
            d1x = 3f * uu * (bx - ax) + 6f * u * t * (cx - bx) + 3f * tt * (dx - cx)
            d1y = 3f * uu * (by - ay) + 6f * u * t * (cy - by) + 3f * tt * (dy - cy)
            val d2x = 6f * u * (cx - 2f * bx + ax) + 6f * t * (dx - 2f * cx + bx)
            val d2y = 6f * u * (cy - 2f * by + ay) + 6f * t * (dy - 2f * cy + by)
            val denominator = d1x * d1x + d1y * d1y + (qx * d2x + qy * d2y)
            if (abs(denominator) > 1e-5f) {
                t = (t - (qx * d1x + qy * d1y) / denominator).coerceIn(0f, 1f)
            }
        }
        val u = 1f - t
        val uu = u * u
        val tt = t * t
        val nearestX = uu * u * ax + 3f * uu * t * bx + 3f * u * tt * cx + tt * t * dx
        val nearestY = uu * u * ay + 3f * uu * t * by + 3f * u * tt * cy + tt * t * dy
        d1x = 3f * uu * (bx - ax) + 6f * u * t * (cx - bx) + 3f * tt * (dx - cx)
        d1y = 3f * uu * (by - ay) + 6f * u * t * (cy - by) + 3f * tt * (dy - cy)
        val offsetX = px - nearestX
        val offsetY = py - nearestY
        // Positive cross product means the point sits on the outward side for a
        // clockwise corner traversal, which is how the points are ordered.
        val cross = d1x * offsetY - d1y * offsetX
        return Nearest(offsetX * offsetX + offsetY * offsetY, cross < 0f)
    }
}
