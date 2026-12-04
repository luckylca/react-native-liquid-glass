package io.github.luckylca.liquidglass.backdrop

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.View
import androidx.annotation.RequiresApi
import io.github.luckylca.liquidglass.core.shader.ReferenceGaussianDiscBackdropBlur
import io.github.luckylca.liquidglass.telemetry.LiquidGlassPerfTelemetry
import io.github.luckylca.liquidglass.telemetry.LiquidGlassTrace
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * Anything that can serve as the backdrop behind [LiquidGlassView]s.
 *
 * Implemented by [LiquidGlassProviderLayout] for plain Android apps and by
 * host-specific containers (the React Native provider view, for example) that
 * cannot extend it. Implementations typically delegate the heavy lifting to a
 * [BackdropRecorder].
 */
public interface LiquidGlassBackdropSource {

    /** The view whose window coordinates anchor the backdrop. */
    public val sourceView: View

    /** The recorded backdrop; null below API 29 or before the first draw. */
    @get:RequiresApi(29)
    public val contentRenderNode: RenderNode?

    /** True once a hardware recording of the backdrop exists. */
    public val hasRecording: Boolean

    /** Crop origin of the current recording in source-view-local pixels. */
    public val recordedOriginX: Int
        get() = 0
    public val recordedOriginY: Int
        get() = 0

    public fun renderNodeFor(consumer: View): RenderNode? = contentRenderNode
    public fun recordedOriginXFor(consumer: View): Int = recordedOriginX
    public fun recordedOriginYFor(consumer: View): Int = recordedOriginY
    public fun contentOriginXFor(consumer: View): Int = recordedOriginX
    public fun contentOriginYFor(consumer: View): Int = recordedOriginY
    public fun contentShaderFor(consumer: View): BitmapShader? = null
    public fun getCachedSourceWindowOrigin(out: IntArray) {
        sourceView.getLocationInWindow(out)
    }

    /**
     * Optional provider-shared blur for the pinned reference path. The origin
     * anchors [node] in source-view local physical pixels.
     */
    public fun referenceBlurredSourceFor(consumer: View, radiusPx: Float): LiquidGlassBackdropRenderSource? = null

    public fun registerConsumer(consumer: View)

    public fun unregisterConsumer(consumer: View)

    /** Ask the provider to refresh on the next display frame. */
    public fun requestCaptureFrame() {}

    /** Supplies native scroll metadata so implementations can cache a moving backdrop window. */
    public fun setScrollSource(source: GlassScrollSource?) {}

    /** Whether moving a glass consumer requires a new backdrop recording. */
    public val requiresCaptureOnConsumerMovement: Boolean
        get() = true

    /** Called when sampling geometry moves; full-scene providers can keep the current recording. */
    public fun onConsumerGeometryChanged(consumer: View) {
        if (requiresCaptureOnConsumerMovement) requestCaptureFrame()
    }

    /**
     * Classifies glass consumer updates without dirtying its captured source.
     */
    public fun onConsumerDirty(consumer: View, reason: GlassBackdropDirtyReason) {}

    /** Fast overload when the caller already computed window-relative coords. */
    public fun onConsumerGeometryChanged(consumer: View, relativeX: Int, relativeY: Int) {
        onConsumerGeometryChanged(consumer)
    }

    /** Monotonic revision of the active render node for [consumer], or -1 if unversioned. */
    public fun renderRevisionFor(consumer: View): Long = -1L
}

public data class LiquidGlassBackdropRenderSource(
    public val node: RenderNode,
    public val originX: Int,
    public val originY: Int,
    public val revision: Long = -1L,
    public val shader: BitmapShader? = null,
)

/** Optional hook for glass consumer Views that can defer invalidation while off-screen. */
public interface BackdropConsumerView {
    /** Return false when the consumer is off-screen and deferred redraw until re-entry. */
    public fun notifyBackdropDirty(): Boolean
}

/**
 * The reusable backdrop capture engine: records a ViewGroup's children into a
 * [RenderNode] during its draw pass (API 29+, hardware canvas) and keeps every
 * registered [LiquidGlassView] refreshed.
 *
 * Call [drawRecorded] from the owner's `dispatchDraw` and [release] when the
 * owner detaches.
 */
public class BackdropRecorder {

    private data class ReferenceBlurEntry(
        val source: RenderNode,
        val node: RenderNode,
        val width: Int,
        val height: Int,
        val bytes: Long,
        var sourceRevision: Long,
        var entryRevision: Long,
    )

