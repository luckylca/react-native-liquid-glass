package io.github.luckylca.liquidglass.nativebenchmark

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import io.github.luckylca.liquidglass.backdrop.LiquidGlassView
import io.github.luckylca.liquidglass.core.GlassColor
import io.github.luckylca.liquidglass.core.GlassEngine
import io.github.luckylca.liquidglass.core.GlassHighlightStyle
import io.github.luckylca.liquidglass.core.GlassMaterial
import io.github.luckylca.liquidglass.core.GlassOpticsModel

/**
 * Six-shape optical fixture, standalone: no React Native, no Expo, no LiquidGlass.
 *
 * It is deliberately the native twin of `app/dev/glass-reference-parity.tsx`:
 * same background bitmap, same dp geometry per preset, same material values.
 * Without that, a native benchmark and an app capture describe two different
 * renderers and cannot be compared (see docs/engineering/liquid-glass-next/
 * architecture.md §7).
 *
 * Launch:
 *   adb shell am start -n io.github.luckylca.liquidglass.nativebenchmark/.ShapeMatrixActivity \
 *       --es preset capsule
 *
 * Tapping cycles the presets; `--es preset all` lays all six out at once for a
 * single screenshot.
 */
internal class ShapeMatrixActivity : Activity() {
    private var engine: GlassEngine? = null
    private var backdrop: Bitmap? = null
    private var index = 0
    private val presetNames = arrayOf("small", "long", "circle", "rect", "dialog", "wide")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        window.statusBarColor = Color.rgb(21, 32, 51)
        window.navigationBarColor = Color.rgb(21, 32, 51)

        backdrop = resources.assets.open(FIXTURE_ASSET).use { BitmapFactory.decodeStream(it) }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(21, 32, 51)) }
        engine = GlassEngine(root)

        val bandHeightPx = dp(FIXTURE_HEIGHT_DP)
        // FixtureBackdropView draws the bitmap in a 240dp band centred inside
        // its full-screen source view. The original single-shape placement only
        // centred the consumer within that band, but omitted the band's screen
        // origin, so it sampled the dark root background above the actual image.
        // Keep the source and consumer in the same window coordinates.
        val bandTopPx = (resources.displayMetrics.heightPixels - bandHeightPx) / 2
        val sourceContent = FrameLayout(this).apply {
            addView(FixtureBackdropView(this@ShapeMatrixActivity, backdrop), FrameLayout.LayoutParams(-1, -1))
        }
        val source = engine!!.createBackdropSource(sourceContent)

        val requested = intent.getStringExtra("preset") ?: "capsule"
        val displacementDebug = intent.getBooleanExtra("displacement", false)
        val debugStage = intent.getIntExtra("debugStage", 0).toFloat()
        val presets = if (requested == "all") presetNames else arrayOf(if (requested in presetNames) requested else "capsule")

        presets.forEachIndexed { slot, name ->
            val shape = SHAPES.getValue(if (name == "capsule") "small" else name)
            val params = FrameLayout.LayoutParams(dp(shape.widthDp), dp(shape.heightDp), Gravity.CENTER_HORIZONTAL)
            params.topMargin = if (requested == "all") {
                bandTopPx + dp(FIXTURE_HEIGHT_DP / 2) - dp(shape.heightDp) / 2 + dp(slot * STACK_STEP_DP)
            } else {
                bandTopPx + (bandHeightPx - dp(shape.heightDp)) / 2
            }
            val glass = engine!!.createBackdropSurface(
                source,
                io.github.luckylca.liquidglass.core.GlassSurfaceState(
                    material = materialFor(shape.radiusDp),
                    displacementOnlyDebug = displacementDebug,
                ),
                params,
            )
            if (debugStage > 0f) glass.controller.engineHostForInstrumentation().setDebugStage(debugStage)
            glass.contentDescription = "shape-$name"
            Log.i(TAG, "[GLASS_SHAPE] preset=$name size=${shape.widthDp}x${shape.heightDp}dp radius=${shape.radiusDp}dp")
        }

        val label = android.widget.TextView(this).apply {
            text = if (requested == "all") "all shapes" else requested
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        root.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))

        root.setOnClickListener {
            index = (index + 1) % presetNames.size
            recreate()
        }
        setContentView(root)
        Log.i(TAG, "[GLASS_SHAPE] fixture=${backdrop?.width}x${backdrop?.height} density=${resources.displayMetrics.density} preset=$requested")
    }

    override fun onDestroy() {
        engine?.release()
        engine = null
        backdrop = null
        super.onDestroy()
    }

    private fun materialFor(radiusDp: Int): GlassMaterial = GlassMaterial(
        opticsModel = GlassOpticsModel.REFERENCE_PARITY,
        cornerRadius = radiusDp.toFloat(),
        blurRadiusDp = 2f,
        refractionHeight = 12f,
        refractionAmount = -24f,
        saturation = 1.5f,
        chromaticAberration = 0f,
        highlightStyle = GlassHighlightStyle.DEFAULT,
        highlightStrength = 0.5f,
        highlightWidth = 0.5f,
        lightAngleDegrees = 45f,
        highlightFalloff = 1f,
        highlightColor = Color.WHITE,
        brightness = 0f,
        contrast = 1f,
        tintAlpha = 0f,
        tint = GlassColor(0f, 0f, 0f, 0f),
        surfaceColor = Color.TRANSPARENT,
        innerShadowStrength = 0f,
        outerShadowAlpha = 0.1f,
        outerShadowRadiusDp = 24f,
        outerShadowOffsetYDp = 4f,
        noiseStrength = 0f,
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class Shape(val widthDp: Int, val heightDp: Int, val radiusDp: Int)

    private companion object {
        const val TAG = "LiquidGlassNative"
        const val FIXTURE_ASSET = "liquid-glass-reference-fixture.png"
        // The React Native fixture renders the bitmap into a 240 dp band.
        const val FIXTURE_HEIGHT_DP = 240
        const val STACK_STEP_DP = 170
        // Same dp geometry as PRESETS in app/dev/glass-reference-parity.tsx.
        val SHAPES = mapOf(
            "small" to Shape(112, 52, 26),
            "long" to Shape(360, 72, 36),
            "circle" to Shape(80, 80, 40),
            "rect" to Shape(180, 120, 24),
            "dialog" to Shape(340, 180, 28),
            "wide" to Shape(252, 88, 44),
        )
    }
}

/**
 * Draws the shared 1440x840 reference bitmap stretched into the same 240 dp band
 * the React Native fixture uses (`resizeMode="stretch"`), centred.
 */
private class FixtureBackdropView(context: Context, private val bitmap: Bitmap?) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dest = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val band = 240f * resources.displayMetrics.density
        val top = (height - band) / 2f
        bitmap?.let {
            dest.set(0f, top, width.toFloat(), top + band)
            canvas.drawBitmap(it, null, dest, paint)
        }
    }
}
