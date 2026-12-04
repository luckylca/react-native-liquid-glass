package io.github.luckylca.liquidglass.backdrop.internal

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi

/**
 * Captures the route scene into a GPU texture once per display frame so that N
 * glass consumers sample one texture instead of replaying the route display
 * list N times.
 *
 * Measured motivation (docs/engineering/liquid-glass-next/STATUS.md): frame
 * cost tracks glass-consumer count times scene display-list size. Doubling
 * visible consumers took p95 from 38 to 57ms at constant area, and growing the
 * children inside fixed-size cards to 40 took the deadline-miss rate from 3.4%
 * to 11%. Sharing the *recording* did nothing, because the replay is at draw
 * time. This class removes the multiplier instead.
 *
 * Public-API capture path, verified against the android-36 and android-36.1
 * SDKs: HardwareRenderer.copyLayerInto is not exposed, so the scene is drawn
 * into an ImageReader surface and the resulting HardwareBuffer is wrapped as a
 * Bitmap. No CPU copy is involved; the bitmap stays GPU-backed and is consumed
 * through a BitmapShader bound to the shader's `content` input.
 *
 * Not yet wired into the renderer: this is the capture primitive, kept
 * separately compilable so the API usage is validated before the renderer is
 * rebuilt around it.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class SharedSceneCapture(
    private val name: String,
    private val scale: Int = 1,
) {
    private var reader: ImageReader? = null
    private var renderer: HardwareRenderer? = null
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private var pendingImage: Image? = null
    private var wrapperNode: RenderNode? = null

    var captured: Int = 0
        private set
    var emptyCaptures: Int = 0
        private set

    val isReady: Boolean
        get() = renderer != null

    /**
     * Resizes the offscreen target. Returns false when the requested size is
     * unusable; callers then fall back to the per-consumer RenderNode path.
     */
    fun ensureSize(targetWidth: Int, targetHeight: Int): Boolean {
        if (targetWidth <= 0 || targetHeight <= 0) return false
        if (renderer != null && targetWidth == width && targetHeight == height) return true
        release()
        return try {
            val imageReader = ImageReader.newInstance(
                targetWidth,
                targetHeight,
                PixelFormat.RGBA_8888,
                2,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE,
            )
            val hardwareRenderer = HardwareRenderer()
            hardwareRenderer.setName("LiquidGlassScene:$name")
            hardwareRenderer.setOpaque(false)
            hardwareRenderer.setSurface(imageReader.surface)
            hardwareRenderer.start()
            reader = imageReader
            renderer = hardwareRenderer
            surface = imageReader.surface
            width = targetWidth
            height = targetHeight
            true
        } catch (error: Throwable) {
            Log.w(TAG, "capture unavailable at ${targetWidth}x$targetHeight: ${error.message}")
            release()
            false
        }
    }

    /**
     * Draws [node] into the offscreen target and returns a shader over the
     * resulting texture. The caller binds it to the optical shader's `content`
     * input. Returns null when capture is unavailable, in which case the caller
     * must keep using the RenderNode sampling path.
     */
    fun capture(node: RenderNode, widthPx: Int, heightPx: Int): BitmapShader? {
        if (!ensureSize(widthPx / scale, heightPx / scale)) return null
        val hardwareRenderer = renderer ?: return null
        val imageReader = reader ?: return null
        return try {
            // A full-resolution page capture is 3.6Mpx and costs ~13ms per frame.
            // Record the scene into a wrapper that scales it down, so the capture
            // surface stays small. Undo the scale when the texture is sampled.
            val wrapper = wrapperNode ?: RenderNode("LiquidGlassSceneWrap").also { wrapperNode = it }
            val scaledWidth = (widthPx / scale).coerceAtLeast(1)
            val scaledHeight = (heightPx / scale).coerceAtLeast(1)
            wrapper.setPosition(0, 0, scaledWidth, scaledHeight)
            val recording = wrapper.beginRecording(scaledWidth, scaledHeight)
            recording.scale(1f / scale, 1f / scale)
            recording.drawRenderNode(node)
            wrapper.endRecording()
            hardwareRenderer.setContentRoot(wrapper)
            // Blocking on present cost ~40ms of UI-thread time per frame in the
            // probe (p50 cadence 8.3 -> 46.7ms). Draw without waiting and take
            // whatever the last completed buffer is; the glass then samples a
            // capture that is at most one frame old.
            hardwareRenderer.createRenderRequest()
                .setWaitForPresent(false)
                .syncAndDraw()

            val image = imageReader.acquireLatestImage()
            if (image == null) {
                emptyCaptures++
                return null
            }
            captured++
            pendingImage?.close()
            pendingImage = image
            val buffer = image.hardwareBuffer ?: return null
            val bitmap = Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB))
                ?: return null
            BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        } catch (error: Throwable) {
            // A capture failure must never break the frame: the caller falls back
            // to sampling the recorded RenderNode, which is the pre-existing path.
            Log.w(TAG, "capture failed, falling back to RenderNode sampling: ${error.message}")
            null
        }
    }

    fun release() {
        pendingImage?.close()
        pendingImage = null
        renderer?.let { runCatching { it.stop(); it.destroy() } }
        renderer = null
        surface?.release()
        surface = null
        reader?.close()
        reader = null
        width = 0
        height = 0
        wrapperNode = null
    }

    private companion object {
        const val TAG = "LiquidGlassCapture"
    }
}
