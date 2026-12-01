package com.newhu.liquidglass.core.shader

import android.graphics.RenderEffect
import android.graphics.RuntimeShader

/** One-pass AGSL implementation of the pinned WebGL 16-tap Gaussian-disc blur. */
internal class ReferenceGaussianDiscBackdropBlur private constructor(
    private val shader: RuntimeShader,
    public val effect: RenderEffect,
) {
    public fun updateSize(width: Float, height: Float) {
        shader.setFloatUniform(ReferenceBackdropBlurShader.SIZE, width, height)
    }

    internal companion object {
        public fun create(radiusPx: Float, width: Float, height: Float): ReferenceGaussianDiscBackdropBlur {
            val shader = RuntimeShader(ReferenceBackdropBlurShader.SOURCE)
            shader.setFloatUniform(ReferenceBackdropBlurShader.RADIUS, radiusPx)
            shader.setFloatUniform(ReferenceBackdropBlurShader.SIZE, width, height)
            val effect = RenderEffect.createRuntimeShaderEffect(shader, ReferenceBackdropBlurShader.CONTENT)
            return ReferenceGaussianDiscBackdropBlur(shader, effect)
        }
    }
}
