package io.github.luckylca.liquidglass.optics

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A CPU evaluation of the reference optical equations, used to score the GPU.
 *
 * Why this exists: comparing two Android renderers to each other proves an
 * optimisation preserved an effect, and proves nothing about whether either of
 * them matches the reference. This class is the independent yardstick — it is
 * written from the extracted specification rather than from the AGSL, so a
 * transcription error in the shader does not cancel out against the same error
 * here.
 *
 * It is also the harness's oracle for stages a screenshot cannot separate: the
 * signed distance field, the displacement magnitude and the dispersion taps are
 * all individually addressable, so a residual can be attributed to a stage
 * instead of being reported as "the glass looks slightly off".
 *
 * The reference's own arithmetic is kept verbatim, including its unnormalised
 * colour controls (it works in 0..255 with a 255-scaled brightness offset) and the
 * 1/3.5 and 1/3.0 dispersion divisors that give each channel unity gain.
 */
public object ReferenceOptics {

    /** One evaluated pixel, straight (non-premultiplied) colour plus coverage. */
    public class Pixel(
        public val red: Float,
        public val green: Float,
        public val blue: Float,
        public val alpha: Float,
    )

    /**
     * Evaluates one pixel of the reference element shader.
     *
     * [localX] / [localY] are shape-local device pixels with the origin at the
     * surface centre. [sample] returns the backdrop colour at a scene coordinate,
     * also shape-local, straight RGBA in 0..1.
     */
    public fun evaluate(
        localX: Float,
        localY: Float,
        geometry: GlassShapeGeometry,
        material: GlassMaterial,
        interactionProgress: Float,
        sample: (x: Float, y: Float, out: FloatArray) -> Unit,
    ): Pixel {
        val sd = geometry.signedDistance(localX, localY)
        val coverage = coverageOf(sd)
        if (coverage <= 0.0005f) return Pixel(0f, 0f, 0f, 0f)

        val depth = max(-sd, 0f)
        var displacement = 0f
        if (material.refractionHeightPx > 0.5f && depth < material.refractionHeightPx) {
            displacement = circleMap(1f - depth / material.refractionHeightPx) *
                material.refractionAmountPx * (1f + 0.30f * interactionProgress)
        }

        val gradient = gradRoundedRect(
            localX,
            localY,
            geometry.halfWidth,
            geometry.halfHeight,
            min(geometry.radiusPx * 1.5f, min(geometry.halfWidth, geometry.halfHeight)),
        )
        var gradientX = gradient[0]
        var gradientY = gradient[1]
        if (material.depthEffect) {
            val length = sqrt(localX * localX + localY * localY)
            if (length > 1e-6f) {
                val sumX = gradientX + localX / length
                val sumY = gradientY + localY / length
                val sumLength = sqrt(sumX * sumX + sumY * sumY)
                if (sumLength > 1e-6f) {
                    gradientX = sumX / sumLength
                    gradientY = sumY / sumLength
                }
            }
        }
        val offsetX = gradientX * displacement
        val offsetY = gradientY * displacement

        val buffer = FloatArray(4)
        var red: Float
        var green: Float
        var blue: Float
        var alpha: Float
        if (material.chromaticAberration && abs(displacement) > 0.001f) {
            val intensity = (localX * localY) /
                max(geometry.halfWidth * geometry.halfHeight, 1e-4f)
            val dispersedX = offsetX * intensity
            val dispersedY = offsetY * intensity

            sample(localX + offsetX + dispersedX, localY + offsetY + dispersedY, buffer)
            val redR = buffer[0]
            val redA = buffer[3]

            sample(
                localX + offsetX + dispersedX * (2f / 3f),
                localY + offsetY + dispersedY * (2f / 3f),
                buffer,
            )
            val orangeR = buffer[0]
            val orangeG = buffer[1]
            val orangeA = buffer[3]

            sample(
                localX + offsetX + dispersedX * (1f / 3f),
                localY + offsetY + dispersedY * (1f / 3f),
                buffer,
            )
            val yellowR = buffer[0]
            val yellowG = buffer[1]
            val yellowA = buffer[3]

            sample(localX + offsetX, localY + offsetY, buffer)
            val greenG = buffer[1]
            val greenA = buffer[3]

            sample(
                localX + offsetX - dispersedX * (1f / 3f),
                localY + offsetY - dispersedY * (1f / 3f),
                buffer,
            )
            val cyanG = buffer[1]
            val cyanB = buffer[2]
            val cyanA = buffer[3]

            sample(
                localX + offsetX - dispersedX * (2f / 3f),
                localY + offsetY - dispersedY * (2f / 3f),
                buffer,
            )
            val blueB = buffer[2]
            val blueA = buffer[3]

            sample(localX + offsetX - dispersedX, localY + offsetY - dispersedY, buffer)
            val purpleR = buffer[0]
            val purpleB = buffer[2]
            val purpleA = buffer[3]

            red = redR / 3.5f + orangeR / 3.5f + yellowR / 3.5f + purpleR / 7f
            green = orangeG / 7f + yellowG / 3.5f + greenG / 3.5f + cyanG / 3.5f
            blue = cyanB / 3.0f + blueB / 3.0f + purpleB / 3.0f
            alpha = (redA + orangeA + yellowA + greenA + cyanA + blueA + purpleA) / 7f
        } else {
            sample(localX + offsetX, localY + offsetY, buffer)
            red = buffer[0]
            green = buffer[1]
            blue = buffer[2]
            alpha = buffer[3]
        }

        val controlled = applyColorControls(red, green, blue, material.brightness, material.contrast, material.saturation)
        red = controlled[0]
        green = controlled[1]
        blue = controlled[2]

        val tint = material.tint
        val tintAlpha = ((tint ushr 24) and 0xFF) / 255f
        if (tintAlpha > 0.001f) {
            val tintRed = ((tint shr 16) and 0xFF) / 255f
            val tintGreen = ((tint shr 8) and 0xFF) / 255f
            val tintBlue = (tint and 0xFF) / 255f
            val hue = blendHue(red, green, blue, tintRed, tintGreen, tintBlue)
            red = mix(red, hue[0], tintAlpha)
            green = mix(green, hue[1], tintAlpha)
            blue = mix(blue, hue[2], tintAlpha)
            red = mix(red, tintRed, 0.75f * tintAlpha)
            green = mix(green, tintGreen, 0.75f * tintAlpha)
            blue = mix(blue, tintBlue, 0.75f * tintAlpha)
        }

        val surface = material.surfaceColor
        val surfaceAlpha = ((surface ushr 24) and 0xFF) / 255f
        if (surfaceAlpha > 0.001f) {
            red = mix(red, ((surface shr 16) and 0xFF) / 255f, surfaceAlpha)
            green = mix(green, ((surface shr 8) and 0xFF) / 255f, surfaceAlpha)
            blue = mix(blue, (surface and 0xFF) / 255f, surfaceAlpha)
        }

        // Premultiply, then add the rim highlight with the reference's Plus blend
        // for the Default style, so the oracle and the shader agree on what
        // "additive" means at partial coverage.
        var premulRed = red * alpha
        var premulGreen = green * alpha
        var premulBlue = blue * alpha
        var outputAlpha = alpha

        val highlight = highlightAt(localX, localY, geometry, material)
        if (highlight > 0f) {
            premulRed += highlight
            premulGreen += highlight
            premulBlue += highlight
        }

        val inner = innerShadowAt(localX, localY, geometry, material)
        if (inner > 0f) {
            premulRed *= 1f - inner
            premulGreen *= 1f - inner
            premulBlue *= 1f - inner
        }

        return Pixel(premulRed * coverage, premulGreen * coverage, premulBlue * coverage, outputAlpha * coverage)
    }

