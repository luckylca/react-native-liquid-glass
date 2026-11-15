package com.newhu.liquidglass.core

import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader

/**
 * Prototype scaffolding for single-pass glass compositing.
 *
 * The current consumer path does, per glass surface, `saveLayer` +
 * `drawRenderNode(providerNode)` + shader effect, so every surface replays the
 * whole provider display list. This helper instead covers the provider once with
 * a single layer whose effect is a RuntimeShader that receives the scene as its
 * `content` input - the structure a real implementation needs.
 *
 * The shader here is deliberate identity math: the question this answers is what
 * one full-screen pass costs before the optical model is ported into it.
 */
object SharedGlassPassPrototype {
    const val ENABLED = false

    private var passNode: RenderNode? = null

    private const val IDENTITY_SHADER = """
uniform shader content;
uniform float2 uSize;
half4 main(float2 p) {
    return content.eval(p);
}
"""

    fun draw(canvas: Canvas, width: Int, height: Int, content: (Canvas) -> Unit) {
        if (!ENABLED || width <= 0 || height <= 0 || !canvas.isHardwareAccelerated) {
            content(canvas)
            return
        }
        // Paint has no setRenderEffect in the public SDK; a RenderNode carries the
        // effect and the shader receives the node's own content as `content`.
        val node = passNode ?: RenderNode("LiquidGlassSharedPass").also { passNode = it }
        node.setPosition(0, 0, width, height)
        val shader = RuntimeShader(IDENTITY_SHADER)
        shader.setFloatUniform("uSize", width.toFloat(), height.toFloat())
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
        val recording = node.beginRecording(width, height)
        try {
            content(recording)
        } finally {
            node.endRecording()
        }
        canvas.drawRenderNode(node)
    }
}
