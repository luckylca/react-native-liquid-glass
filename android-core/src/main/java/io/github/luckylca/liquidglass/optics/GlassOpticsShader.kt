package io.github.luckylca.liquidglass.optics

/**
 * The single production optical shader.
 *
 * One AGSL entry point covers what the pinned references split across an element
 * pass, a rim-highlight post pass, an inner-shadow pass, a glow pass and a
 * separate outer-shadow quad. They are merged here because each of those passes
 * re-ran the same distance field and re-sampled the same backdrop: on a page with
 * a card, a search bar and a tab bar that meant four full ScreenRecord replays per
 * surface per frame. Merging does not change any of the arithmetic; every term
 * below is the reference's own, in the reference's order.
 *
 * Order of operations, matching the reference element shader:
 *   1. shape distance and coverage (G2 when available)
 *   2. refracted sample coordinate, optionally with the depth term
 *   3. seven-tap dispersion OR a single sample
 *   4. colour controls (brightness, contrast, saturation)
 *   5. tint as a Hue blend then a 75% overlay
 *   6. surface colour
 *   7. rim highlight (separate uniform so its blend stays additive)
 *   8. inner shadow
 *   9. premultiplied output
 *
 * The outer shadow is a separate shader invocation over an expanded quad, because
 * it must be composited *under* the backdrop sample; folding it in would force the
 * whole element to be opaque.
 */
internal object GlassOpticsShader {

    const val CONTENT = "content"

    // Geometry.
    const val ORIGIN = "origin"
    const val SCENE_ORIGIN = "sceneOrigin"
    const val SCENE_SCALE = "sceneScale"
    const val RADIUS = "radius"
    const val HALF_SIZE = "halfSize"
    const val CONTENT_SCALE = "contentScale"
    const val CONTENT_OFFSET = "contentOffset"
    const val LAYER_SCALE = "layerScale"
    const val PRESS_GLOW = "pressGlow"

    // Optics.
    const val REFRACTION_HEIGHT = "refractionHeight"
    const val REFRACTION_AMOUNT = "refractionAmount"
    const val DEPTH_EFFECT = "depthEffect"
    const val DISPERSION = "dispersion"
    const val INTERACTION_PROGRESS = "interactionProgress"

    // Colour.
    const val BRIGHTNESS = "brightness"
    const val CONTRAST = "contrast"
    const val SATURATION = "saturation"
    const val TINT = "tint"
    const val SURFACE_COLOR = "surfaceColor"

    // Lighting.
    const val HIGHLIGHT_STYLE = "highlightStyle"
    const val HIGHLIGHT_COLOR = "highlightColor"
    const val HIGHLIGHT_ANGLE = "highlightAngle"
    const val HIGHLIGHT_FALLOFF = "highlightFalloff"
    const val HIGHLIGHT_WIDTH = "highlightWidth"
    const val HIGHLIGHT_ALPHA = "highlightAlpha"
    const val INNER_SHADOW = "innerShadow"

    // Diagnostics.
    const val DEBUG_STAGE = "debugStage"

    // Outer shadow pass (separate RuntimeShader drawn beneath the surface).
    const val OUTER_SHADOW = "outerShadow"
    const val OUTER_SHADOW_COLOR = "outerShadowColor"

    /** Ten G2 control points as float2 uniforms, matching [G2Corner]. */
    val G2_POINTS: List<String> = (0 until 10).map { "g2Point$it" }

    /** Diagnostic stage selectors, used by the parity harness. */
    object DebugStage {
        const val FINAL = 0f
        const val SHAPE_MASK = 1f
        const val SDF = 2f
        const val DISPLACEMENT = 3f
        const val DISPERSION = 4f
        const val COLOR = 5f
        const val HIGHLIGHT = 6f
        const val INNER_SHADOW = 7f
        const val BACKDROP = 8f
        const val MATERIAL = 9f
        const val HIGHLIGHT_MASK = 10f
        const val DISPLACEMENT_VECTOR = 11f
        const val OUTER_SHADOW = 12f
        const val FINAL_ALPHA = 13f
    }

