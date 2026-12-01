package com.newhu.liquidglass.nativebenchmark

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RenderNode
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.widget.Button
import android.widget.FrameLayout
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
import kotlin.math.abs
import kotlin.math.ceil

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

    internal lateinit var provider: LiquidGlassProviderLayout
    private lateinit var wallpaper: ImageView
    internal lateinit var overlay: StageOverlay
    internal lateinit var status: TextView

    /** Reference card: 300x200 is the shape the parity cases already use. */
    private val cardWidthDp = 300f
    private val cardHeightDp = 200f

    /** The pinned parity fixture's standard capsule. */
    private val capsuleWidthDp = 252f
    private val capsuleHeightDp = 88f
    private val fixtureHeightDp = 240f
    private val fixtureBackground = Color.rgb(21, 32, 51)
    private val fixtureOnly by lazy { intent.getBooleanExtra("fixtureOnly", false) }
    private val requestedDebugStage by lazy { intent.getIntExtra("debugStage", 0).toFloat() }

    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            GlassEngineSelection.useV3 = true
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Fixed height: the status line's text changes length between variants, and
        // a wrap_content TextView resizes the whole stage below it. That shifted every
        // pixel of the frame, which made a variant comparison measure the layout
        // instead of the optics — every case looked 100% different including regions
        // no material can reach.
        status = TextView(this).apply {
            height = (56 * resources.displayMetrics.density).toInt()
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(20, 20, 24))
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(20, 20, 20, 20)
        }
        if (!fixtureOnly) root.addView(status)

        // Created before the buttons so their listeners can address it.
        wallpaper = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            setImageBitmap(loadWallpaper())
        }
        overlay = StageOverlay(this)
        overlay.debugStage = requestedDebugStage
        overlay.showCard = intent.getBooleanExtra("showCard", false)

        if (!fixtureOnly) {
            root.addView(Button(this).apply {
                text = "Capture stage"
                setOnClickListener { captureStage() }
            })
            root.addView(Button(this).apply {
                text = "Debug SDF"
                setOnClickListener { captureDebugStages() }
            })
            root.addView(Button(this).apply {
                text = "Term removal"
                setOnClickListener { captureTerms() }
            })
            root.addView(Button(this).apply {
                text = "Cycle variant"
                setOnClickListener {
                    val stage = this@ReferenceStageActivity
                    stage.variantIndex = (stage.variantIndex + 1) % stage.variantNames.size
                    val name = stage.variantNames[stage.variantIndex]
                    stage.overlay.materialOverride = stage.variantMaterial(name)
                    stage.overlay.invalidate()
                    stage.status.text = "variant: $name"
                    Log.i("ReferenceStage", "variant=$name")
                }
            })
        }

        // The provider records the wallpaper so the surfaces have a real scene to
        // refract. Without it the glass samples nothing and renders as a flat tint —
        // the exact failure that made earlier fixtures look plausible but inert.
        provider = LiquidGlassProviderLayout(this)
        val fill = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        provider.addView(View(this).apply { setBackgroundColor(fixtureBackground) }, fill)
        provider.addView(
            wallpaper,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (fixtureHeightDp * resources.displayMetrics.density).toInt(),
                Gravity.CENTER,
            ),
        )
        provider.addView(overlay, ViewGroup.LayoutParams(fill.width, fill.height))
        root.addView(provider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        status.text = "reference stage — v3=${GlassEngineSelection.useV3} api=${Build.VERSION.SDK_INT}"
    }

    private fun loadWallpaper(): Bitmap {
        val options = BitmapFactory.Options().apply { inScaled = false }
        return try {
            assets.open("liquid-glass-reference-fixture.png").use {
                BitmapFactory.decodeStream(it, null, options) ?: error("fixture decode returned null")
            }
        } catch (error: Throwable) {
            Log.e("ReferenceStage", "reference fixture decode failed", error)
            Bitmap.createBitmap(1440, 840, Bitmap.Config.ARGB_8888).apply {
                eraseColor(fixtureBackground)
            }
        }
    }

    /**
     * The two surfaces are drawn by the engine directly, not by a View per surface,
     * so that what is captured is the engine's own output with no View background
     * or elevation in the middle.
     */
    internal inner class StageOverlay(host: android.content.Context) : View(host) {



        private val hosts = ArrayList<GlassSurfaceHost>()

        private val density = resources.displayMetrics.density
        private val cardMaterial = GlassMaterial.card(density)
        private val capsuleMaterial = GlassMaterial.button(density)
        private val cardHost = GlassSurfaceHost(density).apply { setMaterial(cardMaterial) }
        private val capsuleHost = GlassSurfaceHost(density).apply { setMaterial(capsuleMaterial) }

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
        private var cardSceneOriginX = 0f
        private var cardSceneOriginY = 0f
        private var capsuleSceneOriginX = 0f
        private var capsuleSceneOriginY = 0f
        private var sourceBitmap: Bitmap? = null
        var debugStages: FloatArray? = null
        var debugStage: Float = requestedDebugStage
        var showCard: Boolean = false

        var materialOverride: GlassMaterial? = null
            set(value) {
                field = value
                if (value != null) {
                    cardHost.setMaterial(value)
                    capsuleHost.setMaterial(value)
                }
            }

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
            // The parity scene is the single pinned 252x88dp capsule centered in
            // the same 240dp fixture image as the React Native consumer.
            cardHost.setSize(cardW, cardH)
            cardX = (w - cardW) / 2f
            cardY = h * 0.30f
            capsuleHost.setSize(capW, capH)
            capsuleX = (w - capW) / 2f
            val fixtureHeight = fixtureHeightDp * density
            capsuleY = (h - fixtureHeight) * 0.5f + (fixtureHeight - capH) * 0.5f
            sceneCaptured = false
        }

        /**
         * Draws both surfaces straight onto [canvas], bypassing the View display list.
         *
         * `ViewGroup.draw()` replays each child's recorded display list rather than
         * calling `onDraw` again. Capturing through it therefore returns whatever the
         * screen happened to record last, no matter what the material or the uniforms
         * are at capture time: six different materials produced six byte-identical
         * PNGs because all six replayed one list. Calling the hosts directly is what
         * makes a capture reflect the state being tested.
         */
        /** The wallpaper center-cropped exactly as the ImageView displays it. */
        fun wallpaperCenterCrop(width: Int, height: Int): Bitmap {
            val source = loadWallpaper()
            val srcW = source.width.toFloat()
            val srcH = source.height.toFloat()
            val scale = maxOf(width / srcW, height / srcH)
            val scaledW = (srcW * scale).toInt().coerceAtLeast(width)
            val scaledH = (srcH * scale).toInt().coerceAtLeast(height)
            val scaled = Bitmap.createScaledBitmap(source, scaledW, scaledH, true)
            val x = ((scaledW - width) / 2).coerceAtLeast(0)
            val y = ((scaledH - height) / 2).coerceAtLeast(0)
            return Bitmap.createBitmap(scaled, x, y, width, height)
        }

        fun drawEnginesTo(canvas: Canvas) {
            cardScene?.let { cardHost.setScene(it, cardSceneOriginX, cardSceneOriginY) }
            capsuleScene?.let { capsuleHost.setScene(it, capsuleSceneOriginX, capsuleSceneOriginY) }

            if (showCard) {
                canvas.save()
                canvas.translate(cardX, cardY)
                cardHost.drawShadow(canvas)
                lastCardDrew = cardHost.draw(canvas)
                canvas.restore()
            } else lastCardDrew = false

            capsuleHost.setDebugStage(debugStage)
            canvas.save()
            canvas.translate(capsuleX, capsuleY)
            capsuleHost.drawShadow(canvas)
            lastCapsuleDrew = capsuleHost.draw(canvas)
            canvas.restore()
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
            if (stages != null) cardHost.setDebugStage(stages[0])
            capsuleHost.setDebugStage(debugStage)
            cardScene?.let { cardHost.setScene(it, cardSceneOriginX, cardSceneOriginY) }
            capsuleScene?.let { capsuleHost.setScene(it, capsuleSceneOriginX, capsuleSceneOriginY) }
            val cardOk = if (showCard) {
                canvas.save()
                canvas.translate(cardX, cardY)
                cardHost.drawShadow(canvas)
                val drew = cardHost.draw(canvas)
                canvas.restore()
                drew
            } else false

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
            sourceBitmap?.recycle()
            sourceBitmap = fixtureScene(width, height)
            cardSceneOriginX = captureMargin(cardMaterial)
            cardSceneOriginY = cardSceneOriginX
            capsuleSceneOriginX = captureMargin(capsuleMaterial)
            capsuleSceneOriginY = capsuleSceneOriginX
            cardScene = recordSurfaceScene(
                sourceBitmap!!, "card", cardX, cardY, cardW, cardH,
                cardSceneOriginX, cardSceneOriginY,
            )
            capsuleScene = recordSurfaceScene(
                sourceBitmap!!, "capsule", capsuleX, capsuleY, capW, capH,
                capsuleSceneOriginX, capsuleSceneOriginY,
            )
            Log.i("ReferenceStage", "scenes recorded ${width}x${height}")
        }

        /** Match the renderer's optical crop so blur/refraction sample real scene pixels. */
        private fun captureMargin(material: com.newhu.liquidglass.optics.GlassMaterial): Float =
            ceil(
                material.blurRadiusPx * 3f +
                    abs(material.refractionAmountPx) +
                    material.highlightWidthPx + 2f,
            )

        fun fixtureScene(width: Int, height: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val sceneCanvas = Canvas(bitmap)
            sceneCanvas.drawColor(fixtureBackground)
            val density = resources.displayMetrics.density
            val bannerHeight = (fixtureHeightDp * density).toInt().coerceAtLeast(1)
            val fixture = loadWallpaper()
            val destination = Rect(0, (height - bannerHeight) / 2, width, (height + bannerHeight) / 2)
            sceneCanvas.drawBitmap(
                fixture,
                null,
                destination,
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
            )
            fixture.recycle()
            return bitmap
        }

        private fun recordSurfaceScene(
            wallpaper: Bitmap,
            name: String,
            x: Float,
            y: Float,
            w: Float,
            h: Float,
            originX: Float,
            originY: Float,
        ): RenderNode {
            val node = RenderNode("ref-stage-$name")
            val nodeWidth = (w + originX * 2f).toInt()
            val nodeHeight = (h + originY * 2f).toInt()
            node.setPosition(0, 0, nodeWidth, nodeHeight)
            val canvas = node.beginRecording(nodeWidth, nodeHeight)
            canvas.translate(originX - x, originY - y)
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

    /**
     * One hardware frame of the stage: the wallpaper, then both engines drawn
     * directly. The wallpaper is painted from the same center-cropped bitmap the
     * ImageView shows, so the captured backdrop matches the screen exactly.
     */
    private fun captureFrame(): com.newhu.liquidglass.optics.GlassParityProbe.Result? {
        val width = provider.width.takeIf { it > 0 } ?: 1080
        val height = provider.height.takeIf { it > 0 } ?: 2000
        val wallpaperBitmap = overlay.fixtureScene(width, height)
        return com.newhu.liquidglass.optics.GlassParityProbe.renderHardware(width, height) { canvas ->
            canvas.drawBitmap(wallpaperBitmap, 0f, 0f, null)
            overlay.drawEnginesTo(canvas)
        }
    }

    private fun captureDebugStages() {
        try {
            val width = provider.width.takeIf { it > 0 } ?: 1080
            val height = provider.height.takeIf { it > 0 } ?: 2000
            val stages = floatArrayOf(0f, 1f, 2f, 3f)
            overlay.debugStages = stages
            val result = captureFrame()
            overlay.debugStages = null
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

    /**
     * Proves each optical term reaches the framebuffer.
     *
     * A surface that renders *something* does not prove the engine implemented
     * refraction, blur, saturation, highlight or shadow: a flat tint over a blurred
     * backdrop looks plausible in a screenshot. So each term is switched off in turn
     * and the frames are differenced. A term whose removal changes no pixel is not
     * implemented, however many uniforms it is bound to.
     */
    internal val variantNames = listOf(
        "all",
        "no_refraction",
        "no_blur",
        "no_saturation",
        "no_highlight",
        "no_shadow",
    )

    internal var variantIndex = 0

    /**
     * Card material with one optical term removed.
     *
     * Measured by screencap rather than by re-rendering: a second offscreen pass
     * through a locked hardware canvas does not reproduce what the window shows
     * (the effect chain resolves differently there), so it cannot answer "is this
     * term visible". Toggling the material on screen and capturing the device is
     * the same evidence the acceptance requires.
     */
    internal fun variantMaterial(name: String): GlassMaterial {
        val d = resources.displayMetrics.density
        val base = GlassMaterial.card(d)
        fun variant(
            blur: Float = base.blurRadiusPx,
            refractionHeight: Float = base.refractionHeightPx,
            refractionAmount: Float = base.refractionAmountPx,
            saturation: Float = base.saturation,
            highlightAlpha: Float = base.highlightAlpha,
            shadow: com.newhu.liquidglass.optics.GlassShadow = base.shadow,
        ) = GlassMaterial(
            cornerRadiusDp = base.cornerRadiusDp,
            blurRadiusPx = blur,
            refractionHeightPx = refractionHeight,
            refractionAmountPx = refractionAmount,
            depthEffect = base.depthEffect,
            chromaticAberration = base.chromaticAberration,
            saturation = saturation,
            highlightStyle = base.highlightStyle,
            highlightWidthPx = base.highlightWidthPx,
            highlightAlpha = highlightAlpha,
            shadow = shadow,
            interaction = base.interaction,
        )
        return when (name) {
            "no_refraction" -> variant(refractionHeight = 0f, refractionAmount = 0f)
            "no_blur" -> variant(blur = 0f)
            "no_saturation" -> variant(saturation = 1f)
            "no_highlight" -> variant(highlightAlpha = 0f)
            "no_shadow" -> variant(shadow = com.newhu.liquidglass.optics.GlassShadow.NONE)
            else -> base
        }
    }

    private fun captureTerms() {
        try {
            val d = resources.displayMetrics.density
            val base = GlassMaterial.card(d)
            fun variant(
                blur: Float = base.blurRadiusPx,
                refractionHeight: Float = base.refractionHeightPx,
                refractionAmount: Float = base.refractionAmountPx,
                saturation: Float = base.saturation,
                highlightAlpha: Float = base.highlightAlpha,
                shadow: com.newhu.liquidglass.optics.GlassShadow = base.shadow,
            ) = GlassMaterial(
                cornerRadiusDp = base.cornerRadiusDp,
                blurRadiusPx = blur,
                refractionHeightPx = refractionHeight,
                refractionAmountPx = refractionAmount,
                depthEffect = base.depthEffect,
                chromaticAberration = base.chromaticAberration,
                saturation = saturation,
                highlightStyle = base.highlightStyle,
                highlightWidthPx = base.highlightWidthPx,
                highlightAlpha = highlightAlpha,
                shadow = shadow,
                interaction = base.interaction,
            )

            val cases = linkedMapOf(
                "all" to base,
                "no_refraction" to variant(refractionHeight = 0f, refractionAmount = 0f),
                "no_blur" to variant(blur = 0f),
                "no_saturation" to variant(saturation = 1f),
                "no_highlight" to variant(highlightAlpha = 0f),
                "no_shadow" to variant(shadow = com.newhu.liquidglass.optics.GlassShadow.NONE),
            )
            val dir = File(this.getExternalFilesDir(null) ?: this.filesDir, "optics").apply { mkdirs() }
            val sb = StringBuilder("term removal, mean abs delta over 0..255\n")
            var reference: IntArray? = null
            for ((name, material) in cases) {
                overlay.materialOverride = material
                Log.i("ReferenceStage", "set material for $name refrH=${material.refractionHeightPx} blur=${material.blurRadiusPx}")
                val result = captureFrame() ?: continue
                val w = result.bitmap.width
                val h = result.bitmap.height
                val pixels = IntArray(w * h)
                result.bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                Log.i(
                    "ReferenceStage",
                    "term=$name size=${w}x$h centre=${Integer.toHexString(pixels[(h / 2) * w + w / 2])} " +
                        "overlayDrew=${overlay.lastCardDrew}",
                )
                FileOutputStream(File(dir, "term-$name.png")).use {
                    result.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                if (reference == null) {
                    reference = pixels
                    sb.append(name).append(": reference\n")
                } else {
                    var sum = 0L
                    var changed = 0
                    for (i in pixels.indices) {
                        val a = pixels[i]
                        val b = reference[i]
                        val dr = Math.abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF))
                        val dg = Math.abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF))
                        val db = Math.abs((a and 0xFF) - (b and 0xFF))
                        val delta = (dr + dg + db) / 3
                        sum += delta
                        if (delta > 2) changed++
                    }
                    sb.append(name)
                        .append(": mean=").append("%.3f".format(sum.toDouble() / pixels.size))
                        .append(" changedPx=").append(changed)
                        .append('\n')
                }
            }
            overlay.materialOverride = null
            File(dir, "term-removal.txt").writeText(sb.toString())
            status.text = sb.toString()
            Log.i("ReferenceStage", sb.toString())
        } catch (error: Throwable) {
            Log.e("ReferenceStage", "terms failed", error)
        }
    }

    private fun captureStage() {
        try {
            val result = captureFrame()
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
                append("size=").append(bitmap.width).append('x').append(bitmap.height).append('\n')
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
