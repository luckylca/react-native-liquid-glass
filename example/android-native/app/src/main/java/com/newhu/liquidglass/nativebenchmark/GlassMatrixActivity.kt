package com.newhu.liquidglass.nativebenchmark

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.newhu.liquidglass.backdrop.LiquidGlassProviderLayout
import com.newhu.liquidglass.backdrop.LiquidGlassView
import com.newhu.liquidglass.rendering.GlassEngineSelection
import java.io.File

/**
 * Performance matrix: many glass surfaces over one scrolling scene, measured on
 * the real Android pipeline.
 *
 * The question this answers is not "how fast is the shader". It is whether a page
 * with more glass than the reference demo still produces a frame every 8.33 ms at
 * 120Hz, and whether the new engine is cheaper than the chain it replaces. Both
 * need the same APK, the same content, the same device and the same gesture.
 *
 * Every row records the device, the refresh rate, the frame count and how far the
 * page actually scrolled, because a row without those cannot be checked. Several
 * earlier versions of this harness produced tables that looked like results and
 * were not: reused surfaces that pinned every run to the first engine, a scene
 * with no backdrop provider so the glass had nothing to sample, and a frame
 * callback that stopped delivering after the first run.
 */
internal class GlassMatrixActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var scene: ScrollView
    private lateinit var provider: LiquidGlassProviderLayout
    private lateinit var status: TextView
    private val sampler = FrameIntervalSampler()
    private var glassViews = 0
    private var scrollAnimator: android.animation.ValueAnimator? = null
    private var scrollStart = 0
    private var scrollEnd = 0
    private var lastReject = "none"

    // 0 is the baseline: the same page, same scroll, no glass. Without it a
    // missed-vsync count cannot be attributed to the renderer rather than to the
    // scene, the ScrollView or the emulator-free but thermally limited device.
    private val counts = listOf(0, 1, 4, 8, 16, 32)
    private val repeats = 3

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        status = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.BLACK)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(24, 24, 24, 24)
        }
        column.addView(status)

        column.addView(Button(this).apply {
            text = "Run matrix"
            setOnClickListener { runMatrix() }
        })

        scene = ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(buildSceneContent())
        }
        // The surfaces must sample a real backdrop. An earlier version put the glass
        // over a scene with no provider at all, so the surfaces had nothing to sample
        // and the timings were of un-sampled glass — bimodal, and impossibly cheaper
        // at 32 surfaces than at one.
        provider = LiquidGlassProviderLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(scene)
        }
        column.addView(
            provider,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )

        root.addView(column)
        setContentView(root)

        status.text = buildString {
            append("device=").append(Build.MODEL).append(" api=").append(Build.VERSION.SDK_INT)
            append('\n').append("Press Run matrix: ")
            append(counts.joinToString("/")).append(" surfaces, ").append(repeats)
            append(" repeats, alternating engines.\n")
        }
    }

    /** Colourful, high-contrast content so every surface has something to refract. */
    private fun buildSceneContent(): android.view.View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 24, 38))
        }
        for (row in 0 until 40) {
            column.addView(TextView(this).apply {
                text = "Row $row — " + "scrollable content ".repeat(4)
                textSize = 16f
                setTextColor(if (row % 2 == 0) Color.WHITE else Color.rgb(120, 200, 255))
                setPadding(32, 28, 32, 28)
                setBackgroundColor(
                    when (row % 4) {
                        0 -> Color.rgb(28, 40, 64)
                        1 -> Color.rgb(64, 32, 48)
                        2 -> Color.rgb(24, 56, 48)
                        else -> Color.rgb(56, 52, 24)
                    },
                )
            })
        }
        return column
    }

    private fun runMatrix() {
        val tasks = mutableListOf<Pair<Int, Boolean>>()
        // Interleaved so thermal drift and background load hit both engines equally,
        // and repeated so no single run is reported as a result.
        for (count in counts) {
            for (engine in listOf(true, false)) {
                repeat(repeats) { tasks.add(count to engine) }
            }
        }
        val collected = LinkedHashMap<String, MutableList<String>>()
        var index = 0
        fun next() {
            if (index >= tasks.size) {
                finish(collected)
                return
            }
            val (count, engine) = tasks[index++]
            measureOnce(count, engine) { row ->
                if (row != null) collected.getOrPut("$count|$engine") { mutableListOf() }.add(row)
                next()
            }
        }
        next()
    }

    private fun measureOnce(count: Int, engine: Boolean, done: (String?) -> Unit) {
        GlassEngineSelection.useV3 = engine
        mountSurfaces(count)
        root.postDelayed({
            scene.scrollTo(0, 0)
            root.postDelayed({
                scrollStart = scene.scrollY
                sampler.start()
                scrollAnimator?.cancel()
                scrollAnimator = android.animation.ValueAnimator.ofInt(0, 2400).apply {
                    duration = 1400
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener { scene.scrollTo(0, it.animatedValue as Int) }
                    start()
                }
                root.postDelayed({
                    scrollEnd = scene.scrollY
                    val sample = sampler.stop()
                    val moved = scrollEnd - scrollStart
                    val hz = refreshHz()
                    when {
                        sample == null -> {
                            lastReject = "too few frames"
                            done(null)
                        }
                        moved < 400 -> {
                            lastReject = "scrolled=$moved frames=${sample.frames}"
                            done(null)
                        }
                        // A measurement at a different display rate is not comparable
                        // with the rest of the table, so it is dropped rather than
                        // silently averaged in.
                        hz < 100.0 -> {
                            lastReject = "hz=$hz frames=${sample.frames}"
                            done(null)
                        }
                        else -> done(sample.row() + "," + moved + "," + hz.toInt() + "," + glassViews)
                    }
                }, 1700)
            }, 60)
        }, 320)
    }

    /**
     * Rebuilds exactly [count] glass surfaces for the current engine.
     *
     * Rebuilt rather than reused, and that is a correctness requirement: a surface
     * reads the engine selection once at construction, so reusing views across an
     * A/B sweep leaves every surface on the engine it was created under and makes
     * both columns measure the same code.
     */
    private fun mountSurfaces(count: Int) {
        for (index in root.childCount - 1 downTo 0) {
            if (root.getChildAt(index) is LiquidGlassView) root.removeViewAt(index)
        }
        glassViews = 0

        val density = resources.displayMetrics.density
        val usableWidth = provider.width.toFloat().coerceAtLeast(1f)
        val usableHeight = provider.height.toFloat().coerceAtLeast(1f)
        if (usableWidth <= 1f || usableHeight <= 1f) {
            lastReject = "provider not laid out"
            return
        }
        val columns = 4
        val providerTop = provider.y
        for (index in 0 until count) {
            val column = index % columns
            val row = index / columns
            val positionX = 12f + column * (usableWidth - 24f) / columns
            // Offset by the provider's position so the surfaces land on the scene
            // rather than on the header above it.
            val positionY = providerTop + 60f + row * 92f * density
            if (positionY > providerTop + usableHeight - 80f * density) break
            val pill = LiquidGlassView(this).apply {
                provider = this@GlassMatrixActivity.provider
                layoutParams = FrameLayout.LayoutParams(
                    ((150 + (index % 4) * 40) * density / 2).toInt(),
                    ((44 + (index % 3) * 12) * density / 2).toInt(),
                )
                cornerRadiusDp = -1f
                blurRadiusDp = 2f
                refractionHeightDp = 12f
                refractionAmountDp = -24f
                saturation = 1.5f
                // Opt in so the touch path is live; the reference controls animate
                // on press and the engine is expected to own that animation.
                isGlassInteractive = true
                x = positionX
                y = positionY
            }
            root.addView(pill)
            glassViews++
        }
    }

    /**
     * Current display refresh rate in Hz.
     *
     * Recorded with every row because it decides whether two rows are comparable.
     * When the device cannot hold 120Hz it drops the panel to 90 or 60Hz; a 60Hz
     * frame that takes 9ms is a janky 60Hz frame, but it reads as 9ms either way. A
     * table of per-frame milliseconds without this column compares a struggling
     * 120Hz run against a relaxed 60Hz one.
     */
    private fun refreshHz(): Double = runCatching {
        if (Build.VERSION.SDK_INT >= 30) {
            display?.refreshRate?.toDouble() ?: 0.0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.refreshRate.toDouble()
        }
    }.getOrDefault(0.0)

    private fun finish(collected: Map<String, List<String>>) {
        val report = StringBuilder()
        report.append("Glass matrix\n")
        report.append("device=").append(Build.MODEL).append(" (").append(Build.DEVICE).append(")\n")
        report.append("api=").append(Build.VERSION.SDK_INT)
            .append(" release=").append(Build.VERSION.RELEASE).append('\n')
        report.append("abi=").append(Build.SUPPORTED_ABIS.firstOrNull() ?: "?").append('\n')
        report.append("repeats=").append(repeats).append(", median across repeats\n")
        report.append("metric=interval between Choreographer frames during a 2400px scroll\n\n")
        report.append(
            "count engine  p50ms   p95ms   p99ms   worstms missed  frames  scrolled hz      mounted\n",
        )
        for (count in counts) {
            for (engine in listOf(true, false)) {
                val rows = collected["$count|$engine"]
                report.append(count.toString().padEnd(6))
                report.append((if (engine) "v3" else "legacy").padEnd(8))
                if (rows.isNullOrEmpty()) {
                    report.append("unmeasured lastReject=$lastReject\n")
                    continue
                }
                val parsed = rows.map { it.split(',') }
                for (column in 0 until 9) {
                    val values = parsed.map { it.getOrElse(column) { "0" }.toDouble() }.sorted()
                    report.append(String.format("%-8.2f", values[values.size / 2]))
                }
                report.append('\n')
            }
        }
        val text = report.toString()
        status.text = text
        save(text, "glass-matrix.txt")
        Log.i(TAG, text)
    }

    private fun save(text: String, name: String) {
        runCatching {
            val directory = File(getExternalFilesDir(null) ?: filesDir, "optics").apply { mkdirs() }
            File(directory, name).writeText(text)
        }.onFailure { Log.w(TAG, "failed to save $name", it) }
    }

    override fun onDestroy() {
        scrollAnimator?.cancel()
        super.onDestroy()
    }

    companion object {
        const val TAG = "GlassMatrix"
    }
}