    val SOURCE: String = """
uniform shader $CONTENT;

uniform float2 $ORIGIN;
uniform float2 $SCENE_ORIGIN;
uniform float2 $SCENE_SCALE;
uniform float $RADIUS;
uniform float2 $HALF_SIZE;
uniform float2 $CONTENT_SCALE;
uniform float2 $CONTENT_OFFSET;
uniform float2 $LAYER_SCALE;

uniform float $REFRACTION_HEIGHT;
uniform float $REFRACTION_AMOUNT;
uniform float $DEPTH_EFFECT;
uniform float $DISPERSION;
uniform float $INTERACTION_PROGRESS;

uniform float $BRIGHTNESS;
uniform float $CONTRAST;
uniform float $SATURATION;
uniform float4 $TINT;
uniform float4 $SURFACE_COLOR;

uniform float $HIGHLIGHT_STYLE;
uniform float4 $HIGHLIGHT_COLOR;
uniform float $HIGHLIGHT_ANGLE;
uniform float $HIGHLIGHT_FALLOFF;
uniform float $HIGHLIGHT_WIDTH;
uniform float $HIGHLIGHT_ALPHA;
uniform float4 $INNER_SHADOW;

uniform float $DEBUG_STAGE;
${G2_POINTS.mapIndexed { index, name -> "uniform float2 $name;" }.joinToString("\n")}

// --- distance field -------------------------------------------------------
//
// `circleMap` is the reference's displacement ramp. It is deliberately not a
// linear ramp: 1 - sqrt(1 - x^2) has infinite slope at x = 0 and zero slope at
// x = 1, so the refraction is strongest right at the rim and eases to nothing at
// the inner boundary of the band. A linear ramp produces a hard crease where the
// band ends; this is what makes the edge read as a curved surface.

float circleMap(float x) {
    float v = clamp(x, 0.0, 1.0);
    return 1.0 - sqrt(max(1.0 - v * v, 0.0));
}

float2 bezier(float2 a, float2 b, float2 c, float2 d, float t) {
    float u = 1.0 - t;
    return u * u * u * a + 3.0 * u * u * t * b + 3.0 * u * t * t * c + t * t * t * d;
}

float2 bezierD1(float2 a, float2 b, float2 c, float2 d, float t) {
    float u = 1.0 - t;
    return 3.0 * u * u * (b - a) + 6.0 * u * t * (c - b) + 3.0 * t * t * (d - c);
}

float2 bezierD2(float2 a, float2 b, float2 c, float2 d, float t) {
    return 6.0 * (1.0 - t) * (c - 2.0 * b + a) + 6.0 * t * (d - 2.0 * c + b);
}

// Newton projection onto one cubic, five iterations from the chord estimate.
// Five is enough for sub-0.01px on the curvature range a corner can have; more
// iterations cost per-pixel time and buy nothing.
float2 nearestOnBezier(float2 p, float2 a, float2 b, float2 c, float2 d, out float2 tangent) {
    float2 chord = d - a;
    float t = clamp(dot(p - a, chord) / max(dot(chord, chord), 1e-5), 0.0, 1.0);
    for (int i = 0; i < 5; i++) {
        float2 q = bezier(a, b, c, d, t) - p;
        float2 d1 = bezierD1(a, b, c, d, t);
        float2 d2 = bezierD2(a, b, c, d, t);
        float denominator = dot(d1, d1) + dot(q, d2);
        if (abs(denominator) > 1e-5) {
            t = clamp(t - dot(q, d1) / denominator, 0.0, 1.0);
        }
    }
    tangent = bezierD1(a, b, c, d, t);
    return bezier(a, b, c, d, t);
}

// Analytic rounded rectangle, used for the flat edge region and for the cases
// where the G2 solve is degenerate (a true rectangle or a full circle).
float sdRoundedRect(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
}

// The reference's optical gradient. Note it uses `gradRadius`, not the true
// corner radius: clamping the radius to 1.5r changes where the gradient turns
// diagonal, which is what keeps the highlight from pinching at the corners.
float2 gradRoundedRect(float2 p, float2 halfSize, float radius) {
    float2 corner = abs(p) - (halfSize - float2(radius));
    if (corner.x >= 0.0 || corner.y >= 0.0) {
        float2 outside = max(corner, float2(0.0));
        float outsideLength = length(outside);
        if (outsideLength < 1e-6) return float2(0.0);
        return sign(p) * (outside / outsideLength);
    }
    float horizontal = step(corner.y, corner.x);
    return sign(p) * float2(horizontal, 1.0 - horizontal);
}

// G2 signed distance and outward normal. The corner is solved on the three
// Beziers only when the point is inside the corner box; everywhere else the
// analytic rectangle is exact, which keeps the common case cheap.
float g2SdfFast(float2 p, float2 halfSize, float radius, float interiorCutoff, out float2 normal) {
    // A zero radius is a plain rectangle, and a radius equal to the short half
    // axis is a circle. Both collapse the corner curve: with radius == halfHeight
    // the control points coincide and the Bezier solve becomes ill-conditioned
    // exactly where every pixel of a circular button lives. The CPU side
    // short-circuits these, and the shader has to agree or the two disagree along
    // the whole rim of every capsule and circle in the product.
    float maxRadius = min(halfSize.x, halfSize.y);
    if (radius < 0.001) {
        normal = gradRoundedRect(p, halfSize, max(radius, 0.001));
        return sdRoundedRect(p, halfSize, radius);
    }
    // A maximum-radius shape is a circle when square and a capsule when non-square.
    // Both use the reference's analytic rounded-rect SDF. Sending a capsule's cap
    // pixels through the G2 Bezier solve bends the optical distance field away from
    // the circular arc and makes the lower refraction/highlight band visibly thick.
    if (abs(halfSize.x - halfSize.y) <= 0.001 && radius >= maxRadius - 0.001) {
        normal = p / max(length(p), 1e-5);
        return length(p) - maxRadius;
    }
    if (radius >= maxRadius - 0.001) {
        normal = gradRoundedRect(p, halfSize, radius);
        return sdRoundedRect(p, halfSize, radius);
    }
    float2 q = abs(p);
    float2 s = sign(p);
    float2 c0 = ${G2_POINTS[0]};
    float2 c9 = ${G2_POINTS[9]};
    if (q.x <= c0.x || q.y <= c9.y) {
        normal = gradRoundedRect(p, halfSize, radius);
        return sdRoundedRect(p, halfSize, radius);
    }
    if (interiorCutoff > 0.0) {
        float2 chordVec = c9 - c0;
        float chordLen = length(chordVec);
        if (chordLen > 1e-4) {
            float2 chordN = float2(c0.y - c9.y, c9.x - c0.x) / chordLen;
            float chordSd = dot(q - c0, chordN);
            if (chordSd < -interiorCutoff) {
                normal = chordN * s;
                return chordSd;
            }
        }
    }
    float2 t0;
    float2 t1;
    float2 t2;
    float2 closest = nearestOnBezier(q, ${G2_POINTS[0]}, ${G2_POINTS[1]}, ${G2_POINTS[2]}, ${G2_POINTS[3]}, t0);
    float best = dot(q - closest, q - closest);
    float2 candidate = nearestOnBezier(q, ${G2_POINTS[3]}, ${G2_POINTS[4]}, ${G2_POINTS[5]}, ${G2_POINTS[6]}, t1);
    float candidateDistance = dot(q - candidate, q - candidate);
    if (candidateDistance < best) { best = candidateDistance; closest = candidate; t0 = t1; }
    candidate = nearestOnBezier(q, ${G2_POINTS[6]}, ${G2_POINTS[7]}, ${G2_POINTS[8]}, ${G2_POINTS[9]}, t2);
    candidateDistance = dot(q - candidate, q - candidate);
    if (candidateDistance < best) { best = candidateDistance; closest = candidate; t0 = t2; }
    // Sign from the cross product of the tangent and the offset. Positive means
    // the point is on the outward side for this corner's traversal direction.
    float cross = t0.x * (q.y - closest.y) - t0.y * (q.x - closest.x);
    bool inside = cross < 0.0;
    float distance = sqrt(max(best, 0.0));
    float2 outward = distance > 1e-5
        ? (inside ? normalize(closest - q) : normalize(q - closest))
        : normalize(float2(-t0.y, t0.x));
    // The corner was solved in the positive quadrant, so the normal has to be
    // mirrored back for points left of or below the centre.
    normal = outward * s;
    return inside ? -distance : distance;
}

float g2Sdf(float2 p, float2 halfSize, float radius, out float2 normal) {
    return g2SdfFast(p, halfSize, radius, -1.0, normal);
}

// --- colour ---------------------------------------------------------------

// Straight port of ColorFilter.kt colorControlsColorFilter, unnormalised: the
// reference works in 0..255 and its brightness offset is in those units.
float3 applyColorControls(float3 color, float brightness, float contrast, float saturation) {
    float invSat = 1.0 - saturation;
    float r = 0.213 * invSat;
    float g = 0.715 * invSat;
    float b = 0.072 * invSat;
    float t = 0.5 - contrast * 0.5 + brightness;
    float cs = contrast * saturation;
    float cr = contrast * r;
    float cg = contrast * g;
    float cb = contrast * b;
    return float3(
        (cr + cs) * color.r + cg * color.g + cb * color.b + t,
        cr * color.r + (cg + cs) * color.g + cb * color.b + t,
        cr * color.r + cg * color.g + (cb + cs) * color.b + t
    );
}

float3 rgbToHsv(float3 c) {
    float maxC = max(c.r, max(c.g, c.b));
    float minC = min(c.r, min(c.g, c.b));
    float delta = maxC - minC;
    float hue = 0.0;
    if (delta > 1e-6) {
        if (maxC == c.r) hue = mod((c.g - c.b) / delta, 6.0);
        else if (maxC == c.g) hue = (c.b - c.r) / delta + 2.0;
        else hue = (c.r - c.g) / delta + 4.0;
        hue = mod(hue / 6.0, 1.0);
    }
    return float3(hue, maxC < 1e-6 ? 0.0 : delta / maxC, maxC);
}

float3 hsvToRgb(float3 c) {
    float h = c.x * 6.0;
    float s = c.y;
    float v = c.z;
    float i = floor(h);
    float f = h - i;
    float p = v * (1.0 - s);
    float q = v * (1.0 - s * f);
    float t = v * (1.0 - s * (1.0 - f));
    i = mod(i, 6.0);
    if (i < 1.0) return float3(v, t, p);
    if (i < 2.0) return float3(q, v, p);
    if (i < 3.0) return float3(p, v, t);
    if (i < 4.0) return float3(p, q, v);
    if (i < 5.0) return float3(t, p, v);
    return float3(v, p, q);
}

// Skia's BlendMode.Hue: the destination keeps its saturation and value, the
// source supplies only the hue.
float3 blendHue(float3 destination, float3 source) {
    float3 dst = rgbToHsv(destination);
    float3 src = rgbToHsv(source);
    return hsvToRgb(float3(src.x, dst.y, dst.z));
}

// Premultiplied input, straight rgb out. A zero-alpha texel has no colour to
// recover, so it contributes black rather than dividing by zero.
float3 unpremultiply(float4 color) {
    return color.a > 1e-4 ? color.rgb / color.a : float3(0.0);
}

// The reference's edge antialiasing: one pixel of coverage across the boundary,
// expressed against the distance field so it stays correct at any scale.
float coverageOf(float sd) {
    return 1.0 - smoothstep(-0.5, 0.5, sd);
}

// Content scale is the knob-press contraction: the sampled backdrop shrinks
// toward the surface centre while the silhouette grows. Applying it to the
// sample coordinate and not to the distance field is what separates the two
// effects, exactly as the reference does.
float2 mapContentCoord(float2 coord, float2 center, float2 scale) {
    if (scale.x < 0.999 || scale.y < 0.999) {
        return center + (coord - center) * scale;
    }
    return coord;
}


// Abramowitz & Stegun 7.1.26, max error 2.5e-5. The inner shadow and the
// highlight stroke both need the Gaussian's integral, and this is far cheaper
// than a lookup table or a numeric integration per pixel.
float erfApprox(float value) {
    float x = abs(value);
    float t = 1.0 / (1.0 + 0.47047 * x);
    float y = 1.0 - (((0.3480242 * t - 0.0958798) * t + 0.7478556) * t * exp(-x * x));
    return sign(value) * y;
}

// AGSL entry point. `coord` is the fragment position in the shader's own space,
// which for a runtime shader effect is the content node's coordinate system.
// The return type is not optional: a `void main()` is accepted by the Kotlin
// string and rejected by the driver, which is why this is verified by compiling
// the source on a device rather than by reading it.
half4 main(float2 coord) {
    float2 hs = max($HALF_SIZE, float2(1e-3));
    float2 shapeCenter = $ORIGIN + hs;
    // The render node's graphics layer scales the glass around its centre, so a
    // fragment of the layer maps to scene space by dividing out the layer scale.
    float2 nodeScale = max(abs($LAYER_SCALE), float2(1e-4));
    float2 scaledLocal = coord - shapeCenter;
    float2 local = scaledLocal / nodeScale;
    if ($DEBUG_STAGE > 7.5 && $DEBUG_STAGE < 8.5) {
        return half4($CONTENT.eval(coord + $SCENE_ORIGIN));
    }

    float preHlHalf = max(ceil($HIGHLIGHT_WIDTH), 0.5);
    float preHlSigma = max($HIGHLIGHT_WIDTH * 0.5, 0.35);
    float preInnerSigma = max($INNER_SHADOW.y, 0.5);
    float fastInteriorCutoff = $DEBUG_STAGE < 0.5
        ? (max($REFRACTION_HEIGHT, max(preHlHalf + 4.0 * preHlSigma, preInnerSigma + abs($INNER_SHADOW.z))) + 2.0)
        : -1.0;

    float2 normal;
    float sd = g2SdfFast(local, hs, $RADIUS, fastInteriorCutoff, normal);
    float coverage = coverageOf(sd);
    if ($DEBUG_STAGE > 0.5 && $DEBUG_STAGE < 1.5) {
        return half4(coverage, coverage, coverage, 1.0);
    }
    if ($DEBUG_STAGE > 1.5 && $DEBUG_STAGE < 2.5) {
        // Encode the signed distance into 0..1 around a zero crossing at 0.5 so
        // the harness can recover the field.
        float encoded = clamp(0.5 + sd / (2.0 * max(hs.x, 1.0)), 0.0, 1.0);
        return half4(encoded, encoded, encoded, 1.0);
    }

    // Press squashes the silhouette toward the surface and deepens the band.
    // Scaling the distance field's input rather than the sample coordinate keeps
    // the shape, the edge distance and the refraction band in step.
    float strokeHalf = max(ceil($HIGHLIGHT_WIDTH), 0.5);
    float highlightSigma = max($HIGHLIGHT_WIDTH * 0.5, 0.35);
    float highlightMargin = strokeHalf + 4.0 * highlightSigma;
    bool highlightActive = $HIGHLIGHT_STYLE > -0.5 && $HIGHLIGHT_ALPHA > 0.001;
    bool inHighlightBand = highlightActive && abs(sd) <= highlightMargin;
    // Fast-path skip outside the silhouette and beyond the blurred rim highlight
    // tail (~4 sigma). Padding around expanded RenderNodes can be 30-45% of total area.
    if ($DEBUG_STAGE < 0.5 && coverage <= 0.0005 && !inHighlightBand) {
        return half4(0.0);
    }

    float press = clamp($INTERACTION_PROGRESS, 0.0, 1.0);
    float depth = max(-sd, 0.0);

    float displacement = 0.0;
    if ($REFRACTION_HEIGHT > 0.5 && depth < $REFRACTION_HEIGHT) {
        displacement = circleMap(1.0 - depth / $REFRACTION_HEIGHT) * $REFRACTION_AMOUNT *
            (1.0 + 0.30 * press);
    }
    if ($DEBUG_STAGE > 2.5 && $DEBUG_STAGE < 3.5) {
        float magnitude = abs(displacement) / max(abs($REFRACTION_AMOUNT), 1e-3);
        return half4(magnitude, magnitude, magnitude, 1.0);
    }

    // Direction of the refraction. The reference deliberately uses the analytic
    // rectangle gradient here even when the mask is G2: the corner curvature
    // change is sub-pixel over the gradient radius, and the analytic gradient
    // has no numerical noise at the exact corner tangent points.
    // Inside the flat interior (zero refraction and outside rim band), skip gradient & depth math.
    float2 gradient = float2(0.0);
    bool needsGradient = abs(displacement) > 0.0001 || inHighlightBand || ($DEBUG_STAGE > 9.5 && $DEBUG_STAGE < 10.5);
    if (needsGradient) {
        float gradRadius = min($RADIUS * 1.5, min(hs.x, hs.y));
        gradient = gradRoundedRect(local, hs, gradRadius);
        if ($DEPTH_EFFECT > 0.5 && abs(displacement) > 0.0001) {
            float lengthLocal = length(local);
            if (lengthLocal > 1e-6) {
                float2 sum = gradient + local / lengthLocal;
                float sumLength = length(sum);
                if (sumLength > 1e-6) gradient = sum / sumLength;
            }
        }
    }
    float2 offset = gradient * displacement;
    if ($DEBUG_STAGE > 9.5 && $DEBUG_STAGE < 10.5) {
        float rootTwoSigma = 1.41421356 * highlightSigma;
        // The pinned mask clips the centered stroke to the shape before applying
        // its blur. Only the inner half contributes; including the outer half
        // makes this edge visibly brighter and thicker than the reference.
        float stroke = 0.5 * (erfApprox((-sd) / rootTwoSigma) - erfApprox((-strokeHalf - sd) / rootTwoSigma));
        float facing = dot(gradient, float2(cos($HIGHLIGHT_ANGLE), sin($HIGHLIGHT_ANGLE)));
        float directional = pow(abs(facing), max($HIGHLIGHT_FALLOFF, 0.001));
        float mask = stroke * directional * $HIGHLIGHT_ALPHA;
        return half4(mask, mask, mask, 1.0);
    }
    if ($DEBUG_STAGE > 10.5 && $DEBUG_STAGE < 11.5) {
        float2 normalizedOffset = offset / max(abs($REFRACTION_AMOUNT), 1e-3);
        float magnitude = abs(displacement) / max(abs($REFRACTION_AMOUNT), 1e-3);
        return half4(
            normalizedOffset.x * 0.5 + 0.5,
            normalizedOffset.y * 0.5 + 0.5,
            magnitude,
            coverage
        );
    }

    // Sample in scene space: undo the layer scale, then apply content scale and
    // the explicit content offset the bridge supplies for nested captures.
    float2 sceneCoord = shapeCenter + (local + offset) * nodeScale;
    sceneCoord = shapeCenter + (sceneCoord - shapeCenter) * $SCENE_SCALE;
    float2 sampleCoord = mapContentCoord(sceneCoord, shapeCenter, $CONTENT_SCALE) + $CONTENT_OFFSET + $SCENE_ORIGIN;

    float3 rgb;
    float alpha;
    if (coverage <= 0.0005) {
        // The body is bounded by the silhouette, but the reference blurs the
        // already-clipped rim mask as a separate post-pass. Its soft tail can
        // extend beyond that silhouette and must survive this shader invocation.
        rgb = float3(0.0);
        alpha = 0.0;
    } else if ($DISPERSION > 0.5 && abs(displacement) > 0.001) {
        // Seven-tap spectral split. The intensity term vanishes on the axes and
        // peaks in the quadrants, which is why the reference's dispersion shows
        // at the corners and not along the flat edges.
        float intensity = (local.x * local.y) / max(hs.x * hs.y, 1e-4);
        float2 dispersed = offset * $LAYER_SCALE * $SCENE_SCALE * intensity;
        float4 sRed = float4($CONTENT.eval(sampleCoord + dispersed));
        float4 sOrange = float4($CONTENT.eval(sampleCoord + dispersed * (2.0 / 3.0)));
        float4 sYellow = float4($CONTENT.eval(sampleCoord + dispersed * (1.0 / 3.0)));
        float4 sGreen = float4($CONTENT.eval(sampleCoord));
        float4 sCyan = float4($CONTENT.eval(sampleCoord - dispersed * (1.0 / 3.0)));
        float4 sBlue = float4($CONTENT.eval(sampleCoord - dispersed * (2.0 / 3.0)));
        float4 sPurple = float4($CONTENT.eval(sampleCoord - dispersed));
        float3 red = unpremultiply(sRed);
        float3 orange = unpremultiply(sOrange);
        float3 yellow = unpremultiply(sYellow);
        float3 green = unpremultiply(sGreen);
        float3 cyan = unpremultiply(sCyan);
        float3 blue = unpremultiply(sBlue);
        float3 purple = unpremultiply(sPurple);
        rgb = float3(
            red.r / 3.5 + orange.r / 3.5 + yellow.r / 3.5 + purple.r / 7.0,
            orange.g / 7.0 + yellow.g / 3.5 + green.g / 3.5 + cyan.g / 3.5,
            cyan.b / 3.0 + blue.b / 3.0 + purple.b / 3.0
        );
        alpha = (sRed.a + sOrange.a + sYellow.a + sGreen.a + sCyan.a + sBlue.a + sPurple.a) / 7.0;
    } else {
        float4 source = float4($CONTENT.eval(sampleCoord));
        rgb = unpremultiply(source);
        alpha = source.a;
    }
    if ($DEBUG_STAGE > 3.5 && $DEBUG_STAGE < 4.5) {
        return half4(rgb * coverage, coverage * alpha);
    }

    if (abs($BRIGHTNESS) > 0.0001 || abs($CONTRAST - 1.0) > 0.0001 || abs($SATURATION - 1.0) > 0.0001) {
        rgb = applyColorControls(rgb, $BRIGHTNESS, $CONTRAST, $SATURATION);
    }
    if ($DEBUG_STAGE > 4.5 && $DEBUG_STAGE < 5.5) {
        return half4(rgb * coverage * alpha, coverage * alpha);
    }

    // Two-step tint: hue blend first, then a 75% overlay. Doing it in one mix
    // loses the reference's characteristic "dyed but still glass" look, because
    // the plain overlay pulls the saturation toward the tint's.
    float4 tintColor = $TINT;
    if (tintColor.a > 0.001) {
        rgb = mix(rgb, blendHue(rgb, tintColor.rgb), tintColor.a);
        rgb = mix(rgb, tintColor.rgb, 0.75 * tintColor.a);
    }

    float4 surface = $SURFACE_COLOR;
    float surfaceAlpha = clamp(surface.a, 0.0, 1.0);
    float sampledAlpha = clamp(alpha, 0.0, 1.0);
    float3 premultiplied = rgb * sampledAlpha * (1.0 - surfaceAlpha) + surface.rgb * surfaceAlpha;
    float outputAlpha = surfaceAlpha + sampledAlpha * (1.0 - surfaceAlpha);
    if (coverage <= 0.0005) {
        premultiplied = float3(0.0);
        outputAlpha = 0.0;
    }
    if ($DEBUG_STAGE > 8.5 && $DEBUG_STAGE < 9.5) {
        return half4(premultiplied * coverage, outputAlpha * coverage);
    }

    // --- rim highlight ----------------------------------------------------
        // A centered stroke is blurred, then clipped to the shape. Integrating the
        // full symmetric stroke band is the one-dimensional Gaussian convolution;
        // coverage applies the reference's post-blur outline clip. Integrating only
        // the inner half and leaving the tail unclipped made a bright halo outside
        // the capsule and changed the lower rim thickness.
    float3 rimContribution = float3(0.0);
    float rimSourceAlpha = 0.0;
    if (inHighlightBand) {
        float rootTwoSigma = 1.41421356 * highlightSigma;
        float stroke = 0.5 * (
            erfApprox((strokeHalf - sd) / rootTwoSigma) -
            erfApprox((-strokeHalf - sd) / rootTwoSigma)
        );
        stroke *= coverage;
        if (stroke > 0.0005) {
            float facing = dot(gradient, float2(cos($HIGHLIGHT_ANGLE), sin($HIGHLIGHT_ANGLE)));
            float directional = pow(abs(facing), max($HIGHLIGHT_FALLOFF, 0.001));
            float strokeAlpha = stroke * $HIGHLIGHT_ALPHA;
            float3 highlightRgb;
            float lightAlpha;
            if ($HIGHLIGHT_STYLE < 0.5) {
                // Default: Plus blend ; an additive contribution, so the colour
                // is premultiplied by the directional intensity.
                lightAlpha = directional * strokeAlpha;
                rimContribution = $HIGHLIGHT_COLOR.rgb * lightAlpha;
            } else if ($HIGHLIGHT_STYLE < 1.5) {
                // Ambient: bright side adds, dark side removes. SrcOver in the
                // reference, expressed here on the premultiplied result.
                float brightSide = step(0.0, facing);
                lightAlpha = directional * strokeAlpha;
                float3 sideColour = brightSide > 0.5 ? $HIGHLIGHT_COLOR.rgb : float3(0.0);
                if (coverage > 0.0005) {
                    premultiplied = premultiplied * (1.0 - lightAlpha) + sideColour * lightAlpha;
                    outputAlpha = outputAlpha * (1.0 - lightAlpha) + lightAlpha;
                } else {
                    rimContribution = sideColour * lightAlpha;
                    rimSourceAlpha = lightAlpha;
                }
            } else {
                // Plain: an even stroke, no directional term.
                lightAlpha = strokeAlpha * 0.38;
                rimContribution = $HIGHLIGHT_COLOR.rgb * lightAlpha;
            }
        }
    }
    if ($DEBUG_STAGE > 5.5 && $DEBUG_STAGE < 6.5) {
        return half4(premultiplied * coverage + rimContribution, outputAlpha * coverage + rimSourceAlpha);
    }

    // --- inner shadow -----------------------------------------------------
    // The shape shifted by the offset defines where the darkening falls off; the
    // original shape clips it, so the shadow only darkens the interior. The
    // reference's sigma is the radius itself, not radius/3.
    float innerAlpha = 0.0;
    float innerSigma = max($INNER_SHADOW.y, 0.5);
    if ($INNER_SHADOW.x > 0.0005 && sd >= -innerSigma - abs($INNER_SHADOW.z) - 0.5) {
        float2 shiftedNormal;
        float shiftedSd = g2Sdf(local - float2(0.0, $INNER_SHADOW.z), hs, $RADIUS, shiftedNormal);
        float ring = smoothstep(-innerSigma, innerSigma, shiftedSd);
        innerAlpha = coverage * ring * $INNER_SHADOW.x;
    }
    if ($DEBUG_STAGE > 6.5 && $DEBUG_STAGE < 7.5) {
        return half4(innerAlpha, innerAlpha, innerAlpha, 1.0);
    }
    if (innerAlpha > 0.0001) {
        premultiplied *= (1.0 - innerAlpha);
    }

    float outCoverage = outputAlpha * coverage;
    if ($DEBUG_STAGE > 12.5 && $DEBUG_STAGE < 13.5) {
        return half4(outCoverage, outCoverage, outCoverage, 1.0);
    }
    // The reference composites its post-blurred rim independently from the body
    // mask. Multiplying the rim by shape coverage here clips the blur tail back
    // to the original edge and makes the lower capsule rim visibly too narrow.
    return half4(premultiplied * coverage + rimContribution, outCoverage + rimSourceAlpha);
}

""".trimIndent()

