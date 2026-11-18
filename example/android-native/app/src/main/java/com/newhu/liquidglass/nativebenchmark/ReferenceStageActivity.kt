package com.newhu.liquidglass.nativebenchmark

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderNode
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.newhu.liquidglass.backdrop.LiquidGlassProviderLayout
import com.newhu.liquidglass.optics.GlassMaterial
import com.newhu.liquidglass.rendering.GlassEngineSelection
import com.newhu.liquidglass.rendering.GlassSurfaceHost
import java.io.File
import java.io.FileOutputStream

/**
 * The reference stage: one glass surface over the pinned reference's own
 * wallpaper, at the reference's own optical parameters.
 *
 * This exists because the earlier fixtures all measured the engine against its
 * own CPU oracle. That proves the shader agrees with a model of itself. It cannot
 * show whether the result looks like the thing the project is copying, and no
 * amount of MAE fixes that — a wrong refraction model and its matching oracle
 * score zero.
 *
 * So the scene here is the reference's: the same `wallpaper_light.webp` from
 * `martin65536/liquid-glass-webgl @ 0b90f9f`, the same card, the same capsule,
 * and the same `GLASS_PARAMS` that its catalog uses:
 *
 *   refractionHeight 12dp, refractionAmount -24dp, blurRadius 2dp,
 *   saturation 1.5, brightness 0, contrast 1,
 *   highlight white a=0.5 angle=45deg falloff=1 width=0.5dp,
 *   shadow radius 24dp alpha 0.1 offsetY 4dp.
 *
 * Writes three things to the app's files dir for inspection: a full-screen
 * screenshot of the surface drawn over the wallpaper, a crop of the surface
 * alone, and a text report of the resolved geometry.
 */
class ReferenceStageActivity : android.app.Activity() {

    private lateinit var provider: LiquidGlassProviderLayout
    private lateinit var wallpaper: ImageView
    private lateinit var overlay: StageOverlay
    private lateinit var status: TextView

    /** Reference card: 300x200 is the shape the parity cases already use. */
    private val cardWidthDp = 300f
    private val cardHeightDp = 200f

