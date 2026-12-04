package io.github.luckylca.liquidglass.rendering

import android.graphics.RenderNode
import androidx.annotation.RequiresApi

/**
 * A fixed, effect-bearing layer with a separately translated scene reference.
 *
 * The scene is a live RenderNode, not a snapshot: descendant display-list and
 * property updates remain visible without re-recording either wrapper. Only a
 * different scene reference or recording viewport needs a new display list.
 * Keep the projection unclipped; clipping it to the glass viewport before its
 * translation would discard the pixels that refraction and blur need.
 */
@RequiresApi(29)
internal class RetainedBackdropLayer(private val name: String) {
    private var layer: RenderNode? = null
    private var projection: RenderNode? = null
    private var recordedScene: RenderNode? = null
    private var recordedWidth = -1
    private var recordedHeight = -1

    /** Cumulative wrapper recordings, also useful when comparing scroll traces. */
    var displayListRecordings = 0L
        private set

    fun update(
        scene: RenderNode,
        width: Int,
        height: Int,
        translateX: Float,
        translateY: Float,
    ): RenderNode {
        val source = projection ?: RenderNode("$name-source").also {
            it.setClipToBounds(false)
            projection = it
        }
        // Bounds describe the source, not the fixed optical viewport. Source
        // resizes are RenderNode property updates as well.
        source.setPosition(0, 0, scene.width, scene.height)
        if (recordedScene !== scene || !source.hasDisplayList()) {
            val canvas = source.beginRecording(scene.width, scene.height)
            try {
                canvas.drawRenderNode(scene)
            } finally {
                source.endRecording()
            }
            recordedScene = scene
            displayListRecordings++
        }
        source.translationX = translateX
        source.translationY = translateY

        val target = layer ?: RenderNode(name).also { layer = it }
        if (recordedWidth != width || recordedHeight != height || !target.hasDisplayList()) {
            target.setPosition(0, 0, width, height)
            val canvas = target.beginRecording(width, height)
            try {
                canvas.drawRenderNode(source)
            } finally {
                target.endRecording()
            }
            recordedWidth = width
            recordedHeight = height
            displayListRecordings++
        }
        return target
    }

    fun invalidate() {
        recordedScene = null
        recordedWidth = -1
        recordedHeight = -1
    }

    fun release() {
        layer?.discardDisplayList()
        projection?.discardDisplayList()
        layer = null
        projection = null
        invalidate()
    }
}