    /**
     * Single-pass GPU outer drop shadow matching the G2/capsule/circle SDF.
     * Replaces per-shape CPU Bitmap rasterization and boxBlur pixel loops.
     */
    val OUTER_SHADOW_SOURCE: String by lazy {
        val distanceFieldFunctions = SOURCE
            .substringAfter("// --- distance field")
            .substringBefore("// --- colour")
        """
uniform float2 $ORIGIN;
uniform float $RADIUS;
uniform float2 $HALF_SIZE;
uniform float4 $OUTER_SHADOW;
uniform float4 $OUTER_SHADOW_COLOR;
${G2_POINTS.mapIndexed { index, name -> "uniform float2 $name;" }.joinToString("\n")}
// --- distance field$distanceFieldFunctions
half4 main(float2 coord) {
    float2 hs = max($HALF_SIZE, float2(1e-3));
    float2 local = coord - $ORIGIN - hs;
    float2 n;
    float elementSd = g2SdfFast(local, hs, $RADIUS, 1.5, n);
    if (elementSd <= -1.0) return half4(0.0);
    float sigma = max($OUTER_SHADOW.y / 3.0, 1.0);
    float shiftedSd = g2Sdf(local - float2(0.0, $OUTER_SHADOW.z), hs, $RADIUS, n);
    if (abs(shiftedSd) > sigma * 4.5) return half4(0.0);
    float outsideMask = smoothstep(-1.0, 1.0, elementSd);
    float gaussian = 0.5 * exp(-0.5 * shiftedSd * shiftedSd / (sigma * sigma));
    float alpha = clamp($OUTER_SHADOW.x * $OUTER_SHADOW_COLOR.a * gaussian * outsideMask, 0.0, 1.0);
    if (alpha <= 0.0005) return half4(0.0);
    return half4($OUTER_SHADOW_COLOR.rgb * alpha, alpha);
}
""".trimIndent()
    }

