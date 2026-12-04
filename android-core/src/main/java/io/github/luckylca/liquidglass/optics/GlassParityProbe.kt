package io.github.luckylca.liquidglass.optics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.SurfaceTexture
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface

/**
 * Runs the production optical shader on the device GPU and reads the result back.
 *
 * The point is that the acceptance harness measures the shader that ships. An
 * earlier attempt at visual parity compared two Android renderers against each
 * other, which proves an optimisation preserved an effect but says nothing about
 * whether either matched the reference. Here the same [GlassOpticsShader.SOURCE]
 * the app compiles is evaluated over a known backdrop and the pixels are returned.
 *
 * A `Canvas(Bitmap)` is a *software* canvas and silently ignores `RenderNode`
 * render effects, so a probe built on one draws the backdrop and nothing else —
 * which is exactly what the first attempt did. The supported way to obtain a
 * hardware canvas off-screen is to lock one on an `ImageReader`'s surface: the
 * draw then runs on the GPU and the result comes back as a buffer.
 *
 * This runs only from the diagnostic activity. It is never on a production draw
 * path.
 */
public object GlassParityProbe {

    /** A backdrop with high-contrast structure, so refraction error is visible. */
    public const val PATTERN_STRIPES: Int = 0
    public const val PATTERN_CHESS: Int = 1
    public const val PATTERN_GRID: Int = 2
    public const val PATTERN_GRADIENT: Int = 3
    public const val PATTERN_TEXT: Int = 4

    public class Result(
        public val bitmap: Bitmap,
        /** False when the pixels came from a software canvas and carry no optics. */
        public val hardwareAccelerated: Boolean,
    )

    /**
     * Renders one static frame and returns it.
     *
     * [backdropOverride] lets the caller supply the exact backdrop the CPU
     * reference consumes, so a difference between the two images can only be the
     * optics and not the input.
     */
    public fun render(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        material: GlassMaterial,
        pattern: Int,
        debugStage: Float,
        density: Float,
        backdropScale: Float = 3f,
        backdropOverride: IntArray? = null,
    ): Result? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (widthPx <= 0 || heightPx <= 0) return null

        val backdropWidth = (widthPx * backdropScale).toInt().coerceAtLeast(1)
        val backdropHeight = (heightPx * backdropScale).toInt().coerceAtLeast(1)
        val backdrop = if (backdropOverride != null) {
            Bitmap.createBitmap(backdropOverride, backdropWidth, backdropHeight, Bitmap.Config.ARGB_8888)
        } else {
            buildBackdrop(backdropWidth, backdropHeight, pattern)
        }

        val backdropNode = RenderNode("GlassParityBackdrop")
        backdropNode.setPosition(0, 0, backdropWidth, backdropHeight)
        val backdropRecording = backdropNode.beginRecording(backdropWidth, backdropHeight)
        try {
            backdropRecording.drawBitmap(
                backdrop,
                null,
                android.graphics.Rect(0, 0, backdropWidth, backdropHeight),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        } finally {
            backdropNode.endRecording()
        }

        val shader = RuntimeShader(GlassOpticsShader.SOURCE)
        val binder = GlassUniformBinder()
        val descriptor = GlassSurfaceDescriptor(
            widthPx = widthPx.toFloat(),
            heightPx = heightPx.toFloat(),
            cornerRadiusDp = if (cornerRadiusPx < 0f) {
                GlassMaterial.RADIUS_CAPSULE
            } else {
                cornerRadiusPx / density
            },
            density = density,
            material = material,
            debugStage = debugStage,
        )
        binder.bind(shader, descriptor, 0f, 0f)

        val shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, GlassOpticsShader.CONTENT)
        val effect = if (material.blurRadiusPx > 0.05f) {
            RenderEffect.createChainEffect(
                shaderEffect,
                RenderEffect.createBlurEffect(
                    material.blurRadiusPx,
                    material.blurRadiusPx,
                    android.graphics.Shader.TileMode.CLAMP,
                ),
            )
        } else {
            shaderEffect
        }

