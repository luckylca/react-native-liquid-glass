package io.github.luckylca.liquidglass.motion

import kotlin.math.max

/**
 * Pointer velocity estimation for release and velocity-driven deformation.
 *
 * This is a least-squares slope over the newest samples inside a 100 ms window,
 * capped at 20 samples, in px/s. It is the same construction the pinned WebGL
 * reference uses for its release velocity, and the same one the JS layer already
 * implemented; keeping the maths identical on both sides means a trace recorded
 * from a shader-less run can be compared against a device run without rescaling.
 *
 * A finite-difference estimate would be wrong here: a single noisy sample at
 * 120 Hz is worth 8 ms, so `(x[n] - x[n-1]) / dt` can report a velocity several
 * times the true one on a slow drag and make a released knob fling. Fitting a
 * line over the window is what keeps the release velocity stable.
 *
 * Storage is a fixed ring so that recording input allocates nothing; a pointer
 * stream can deliver hundreds of events per second and the previous closure-based
 * implementation rebuilt and filtered an array on every single one.
 */
public class PointerVelocityTracker(
    private val windowMillis: Long = 100L,
    private val capacity: Int = 20,
) {

    private val times = LongArray(capacity)
    private val xs = FloatArray(capacity)
    private val ys = FloatArray(capacity)
    private var count = 0
    private var head = 0

    public fun reset() {
        count = 0
        head = 0
    }

    /** Adds a sample in px at [timeMillis]. */
    public fun add(timeMillis: Long, x: Float, y: Float) {
        if (count > 0) {
            val lastIndex = (head - 1 + capacity) % capacity
            // Ignore a duplicate timestamp: two samples at the same instant make
            // the least-squares denominator zero and the estimate blow up.
            if (times[lastIndex] == timeMillis) {
                xs[lastIndex] = x
                ys[lastIndex] = y
                return
            }
        }
        times[head] = timeMillis
        xs[head] = x
        ys[head] = y
        head = (head + 1) % capacity
        if (count < capacity) count++ else count = capacity
    }

    /**
     * Least-squares velocity in px/s over the retained window.
     *
     * The time origin is shifted to the newest sample so the sums stay small;
     * with absolute epoch timestamps the `t*t` term loses precision in float and
     * the slope picks up noise. The two-dimensional fit is separable, so x and y
     * share one set of time sums.
     */
    public fun estimate(): Pair<Float, Float> {
        if (count < 2) return Pair(0f, 0f)
        val newestIndex = (head - 1 + capacity) % capacity
        val now = times[newestIndex]
        val cutoff = now - windowMillis
        var n = 0
        var sumT = 0.0
        var sumTT = 0.0
        var sumX = 0.0
        var sumY = 0.0
        var sumTX = 0.0
        var sumTY = 0.0
        var step = 0
        while (step < count) {
            val index = (newestIndex - step + capacity * 2) % capacity
            val sampleTime = times[index]
            if (sampleTime < cutoff) break
            val t = (sampleTime - now) / 1000.0
            n++
            sumT += t
            sumTT += t * t
            sumX += xs[index].toDouble()
            sumY += ys[index].toDouble()
            sumTX += t * xs[index].toDouble()
            sumTY += t * ys[index].toDouble()
            step++
        }
        if (n < 2) return Pair(0f, 0f)
        val denominator = n * sumTT - sumT * sumT
        if (kotlin.math.abs(denominator) < 1e-12) return Pair(0f, 0f)
        val vx = (n * sumTX - sumT * sumX) / denominator
        val vy = (n * sumTY - sumT * sumY) / denominator
        return Pair(vx.toFloat(), vy.toFloat())
    }

    /** Sample count retained, for diagnostics. */
    public val size: Int get() = count

    /** Largest magnitude velocity inside the window, used to sanity-check tests. */
    public fun peakSpeed(): Float {
        val (vx, vy) = estimate()
        return max(kotlin.math.abs(vx), kotlin.math.abs(vy))
    }
}