    private val referenceBlurEntries = LinkedHashMap<Int, ReferenceBlurEntry>(16, 0.75f, true)
    private var referenceBlurCacheBytes = 0L
    private var blurEntryRevision = 1L

    private class SceneTextureEntry(
        val key: Int,
        val width: Int,
        val height: Int,
        val bytes: Long,
        val reader: ImageReader,
        val renderer: HardwareRenderer,
        val surface: Surface,
        val wrapperNode: RenderNode,
        var activeImage: Image? = null,
        var retiringImage: Image? = null,
        var shader: BitmapShader? = null,
        var submittedRevision: Long = -1L,
        var capturedRevision: Long = -1L,
        var pendingSubmission: Boolean = false,
        var followupRevision: Long = -1L,
        var followupSource: RenderNode? = null,
        var onSettledInvalidate: (() -> Unit)? = null,
        var released: Boolean = false,
    )

    private val sceneTextureEntries = LinkedHashMap<Int, SceneTextureEntry>(8, 0.75f, true)
    private var sceneTextureCacheBytes = 0L
    private var sceneTextureHandler: Handler? = null
    private var sceneTextureUnavailable = false

    /** Monotonic revision bumped whenever the shared backdrop recording changes. */
    public var recordingRevision: Long = 0L
        private set

    public var lastReferenceBlurRevision: Long = -1L
        private set

    private val consumers = CopyOnWriteArrayList<View>()
    private val consumerRegionNodes = IdentityHashMap<View, RenderNode>()
    private val consumerRegionBounds = IdentityHashMap<View, Rect>()
    // Reused scratch objects: capture runs on the UI thread and may execute every
    // display frame, so avoid coordinate-array/Rect allocation per consumer.
    private val clampedCaptureBounds = Rect()
    public val hasConsumers: Boolean
        get() = consumers.isNotEmpty()

    public fun consumersSnapshot(): List<View> = consumers.toList()

    public fun isConsumer(view: View): Boolean = consumers.any { it === view }

    public fun isConsumerSubtree(view: View, sourceRoot: View): Boolean {
        var current: View? = view
        while (current != null && current !== sourceRoot) {
            if (isConsumer(current)) return true
            current = current.parent as? View
        }
        return false
    }

    /** The live recording, exposed through [LiquidGlassBackdropSource]. */
    public var contentNode: RenderNode? = null
        private set

    public val hasRecording: Boolean
        get() = Build.VERSION.SDK_INT >= 29 && contentNode?.hasDisplayList() == true

    /** Crop origin of [contentNode] in provider-local pixels. */
    public var originX: Int = 0
        private set
    public var originY: Int = 0
        private set

    public fun register(consumer: View) { consumers.addIfAbsent(consumer) }

    public fun unregister(consumer: View) {
        consumers.remove(consumer)
        val node = consumerRegionNodes.remove(consumer)
        if (Build.VERSION.SDK_INT >= 29) node?.discardDisplayList()
        consumerRegionBounds.remove(consumer)
    }

    /** Drop only [consumer]'s cropped slice so a moving surface samples [contentNode] directly. */
    public fun dropConsumerRegion(consumer: View) {
        val node = consumerRegionNodes.remove(consumer) ?: return
        if (Build.VERSION.SDK_INT >= 29) node.discardDisplayList()
        consumerRegionBounds.remove(consumer)
    }

    public fun clearConsumerRegions() {
        if (Build.VERSION.SDK_INT >= 29) {
            for (node in consumerRegionNodes.values) node.discardDisplayList()
        }
        consumerRegionNodes.clear()
        consumerRegionBounds.clear()
    }

