package com.newhu.liquidglass.nativebenchmark

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.newhu.liquidglass.backdrop.LiquidGlassProviderLayout
import com.newhu.liquidglass.backdrop.LiquidGlassView
import com.newhu.liquidglass.motion.GlassInteractionKind
import com.newhu.liquidglass.rendering.GlassEngineSelection
import com.newhu.liquidglass.rendering.GlassSurfaceHost
import java.io.File

/**
 * Proves the touch path reaches the motion engine and produces motion.
 *
 * The engine's springs are unit-tested, and the shader's optics are measured
 * against the reference, but neither says whether a finger on the glass actually
 * starts an animation. That link is the easiest one to leave unconnected — it was
 * unconnected when this was written, which is why it exists.
 *
 * This is deliberately not a screenshot comparison. A screenshot of a pressed
 * surface proves a pixel changed; it does not prove the change came from the
 * engine, and it cannot distinguish a pressed spring from a scrolled page. Instead
 * this drives the same MotionEvents a real touch produces into the same View, and
 * reads the engine's own state before, during and after.
 */
internal class TouchMotionActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var provider: LiquidGlassProviderLayout
    private lateinit var glass: LiquidGlassView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GlassEngineSelection.useV3 = true

        val root = FrameLayout(this)
        status = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.BLACK)
            setPadding(24, 24, 24, 24)
        }
        root.addView(status)

        val scene = TextView(this).apply {
            text = "backdrop content ".repeat(200)
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(20, 40, 70))
        }
        provider = LiquidGlassProviderLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(
                scene,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        root.addView(
            provider,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        glass = LiquidGlassView(this).apply {
            provider = this@TouchMotionActivity.provider
            layoutParams = FrameLayout.LayoutParams(600, 200)
            cornerRadiusDp = -1f
            blurRadiusDp = 2f
            refractionHeightDp = 12f
            refractionAmountDp = -24f
            // Opt in: interactivity is off by default, and an inert surface would
            // make this measurement pass by never moving.
            isGlassInteractive = true
            x = 300f
            y = 900f
        }
        root.addView(glass)

        setContentView(root)

        // Run after layout so the host has a size to spring against.
        glass.postDelayed({ measure() }, 1200)
    }

    private fun measure() {
        val host: GlassSurfaceHost = glass.controller.engineHostForInstrumentation()
        if (host == null) {
            report("engine host unavailable — v3 not active\n")
            return
        }
        val motion = host.motion
        val kind = if (motion.isAnimating) "animating" else "settled"
        val startPress = motion.state.pressProgress

        // The same events a finger produces, dispatched through the view so the
        // whole path is exercised: dispatchTouchEvent → controller → driver.
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 300f, 100f, 0)
        glass.dispatchTouchEvent(down)
        down.recycle()

        // Sample after a few frames of the press spring.
        glass.postDelayed({
            val pressedProgress = motion.state.pressProgress
            val pressedTransform = motion.transform.scaleX

            val up = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, 300f, 100f, 0)
            glass.dispatchTouchEvent(up)
            up.recycle()

            glass.postDelayed({
                val releasedProgress = motion.state.pressProgress
                val output = buildString {
                    append("touch → motion engine\n")
                    append("engine=").append(if (motion.isAnimating) "v3 (advancing)" else "v3 (idle)")
                    append(" kind=").append(kind).append('\n')
                    append("press start=").append(fmt(startPress)).append('\n')
                    append("press during=").append(fmt(pressedProgress))
                    append(" scaleX=").append(fmt(pressedTransform)).append('\n')
                    append("press after release=").append(fmt(releasedProgress)).append('\n')
                    val pressed = pressedProgress > startPress + 0.05f
                    val released = releasedProgress < pressedProgress - 0.01f
                    append("PRESSED=").append(if (pressed) "yes" else "NO")
                    append(" RELEASED=").append(if (released) "yes" else "NO")
                    append(" verdict=").append(if (pressed && released) "PASS" else "FAIL")
                    append('\n')
                }
                report(output)
            }, 700)
        }, 400)
    }

    private fun report(text: String) {
        status.text = text
        Log.i(TAG, text)
        runCatching {
            val directory = File(getExternalFilesDir(null) ?: filesDir, "optics").apply { mkdirs() }
            File(directory, "touch-motion.txt").writeText(text)
        }
    }

    private fun fmt(value: Float): String = String.format("%.4f", value)

    companion object {
        const val TAG = "TouchMotion"
    }
}