    /** Additive flat wash and pointer-following glow matching ReferenceButton. */
    val PRESS_GLOW_SOURCE: String by lazy {
        val distanceFieldFunctions = SOURCE
            .substringAfter("// --- distance field")
            .substringBefore("// --- colour")
        """
uniform float2 $ORIGIN;
uniform float $RADIUS;
uniform float2 $HALF_SIZE;
uniform float4 $PRESS_GLOW;
${G2_POINTS.mapIndexed { index, name -> "uniform float2 $name;" }.joinToString("\n")}
// --- distance field$distanceFieldFunctions
half4 main(float2 coord) {
    if ($PRESS_GLOW.x <= 0.001) return half4(0.0);
    float2 hs = max($HALF_SIZE, float2(1e-3));
    float2 local = coord - $ORIGIN - hs;
    float2 n;
    float sd = g2Sdf(local, hs, $RADIUS, n);
    float coverage = 1.0 - smoothstep(-0.5, 0.5, sd);
    if (coverage <= 0.001) return half4(0.0);
    float radius = max($PRESS_GLOW.y, 0.5);
    float distanceToPointer = distance(local, $PRESS_GLOW.zw);
    float glow = 1.0 - smoothstep(radius * 0.5, radius, distanceToPointer);
    float alpha = (0.08 + 0.15 * glow) * $PRESS_GLOW.x * coverage;
    return half4(alpha, alpha, alpha, alpha);
}
""".trimIndent()
    }
}