    /**
     * Separable Gaussian matching Skia's `createBlurEffect`.
     *
     * The GPU receives its blur from `RenderEffect`, so the oracle has to apply the
     * same kernel or the comparison measures the blur rather than the optics.
     * Skia takes a radius and converts it internally: `sigma = radius * 0.57735 +
     * 0.5`, which is why a radius of 2 is not a two-pixel blur.
     *
     * Alpha is deliberately left unblurred in the caller: blurring coverage is
     * what produces a dark fringe at the rim, because the samples outside the
     * shape are transparent black and dragging them inward dilutes the colour
     * without diluting the alpha to match.
     */
    public fun gaussianBlurPremultiplied(
        source: IntArray,
        width: Int,
        height: Int,
        radiusPx: Float,
    ): IntArray {
        if (radiusPx <= 0.05f) return source
        val sigma = radiusPx * 0.57735f + 0.5f
        val kernelRadius = (sigma * 3f).toInt().coerceAtLeast(1)
        val kernel = FloatArray(kernelRadius * 2 + 1)
        var sum = 0f
        for (i in -kernelRadius..kernelRadius) {
            val weight = kotlin.math.exp(-(i * i) / (2f * sigma * sigma))
            kernel[i + kernelRadius] = weight
            sum += weight
        }
        for (i in kernel.indices) kernel[i] /= sum

        // Blur premultiplied channels. Blurring straight colour would drag the
        // colour of transparent pixels inward and produce the dark rim fringe this
        // whole exercise is meant to avoid.
        var current = FloatArray(width * height * 4)
        for (i in 0 until width * height) {
            val a = (source[i] ushr 24) and 0xFF
            current[i * 4] = ((source[i] shr 16) and 0xFF) * a / 255f
            current[i * 4 + 1] = ((source[i] shr 8) and 0xFF) * a / 255f
            current[i * 4 + 2] = (source[i] and 0xFF) * a / 255f
            current[i * 4 + 3] = a.toFloat()
        }
        val horizontal = FloatArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0f
                var g = 0f
                var b = 0f
                var a = 0f
                for (k in -kernelRadius..kernelRadius) {
                    val sx = (x + k).coerceIn(0, width - 1)
                    val weight = kernel[k + kernelRadius]
                    val index = (y * width + sx) * 4
                    r += current[index] * weight
                    g += current[index + 1] * weight
                    b += current[index + 2] * weight
                    a += current[index + 3] * weight
                }
                val out = (y * width + x) * 4
                horizontal[out] = r
                horizontal[out + 1] = g
                horizontal[out + 2] = b
                horizontal[out + 3] = a
            }
        }
        val result = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0f
                var g = 0f
                var b = 0f
                var a = 0f
                for (k in -kernelRadius..kernelRadius) {
                    val sy = (y + k).coerceIn(0, height - 1)
                    val weight = kernel[k + kernelRadius]
                    val index = (sy * width + x) * 4
                    r += horizontal[index] * weight
                    g += horizontal[index + 1] * weight
                    b += horizontal[index + 2] * weight
                    a += horizontal[index + 3] * weight
                }
                val alpha = a.toInt().coerceIn(0, 255)
                val red = r.toInt().coerceIn(0, 255)
                val green = g.toInt().coerceIn(0, 255)
                val blue = b.toInt().coerceIn(0, 255)
                result[y * width + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return result
    }

    public fun gaussianBlurRgb(
        source: IntArray,
        width: Int,
        height: Int,
        radiusPx: Float,
    ): IntArray {
        if (radiusPx <= 0.05f) return source
        val sigma = radiusPx * 0.57735f + 0.5f
        val kernelRadius = (sigma * 3f).toInt().coerceAtLeast(1)
        val kernel = FloatArray(kernelRadius * 2 + 1)
        var sum = 0f
        for (i in -kernelRadius..kernelRadius) {
            val weight = kotlin.math.exp(-(i * i) / (2f * sigma * sigma))
            kernel[i + kernelRadius] = weight
            sum += weight
        }
        for (i in kernel.indices) kernel[i] /= sum

        val alpha = IntArray(width * height)
        for (i in alpha.indices) alpha[i] = (source[i] ushr 24) and 0xFF
        var current = FloatArray(width * height * 3)
        for (i in 0 until width * height) {
            current[i * 3] = ((source[i] shr 16) and 0xFF) * ((source[i] ushr 24) and 0xFF) / 255f
            current[i * 3 + 1] = ((source[i] shr 8) and 0xFF) * ((source[i] ushr 24) and 0xFF) / 255f
            current[i * 3 + 2] = (source[i] and 0xFF) * ((source[i] ushr 24) and 0xFF) / 255f
        }
        val horizontal = FloatArray(width * height * 3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0f
                var g = 0f
                var b = 0f
                for (k in -kernelRadius..kernelRadius) {
                    val sx = (x + k).coerceIn(0, width - 1)
                    val weight = kernel[k + kernelRadius]
                    val index = (y * width + sx) * 3
                    r += current[index] * weight
                    g += current[index + 1] * weight
                    b += current[index + 2] * weight
                }
                val out = (y * width + x) * 3
                horizontal[out] = r
                horizontal[out + 1] = g
                horizontal[out + 2] = b
            }
        }
        val result = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0f
                var g = 0f
                var b = 0f
                for (k in -kernelRadius..kernelRadius) {
                    val sy = (y + k).coerceIn(0, height - 1)
                    val weight = kernel[k + kernelRadius]
                    val index = (sy * width + x) * 3
                    r += horizontal[index] * weight
                    g += horizontal[index + 1] * weight
                    b += horizontal[index + 2] * weight
                }
                val a = alpha[y * width + x]
                val scale = if (a == 0) 0f else 255f / a
                val red = (r * scale).toInt().coerceIn(0, 255)
                val green = (g * scale).toInt().coerceIn(0, 255)
                val blue = (b * scale).toInt().coerceIn(0, 255)
                result[y * width + x] = (a shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return result
    }

    /** The reference `circleMap`, the band's displacement ramp. */
    public fun circleMap(x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        return 1f - sqrt(max(1f - v * v, 0f))
    }

    /** One pixel of edge antialiasing. */
    public fun coverageOf(signedDistance: Float): Float {
        val t = ((signedDistance + 0.5f) / 1f).coerceIn(0f, 1f)
        // smoothstep(-0.5, 0.5, sd)
        return 1f - (t * t * (3f - 2f * t))
    }

    /** The reference's analytic rounded-rect gradient. */
    public fun gradRoundedRect(x: Float, y: Float, halfWidth: Float, halfHeight: Float, radius: Float): FloatArray {
        val cornerX = abs(x) - (halfWidth - radius)
        val cornerY = abs(y) - (halfHeight - radius)
        val signX = if (x < 0f) -1f else 1f
        val signY = if (y < 0f) -1f else 1f
        if (cornerX >= 0f || cornerY >= 0f) {
            val outsideX = max(cornerX, 0f)
            val outsideY = max(cornerY, 0f)
            val length = sqrt(outsideX * outsideX + outsideY * outsideY)
            if (length < 1e-6f) return floatArrayOf(0f, 0f)
            return floatArrayOf(signX * outsideX / length, signY * outsideY / length)
        }
        val horizontal = if (cornerX >= cornerY) 1f else 0f
        return floatArrayOf(signX * horizontal, signY * (1f - horizontal))
    }

    /**
     * `colorControlsColorFilter` from the reference. Note the brightness offset is
     * multiplied by 255 because the reference matrix operates on 8-bit components
     * and the caller works in 0..1.
     */
    public fun applyColorControls(
        red: Float,
        green: Float,
        blue: Float,
        brightness: Float,
        contrast: Float,
        saturation: Float,
    ): FloatArray {
        val inverseSaturation = 1f - saturation
        val r = 0.213f * inverseSaturation
        val g = 0.715f * inverseSaturation
        val b = 0.072f * inverseSaturation
        val t = (0.5f - contrast * 0.5f + brightness)
        val cs = contrast * saturation
        val cr = contrast * r
        val cg = contrast * g
        val cb = contrast * b
        return floatArrayOf(
            (cr + cs) * red + cg * green + cb * blue + t,
            cr * red + (cg + cs) * green + cb * blue + t,
            cr * red + cg * green + (cb + cs) * blue + t,
        )
    }

    /** Skia `BlendMode.Hue`: hue from the source, saturation and value from the destination. */
    public fun blendHue(
        destRed: Float,
        destGreen: Float,
        destBlue: Float,
        srcRed: Float,
        srcGreen: Float,
        srcBlue: Float,
    ): FloatArray {
        val dest = rgbToHsv(destRed, destGreen, destBlue)
        val src = rgbToHsv(srcRed, srcGreen, srcBlue)
        return hsvToRgb(src[0], dest[1], dest[2])
    }

    public fun rgbToHsv(red: Float, green: Float, blue: Float): FloatArray {
        val maxC = max(red, max(green, blue))
        val minC = min(red, min(green, blue))
        val delta = maxC - minC
        var hue = 0f
        if (delta > 1e-6f) {
            hue = when (maxC) {
                red -> ((green - blue) / delta) % 6f
                green -> (blue - red) / delta + 2f
                else -> (red - green) / delta + 4f
            }
            hue = (hue / 6f) % 1f
            if (hue < 0f) hue += 1f
        }
        val saturation = if (maxC < 1e-6f) 0f else delta / maxC
        return floatArrayOf(hue, saturation, maxC)
    }

    public fun hsvToRgb(hue: Float, saturation: Float, value: Float): FloatArray {
        val h = hue * 6f
        val s = saturation
        val v = value
        val i = kotlin.math.floor(h)
        val f = h - i
        val p = v * (1f - s)
        val q = v * (1f - s * f)
        val t = v * (1f - s * (1f - f))
        return when ((i.toInt() % 6 + 6) % 6) {
            0 -> floatArrayOf(v, t, p)
            1 -> floatArrayOf(q, v, p)
            2 -> floatArrayOf(p, v, t)
            3 -> floatArrayOf(p, q, v)
            4 -> floatArrayOf(t, p, v)
            else -> floatArrayOf(v, p, q)
        }
    }

    /**
     * Rim highlight intensity at a pixel, as a premultiplied additive scalar.
     *
     * The reference draws a stroke of `ceil(width) * 2` centred on the edge,
     * blurs it by half its width, then clips to the interior. Integrating the
     * one-dimensional Gaussian across the band is the closed form of that.
     */
    private fun highlightAt(
        x: Float,
        y: Float,
        geometry: GlassShapeGeometry,
        material: GlassMaterial,
    ): Float {
        if (material.highlightAlpha <= 0.001f) return 0f
        val sd = geometry.signedDistance(x, y)
        val strokeHalf = max(material.highlightWidthPx * 0.5f, 0.5f)
        val sigma = max(material.highlightWidthPx * 0.25f, 0.05f)
        val rootTwoSigma = 1.41421356f * sigma
        val stroke = 0.5f * (
            erfApprox((strokeHalf - sd) / rootTwoSigma) -
                erfApprox((-strokeHalf - sd) / rootTwoSigma)
            )
        if (stroke <= 0.0005f) return 0f
        val gradient = gradRoundedRect(
            x,
            y,
            geometry.halfWidth,
            geometry.halfHeight,
            min(geometry.radiusPx * 1.5f, min(geometry.halfWidth, geometry.halfHeight)),
        )
        return when (val style = material.highlightStyle) {
            is GlassHighlight.Default -> {
                val angle = Math.toRadians(style.angleDegrees.toDouble()).toFloat()
                val facing = gradient[0] * cos(angle) + gradient[1] * sin(angle)
                val directional = pow(abs(facing), max(style.falloff, 0.001f))
                directional * stroke * material.highlightAlpha
            }

            is GlassHighlight.Ambient -> {
                val angle = Math.toRadians(style.angleDegrees.toDouble()).toFloat()
                val facing = gradient[0] * cos(angle) + gradient[1] * sin(angle)
                val directional = pow(abs(facing), max(style.falloff, 0.001f))
                val bright = if (facing >= 0f) 1f else 0f
                directional * stroke * material.highlightAlpha * bright
            }

            is GlassHighlight.Plain -> {
                val colorAlpha = ((style.color ushr 24) and 0xFF) / 255f
                stroke * material.highlightAlpha * colorAlpha
            }
        }
    }

    /** Inner shadow darkening at a pixel, 0..1. */
    private fun innerShadowAt(
        x: Float,
        y: Float,
        geometry: GlassShapeGeometry,
        material: GlassMaterial,
    ): Float {
        val inner = material.innerShadow
        if (inner.alpha <= 0.0005f || inner.radiusPx <= 0.0005f) return 0f
        val clip = coverageOf(geometry.signedDistance(x, y))
        val shiftedSd = geometry.signedDistance(x, y - inner.offsetYPx)
        val sigma = max(inner.radiusPx, 0.5f)
        val t = ((shiftedSd + sigma) / (2f * sigma)).coerceIn(0f, 1f)
        val ring = t * t * (3f - 2f * t)
        return clip * ring * inner.alpha
    }

    private fun erfApprox(value: Float): Float {
        val x = abs(value)
        val t = 1f / (1f + 0.47047f * x)
        val y = 1f - (((0.3480242f * t - 0.0958798f) * t + 0.7478556f) * t * exp(-x * x))
        return if (value < 0f) -y else y
    }

    private fun pow(base: Float, exponent: Float): Float =
        Math.pow(base.toDouble(), exponent.toDouble()).toFloat()

    private fun mix(start: Float, stop: Float, fraction: Float): Float =
        start + (stop - start) * fraction
}
