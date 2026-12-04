package io.github.luckylca.liquidglass.nativebenchmark

import android.view.Choreographer

/**
 * Frame intervals measured from the Choreographer.
 *
 * `Window.OnFrameMetricsAvailableListener` was tried first because it gives the
 * platform's own view of a frame, including `DEADLINE` and `GPU_DURATION`. It
 * delivers reliably for one run and then stops entirely — the callback count froze
 * at 517 in this harness and never advanced again, so every run after the first
 * reported zero frames. Re-registering per run, registering once and gating with a
 * flag, and moving the handler to a dedicated thread all produced the same result,
 * so rather than keep fighting it this samples the clock directly.
 *
 * Measures callback cadence while the scroll animator is running. Callbacks do
 * not prove Activity-layer presentation or visible displacement. Pair these
 * diagnostics with Perfetto FrameTimeline and the recorded offset window before
 * making a performance claim; they are not GPU timings or display FPS.
 */
internal class FrameIntervalSampler {

    private val intervals = ArrayList<Long>(2048)
    private var previousNanos = 0L
    private var startNanos = 0L
    @Volatile
    private var running = false

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (previousNanos != 0L) {
                intervals.add(frameTimeNanos - previousNanos)
            }
            previousNanos = frameTimeNanos
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun start() {
        // Repeated starts must not install the same callback twice.
        Choreographer.getInstance().removeFrameCallback(callback)
        intervals.clear()
        previousNanos = 0L
        startNanos = System.nanoTime()
        running = true
        Choreographer.getInstance().postFrameCallback(callback)
    }

    /** Stops sampling and returns a report, or null when too little was observed. */
    fun stop(refreshHz: Double): Sample? {
        running = false
        Choreographer.getInstance().removeFrameCallback(callback)
        if (intervals.size < 20) return null
        val sorted = intervals.sorted()
        // Every stored interval already has two callback timestamps. Dropping
        // after sorting used to remove the fastest interval, not the first one.
        val valid = sorted
        return Sample(
            frames = valid.size,
            p50 = valid.percentile(0.50),
            p95 = valid.percentile(0.95),
            p99 = valid.percentile(0.99),
            worst = valid.last(),
            // Allow timestamp rounding around one VSync. 8_333_334ns is still
            // a normal 120Hz interval; callback gaps are not deadline misses.
            missed = valid.count { it > (1_000_000_000.0 / refreshHz * 1.5).toLong() },
            durationNanos = System.nanoTime() - startNanos,
        )
    }

    data class Sample(
        val frames: Int,
        val p50: Long,
        val p95: Long,
        val p99: Long,
        val worst: Long,
        val missed: Int,
        val durationNanos: Long,
    ) {
        fun row(): String = String.format(
            "%.2f,%.2f,%.2f,%.2f,%d,%d",
            p50 / 1_000_000.0,
            p95 / 1_000_000.0,
            p99 / 1_000_000.0,
            worst / 1_000_000.0,
            missed,
            frames,
        )
    }
}

private fun List<Long>.percentile(fraction: Double): Long {
    if (isEmpty()) return 0L
    val index = Math.ceil(fraction * size).toInt() - 1
    return this[index.coerceIn(0, lastIndex)]
}