    /** Build consumer slices from the shared route node without traversing the View tree again. */
    public fun updateConsumerRegions(
        regions: Map<View, Rect>,
        source: RenderNode,
        width: Int,
        height: Int,
    ): Long {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("BackdropRecorder.updateConsumerRegions")
        try {
        if (Build.VERSION.SDK_INT < 29 || width <= 0 || height <= 0 || !source.hasDisplayList()) return 0L
        val removed = consumerRegionNodes.keys.filter { !regions.containsKey(it) }
        for (consumer in removed) {
            consumerRegionNodes.remove(consumer)?.discardDisplayList()
            consumerRegionBounds.remove(consumer)
        }

        var recordedPixels = 0L
        for (consumer in consumers) {
            val requested = regions[consumer] ?: continue
            clampedCaptureBounds.set(
                requested.left.coerceIn(0, width),
                requested.top.coerceIn(0, height),
                requested.right.coerceIn(0, width),
                requested.bottom.coerceIn(0, height),
            )
            if (clampedCaptureBounds.width() <= 0 || clampedCaptureBounds.height() <= 0) continue
            val existing = consumerRegionBounds[consumer]
            val node = consumerRegionNodes[consumer]
                ?: RenderNode("LiquidGlassRegion-${System.identityHashCode(consumer)}").also {
                    consumerRegionNodes[consumer] = it
                }
            if (existing == clampedCaptureBounds && node.hasDisplayList()) {
                LiquidGlassPerfTelemetry.regionRenderNodeReuse()
                continue
            }
            val bounds = Rect(clampedCaptureBounds)
            node.setPosition(0, 0, bounds.width(), bounds.height())
            val recording = node.beginRecording(bounds.width(), bounds.height())
            try {
                recording.clipRect(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat())
                recording.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
                recording.drawRenderNode(source)
            } finally {
                node.endRecording()
            }
            consumerRegionBounds[consumer] = bounds
            val regionPixels = bounds.width().toLong() * bounds.height().toLong()
            recordedPixels += regionPixels
            LiquidGlassPerfTelemetry.regionRenderNodeRecord(bounds.width(), bounds.height())
        }
        if (tracing) {
            LiquidGlassTrace.counter("regionNodeCount", consumerRegionNodes.size.toLong())
            LiquidGlassTrace.counter("regionRecordedPixels", recordedPixels)
        }
        return recordedPixels
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    public fun renderNodeFor(consumer: View): RenderNode? = consumerRegionNodes[consumer] ?: contentNode
    public fun regionNodeFor(consumer: View): RenderNode? = consumerRegionNodes[consumer]
    public fun recordedOriginXFor(consumer: View): Int = consumerRegionBounds[consumer]?.left ?: originX
    public fun recordedOriginYFor(consumer: View): Int = consumerRegionBounds[consumer]?.top ?: originY

    /**
     * Pre-blur the shared provider RenderNode once per common static reference
     * radius. The caller keeps the route's normal drawing path; this node only
     * feeds optical sampling. Animated radii use the per-consumer fallback.
     */
    @RequiresApi(33)
    public fun referenceBlurredNode(source: RenderNode?, radiusPx: Float, density: Float): RenderNode? {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("BackdropRecorder.referenceBlurredNode")
        try {
            if (tracing) {
                LiquidGlassTrace.counter("referenceBlurCacheSourceReady", if (source?.hasDisplayList() == true) 1L else 0L)
                LiquidGlassTrace.counter("referenceBlurCacheRadiusMilliDp", if (density > 0f) (radiusPx / density * 1000f).toLong() else -1L)
            }
            if (Build.VERSION.SDK_INT < 33 || source == null || !source.hasDisplayList() || density <= 0f) return null
            val blurDp = radiusPx / density
            val commonRadius = COMMON_REFERENCE_BLUR_DP.any { abs(it - blurDp) < 0.01f }
            if (tracing) LiquidGlassTrace.counter("referenceBlurCacheRadiusSupported", if (commonRadius) 1L else 0L)
            if (!commonRadius) {
                lastReferenceBlurRevision = -1L
                return null
            }
            val width = source.width
            val height = source.height
            if (tracing) {
                LiquidGlassTrace.counter("referenceBlurCacheWidth", width.toLong())
                LiquidGlassTrace.counter("referenceBlurCacheHeight", height.toLong())
            }
            if (width <= 0 || height <= 0) {
                lastReferenceBlurRevision = -1L
                return null
            }
            val key = radiusPx.toBits()
            val expectedSourceRevision = if (source === contentNode) recordingRevision else -1L
            val existing = referenceBlurEntries[key]
            if (existing != null && existing.source === source && existing.width == width && existing.height == height) {
                if (existing.sourceRevision != expectedSourceRevision || !existing.node.hasDisplayList()) {
                    existing.node.setPosition(0, 0, width, height)
                    val recording = existing.node.beginRecording(width, height)
                    try {
                        recording.drawRenderNode(source)
                    } finally {
                        existing.node.endRecording()
                    }
                    existing.sourceRevision = expectedSourceRevision
                    existing.entryRevision = blurEntryRevision++
                }
                lastReferenceBlurRevision = existing.entryRevision
                LiquidGlassPerfTelemetry.referenceBlurCacheHit()
                if (tracing) LiquidGlassTrace.counter("referenceBlurCacheHit", 1L)
                return existing.node
            }

            if (existing != null) {
                existing.node.discardDisplayList()
                referenceBlurCacheBytes -= existing.bytes
                referenceBlurEntries.remove(key)
            }

            val byteCount = width.toLong() * height.toLong() * BYTES_PER_PIXEL
            if (byteCount > MAX_REFERENCE_BLUR_CACHE_BYTES) {
                lastReferenceBlurRevision = -1L
                LiquidGlassPerfTelemetry.referenceBlurCacheBypass()
                if (tracing) LiquidGlassTrace.counter("referenceBlurCacheBypassBytes", byteCount)
                return null
            }
            while (referenceBlurCacheBytes + byteCount > MAX_REFERENCE_BLUR_CACHE_BYTES && referenceBlurEntries.isNotEmpty()) {
                val eldest = referenceBlurEntries.entries.iterator().next()
                eldest.value.node.discardDisplayList()
                referenceBlurCacheBytes -= eldest.value.bytes
                referenceBlurEntries.remove(eldest.key)
                discardSceneTextureEntry(eldest.key)
            }
            // Match GlassViewRenderer/GlassSurfaceRenderer blur parity: 16-tap disc
            // kernel up to 16px, separable hardware Gaussian blur for larger radii.
            val blurEffect = if (radiusPx > 16f) {
                RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
            } else {
                ReferenceGaussianDiscBackdropBlur.create(
                    radiusPx,
                    width.toFloat(),
                    height.toFloat(),
                ).effect
            }
            val node = RenderNode("LiquidGlassReferenceBackdropBlur-${key.toUInt()}")
            node.setPosition(0, 0, width, height)
            val recording = node.beginRecording(width, height)
            try {
                recording.drawRenderNode(source)
            } finally {
                node.endRecording()
            }
            node.setRenderEffect(blurEffect)
            node.setUseCompositingLayer(true, null)
            val entryRev = blurEntryRevision++
            referenceBlurEntries[key] = ReferenceBlurEntry(
                source = source,
                node = node,
                width = width,
                height = height,
                bytes = byteCount,
                sourceRevision = expectedSourceRevision,
                entryRevision = entryRev,
            )
            referenceBlurCacheBytes += byteCount
            lastReferenceBlurRevision = entryRev
            LiquidGlassPerfTelemetry.referenceBlurCacheRecord(width, height)
            if (tracing) {
                LiquidGlassTrace.counter("referenceBlurCacheRecord", 1L)
                LiquidGlassTrace.counter("referenceBlurCacheBytes", referenceBlurCacheBytes)
                LiquidGlassTrace.counter("referenceBlurCacheEntries", referenceBlurEntries.size.toLong())
            }
            return node
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    @RequiresApi(33)
    public fun contentTextureShader(onSettledInvalidate: (() -> Unit)? = null): BitmapShader? {
        val node = contentNode ?: return null
        if (Build.VERSION.SDK_INT < 33 || !node.hasDisplayList()) return null
        return sceneTextureShaderFor(
            source = node,
            key = UNBLURRED_SCENE_TEXTURE_KEY,
            expectedRevision = recordingRevision,
            nameTag = "scene",
            onSettledInvalidate = onSettledInvalidate,
        )
    }

    @RequiresApi(33)
    public fun referenceBlurredTextureShader(
        blurredNode: RenderNode,
        radiusPx: Float,
        onSettledInvalidate: (() -> Unit)? = null,
    ): BitmapShader? {
        if (Build.VERSION.SDK_INT < 33 || radiusPx <= 0.05f || !blurredNode.hasDisplayList()) return null
        val key = radiusPx.toBits()
        if (key == UNBLURRED_SCENE_TEXTURE_KEY) return null
        val entry = referenceBlurEntries[key] ?: return null
        if (entry.node !== blurredNode) return null
        return sceneTextureShaderFor(
            source = blurredNode,
            key = key,
            expectedRevision = entry.entryRevision,
            nameTag = "blur-${key.toUInt()}",
            onSettledInvalidate = onSettledInvalidate,
        )
    }

    @RequiresApi(33)
    private fun sceneTextureShaderFor(
        source: RenderNode,
        key: Int,
        expectedRevision: Long,
        nameTag: String,
        onSettledInvalidate: (() -> Unit)?,
    ): BitmapShader? {
        if (sceneTextureUnavailable || Build.VERSION.SDK_INT < 33) return null
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0 || expectedRevision < 0L || !source.hasDisplayList()) return null
        val tracing = LiquidGlassTrace.isEnabled()
        val existing = sceneTextureEntries[key]
        if (existing != null && !existing.released && existing.width == width && existing.height == height) {
            existing.onSettledInvalidate = onSettledInvalidate
            if (existing.capturedRevision == expectedRevision && existing.shader != null) {
                if (tracing) LiquidGlassTrace.counter("sceneTextureCacheHit", 1L)
                return existing.shader
            }
            if (!existing.pendingSubmission) {
                submitSceneTexture(existing, source, expectedRevision)
                acquireSceneTextureImage(existing)
            } else if (existing.submittedRevision != expectedRevision) {
                existing.followupRevision = expectedRevision
                existing.followupSource = source
            }
            return if (existing.capturedRevision == expectedRevision) existing.shader else null
        }

        if (existing != null) {
            discardSceneTextureEntry(key)
        }

        val byteCount = width.toLong() * height.toLong() * BYTES_PER_PIXEL
        if (byteCount > MAX_SCENE_TEXTURE_CACHE_BYTES) return null
        while (sceneTextureCacheBytes + byteCount > MAX_SCENE_TEXTURE_CACHE_BYTES && sceneTextureEntries.isNotEmpty()) {
            val eldestKey = sceneTextureEntries.keys.first()
            discardSceneTextureEntry(eldestKey)
        }

        val handler = sceneTextureHandler ?: runCatching {
            Looper.getMainLooper()?.let { Handler(it) }
        }.getOrNull().also { sceneTextureHandler = it } ?: return null

        val entry = runCatching {
            val reader = ImageReader.newInstance(
                width,
                height,
                PixelFormat.RGBA_8888,
                3,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE,
            )
            val renderer = HardwareRenderer()
            renderer.setName("LiquidGlassSceneTex:$nameTag")
            renderer.setOpaque(false)
            renderer.setSurface(reader.surface)
            renderer.start()
            val wrapper = RenderNode("LiquidGlassSceneTexWrap:$nameTag")
            wrapper.setPosition(0, 0, width, height)
            SceneTextureEntry(
                key = key,
                width = width,
                height = height,
                bytes = byteCount,
                reader = reader,
                renderer = renderer,
                surface = reader.surface,
                wrapperNode = wrapper,
                onSettledInvalidate = onSettledInvalidate,
            )
        }.getOrElse {
            sceneTextureUnavailable = true
            return null
        }

        entry.reader.setOnImageAvailableListener({
            if (!entry.released && acquireSceneTextureImage(entry) &&
                entry.capturedRevision == entry.submittedRevision &&
                !entry.pendingSubmission
            ) {
                entry.onSettledInvalidate?.invoke()
            }
        }, handler)

        sceneTextureEntries[key] = entry
        sceneTextureCacheBytes += byteCount
        submitSceneTexture(entry, source, expectedRevision)
        acquireSceneTextureImage(entry)
        return if (entry.capturedRevision == expectedRevision) entry.shader else null
    }

    @RequiresApi(33)
    private fun submitSceneTexture(entry: SceneTextureEntry, source: RenderNode, revision: Long) {
        if (entry.released || !source.hasDisplayList()) return
        val rec = entry.wrapperNode.beginRecording(entry.width, entry.height)
        try {
            rec.drawRenderNode(source)
        } finally {
            entry.wrapperNode.endRecording()
        }
        entry.renderer.setContentRoot(entry.wrapperNode)
        entry.submittedRevision = revision
        entry.pendingSubmission = true
        entry.followupRevision = -1L
        entry.followupSource = null
        runCatching {
            entry.renderer.createRenderRequest()
                .setWaitForPresent(false)
                .syncAndDraw()
        }.onFailure {
            entry.pendingSubmission = false
        }
    }

    @RequiresApi(33)
    private fun acquireSceneTextureImage(entry: SceneTextureEntry): Boolean {
        if (entry.released) return false
        val image = runCatching { entry.reader.acquireLatestImage() }.getOrNull() ?: return false
        // wrapHardwareBuffer retains its own reference. Close the temporary
        // getter handle even though the Image remains acquired for GPU safety.
        val bitmap = runCatching {
            image.hardwareBuffer?.use { buffer ->
                Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB))
            }
        }.getOrNull()
        if (bitmap == null) {
            image.close()
            entry.pendingSubmission = false
            return false
        }
        val nextShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        }
        entry.retiringImage?.close()
        entry.retiringImage = entry.activeImage
        entry.activeImage = image
        entry.shader = nextShader
        entry.capturedRevision = entry.submittedRevision
        entry.pendingSubmission = false
        val followupRev = entry.followupRevision
        val followupSrc = entry.followupSource
        entry.followupRevision = -1L
        entry.followupSource = null
        if (followupRev != -1L && followupRev != entry.capturedRevision &&
            followupSrc != null && followupSrc.hasDisplayList()
        ) {
            submitSceneTexture(entry, followupSrc, followupRev)
        }
        return true
    }

