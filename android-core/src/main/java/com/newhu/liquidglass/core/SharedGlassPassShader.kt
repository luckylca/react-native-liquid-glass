package com.newhu.liquidglass.core

/**
 * Multi-shape AGSL for single-pass glass compositing.
 *
 * Every glass surface used to replay the whole provider display list through its
 * own RuntimeShader. Measured on 23117RK66C that replay was the dominant CPU
 * cost, and an extra full-screen GPU pass measured as free. This shader evaluates
 * all rounded-rectangle glass shapes in one pass over one recorded scene.
 *
 * Deliberately limited to plain rounded rectangles. Capsules, circles and the G2
 * corner family keep the per-surface renderer, which already matches the
 * reference fixture; nothing here is a substitute for that path.
 *
 * Optics follow the same rules as ReferenceParityGlassShader: depth from the
 * negative shape distance, `circleMap` falloff on the displacement, rounded-rect
 * gradient for the sampling direction, and channel-split dispersion.
 */
object SharedGlassPassShader {
    const val MAX_SHAPES = 16

    const val RECT = "uRect"
    const val PARAMS = "uParams"
    const val COLOR = "uColor"
    const val STYLE = "uStyle"
    const val COUNT = "uCount"
    const val SIZE = "uSize"
    const val ORIGIN = "uOrigin"

    val SOURCE = """
uniform shader content;
uniform float2 uSize;
uniform float2 uOrigin;
uniform int uCount;
uniform float4 uRect[$MAX_SHAPES];
uniform float4 uParams[$MAX_SHAPES];
uniform float4 uColor[$MAX_SHAPES];
uniform float4 uStyle[$MAX_SHAPES];

float circleMap(float x) {
    float v = clamp(x, 0.0, 1.0);
    return 1.0 - sqrt(max(1.0 - v * v, 0.0));
}

float sdRoundRect(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + float2(radius);
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - radius;
}

float2 gradRoundRect(float2 p, float2 halfSize, float radius) {
    float2 corner = abs(p) - (halfSize - float2(radius));
    float2 direction;
    if (corner.x >= 0.0 || corner.y >= 0.0) {
        float2 outside = max(corner, float2(0.0));
        float outsideLength = length(outside);
        if (outsideLength < 1e-6) return float2(0.0);
        direction = outside / outsideLength;
    } else {
        float horizontal = step(corner.y, corner.x);
        direction = float2(horizontal, 1.0 - horizontal);
    }
    return direction * sign(p);
}

half4 main(float2 p) {
    half4 base = content.eval(p);
    float3 col = float3(base.rgb);
    float alpha = float(base.a);
    for (int i = 0; i < $MAX_SHAPES; i++) {
        if (i >= uCount) break;
        float4 rect = uRect[i];
        float2 halfSize = rect.zw * 0.5;
        float2 center = rect.xy + halfSize;
        // Shapes are in provider coordinates, p is local to the pass node.
        float2 world = p + uOrigin;
        float2 local = world - center;
        if (abs(local.x) > halfSize.x || abs(local.y) > halfSize.y) continue;

        float radius = min(uParams[i].x, min(halfSize.x, halfSize.y));
        float refractionHeight = max(uParams[i].y, 1.0);
        float refractionAmount = uParams[i].z;
        float dispersion = uParams[i].w;

        float distance = sdRoundRect(local, halfSize, radius);
        float depth = clamp(-distance / refractionHeight, 0.0, 1.0);
        float falloff = 1.0 - circleMap(depth);
        float2 direction = gradRoundRect(local, halfSize, radius);
        float2 sampled = world + direction * refractionAmount * falloff;

        float3 glass;
        if (dispersion > 0.01) {
            float2 shift = direction * refractionAmount * falloff * dispersion;
            glass = float3(
                content.eval(sampled - uOrigin + shift).r,
                content.eval(sampled - uOrigin).g,
                content.eval(sampled - uOrigin - shift).b
            );
        } else {
            glass = float3(content.eval(sampled - uOrigin).rgb);
        }

        float saturation = uStyle[i].z;
        float luminance = dot(glass, float3(0.2126, 0.7152, 0.0722));
        glass = mix(float3(luminance), glass, saturation);

        float4 surface = uColor[i];
        glass = mix(glass, surface.rgb, surface.a);

        // Rim highlight: brightest right at the outline, fading inward.
        float rimWidth = max(uStyle[i].y * refractionHeight, 1.0);
        float rim = 1.0 - smoothstep(0.0, rimWidth, abs(distance));
        glass += rim * uStyle[i].x;

        col = glass;
        alpha = max(alpha, 0.0);
    }
    return half4(float4(col, alpha));
}
"""
}