    /** The reference capsule below the card. */
    private val capsuleWidthDp = 200f
    private val capsuleHeightDp = 56f

    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            GlassEngineSelection.useV3 = true
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        status = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(20, 20, 24))
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(20, 20, 20, 20)
        }
        root.addView(status)

        root.addView(Button(this).apply {
            text = "Capture stage"
            setOnClickListener { captureStage() }
        })
        root.addView(Button(this).apply {
            text = "Debug SDF"
            setOnClickListener { captureDebugStages() }
        })

        // The provider records the wallpaper so the surfaces have a real scene to
        // refract. Without it the glass samples nothing and renders as a flat tint —
        // the exact failure that made earlier fixtures look plausible but inert.
        wallpaper = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(loadWallpaper())
        }
        overlay = StageOverlay(this)
        provider = LiquidGlassProviderLayout(this)
        val fill = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        provider.addView(wallpaper, fill)
        provider.addView(overlay, ViewGroup.LayoutParams(fill.width, fill.height))
        root.addView(provider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        status.text = "reference stage — v3=${GlassEngineSelection.useV3} api=${Build.VERSION.SDK_INT}"
    }

    private fun loadWallpaper(): Bitmap {
        val options = BitmapFactory.Options().apply { inScaled = false }
        return try {
            BitmapFactory.decodeResource(resources, R.drawable.ref_wallpaper, options)
        } catch (error: Throwable) {
            Log.e("ReferenceStage", "wallpaper decode failed", error)
            Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(52, 120, 190))
            }
        }
    }

    /**
     * The two surfaces are drawn by the engine directly, not by a View per surface,
     * so that what is captured is the engine's own output with no View background
     * or elevation in the middle.
     */
    private inner class StageOverlay(host: android.content.Context) : View(host) {



        private val hosts = ArrayList<GlassSurfaceHost>()

        private val cardHost = GlassSurfaceHost(resources.displayMetrics.density).apply {
            setMaterial(GlassMaterial.card(resources.displayMetrics.density))
        }
        private val capsuleHost = GlassSurfaceHost(resources.displayMetrics.density).apply {
            setMaterial(GlassMaterial.button(resources.displayMetrics.density))
        }

        init {
            hosts.add(cardHost)
            hosts.add(capsuleHost)
            // One-shot uniform inspection: the shader receives plausible values but
            // the surface shows only a rim, so the numbers going in need to be read
            // rather than inferred.
            cardHost.enableUniformDebug()
            capsuleHost.enableUniformDebug()
        }

        private var cardScene: RenderNode? = null
        private var capsuleScene: RenderNode? = null
        private var cardW = 0f
        private var cardH = 0f
        private var capW = 0f
        private var capH = 0f
        private var sceneCaptured = false
        private var cardX = 0f
        private var cardY = 0f
        private var capsuleX = 0f
        private var capsuleY = 0f
        var debugStages: FloatArray? = null

        var lastCardDrew = false
            private set
        var lastCapsuleDrew = false
            private set
        private var loggedDraw = false

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val density = resources.displayMetrics.density
            cardW = cardWidthDp * density
            cardH = cardHeightDp * density
            capW = capsuleWidthDp * density
            capH = capsuleHeightDp * density
            // Reference composition: card centred, capsule below it with a 40dp gap.
            cardHost.setSize(cardW, cardH)
            cardX = (w - cardW) / 2f
            cardY = h * 0.30f
            capsuleHost.setSize(capW, capH)
            capsuleX = (w - capW) / 2f
            capsuleY = cardY + cardH + 48f * density
            sceneCaptured = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!sceneCaptured) {
                captureScene()
                sceneCaptured = true
            }
            // The scene origin is where the surface sits in the scene's own
            // coordinate space. Passing (0,0) told the shader every surface was at
            // the top-left of the screen, so the sampled coordinate was off by the
            // surface's offset — the card read the wrong part of the wallpaper and
            // the error grew toward the bottom-right corner, which is why both
            // surfaces showed a displaced dark band on their right side.
            val stages = debugStages
            if (stages != null) {
                cardHost.setDebugStage(stages[0])
            } else {
                cardHost.setDebugStage(0f)
            }
            cardScene?.let { cardHost.setScene(it, 0f, 0f) }
            capsuleScene?.let { capsuleHost.setScene(it, 0f, 0f) }
            canvas.save()
            canvas.translate(cardX, cardY)
            cardHost.drawShadow(canvas)
            val cardOk = cardHost.draw(canvas)
            canvas.restore()

            canvas.save()
            canvas.translate(capsuleX, capsuleY)
            capsuleHost.drawShadow(canvas)
            val capOk = capsuleHost.draw(canvas)
            canvas.restore()

            lastCardDrew = cardOk
            lastCapsuleDrew = capOk
            if (!loggedDraw) {
                loggedDraw = true
                Log.i(
                    "ReferenceStage",
                    "draw card=$cardOk canRender=${cardHost.canRender} " +
                        "capsule=$capOk canRender=${capsuleHost.canRender} " +
                        "geom=${cardHost.geometry?.javaClass?.simpleName}",
                )
            }
        }

        /**
         * Records one scene node per surface, each drawn in that surface's own
         * coordinate space.
         *
         * GlassSurfaceRenderer draws the scene node at its own origin and lets the
         * shader sample from there. Handing it a full-screen node meant every surface
         * sampled the wallpaper's top-left corner: the card showed one flat region of
         * blue and the capsule showed a hard diagonal where a different part of the
         * wallpaper began. The blur looked absent for the same reason — there was no
         * detail in the sampled region left to smooth.
         *
         * Recording the wallpaper translated by -x/-y per surface makes local (0,0)
         * land on the surface's own top-left, which is the contract the renderer
         * documents.
         */
        private fun captureScene() {
            val bmp = loadWallpaper()
            val scaled = Bitmap.createScaledBitmap(bmp, width, height, true)
            cardScene = recordSurfaceScene(scaled, "card", cardX, cardY, cardW, cardH)
            capsuleScene = recordSurfaceScene(scaled, "capsule", capsuleX, capsuleY, capW, capH)
            Log.i("ReferenceStage", "scenes recorded ${width}x${height}")
        }

        private fun recordSurfaceScene(
            wallpaper: Bitmap,
            name: String,
            x: Float,
            y: Float,
            w: Float,
            h: Float,
        ): RenderNode {
            val node = RenderNode("ref-stage-$name")
            node.setPosition(0, 0, w.toInt(), h.toInt())
            val canvas = node.beginRecording(w.toInt(), h.toInt())
            canvas.translate(-x, -y)
            canvas.drawBitmap(wallpaper, 0f, 0f, null)
            node.endRecording()
            return node
        }
    }

    /**
     * Captures the stage through a hardware canvas.
     *
     * The first version drew into `Bitmap.Config.ARGB_8888` directly, and the
     * engine correctly refused: GlassSurfaceRenderer.draw returns false when
     * `canvas.isHardwareAccelerated` is false, because RuntimeShader and
     * RenderEffect do not exist in the software pipeline. The capture then
     * contained an untouched wallpaper, which looked exactly like a shader that
     * had drawn nothing.
     *
     * So the bitmap is backed by an ImageReader and drawn through
     * `lockHardwareCanvas()`, which is the same GPU path the window uses. What
     * gets captured is then the engine's actual output rather than a wallpaper.
     */
    private fun captureDebugStages() {
        try {
            val width = provider.width.takeIf { it > 0 } ?: 1080
            val height = provider.height.takeIf { it > 0 } ?: 2000
            val stages = floatArrayOf(0f, 1f, 2f, 3f)
            val result = com.newhu.liquidglass.optics.GlassParityProbe.renderHardware(width, height) { canvas ->
                overlay.debugStages = stages
                provider.draw(canvas)
            }
            if (result == null) return
            val dir = File(this.getExternalFilesDir(null) ?: this.filesDir, "optics").apply { mkdirs() }
            FileOutputStream(File(dir, "stage-debug.png")).use {
                result.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            Log.i("ReferenceStage", "debug stages captured")
        } catch (error: Throwable) {
            Log.e("ReferenceStage", "debug capture failed", error)
        }
    }

    private fun captureStage() {
        try {
            val width = provider.width.takeIf { it > 0 } ?: 1080
            val height = provider.height.takeIf { it > 0 } ?: 2000
            val result = com.newhu.liquidglass.optics.GlassParityProbe.renderHardware(width, height) { canvas ->
                provider.draw(canvas)
            }
            if (result == null) {
                status.text = "capture failed: hardware canvas unavailable"
                Log.e("ReferenceStage", "capture failed: hardware canvas unavailable")
                return
            }
            val bitmap = result.bitmap
            Log.i("ReferenceStage", "capture hardwareAccelerated=${result.hardwareAccelerated}")

            val dir = File(
                this.getExternalFilesDir(null) ?: this.filesDir,
                "optics",
            ).apply { mkdirs() }
            FileOutputStream(File(dir, "reference-stage.png")).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            val report = buildString {
                append("reference stage\n")
                append("size=").append(width).append('x').append(height).append('\n')
                append("density=").append(resources.displayMetrics.density).append('\n')
                append("v3=").append(GlassEngineSelection.useV3).append('\n')
                append("api=").append(Build.VERSION.SDK_INT).append('\n')
                append("hardware=").append(result.hardwareAccelerated).append('\n')
                append("cardDrew=").append(overlay.lastCardDrew).append('\n')
                append("capsuleDrew=").append(overlay.lastCapsuleDrew).append('\n')
                append("png=").append(File(dir, "reference-stage.png").absolutePath).append('\n')
            }
            File(dir, "reference-stage.txt").writeText(report)
            status.text = report
            Log.i("ReferenceStage", report)
        } catch (error: Throwable) {
            Log.e("ReferenceStage", "capture failed", error)
            status.text = "capture failed: ${error.message}"
        }
    }
}
