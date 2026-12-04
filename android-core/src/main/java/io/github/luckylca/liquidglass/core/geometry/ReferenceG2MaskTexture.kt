package io.github.luckylca.liquidglass.core.geometry

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import java.util.LinkedHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * The pinned WebGL renderer does not evaluate its capsule mask and SDF
 * analytically. It rasterizes the G2 path into a POT RGBA texture, computes a
 * two-pass 5/7/11 chamfer distance field from the antialiased alpha, then
 * samples that texture linearly. Keep that representation here so the native
 * optical shader sees the same quantized coverage and distance values.
 *
 * Texture R = path coverage, G = normalized chamfer SDF, B = 0, A = 255.
 */
internal class ReferenceG2MaskTexture private constructor(
    val textureSize: Int,
    val shader: BitmapShader,
    private val bitmap: Bitmap,
    val sourceWidth: Float,
    val sourceHeight: Float,
    val sourceRadius: Float,
    val sourceText: String?,
    val sourceTextSize: Float,
    val sourceTextWeight: Int,
    val sourceTextSdfSpreadPx: Float,
    val sdfScale: Float,
) {
    fun matches(width: Float, height: Float, radius: Float): Boolean =
        sourceText == null && sourceWidth == width && sourceHeight == height && sourceRadius == radius

    fun matchesText(width: Float, height: Float, text: String, textSize: Float, textWeight: Int, sdfSpreadPx: Float): Boolean =
        sourceText == text && sourceWidth == width && sourceHeight == height &&
            sourceTextSize == textSize && sourceTextWeight == textWeight && sourceTextSdfSpreadPx == sdfSpreadPx

    companion object {
        private const val MARGIN = 4
        private const val MAX_CACHE_BYTES = 32L * 1024L * 1024L

        private data class Key(
            val width: Int,
            val height: Int,
            val radius: Int,
            val text: String? = null,
            val textSize: Int = 0,
            val textWeight: Int = 0,
            val textSdfSpreadPx: Int = 0,
        )

        private val cache = LinkedHashMap<Key, ReferenceG2MaskTexture>(8, 0.75f, true)
        private var cacheBytes = 0L

        fun obtain(width: Float, height: Float, radius: Float): ReferenceG2MaskTexture {
            val w = width.coerceAtLeast(1f)
            val h = height.coerceAtLeast(1f)
            val r = radius.coerceIn(0f, minOf(w, h) * 0.5f)
            val key = Key(w.toBits(), h.toBits(), r.toBits())
            synchronized(cache) {
                cache[key]?.let { return it }
                val value = create(w, h, r, null, 0f, 0, 0f)
                cache[key] = value
                cacheBytes += value.textureSize.toLong() * value.textureSize * 4L
                while (cacheBytes > MAX_CACHE_BYTES && cache.size > 1) {
                    val oldest = cache.entries.iterator().next()
                    cacheBytes -= oldest.value.textureSize.toLong() * oldest.value.textureSize * 4L
                    cache.remove(oldest.key)
                }
                return value
            }
        }

        fun obtainText(width: Float, height: Float, text: String, textSize: Float, textWeight: Int, sdfSpreadPx: Float): ReferenceG2MaskTexture {
            val w = width.coerceAtLeast(1f)
            val h = height.coerceAtLeast(1f)
            val size = textSize.coerceAtLeast(1f)
            val safeText = text.take(64)
            val spread = sdfSpreadPx.coerceAtLeast(0.1f)
            val key = Key(w.toBits(), h.toBits(), 0, safeText, size.toBits(), textWeight, spread.toBits())
            synchronized(cache) {
                cache[key]?.let { return it }
                val value = create(w, h, 0f, safeText, size, textWeight, spread)
                cache[key] = value
                cacheBytes += value.textureSize.toLong() * value.textureSize * 4L
                while (cacheBytes > MAX_CACHE_BYTES && cache.size > 1) {
                    val oldest = cache.entries.iterator().next()
                    cacheBytes -= oldest.value.textureSize.toLong() * oldest.value.textureSize * 4L
                    cache.remove(oldest.key)
                }
                return value
            }
        }

        private fun create(width: Float, height: Float, radius: Float, text: String?, textSize: Float, textWeight: Int, sdfSpreadPx: Float): ReferenceG2MaskTexture {
            val target = max(width, height) * 2f
            var textureSize = 128
            while (textureSize < target && textureSize < 1024) textureSize *= 2
            textureSize = max(32, textureSize)

            val maxDimension = max(width, height)
            val aspectWidth = width / maxDimension
            val aspectHeight = height / maxDimension
            val drawWidth = (textureSize - MARGIN * 2) * aspectWidth
            val drawHeight = (textureSize - MARGIN * 2) * aspectHeight
            val scale = drawWidth / width
            val drawRadius = radius * scale
            val offsetX = (textureSize - drawWidth) * 0.5f
            val offsetY = (textureSize - drawHeight) * 0.5f

            val bitmap = Bitmap.createBitmap(textureSize, textureSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.save()
            canvas.translate(offsetX, offsetY)
            if (text == null) {
                canvas.drawPath(G2RoundedRectangle.path(drawWidth, drawHeight, drawRadius), paint)
            } else if (text.isNotBlank()) {
                val typefaceWeight = if (textWeight >= 600) Typeface.BOLD else Typeface.NORMAL
                paint.typeface = Typeface.create("sans-serif", typefaceWeight)
                paint.textSize = textSize * scale
                val metrics = paint.fontMetrics
                val textWidth = paint.measureText(text)
                val baseline = (drawHeight - (metrics.descent - metrics.ascent)) * 0.5f - metrics.ascent
                val path = Path()
                paint.getTextPath(text, 0, text.length, (drawWidth - textWidth) * 0.5f, baseline, path)
                canvas.drawPath(path, paint)
            }
            canvas.restore()

            val count = textureSize * textureSize
            val pixels = IntArray(count)
            bitmap.getPixels(pixels, 0, textureSize, 0, 0, textureSize, textureSize)

            val alpha = ByteArray(count)
            val inside = IntArray(count)
            val outside = IntArray(count)
            val infinity = Int.MAX_VALUE / 4
            for (i in 0 until count) {
                val coverage = Color.alpha(pixels[i])
                alpha[i] = coverage.toByte()
                if (coverage > 128) {
                    inside[i] = 0
                    outside[i] = infinity
                } else {
                    inside[i] = infinity
                    outside[i] = 0
                }
            }

            // Match generateContinuousCurvatureMask's forward chamfer pass.
            for (y in 0 until textureSize) {
                val row = y * textureSize
                for (x in 0 until textureSize) {
                    val index = row + x
                    var inDistance = inside[index]
                    var outDistance = outside[index]
                    if (x > 0 && y > 1) {
                        val neighbor = index - textureSize - 1 - textureSize
                        inDistance = minOf(inDistance, inside[neighbor] + 11)
                        outDistance = minOf(outDistance, outside[neighbor] + 11)
                    }
                    if (x > 0) {
                        val neighbor = index - 1
                        inDistance = minOf(inDistance, inside[neighbor] + 5)
                        outDistance = minOf(outDistance, outside[neighbor] + 5)
                    }
                    if (x > 0 && y > 0) {
                        val neighbor = index - textureSize - 1
                        inDistance = minOf(inDistance, inside[neighbor] + 7)
                        outDistance = minOf(outDistance, outside[neighbor] + 7)
                    }
                    if (y > 0) {
                        val neighbor = index - textureSize
                        inDistance = minOf(inDistance, inside[neighbor] + 5)
                        outDistance = minOf(outDistance, outside[neighbor] + 5)
                    }
                    if (x < textureSize - 1 && y > 0) {
                        val neighbor = index - textureSize + 1
                        inDistance = minOf(inDistance, inside[neighbor] + 7)
                        outDistance = minOf(outDistance, outside[neighbor] + 7)
                    }
                    if (x < textureSize - 2 && y > 0) {
                        val neighbor = index - textureSize + 2
                        inDistance = minOf(inDistance, inside[neighbor] + 11)
                        outDistance = minOf(outDistance, outside[neighbor] + 11)
                    }
                    inside[index] = inDistance
                    outside[index] = outDistance
                }
            }

            // Match generateContinuousCurvatureMask's backward chamfer pass.
            for (y in textureSize - 1 downTo 0) {
                val row = y * textureSize
                for (x in textureSize - 1 downTo 0) {
                    val index = row + x
                    var inDistance = inside[index]
                    var outDistance = outside[index]
                    if (x < textureSize - 1 && y < textureSize - 2) {
                        val neighbor = index + textureSize + 1 + textureSize
                        inDistance = minOf(inDistance, inside[neighbor] + 11)
                        outDistance = minOf(outDistance, outside[neighbor] + 11)
                    }
                    if (x < textureSize - 1) {
                        val neighbor = index + 1
                        inDistance = minOf(inDistance, inside[neighbor] + 5)
                        outDistance = minOf(outDistance, outside[neighbor] + 5)
                    }
                    if (x < textureSize - 1 && y < textureSize - 1) {
                        val neighbor = index + textureSize + 1
                        inDistance = minOf(inDistance, inside[neighbor] + 7)
                        outDistance = minOf(outDistance, outside[neighbor] + 7)
                    }
                    if (y < textureSize - 1) {
                        val neighbor = index + textureSize
                        inDistance = minOf(inDistance, inside[neighbor] + 5)
                        outDistance = minOf(outDistance, outside[neighbor] + 5)
                    }
                    if (x > 0 && y < textureSize - 1) {
                        val neighbor = index + textureSize - 1
                        inDistance = minOf(inDistance, inside[neighbor] + 7)
                        outDistance = minOf(outDistance, outside[neighbor] + 7)
                    }
                    if (x > 1 && y < textureSize - 1) {
                        val neighbor = index + textureSize - 2
                        inDistance = minOf(inDistance, inside[neighbor] + 11)
                        outDistance = minOf(outDistance, outside[neighbor] + 11)
                    }
                    inside[index] = inDistance
                    outside[index] = outDistance
                }
            }

            val packed = IntArray(count)
            // The source TextGlass SDF uses an 8-CSS-pixel distance spread.
            // Convert that to this texture's pixel scale; its shader uniform is
            // kept in screen pixels so a CSS-pixel bevel stays the same size.
            val sdfScale = if (text == null) drawRadius.coerceAtLeast(0.0001f) else (sdfSpreadPx * scale).coerceAtLeast(0.1f)
            val textInsideSquared = if (text != null) exactDistanceSquared(alpha, textureSize, inside = true) else null
            val textOutsideSquared = if (text != null) exactDistanceSquared(alpha, textureSize, inside = false) else null
            for (i in 0 until count) {
                val signedDistance = if (textInsideSquared != null && textOutsideSquared != null) {
                    kotlin.math.sqrt(textInsideSquared[i].toDouble()).toFloat() -
                        kotlin.math.sqrt(textOutsideSquared[i].toDouble()).toFloat()
                } else {
                    (inside[i] - outside[i]) / 5f
                }
                val normalized = (signedDistance / sdfScale).coerceIn(-1f, 1f)
                val sdf = ((normalized * 0.5f + 0.5f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val coverage = alpha[i].toInt() and 0xff
                // Bitmap.setPixels consumes Android ARGB ints; setInputBuffer
                // exposes their raw RGBA channels to AGSL without color conversion.
                packed[i] = 0xff000000.toInt() or (coverage shl 16) or (sdf shl 8)
            }
            bitmap.setPixels(packed, 0, textureSize, 0, 0, textureSize, textureSize)

            val bitmapShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            bitmapShader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            return ReferenceG2MaskTexture(
                textureSize, bitmapShader, bitmap, width, height, radius, text, textSize, textWeight,
                if (text == null) 0f else sdfScale / scale,
                sdfScale / scale,
            )
        }

        /** Felzenszwalb-Huttenlocher exact squared Euclidean distance transform. */
        private fun exactDistanceSquared(alpha: ByteArray, size: Int, inside: Boolean): FloatArray {
            val count = size * size
            val columnPass = FloatArray(count)
            val result = FloatArray(count)
            val f = DoubleArray(size)
            val d = DoubleArray(size)
            val vertices = IntArray(size)
            val boundaries = DoubleArray(size + 1)
            val infinity = Double.POSITIVE_INFINITY

            for (x in 0 until size) {
                for (y in 0 until size) {
                    val coverage = alpha[y * size + x].toInt() and 0xff
                    f[y] = if ((coverage > 127) == inside) 0.0 else infinity
                }
                distanceTransform1d(f, size, d, vertices, boundaries)
                for (y in 0 until size) columnPass[y * size + x] = d[y].toFloat()
            }
            for (y in 0 until size) {
                val row = y * size
                for (x in 0 until size) f[x] = columnPass[row + x].toDouble()
                distanceTransform1d(f, size, d, vertices, boundaries)
                for (x in 0 until size) result[row + x] = d[x].toFloat()
            }
            return result
        }

        private fun distanceTransform1d(
            f: DoubleArray,
            size: Int,
            d: DoubleArray,
            vertices: IntArray,
            boundaries: DoubleArray,
        ) {
            var k = 0
            vertices[0] = 0
            boundaries[0] = Double.NEGATIVE_INFINITY
            boundaries[1] = Double.POSITIVE_INFINITY
            for (q in 1 until size) {
                if (!f[q].isFinite()) continue
                var crossing: Double
                do {
                    val previous = vertices[k]
                    crossing = (f[q] + q.toDouble() * q - f[previous] - previous.toDouble() * previous) /
                        (2.0 * (q - previous))
                    if (crossing <= boundaries[k]) k-- else break
                } while (k >= 0)
                k++
                vertices[k] = q
                boundaries[k] = crossing
                boundaries[k + 1] = Double.POSITIVE_INFINITY
            }
            k = 0
            for (q in 0 until size) {
                while (boundaries[k + 1] < q) k++
                val delta = q - vertices[k]
                d[q] = delta.toDouble() * delta + f[vertices[k]]
            }
        }
    }
}