        val node = RenderNode("GlassParitySurface")
        node.setPosition(0, 0, widthPx, heightPx)
        node.setRenderEffect(effect)
        val recording = node.beginRecording(widthPx, heightPx)
        try {
            // Centre the oversized backdrop on the surface so refraction can read
            // past every edge.
            recording.translate(
                -(backdropWidth - widthPx) * 0.5f,
                -(backdropHeight - heightPx) * 0.5f,
            )
            recording.drawRenderNode(backdropNode)
        } finally {
            node.endRecording()
        }

        val result = drawOnGpu(widthPx, heightPx) { canvas ->
            canvas.drawRenderNode(node)
        }
        binder.invalidate()
        return result
    }

    /**
     * Maps a surface coordinate to the backdrop pixel the content shader sees.
     *
     * The probe draws a backdrop `backdropScale` times the surface, centred. So
     * the surface shows the middle portion at one-to-one scale, with a margin of
     * `(backdropSize - surfaceSize) / 2` on each side for refraction to read into.
     * An earlier version of the harness scaled the coordinate by `backdropScale`
     * here, which put the two sides of the comparison three stripes apart and
     * produced a large error that had nothing to do with the optics.
     *
     * Exposed so the CPU reference consumes the identical mapping instead of
     * re-deriving it.
     */
    public fun backdropCoordinate(
        surfaceX: Float,
        surfaceY: Float,
        surfaceWidth: Int,
        surfaceHeight: Int,
        backdropWidth: Int,
        backdropHeight: Int,
    ): FloatArray = floatArrayOf(
        surfaceX + (backdropWidth - surfaceWidth) * 0.5f,
        surfaceY + (backdropHeight - surfaceHeight) * 0.5f,
    )

    /**
     * Draws into an off-screen hardware surface and reads the pixels back.
     *
     * `Surface.lockHardwareCanvas` is what makes `RenderNode` effects execute. The
     * row stride is taken from the buffer rather than assumed, because a GPU
     * surface is free to pad rows and treating a padded buffer as tightly packed
     * shears the image.
     */
    private fun drawOnGpu(
        widthPx: Int,
        heightPx: Int,
        block: (Canvas) -> Unit,
    ): Result? {
        var reader: ImageReader? = null
        var surface: Surface? = null
        var hardwareCanvas: Canvas? = null
        // The image listener must not share a looper with the thread waiting on
        // the latch: posting the callback onto a blocked main thread is a
        // deadlock, and the harness then waits the full timeout for every case
        // while the UI thread is frozen.
        val listenerThread = android.os.HandlerThread("GlassParityProbe").apply { start() }
        try {
            reader = ImageReader.newInstance(
                widthPx,
                heightPx,
                android.graphics.PixelFormat.RGBA_8888,
                2,
            )
            // The image arrives asynchronously: `unlockCanvasAndPost` hands the
            // buffer to the consumer and returns, so a bare `acquireLatestImage()`
            // right afterwards returns null and silently measures nothing. Wait on
            // the callback instead.
            val available = java.util.concurrent.CountDownLatch(1)
            reader.setOnImageAvailableListener(
                { available.countDown() },
                Handler(listenerThread.looper),
            )

            surface = reader.surface
            hardwareCanvas = surface.lockHardwareCanvas()
                ?: return drawOnSoftwareSurface(widthPx, heightPx, block)
            hardwareCanvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
            block(hardwareCanvas)
            surface.unlockCanvasAndPost(hardwareCanvas)
            hardwareCanvas = null

            if (!available.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                android.util.Log.w("GlassParityProbe", "no image within 2s")
                return null
            }
            val image = reader.acquireLatestImage() ?: return null
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPixels = if (pixelStride == 4) rowStride / 4 else rowStride / pixelStride
                val pixels = IntArray(rowPixels * heightPx)
                buffer.rewind()
                buffer.asIntBuffer().get(pixels)
                // An ImageReader declared RGBA_8888 hands back ABGR words on
                // Android: the byte order in memory is R,G,B,A but a little-endian
                // int reads it as 0xAABBGGRR. Interpreting that word as ARGB swaps
                // the red and blue channels, which is invisible on a grey backdrop
                // and shows up as a 20-level error on a coloured one.
                val packed = IntArray(widthPx * heightPx)
                for (y in 0 until heightPx) {
                    val rowStart = y * rowPixels
                    for (x in 0 until widthPx) {
                        val word = pixels[rowStart + x]
                        val alpha = (word ushr 24) and 0xFF
                        val blue = (word ushr 16) and 0xFF
                        val green = (word ushr 8) and 0xFF
                        val red = word and 0xFF
                        packed[y * widthPx + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                    }
                }
                val bitmap = Bitmap.createBitmap(packed, widthPx, heightPx, Bitmap.Config.ARGB_8888)
                return Result(bitmap, hardwareAccelerated = true)
            } finally {
                image.close()
            }
        } catch (throwable: Throwable) {
            android.util.Log.w("GlassParityProbe", "hardware surface failed, falling back", throwable)
            return drawOnSoftwareSurface(widthPx, heightPx, block)
        } finally {
            hardwareCanvas?.let { runCatching { surface?.unlockCanvasAndPost(it) } }
            surface?.release()
            reader?.close()
            listenerThread.quitSafely()
        }
    }

    /**
     * Runs arbitrary drawing code on a hardware canvas and reads the pixels back.
     *
     * Exposed so a measurement of scenery the optical probe does not model — the
     * shared multi-shape pass, for instance — still gets a real GPU surface instead
     * of the software canvas that silently ignores render effects.
     */
    public fun renderHardware(
        widthPx: Int,
        heightPx: Int,
        block: (Canvas) -> Unit,
    ): Result? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (widthPx <= 0 || heightPx <= 0) return null
        return drawOnGpu(widthPx, heightPx, block)
    }

    /**
     * Software fallback.
     *
     * A software canvas ignores `RenderEffect`, so a result from here has the
     * backdrop but no optics. It is flagged as not hardware accelerated so the
     * harness reports the case as unmeasured instead of scoring it as a failure.
     */
    private fun drawOnSoftwareSurface(
        widthPx: Int,
        heightPx: Int,
        block: (Canvas) -> Unit,
    ): Result? {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        block(canvas)
        return Result(bitmap, hardwareAccelerated = false)
    }

    /**
     * Builds the synthetic backdrops the parity table enumerates.
     *
     * Deterministic and integer-only, so the CPU reference can rebuild the exact
     * same bytes rather than drawing approximately the same picture.
     */
    internal fun buildBackdrop(width: Int, height: Int, pattern: Int): Bitmap {
        val pixels = IntArray(width * height)
        val cell = (width / 24).coerceAtLeast(2)
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[y * width + x] = when (pattern) {
                    PATTERN_STRIPES ->
                        if ((x / cell) % 2 == 0) Color.WHITE else Color.BLACK

                    PATTERN_CHESS ->
                        if (((x / cell) + (y / cell)) % 2 == 0) Color.WHITE else Color.BLACK

                    PATTERN_GRID ->
                        if (x % cell < (cell / 6).coerceAtLeast(1) ||
                            y % cell < (cell / 6).coerceAtLeast(1)
                        ) {
                            Color.WHITE
                        } else {
                            Color.BLACK
                        }

                    PATTERN_GRADIENT -> Color.rgb(
                        255 * x / width.coerceAtLeast(1),
                        255 * y / height.coerceAtLeast(1),
                        128,
                    )

                    else -> if ((y / (cell / 2).coerceAtLeast(1)) % 3 == 0) {
                        Color.rgb(235, 240, 250)
                    } else {
                        Color.rgb(18, 24, 38)
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