    private fun discardSceneTextureEntry(key: Int) {
        val entry = sceneTextureEntries.remove(key) ?: return
        sceneTextureCacheBytes = (sceneTextureCacheBytes - entry.bytes).coerceAtLeast(0L)
        releaseSceneTextureEntry(entry)
    }

    private fun releaseSceneTextureEntry(entry: SceneTextureEntry) {
        entry.released = true
        entry.onSettledInvalidate = null
        entry.followupSource = null
        entry.shader = null
        runCatching { entry.reader.setOnImageAvailableListener(null, null) }
        runCatching { entry.activeImage?.close() }
        runCatching { entry.retiringImage?.close() }
        entry.activeImage = null
        entry.retiringImage = null
        runCatching {
            entry.renderer.stop()
            entry.renderer.destroy()
        }
        runCatching { entry.surface.release() }
        runCatching { entry.reader.close() }
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching { entry.wrapperNode.discardDisplayList() }
        }
    }

    private inline fun shouldInvalidateConsumer(consumer: View): Boolean =
        if (consumer is BackdropConsumerView) consumer.notifyBackdropDirty() else true

    /** Re-draw consumers against nested RenderNodes without re-recording the route tree. */
    public fun invalidateConsumers() {
        val tracing = LiquidGlassTrace.isEnabled()
        if (!tracing) {
            for (consumer in consumers) {
                if (shouldInvalidateConsumer(consumer)) consumer.postInvalidateOnAnimation()
            }
            return
        }
        if (tracing) LiquidGlassTrace.beginSection("BackdropRecorder.invalidateConsumers")
        try {
            if (tracing) LiquidGlassTrace.counter("consumerInvalidateCount", consumers.size.toLong())
            for (consumer in consumers) {
                if (!shouldInvalidateConsumer(consumer)) continue
                LiquidGlassTrace.beginSection("BackdropRecorder.postInvalidateOnAnimation")
                try {
                    LiquidGlassTrace.counter("consumerInvalidateView", System.identityHashCode(consumer).toLong())
                    consumer.postInvalidateOnAnimation()
                } finally {
                    LiquidGlassTrace.endSection()
                }
            }
        } finally {
            LiquidGlassTrace.endSection()
        }
    }

    /** Record the backdrop while leaving the owner's normal on-screen draw pass intact. */
    public fun recordOnly(
        width: Int,
        height: Int,
        captureBounds: Rect? = null,
        drawContent: (Canvas) -> Unit,
    ) {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("BackdropRecorder.recordOnly")
        try {
        if (Build.VERSION.SDK_INT >= 29 && width > 0 && height > 0) {
            val node = contentNode
                ?: RenderNode("LiquidGlassBackdrop").also { contentNode = it }
            val bounds = captureBounds?.let {
                clampedCaptureBounds.set(
                    it.left.coerceIn(0, width),
                    it.top.coerceIn(0, height),
                    it.right.coerceIn(0, width),
                    it.bottom.coerceIn(0, height),
                )
                clampedCaptureBounds.takeIf { rect -> rect.width() > 0 && rect.height() > 0 }
            }
            val originX = bounds?.left ?: 0
            val originY = bounds?.top ?: 0
            val recordedWidth = bounds?.width() ?: width
            val recordedHeight = bounds?.height() ?: height
            node.setPosition(0, 0, recordedWidth, recordedHeight)
            val recording = node.beginRecording(recordedWidth, recordedHeight)
            try {
                if (bounds != null) {
                    recording.clipRect(0f, 0f, recordedWidth.toFloat(), recordedHeight.toFloat())
                    recording.translate(-originX.toFloat(), -originY.toFloat())
                }
                drawContent(recording)
            } finally {
                node.endRecording()
            }
            this.originX = originX
            this.originY = originY
            recordingRevision++
            LiquidGlassPerfTelemetry.sourceRenderNodeRecorded(recordedWidth, recordedHeight)
        }
        if (tracing) {
            LiquidGlassTrace.beginSection("BackdropRecorder.recordOnly.invalidateConsumers")
            LiquidGlassTrace.counter("recordOnlyConsumerInvalidateCount", consumers.size.toLong())
        }
        try {
            for (consumer in consumers) {
                if (shouldInvalidateConsumer(consumer)) consumer.postInvalidateOnAnimation()
            }
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    /** Record only a source window; its owner remains responsible for normal screen drawing. */
    public fun recordWindow(
        width: Int,
        height: Int,
        captureBounds: Rect,
        drawContent: (Canvas) -> Unit,
    ): Boolean {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("BackdropRecorder.recordWindow")
        try {
        if (Build.VERSION.SDK_INT < 29 || width <= 0 || height <= 0) return false
        clampedCaptureBounds.set(
            captureBounds.left.coerceIn(0, width),
            captureBounds.top.coerceIn(0, height),
            captureBounds.right.coerceIn(0, width),
            captureBounds.bottom.coerceIn(0, height),
        )
        if (clampedCaptureBounds.width() <= 0 || clampedCaptureBounds.height() <= 0) return false
        val bounds = Rect(clampedCaptureBounds)
        val node = contentNode
            ?: RenderNode("LiquidGlassScrollWindow").also { contentNode = it }
        node.setPosition(0, 0, bounds.width(), bounds.height())
        val recording = node.beginRecording(bounds.width(), bounds.height())
        try {
            recording.clipRect(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat())
            recording.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
            drawContent(recording)
        } finally {
            node.endRecording()
        }
        originX = bounds.left
        originY = bounds.top
        recordingRevision++
        LiquidGlassPerfTelemetry.routeRenderNodeRecord()
        LiquidGlassPerfTelemetry.routeTreeTraversal()
        LiquidGlassPerfTelemetry.sourceRenderNodeRecorded(bounds.width(), bounds.height())
        LiquidGlassPerfTelemetry.sourceWindowRecorded(bounds.width(), bounds.height())
        if (tracing) {
            LiquidGlassTrace.counter("recordWindowWidth", bounds.width().toLong())
            LiquidGlassTrace.counter("recordWindowHeight", bounds.height().toLong())
            LiquidGlassTrace.counter("recordWindowOriginX", bounds.left.toLong())
            LiquidGlassTrace.counter("recordWindowOriginY", bounds.top.toLong())
        }
        return true
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    /**
     * Draw a provider's live child tree once into the shared RenderNode, then
     * composite that same display list to the screen. Consumers sample the
     * exact node that was just presented; no second ViewGroup traversal or
     * screen-sized bitmap is created.
     *
     * Returns true when the hardware RenderNode path was used.
     */
    public fun drawShared(
        canvas: Canvas,
        width: Int,
        height: Int,
        recordBackdrop: Boolean,
        drawContent: (Canvas) -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !canvas.isHardwareAccelerated || width <= 0 || height <= 0) {
            drawContent(canvas)
            return false
        }

        val node = contentNode
            ?: RenderNode("LiquidGlassRoute").also { contentNode = it }
        val shouldRecord = recordBackdrop || !node.hasDisplayList()
        if (shouldRecord) {
            node.setPosition(0, 0, width, height)
            val recording = node.beginRecording(width, height)
            try {
                drawContent(recording)
            } finally {
                node.endRecording()
            }
            originX = 0
            originY = 0
            recordingRevision++
            LiquidGlassPerfTelemetry.routeRenderNodeRecord()
            LiquidGlassPerfTelemetry.routeTreeTraversal()
            LiquidGlassPerfTelemetry.sourceRenderNodeRecorded(width, height)
        } else {
            LiquidGlassPerfTelemetry.sourceRenderNodeReuse()
        }

        canvas.drawRenderNode(node)
        LiquidGlassPerfTelemetry.routeScreenComposite()
        if (shouldRecord) {
            for (consumer in consumers) consumer.postInvalidateOnAnimation()
        }
        return true
    }

    /**
     * Records [drawContent] into the backdrop node and replays it onto [canvas]
     * (or draws straight through when recording isn't possible), then invalidates
     * every registered consumer so their glass refreshes.
     */
    public fun drawRecorded(
        canvas: Canvas,
        width: Int,
        height: Int,
        recordBackdrop: Boolean = true,
        notifyConsumers: Boolean = true,
        captureBounds: Rect? = null,
        drawContent: (Canvas) -> Unit,
    ) {
        if (recordBackdrop && Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated &&
            width > 0 && height > 0
        ) {
            val node = contentNode
                ?: RenderNode("LiquidGlassBackdrop").also { contentNode = it }
            val bounds = captureBounds?.let {
                clampedCaptureBounds.set(
                    it.left.coerceIn(0, width),
                    it.top.coerceIn(0, height),
                    it.right.coerceIn(0, width),
                    it.bottom.coerceIn(0, height),
                )
                clampedCaptureBounds.takeIf { rect -> rect.width() > 0 && rect.height() > 0 }
            }
            val originX = bounds?.left ?: 0
            val originY = bounds?.top ?: 0
            val recordedWidth = bounds?.width() ?: width
            val recordedHeight = bounds?.height() ?: height
            node.setPosition(0, 0, recordedWidth, recordedHeight)
            val recording = node.beginRecording(recordedWidth, recordedHeight)
            try {
                if (bounds != null) {
                    recording.clipRect(0f, 0f, recordedWidth.toFloat(), recordedHeight.toFloat())
                    recording.translate(-originX.toFloat(), -originY.toFloat())
                }
                drawContent(recording)
            } finally {
                node.endRecording()
            }
            LiquidGlassPerfTelemetry.routeRenderNodeRecord()
            LiquidGlassPerfTelemetry.routeTreeTraversal()
            LiquidGlassPerfTelemetry.sourceRenderNodeRecorded(recordedWidth, recordedHeight)
            LiquidGlassPerfTelemetry.backdropCapture(
                providerId = "android-core",
                width = width,
                height = height,
                capturedPixelArea = recordedWidth.toLong() * recordedHeight.toLong(),
                mode = if (bounds == null) "render-node-full" else "render-node-region",
            )
            this.originX = originX
            this.originY = originY
            recordingRevision++
            if (bounds == null) {
                canvas.drawRenderNode(node)
            } else {
                // Keep normal page drawing intact outside the optical sampling
                // rect, then composite the cropped recording into that rect.
                canvas.save()
                canvas.clipOutRect(bounds)
                drawContent(canvas)
                canvas.restore()
                canvas.save()
                canvas.translate(originX.toFloat(), originY.toFloat())
                canvas.drawRenderNode(node)
                canvas.restore()
            }
            LiquidGlassPerfTelemetry.routeScreenComposite()
        } else {
            drawContent(canvas)
        }
        if (notifyConsumers) {
            for (consumer in consumers) {
                consumer.postInvalidateOnAnimation()
            }
        }
    }

    public fun release() {
        if (Build.VERSION.SDK_INT >= 29) {
            contentNode?.discardDisplayList()
        }
        contentNode = null
        originX = 0
        originY = 0
        recordingRevision = 0L
        lastReferenceBlurRevision = -1L
        if (Build.VERSION.SDK_INT >= 29) {
            referenceBlurEntries.values.forEach { it.node.discardDisplayList() }
        }
        referenceBlurEntries.clear()
        referenceBlurCacheBytes = 0L
        if (Build.VERSION.SDK_INT >= 29) {
            for (node in consumerRegionNodes.values) node.discardDisplayList()
        }
        consumerRegionNodes.clear()
        consumerRegionBounds.clear()
        for (entry in sceneTextureEntries.values) {
            releaseSceneTextureEntry(entry)
        }
        sceneTextureEntries.clear()
        sceneTextureCacheBytes = 0L
    }

    private companion object {
        val COMMON_REFERENCE_BLUR_DP = floatArrayOf(2f, 4f, 6f, 8f, 10f, 12f, 16f)
        const val BYTES_PER_PIXEL = 4L
        const val MAX_REFERENCE_BLUR_CACHE_BYTES = 96L * 1024L * 1024L
        const val MAX_SCENE_TEXTURE_CACHE_BYTES = 96L * 1024L * 1024L
        const val UNBLURRED_SCENE_TEXTURE_KEY = 0
    }
}
