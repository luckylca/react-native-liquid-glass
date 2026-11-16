package com.newhu.liquidglass.optics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Build

/**
 * Runs the production optical shader on the device GPU and reads the result back.
 *
 * The point is that the acceptance harness measures the shader that ships. An
 * earlier attempt at visual parity compared two Android renderers against each
 * other, which proves the optimisation preserved an effect but says nothing about
 * whether either matched the reference. Here the same [GlassOpticsShader.SOURCE]
 * that the app compiles is compiled into a `RuntimeShader`, evaluated over a known
 * synthetic backdrop, and the pixels are returned as a bitmap the harness can
 * compare against a CPU evaluation of the reference equations.
 *
 * This runs only when a diagnostic surface asks for it. It is never on a
 * production draw path.
 */
public object GlassParityProbe {

    /** A backdrop with high-contrast structure, so refraction error is visible. */
    public const val PATTERN_STRIPES: Int = 0
    public const val PATTERN_CHESS: Int = 1
    public const val PATTERN_GRID: Int = 2
    public const val PATTERN_GRADIENT: Int = 3
    public const val PATTERN_TEXT: Int = 4

    /**
     * Renders one static frame and returns it.
     *
     * Must be called on a thread with a hardware-accelerated canvas; the caller is
     * responsible for that, because the probe is a diagnostic, not a background
     * service.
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
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (widthPx <= 0 || heightPx <= 0) return null

        val backdropWidth = (widthPx * backdropScale).toInt().coerceAtLeast(1)
        val backdropHeight = (heightPx * backdropScale).toInt().coerceAtLeast(1)
        val backdrop = buildBackdrop(backdropWidth, backdropHeight, pattern)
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

        val output = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val shader = RuntimeShader(GlassOpticsShader.SOURCE)
        val binder = GlassUniformBinder()

        val descriptor = GlassSurfaceDescriptor(
            widthPx = widthPx.toFloat(),
            heightPx = heightPx.toFloat(),
            cornerRadiusDp = if (cornerRadiusPx < 0f) GlassMaterial.RADIUS_CAPSULE else cornerRadiusPx / density,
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
            // The backdrop node is wider than the surface so that refraction can
            // read past the edge; the surface samples from its own origin.
            recording.drawRenderNode(backdropNode)
        } finally {
            node.endRecording()
        }
        canvas.drawRenderNode(node)
        binder.invalidate()
        return output
    }

    /** Builds the synthetic backdrops the parity table enumerates. */
    private fun buildBackdrop(width: Int, height: Int, pattern: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val cell = (width / 24).coerceAtLeast(2)
        when (pattern) {
            PATTERN_STRIPES -> {
                val paint = Paint()
                var index = 0
                var x = 0
                while (x < width) {
                    paint.color = if (index % 2 == 0) Color.WHITE else Color.BLACK
                    canvas.drawRect(x.toFloat(), 0f, (x + cell).toFloat(), height.toFloat(), paint)
                    x += cell
                    index++
                }
            }

            PATTERN_CHESS -> {
                val paint = Paint()
                var row = 0
                var y = 0
                while (y < height) {
                    var column = 0
                    var x = 0
                    while (x < width) {
                        paint.color = if ((row + column) % 2 == 0) Color.WHITE else Color.BLACK
                        canvas.drawRect(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat(), paint)
                        x += cell
                        column++
                    }
                    y += cell
                    row++
                }
            }

            PATTERN_GRID -> {
                val paint = Paint().apply {
                    color = Color.WHITE
                    strokeWidth = (cell / 6f).coerceAtLeast(1f)
                }
                var x = 0
                while (x < width) {
                    canvas.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), paint)
                    x += cell
                }
                var y = 0
                while (y < height) {
                    canvas.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), paint)
                    y += cell
                }
            }

            PATTERN_GRADIENT -> {
                val paint = Paint().apply {
                    shader = android.graphics.LinearGradient(
                        0f,
                        0f,
                        width.toFloat(),
                        height.toFloat(),
                        intArrayOf(Color.RED, Color.GREEN, Color.BLUE),
                        null,
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            }

            PATTERN_TEXT -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = cell * 1.4f
                }
                canvas.drawColor(Color.rgb(18, 24, 38))
                var y = cell * 2f
                while (y < height) {
                    canvas.drawText("Liquid Glass 0123456789", cell.toFloat(), y, paint)
                    y += cell * 1.6f
                }
            }
        }
        return bitmap
    }
}
