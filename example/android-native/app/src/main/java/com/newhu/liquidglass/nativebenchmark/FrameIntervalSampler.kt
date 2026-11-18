package com.newhu.liquidglass.nativebenchmark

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
 * What is measured is the interval between successive animation frames while a
 * scroll is running. That is the property under test: whether the app can produce
 * a frame every 8.33 ms at 120Hz. A frame that takes 16 ms of work shows up here as
 * a doubled interval, which is what a user sees as a stutter.
 *
 * This deliberately does not claim to be a GPU timing. GPU cost is inferred from
 * the interval collapsing under load, and the optical work is characterised
 * separately by the parity probe.
 */
internal class FrameIntervalSampler {

    private val intervals = ArrayList<Long>(2048)
    private val work = ArrayList<Long>(2048)
    private var previousNanos = 0L
    private var startNanos = 0L
    @Volatile
    private var running = false

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (previousNanos != 0L) {
                intervals.add(frameTimeNanos - previousNanos)
                work.add(frameTimeNanos - lastFrameStart)
            }
            previousNanos = frameTimeNanos
            lastFrameStart = System.nanoTime()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private var lastFrameStart = 0L

    fun start() {
        intervals.clear()
        work.clear()
        previousNanos = 0L
        lastFrameStart = System.nanoTime()
        startNanos = lastFrameStart
        running = true
        Choreographer.getInstance().postFrameCallback(callback)
    }

    /** Stops sampling and returns a report, or null when too little was observed. */
    fun stop(): Sample? {
        running = false
        Choreographer.getInstance().removeFrameCallback(callback)
        if (intervals.size < 20) return null
        val sorted = intervals.sorted()
        // Drop the first interval: it is measured against the moment sampling was
        // requested rather than against a previous frame.
        val valid = sorted.drop(1)
        if (valid.size < 20) return null
        return Sample(
            frames = valid.size,
            p50 = valid.percentile(0.50),
            p95 = valid.percentile(0.95),
            p99 = valid.percentile(0.99),
            worst = valid.last(),
            // A 120Hz budget is 8.33ms. Counting missed vsyncs is what "jank" means.
            missed = valid.count { it > 8_333_333L },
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
