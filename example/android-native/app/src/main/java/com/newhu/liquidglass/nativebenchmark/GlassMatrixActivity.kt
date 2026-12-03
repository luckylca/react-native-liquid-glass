package com.newhu.liquidglass.nativebenchmark

import android.app.Activity
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.Trace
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
import com.newhu.liquidglass.core.GlassOpticsModel
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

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
    private var counts = listOf(0, 1, 4, 8, 16, 32)
    private var repeats = 3
    private var engines = listOf(true, false)
    private var opticsModel = GlassOpticsModel.REFERENCE_PARITY
    private val rawRuns = JSONArray()
    private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("counts")?.split(',')?.mapNotNull { it.toIntOrNull() }
            ?.filter { it in 0..32 }?.distinct()?.takeIf { it.isNotEmpty() }?.let { counts = it }
        repeats = intent.getIntExtra("repeats", 3).coerceIn(3, 10)
        engines = when (intent.getStringExtra("engine")) {
            "v3" -> listOf(true)
            "legacy" -> listOf(false)
            else -> listOf(true, false)
        }
        opticsModel = when (intent.getStringExtra("optics")) {
            "heightField" -> GlassOpticsModel.HEIGHT_FIELD
            else -> GlassOpticsModel.REFERENCE_PARITY
        }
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
        if (intent.getBooleanExtra("autorun", false)) root.postDelayed({ runMatrix() }, 1500)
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
        if (running) return
        running = true
        while (rawRuns.length() > 0) rawRuns.remove(0)
        val tasks = mutableListOf<Pair<Int, Boolean>>()
        // Interleaved so thermal drift and background load hit both engines equally,
        // and repeated so no single run is reported as a result.
        for (count in counts) {
            repeat(repeats) {
                for (engine in engines) tasks.add(count to engine)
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
                val startNs = SystemClock.elapsedRealtimeNanos()
                val runIndex = rawRuns.length()
                val traceName = "GlassMatrix.count=$count.engine=${if (engine) "v3" else "legacy"}.run=$runIndex"
                if (Build.VERSION.SDK_INT >= 29) Trace.beginAsyncSection(traceName, runIndex)
                scrollAnimator = android.animation.ValueAnimator.ofInt(0, 2400).apply {
                    duration = 1400
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener {
                        scene.scrollTo(0, it.animatedValue as Int)
                        if (Build.VERSION.SDK_INT >= 29) Trace.setCounter("GlassMatrix.scrollY", scene.scrollY.toLong())
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        private var cancelled = false
                        override fun onAnimationCancel(animation: Animator) { cancelled = true }
                        override fun onAnimationEnd(animation: Animator) {
                            if (Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection(traceName, runIndex)
                            scrollEnd = scene.scrollY
                            val moved = scrollEnd - scrollStart
                            val hz = refreshHz()
                            val sample = sampler.stop(hz.coerceAtLeast(1.0))
                            val rejection = when {
                                cancelled -> "cancelled"
                                sample == null -> "too few callbacks"
                                moved < 400 -> "scrolled=$moved"
                                hz < 119.0 -> "hz=$hz"
                                glassViews != count -> "requested=$count mounted=$glassViews"
                                else -> null
                            }
                            rawRuns.put(JSONObject().apply {
                                put("count", count)
                                put("mounted", glassViews)
                                put("engine", if (engine) "v3" else "legacy")
                                put("optics", opticsModel.name)
                                put("start_boot_ns", startNs)
                                put("end_boot_ns", SystemClock.elapsedRealtimeNanos())
                                put("scroll_start", scrollStart)
                                put("scroll_end", scrollEnd)
                                put("refresh_hz", hz)
                                put("valid", rejection == null)
                                put("rejection", rejection ?: JSONObject.NULL)
                                put("callback_cadence", sample?.row() ?: JSONObject.NULL)
                            })
                            save(rawRuns.toString(2), "glass-matrix-runs.json")
                            if (rejection != null) lastReject = rejection
                            if (!cancelled) root.postDelayed({
                                done(if (rejection == null) sample!!.row() + "," + moved + "," + hz.toInt() + "," + glassViews else null)
                            }, 100)
                        }
                    })
                    start()
                }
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
                controller.opticsModel = this@GlassMatrixActivity.opticsModel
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
                chromaticAberration = 1f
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
        report.append("metric=Choreographer callback intervals during active scroll; not presented FPS\n\n")
        report.append(
            "count engine  p50ms   p95ms   p99ms   worstms gaps    callbacks scrolled hz     mounted\n",
        )
        for (count in counts) {
            for (engine in engines) {
                val rows = collected["$count|$engine"]
                report.append(count.toString().padEnd(6))
                report.append((if (engine) "v3" else "legacy").padEnd(8))
                if (rows == null || rows.size != repeats) {
                    report.append("invalid valid_repeats=${rows?.size ?: 0}/$repeats lastReject=$lastReject\n")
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
        running = false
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
