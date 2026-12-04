package io.github.luckylca.liquidglass.core.shader

import android.graphics.RenderEffect
import android.graphics.RuntimeShader

/** One-pass AGSL implementation of the pinned WebGL 16-tap Gaussian-disc blur. */
internal class ReferenceGaussianDiscBackdropBlur private constructor(
    private val shader: RuntimeShader,
    width: Float,
    height: Float,
    effect: RenderEffect,
) {
    public var effect: RenderEffect = effect
        private set

    private var cachedWidth: Float = width
    private var cachedHeight: Float = height

    /**
     * Rebinds clamp bounds and rebuilds [effect] when the expanded backdrop size
     * changes; RenderEffect snapshots RuntimeShader uniforms at creation time,
     * so updating `SIZE` in place leaves resized surfaces drawing stale bounds.
     */
    public fun updateSize(width: Float, height: Float): Boolean {
        if (cachedWidth == width && cachedHeight == height) return false
        cachedWidth = width
        cachedHeight = height
        shader.setFloatUniform(ReferenceBackdropBlurShader.SIZE, width, height)
        effect = RenderEffect.createRuntimeShaderEffect(shader, ReferenceBackdropBlurShader.CONTENT)
        return true
    }

    internal companion object {
        public fun create(radiusPx: Float, width: Float, height: Float): ReferenceGaussianDiscBackdropBlur {
            val shader = RuntimeShader(ReferenceBackdropBlurShader.SOURCE)
            shader.setFloatUniform(ReferenceBackdropBlurShader.RADIUS, radiusPx)
            shader.setFloatUniform(ReferenceBackdropBlurShader.SIZE, width, height)
            val effect = RenderEffect.createRuntimeShaderEffect(shader, ReferenceBackdropBlurShader.CONTENT)
            return ReferenceGaussianDiscBackdropBlur(shader, width, height, effect)
        }
    }
}
