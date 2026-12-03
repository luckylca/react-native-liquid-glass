package expo.modules.newhuliquidglass

import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RenderNode
import android.os.Build
import android.os.Looper
import android.view.View
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ScrollView
import com.newhu.liquidglass.backdrop.BackdropRecorder
import com.newhu.liquidglass.backdrop.StableSceneTexturePolicy
import com.newhu.liquidglass.backdrop.GlassBackdropCoordinator
import com.newhu.liquidglass.backdrop.GlassBackdropCoordinatorHost
import com.newhu.liquidglass.backdrop.GlassBackdropDirtyReason
import com.newhu.liquidglass.backdrop.FrozenBackdrop
import com.newhu.liquidglass.backdrop.LiquidGlassBackdropSource
import com.newhu.liquidglass.backdrop.LiquidGlassBackdropRenderSource
import com.newhu.liquidglass.telemetry.LiquidGlassPerfTelemetry
import com.newhu.liquidglass.telemetry.LiquidGlassTrace
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import java.util.IdentityHashMap

/**
 * Set to true only while investigating the shared pass. Everything it guards runs per
 * frame, and string concatenation per frame in a release build is real work.
 */
private const val DEBUG_SHARED_PASS = false
private const val DEBUG_SCROLL_WINDOW = false

/** Diagnostic switch for the tab-bar investigation; keep false. */
private const val PASS_FALLTHROUGH = false

internal class ExpoGlassProviderCoreView(
    context: Context,
    appContext: AppContext,
) : ExpoView(context, appContext), LiquidGlassBackdropSource, GlassBackdropCoordinatorHost {
    private val recorder = BackdropRecorder()
    private val sceneTexturePolicy = StableSceneTexturePolicy()
    private val sourceLocation = IntArray(2)
    private val consumerLocation = IntArray(2)
    private val cachedSourceWindowOrigin = IntArray(2)
    private var cachedSourceWindowAtNs = 0L
    private var cachedSourceWindowValid = false
    private val settledTextureInvalidate: () -> Unit = {
        if (!coordinator.isScrollActive && isAttachedToWindow && recorder.hasConsumers) {
            recorder.invalidateConsumers()
        }
    }
    private val consumerBounds = IdentityHashMap<View, Rect>()
    /** Consumers that the current dispatch will actually composite in SharedGlassPass. */
    private val sharedPassEligibleConsumers = java.util.Collections.newSetFromMap(
        IdentityHashMap<View, Boolean>(),
    )
    private var frozenBackdrop: FrozenBackdrop? = null
    private var backdropDirty = true
    private var oneShotCaptured = false
    private var scrollWindowCapturePending = false
    private var scrollWindowCaptureActive = false
    private var scrollWindowBounds: Rect? = null
    private var recordedScrollOffsetY = 0
    private var cachedScrollView: java.lang.ref.WeakReference<ScrollView>? = null
    private var scrollViewScanned = false

    /** True while the current full-size recording carries a usable scroll stamp. */
    private var fullRecordingScrollStampValid = false
    private var windowWasVisible = false
    private val consumerLayoutListener = View.OnLayoutChangeListener { consumer, _, _, _, _, _, _, _, _ ->
        updateConsumerBounds(consumer)
    }
    private val directChildBounds = IdentityHashMap<View, Rect>()
    private val directChildLayoutListener = View.OnLayoutChangeListener { child, left, top, right, bottom, _, _, _, _ ->
        val next = Rect(left, top, right, bottom)
        val previous = directChildBounds.put(child, next)
        if (previous != next && shouldCapture()) {
            coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_GEOMETRY)
        }
    }

    var providerId: String = "default"
        set(value) {
            if (field == value) return
            if (isAttachedToWindow) {
                CoreLiquidGlassRegistry.unregisterProvider(field, this)
                LiquidGlassPerfTelemetry.removeProviderGeometry(field)
            }
            field = value
            if (isAttachedToWindow) {
                CoreLiquidGlassRegistry.registerProvider(value, this)
                reportProviderGeometry()
            }
        }

    var underlayProviderId: String? = null
        set(value) {
            if (field == value) return
            field = value
            if (shouldCapture()) coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_REVISION)
        }

    /** Private pass-through sources paint only into their retained recording. */
    var captureOnly: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var captureMode: String = "live"
        set(value) {
            if (field == value) return
            field = value
            when (value) {
                "oneShot", "oneShotPassThrough", "livePassThrough" -> {
                    coordinator.cancel(clearSourceDirties = true)
                    oneShotCaptured = false
                    backdropDirty = true
                    resetScrollWindow()
                    frozenBackdrop?.release()
                    frozenBackdrop = null
                    updateScrollObservation()
                    coordinator.markDirty(GlassBackdropDirtyReason.INITIAL_CAPTURE)
                }
                "frozen" -> {
                    coordinator.cancel(clearSourceDirties = true)
                    resetScrollWindow()
                    backdropDirty = false
                    oneShotCaptured = true
                    updateScrollObservation()
                }
                "static" -> {
                    coordinator.cancel(clearSourceDirties = true)
                    resetScrollWindow()
                    if (!recorder.hasRecording) coordinator.markDirty(GlassBackdropDirtyReason.INITIAL_CAPTURE)
                    updateScrollObservation()
                }
                else -> {
                    coordinator.cancel(clearSourceDirties = true)
                    resetScrollWindow()
                    oneShotCaptured = false
                    frozenBackdrop?.release()
                    frozenBackdrop = null
                    updateScrollObservation()
                    if (recorder.hasConsumers) coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_REVISION)
                }
            }
        }

    var snapshotBlurRadiusDp: Float = 0f
        set(value) {
            val next = value.coerceAtLeast(0f)
            if (field == next) return
            field = next
            if (captureMode == "oneShot" || captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") {
                oneShotCaptured = false
                coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_REVISION)
            }
        }

    var sourceRevision: String? = null
        set(value) {
            if (field == value) return
            field = value
            if (captureMode == "oneShot" || captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") oneShotCaptured = false
            if (shouldCapture()) coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_REVISION)
        }

    private val coordinator = GlassBackdropCoordinator(
        sourceView = this,
        providerId = { providerId },
        host = this,
    )

    init {
        // Android ViewGroup skips invalidate()/dispatchDraw() when WILL_NOT_DRAW
        // is true and no child was explicitly invalidated; enable drawing so
        // coordinator.requestBackdropSourceRecord() always executes on route mount.
        setWillNotDraw(false)
    }

    override val hasBackdropConsumers: Boolean
        get() = recorder.hasConsumers

    fun setDetailedScrollTelemetryEnabled(enabled: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            coordinator.setDetailedScrollTelemetryEnabled(enabled)
        } else {
            post { coordinator.setDetailedScrollTelemetryEnabled(enabled) }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        coordinator.onMotionEvent(event)
        return super.dispatchTouchEvent(event)
    }

    override val canCaptureBackdrop: Boolean
        get() = isAttachedToWindow && shouldCapture() && width > 0 && height > 0

    override val sourceView: View
        get() = this

    override fun requestBackdropSourceRecord() {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("Provider.requestBackdropSourceRecord")
        try {
            if (tracing) LiquidGlassTrace.counter("${traceProviderId()}.requestSourceRecord", 1L)
            if (!canCaptureBackdrop) {
                coordinator.sourceRecordDeferred()
                return
            }
            backdropDirty = true
            postInvalidateOnAnimation()
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    override fun refreshBackdropConsumers() {
        recorder.invalidateConsumers()
    }

    override fun onBackdropScrollReuseFrame() {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("Provider.onBackdropScrollReuseFrame")
        try {
        LiquidGlassPerfTelemetry.routeScrollReuse()
        val scroll = resolveVerticalScrollView()
        if (tracing) {
            LiquidGlassTrace.counter("${traceProviderId()}.scrollY", scroll?.scrollY?.toLong() ?: -1L)
            LiquidGlassTrace.counter("${traceProviderId()}.scrollRangeY", scroll?.let { maxOf(0, (it.getChildAt(0)?.height ?: it.height) - it.height).toLong() } ?: -1L)
            LiquidGlassTrace.counter("${traceProviderId()}.scrollWindowActive", if (scrollWindowCaptureActive) 1L else 0L)
            LiquidGlassTrace.counter("${traceProviderId()}.scrollWindowPending", if (scrollWindowCapturePending) 1L else 0L)
        }
        if (captureMode == "oneShotPassThrough" && scroll != null && consumerBounds.isNotEmpty() && width > 0 && height > 0) {
            val scrollOffsetY = scroll.scrollY
            if (!scrollWindowCaptureActive || shouldRecordScrollWindow(scrollOffsetY)) {
                if (!scrollWindowCaptureActive) recorder.clearConsumerRegions()
                scrollWindowCapturePending = true
                backdropDirty = true
                postInvalidateOnAnimation()
            } else {
                recorder.invalidateConsumers()
            }
        } else {
            recorder.invalidateConsumers()
        }
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    override fun hasWindowedRecordingOnly(): Boolean = scrollWindowCaptureActive

    override val contentRenderNode: RenderNode?
        get() = frozenBackdrop?.contentRenderNode ?: recorder.contentNode

    override val hasRecording: Boolean
        get() = contentRenderNode?.hasDisplayList() == true

    override val requiresCaptureOnConsumerMovement: Boolean
        get() = false

    override val recordedOriginX: Int
        get() = recorder.originX

    override val recordedOriginY: Int
        get() = recorder.originY

    override fun renderNodeFor(consumer: View): RenderNode? =
        recorder.regionNodeFor(consumer) ?: contentRenderNode

    override fun renderRevisionFor(consumer: View): Long = recorder.recordingRevision

    override fun recordedOriginXFor(consumer: View): Int = recorder.recordedOriginXFor(consumer)

    override fun recordedOriginYFor(consumer: View): Int {
        val fullStampUsable = fullRecordingScrollStampValid && coordinator.isScrollActive
        if (!scrollWindowCaptureActive && !fullStampUsable) {
            return recorder.recordedOriginYFor(consumer)
        }
        return recorder.originY - (currentVerticalScrollOffsetY() - recordedScrollOffsetY)
    }

    override fun contentOriginXFor(consumer: View): Int = recorder.originX

    override fun contentOriginYFor(consumer: View): Int {
        val fullStampUsable = fullRecordingScrollStampValid && coordinator.isScrollActive
        return if (scrollWindowCaptureActive || fullStampUsable) {
            recorder.originY - (currentVerticalScrollOffsetY() - recordedScrollOffsetY)
        } else {
            recorder.originY
        }
    }

    private fun allowsSharedSceneTextures(): Boolean = sceneTexturePolicy.allows(
        mode = captureMode,
        revision = recorder.recordingRevision,
        nowNs = System.nanoTime(),
        sourceDirty = backdropDirty || coordinator.hasPendingSourceRerecord,
    )

    override fun contentShaderFor(consumer: View): BitmapShader? {
        if (!allowsSharedSceneTextures() || Build.VERSION.SDK_INT < 33) return null
        if (frozenBackdrop != null) return null
        return recorder.contentTextureShader(settledTextureInvalidate)
    }

    override fun getCachedSourceWindowOrigin(out: IntArray) {
        val now = System.nanoTime()
        if (cachedSourceWindowValid && now - cachedSourceWindowAtNs < 2_000_000L) {
            out[0] = cachedSourceWindowOrigin[0]
            out[1] = cachedSourceWindowOrigin[1]
            return
        }
        getLocationInWindow(cachedSourceWindowOrigin)
        cachedSourceWindowAtNs = now
        cachedSourceWindowValid = true
        out[0] = cachedSourceWindowOrigin[0]
        out[1] = cachedSourceWindowOrigin[1]
    }

    override fun referenceBlurredSourceFor(consumer: View, radiusPx: Float): LiquidGlassBackdropRenderSource? {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) {
            LiquidGlassTrace.counter("referenceBlurProviderCall", 1L)
            LiquidGlassTrace.counter("referenceBlurCaptureModeOneShotPassThrough", if (captureMode == "oneShotPassThrough") 1L else 0L)
            LiquidGlassTrace.counter("referenceBlurCaptureModeHash", captureMode.hashCode().toLong())
            LiquidGlassTrace.counter("referenceBlurScrollWindowActive", if (scrollWindowCaptureActive) 1L else 0L)
        }
        if (Build.VERSION.SDK_INT < 33) return null
        val contentNode = contentRenderNode
        if (tracing) {
            LiquidGlassTrace.counter("referenceBlurContentRecordingReady", if (contentNode?.hasDisplayList() == true) 1L else 0L)
            LiquidGlassTrace.counter("referenceBlurContentWidth", contentNode?.width?.toLong() ?: 0L)
            LiquidGlassTrace.counter("referenceBlurContentHeight", contentNode?.height?.toLong() ?: 0L)
        }
        val density = resources.displayMetrics.density
        val node = recorder.referenceBlurredNode(contentNode, radiusPx, density) ?: return null
        val shader = if (allowsSharedSceneTextures() && frozenBackdrop == null) {
            recorder.referenceBlurredTextureShader(node, radiusPx, settledTextureInvalidate)
        } else {
            null
        }
        val fullStampUsable = fullRecordingScrollStampValid && coordinator.isScrollActive
        val sourceOriginY = if (scrollWindowCaptureActive || fullStampUsable) {
            recorder.originY - (currentVerticalScrollOffsetY() - recordedScrollOffsetY)
        } else {
            recorder.originY
        }
        return LiquidGlassBackdropRenderSource(
            node = node,
            originX = recorder.originX,
            originY = sourceOriginY,
            revision = recorder.lastReferenceBlurRevision,
            shader = shader,
        )
    }

    private var debugRegistryTick = 0
    private fun dumpSurfaceRegistry() {
        val sb = StringBuilder("registry n=${consumerBounds.size}")
        for ((view, rect) in consumerBounds) {
            sb.append(" [").append(view.javaClass.simpleName).append(' ')
            sb.append(rect.left).append(',').append(rect.top).append(' ')
            sb.append(rect.width()).append('x').append(rect.height()).append(']')
        }
        if (DEBUG_SHARED_PASS) android.util.Log.i("LiquidGlassRegistry", sb.toString())
    }

    override fun registerConsumer(consumer: View) {
        val hadRecording = hasRecording
        recorder.register(consumer)
        if (DEBUG_SHARED_PASS) android.util.Log.i(
            "LiquidGlassRegistry",
            "register ${consumer.javaClass.simpleName} id=${consumer.id} lb=${consumer.left},${consumer.top} ${consumer.width}x${consumer.height}",
        )
        if (!consumerBounds.containsKey(consumer)) consumer.addOnLayoutChangeListener(consumerLayoutListener)
        updateConsumerBounds(consumer)
        coordinator.refreshScrollTargets()
        updateScrollObservation()
        if (!hadRecording && captureMode != "frozen") coordinator.markDirty(GlassBackdropDirtyReason.INITIAL_CAPTURE)
    }

    override fun unregisterConsumer(consumer: View) {
        recorder.unregister(consumer)
        consumer.removeOnLayoutChangeListener(consumerLayoutListener)
        consumerBounds.remove(consumer)
        reportProviderGeometry()
        updateScrollObservation()
        if (!recorder.hasConsumers) {
            coordinator.cancel(clearSourceDirties = true)
            if (captureMode != "static") {
                backdropDirty = false
                recorder.release()
                frozenBackdrop?.release()
                frozenBackdrop = null
                LiquidGlassPerfTelemetry.removeProviderGeometry(providerId)
            }
        } else {
            reportProviderGeometry()
        }
    }

    override fun requestCaptureFrame() {
        if (shouldCapture()) coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_PAINT)
    }

    override fun onConsumerGeometryChanged(consumer: View) {
        updateConsumerBounds(consumer)
    }

    override fun onConsumerGeometryChanged(consumer: View, relativeX: Int, relativeY: Int) {
        updateConsumerBoundsFromRelative(consumer, relativeX, relativeY)
    }

    override fun onConsumerDirty(consumer: View, reason: GlassBackdropDirtyReason) {
        coordinator.markDirty(reason, consumerAlreadyInvalidated = true)
    }

    fun setCaptureModeImperatively(mode: String) {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("Provider.imperativeCaptureMode")
        try {
            if (tracing) {
                LiquidGlassTrace.counter("${traceProviderId()}.imperativeRequestedModeHash", mode.hashCode().toLong())
                LiquidGlassTrace.counter("${traceProviderId()}.imperativeCurrentModeHash", captureMode.hashCode().toLong())
            }
            // Route transition controls target the route host and all its child
            // providers. Keep this explicitly configured source in pass-through
            // mode so its ScrollView always draws through the native view tree.
            if (captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") {
                if (tracing) LiquidGlassTrace.counter("${traceProviderId()}.imperativePreservedPassThrough", 1L)
                return
            }
            if (mode in setOf("live", "static", "oneShot", "oneShotPassThrough", "livePassThrough", "frozen")) captureMode = mode
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    fun prepareFrozenBackdropImperatively(blurRadiusDp: Float) {
        if (captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") {
            if (LiquidGlassTrace.isEnabled()) {
                LiquidGlassTrace.counter("${traceProviderId()}.prepareFrozenPreservedPassThrough", 1L)
            }
            return
        }
        if (Build.VERSION.SDK_INT < 31 || !isAttachedToWindow || !recorder.hasRecording) {
            LiquidGlassPerfTelemetry.frozenSnapshotRequested()
            LiquidGlassPerfTelemetry.frozenSnapshotFailed()
            captureMode = "oneShot"
            return
        }
        LiquidGlassPerfTelemetry.frozenSnapshotRequested()
        val next = runCatching { FrozenBackdrop(this, providerId, blurRadiusDp) }
            .onSuccess { LiquidGlassPerfTelemetry.frozenSnapshotBlurRecorded() }
            .onFailure { LiquidGlassPerfTelemetry.frozenSnapshotFailed() }
            .getOrNull()
        if (next == null) {
            captureMode = "oneShot"
            return
        }
        frozenBackdrop?.release()
        frozenBackdrop = next
        // A frozen snapshot is shown as-is; scroll compensation must not shift it.
        fullRecordingScrollStampValid = false
        backdropDirty = false
        oneShotCaptured = true
        captureMode = "frozen"
        updateConsumerRegions(next.contentRenderNode)
        recorder.invalidateConsumers()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CoreLiquidGlassRegistry.registerProvider(providerId, this)
        if (captureMode == "oneShot" || captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") oneShotCaptured = false
        if (captureMode == "frozen" && recorder.hasConsumers && !recorder.hasRecording) captureMode = "oneShot"
        updateScrollObservation()
        coordinator.refreshScrollTargets()
        if (recorder.hasConsumers && shouldCapture() && !recorder.hasRecording) {
            coordinator.markDirty(GlassBackdropDirtyReason.INITIAL_CAPTURE)
        }
    }

    override fun onDetachedFromWindow() {
        sceneTexturePolicy.reset()
        CoreLiquidGlassRegistry.unregisterProvider(providerId, this)
        coordinator.setScrollObservationEnabled(false)
        coordinator.cancel(clearSourceDirties = true)
        frozenBackdrop?.release()
        frozenBackdrop = null
        backdropDirty = false
        oneShotCaptured = false
        LiquidGlassPerfTelemetry.removeProviderGeometry(providerId)
        recorder.release()
        resetScrollWindow()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val becameVisible = visibility == View.VISIBLE && !windowWasVisible
        windowWasVisible = visibility == View.VISIBLE
        if (becameVisible && isAttachedToWindow && recorder.hasConsumers && shouldCapture()) {
            // Re-record the current source tree when Android restores the app
            // window. Keep the configured capture mode, including pass-through.
            requestBackdropSourceRecord()
        }
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (shouldCapture() && width > 0 && height > 0 &&
            (width != oldWidth || height != oldHeight)
        ) {
            coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_GEOMETRY)
            updateScrollObservation()
        }
    }

    override fun onDescendantInvalidated(child: View, target: View) {
        if (shouldCapture() && recorder.hasConsumers) {
            LiquidGlassPerfTelemetry.descendantInvalidationReceived()
            if (!recorder.isConsumerSubtree(target, this)) {
                coordinator.markDirty(
                    if (captureMode == "live" || captureMode == "livePassThrough") GlassBackdropDirtyReason.SOURCE_STRUCTURE
                    else GlassBackdropDirtyReason.SOURCE_PAINT,
                )
            }
        }
        super.onDescendantInvalidated(child, target)
    }

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        scrollViewScanned = false
        cachedScrollView = null
        directChildBounds[child] = Rect(child.left, child.top, child.right, child.bottom)
        child.addOnLayoutChangeListener(directChildLayoutListener)
        coordinator.refreshScrollTargets()
        if (shouldCapture()) {
            coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_STRUCTURE)
        }
    }

    override fun onViewRemoved(child: View) {
        child.removeOnLayoutChangeListener(directChildLayoutListener)
        directChildBounds.remove(child)
        scrollViewScanned = false
        cachedScrollView = null
        super.onViewRemoved(child)
        coordinator.refreshScrollTargets()
        if (shouldCapture()) {
            coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_STRUCTURE)
        }
    }

    private var sharedPassLogTick = 0

    internal fun logSharedPassSkip(reason: String) {
        if (!DEBUG_SHARED_PASS) return
        if (sharedPassLogTick++ % 60 != 0) return
        android.util.Log.i("LiquidGlassShared", "pass " + reason + " id=" + providerId + " consumers=" + consumerBounds.size)
    }

    private fun sharedPassSurfaceEntries(): List<Pair<ExpoGlassSurfaceCoreView, com.newhu.liquidglass.core.SharedGlassEntry>> =
        consumerBounds.keys
            // A pass composites this provider's own recorded scene. Surfaces that sample
            // a *different* provider's scene (the tab bar reads routeScene) would be
            // painted with this provider's empty scene - transparent glass over the bar.
            .filterIsInstance<ExpoGlassSurfaceCoreView>()
            .filter { view -> view.glass.provider === this }
            .mapNotNull { view -> view.sharedPassEntry()?.let { entry -> view to entry } }
            .sortedWith(
                compareBy<Pair<ExpoGlassSurfaceCoreView, com.newhu.liquidglass.core.SharedGlassEntry>> { it.first.sharedPassZIndex }
                    .thenBy { it.first.sharedPassOrder },
            )

    internal fun sharedPassEntries(): List<com.newhu.liquidglass.core.SharedGlassEntry> =
        sharedPassSurfaceEntries().map { it.second }

    internal fun ensureSharedPassScene(): Boolean {
        if (recorder.contentNode != null) return true
        if (width <= 0 || height <= 0) return false
        recorder.recordOnly(width, height, drawContent = { target ->
            withConsumersHiddenFromScene { dispatchBackdropContent(target) }
        })
        return recorder.contentNode != null
    }

    internal fun recordedSceneNode(): android.graphics.RenderNode? = recorder.contentNode

    /**
     * Hides the surfaces this provider owns from the pass. The flag has to stay up until
     * after the pass has drawn: releasing it right after the tree let the per-surface
     * glass paint over the pass node, so the pass was paid for and never seen.
     */
    /** The surfaces this provider is about to composite in one pass. */
    internal fun passConsumerViews(): List<android.view.View> = consumerBounds.keys.toList()

    /** Surfaces whose bounds the last pass node actually covered. */
    internal fun passCoveredViews(): List<android.view.View> {
        val rect = com.newhu.liquidglass.core.SharedGlassPass.lastPassRect
        return sharedPassEligibleConsumers.filter { candidate ->
            if (candidate.width <= 0 || candidate.height <= 0) return@filter false
            val location = IntArray(2)
            candidate.getLocationInWindow(location)
            val left = location[0].toFloat()
            val top = location[1].toFloat()
            left >= rect.left - 1f && top >= rect.top - 1f &&
                left + candidate.width <= rect.right + 1f &&
                top + candidate.height <= rect.bottom + 1f
        }
    }

    /** True when this surface should wait for the provider's pass instead of drawing. */
    internal fun passCovers(view: android.view.View): Boolean =
        sharedPassEligibleConsumers.contains(view)

    internal fun setPassConsumersHidden(hidden: Boolean, views: Iterable<View> = consumerBounds.keys) {
        if (hidden && SharedGlassPassProbeLog.DEBUG_ENABLED) {
            SharedGlassPassProbeLog.log(
                "hide id=" + providerId + " consumers=" + consumerBounds.keys.joinToString(",") { view ->
                    (view as? ExpoGlassSurfaceCoreView)?.let { it.providerId + "@" + it.width + "x" + it.height } ?: view.toString()
                },
            )
        }
        for (view in views) {
            (view as? ExpoGlassSurfaceCoreView)?.sharedPassHandled = hidden
        }
    }

    internal fun drawScreenTreeWithPassConsumersHidden(canvas: Canvas) {
        for (view in consumerBounds.keys) {
            (view as? ExpoGlassSurfaceCoreView)?.sharedPassHandled = true
        }
        try {
            dispatchPassThroughScreenTree(canvas)
        } finally {
            for (view in consumerBounds.keys) {
                (view as? ExpoGlassSurfaceCoreView)?.sharedPassHandled = false
            }
        }
    }

    private fun sharedPassWanted(): Boolean =
        com.newhu.liquidglass.core.SharedGlassPass.ENABLED &&
            // Route-content providers only. A provider whose subtree does not contain the
            // backdrop content (the tab bar's provider, mode "static") records an empty
            // scene, and a pass on top of it paints transparent glass over the bar.
            (captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") &&
            consumerBounds.isNotEmpty() &&
            // During scroll the scene is a *windowed* recording whose origin and live
            // scroll delta the per-surface sampling chain compensates for; the pass's
            // per-shape snapshot chain does not, and the glass showed page content from
            // ~1180px away. Until that chain carries the window origin, the pass yields
            // to per-surface rendering while a scroll window is active.
            !scrollWindowCaptureActive

    private var pathTick = 0

    override fun dispatchDraw(canvas: Canvas) {
        com.newhu.liquidglass.core.SharedGlassPass.validateMultiShapeShader()
        if (DEBUG_SHARED_PASS && (pathTick++ < 6 || pathTick % 120 == 0)) {
            android.util.Log.i(
                "LiquidGlassPath",
                "tick=" + pathTick + " id=" + providerId + " mode=" + captureMode +
                    " consumers=" + consumerBounds.size +
                    " pass=" + com.newhu.liquidglass.core.SharedGlassPass.ENABLED +
                    " tracing=" + LiquidGlassTrace.isEnabled(),
            )
        }
        if (DEBUG_SHARED_PASS && debugRegistryTick % 60 == 0) {
            android.util.Log.i(
                "LiquidGlassPath",
                "id=" + providerId + " mode=" + captureMode + " consumers=" + consumerBounds.size +
                    " pass=" + com.newhu.liquidglass.core.SharedGlassPass.ENABLED,
            )
        }
        debugRegistryTick++
        if (DEBUG_SHARED_PASS && debugRegistryTick % 120 == 0) dumpSurfaceRegistry()
        val tracing = LiquidGlassTrace.isEnabled()
        // The shared glass pass must not depend on tracing being on: it used to sit
        // behind this early return, so the pass only ever ran while a performance
        // capture was active and ordinary use fell back to per-surface rendering.
        if (!tracing && !sharedPassWanted()) {
            dispatchProviderChildren(canvas)
            return
        }
        LiquidGlassTrace.beginSection("Provider.dispatchDraw")
        try {
            LiquidGlassTrace.counter("${traceProviderId()}.dispatchDrawScrollY", currentVerticalScrollOffsetY().toLong())
            LiquidGlassTrace.counter("${traceProviderId()}.dispatchDrawScrollWindowPending", if (scrollWindowCapturePending) 1L else 0L)
            LiquidGlassTrace.counter("${traceProviderId()}.dispatchDrawScrollWindowActive", if (scrollWindowCaptureActive) 1L else 0L)
            LiquidGlassTrace.counter("${traceProviderId()}.dispatchDrawHasRecording", if (recorder.hasRecording) 1L else 0L)
            LiquidGlassTrace.counter("${traceProviderId()}.dispatchDrawChildren", childCount.toLong())
            dispatchProviderChildren(canvas)
        } finally {
            LiquidGlassTrace.endSection()
        }
    }

    private fun dispatchProviderChildren(canvas: Canvas) {
        sharedPassEligibleConsumers.clear()
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) {
            val prefix = traceProviderId()
            LiquidGlassTrace.counter("$prefix.drawCaptureModeHash", captureMode.hashCode().toLong())
            LiquidGlassTrace.counter("$prefix.drawHasConsumers", if (recorder.hasConsumers) 1L else 0L)
            LiquidGlassTrace.counter("$prefix.drawBackdropDirty", if (backdropDirty) 1L else 0L)
        }
        LiquidGlassPerfTelemetry.routeDraw()
        // Clear the previous frame's suppression first: if this frame does not run a
        // pass, the surfaces must draw normally.
        if (SharedGlassPassProbeLog.DEBUG_ENABLED) {
            SharedGlassPassProbeLog.tick(
                "provider",
                providerId,
                "mode=" + captureMode + " consumers=" + consumerBounds.size +
                    " children=" + childCount + " pass=" +
                    com.newhu.liquidglass.core.SharedGlassPass.ENABLED,
            )
        }
        setPassConsumersHidden(false)
        if (captureOnly && captureMode == "frozen") return
        // The pass lives inside the oneShotPassThrough branch below: it must run after
        // the normal recording bookkeeping (regions, blurred sources), not instead of
        // it. Short-circuiting here starved every consumer that samples this scene.
        if (!recorder.hasConsumers) {
            if (tracing) LiquidGlassTrace.counter("${traceProviderId()}.drawPath", 0L)
            LiquidGlassPerfTelemetry.routeTreeTraversal()
            if (!captureOnly) super.dispatchDraw(canvas)
            return
        }
        if (captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") {
            if (tracing) LiquidGlassTrace.counter("${traceProviderId()}.drawPath", 1L)
            // Settle-time full re-record is requested by the coordinator via
            // hasWindowedRecordingOnly(); the provider is invalidated through the
            // normal source-record path.
            val recordScrollWindow = scrollWindowCapturePending && coordinator.isScrollActive &&
                !coordinator.hasPendingSourceRerecord
            val shouldRecord = shouldCapture() &&
                (captureMode == "livePassThrough" || recordScrollWindow || backdropDirty || !recorder.hasRecording || coordinator.shouldRecordSourceNow)
            if (shouldRecord && canvas.isHardwareAccelerated && width > 0 && height > 0) {
                backdropDirty = false
                val didRecord = if (recordScrollWindow) {
                    val bounds = calculateScrollCaptureBounds()
                    val traceRecord = tracingForProvider()
                    if (traceRecord) LiquidGlassTrace.beginSection("Provider.recordWindowAndDispatchTree")
                    val recordStartedNs = if (traceRecord) android.os.SystemClock.elapsedRealtimeNanos() else 0L
                    try {
                        recorder.recordWindow(width, height, bounds) { target ->
                            withConsumersHiddenFromScene { dispatchBackdropContent(target) }
                        }.also { recorded ->
                            if (recorded) {
                                scrollWindowBounds = bounds
                                recordedScrollOffsetY = currentVerticalScrollOffsetY()
                                if (DEBUG_SCROLL_WINDOW) android.util.Log.i(
                                    "GlassScrollWindow",
                                    "record id=" + providerId + " origin=" + recorder.originX + "," + recorder.originY +
                                        " bounds=" + bounds + " scrollY=" + recordedScrollOffsetY,
                                )
                            }
                        }
                    } finally {
                        if (traceRecord) {
                            LiquidGlassTrace.counter("${traceProviderId()}.recordWindowElapsedNs", android.os.SystemClock.elapsedRealtimeNanos() - recordStartedNs)
                            LiquidGlassTrace.endSection()
                        }
                    }
                } else {
                    resetScrollWindow()
                    if (DEBUG_SCROLL_WINDOW) android.util.Log.i(
                        "GlassScrollWindow",
                        "full-record id=" + providerId + " scrollY=" + currentVerticalScrollOffsetY(),
                    )
                    recorder.recordOnly(width, height, drawContent = { target ->
                        withConsumersHiddenFromScene { dispatchBackdropContent(target) }
                    })
                    true
                }
                if (didRecord) {
                    scrollWindowCapturePending = false
                    scrollWindowCaptureActive = recordScrollWindow
                    if (!recordScrollWindow) {
                        resetScrollWindow()
                        // A full recording is also taken at a scroll offset, and
                        // resetScrollWindow() just zeroed the stamp. Stamp it here,
                        // after the reset: without it the first scrolling frames sample
                        // the load-time page with zero compensation.
                        recordedScrollOffsetY = currentVerticalScrollOffsetY()
                        fullRecordingScrollStampValid = true
                    }
                } else {
                    backdropDirty = true
                }
                if (recorder.hasRecording) {
                    oneShotCaptured = true
                    coordinator.sourceRecordCompleted()
                    if (!scrollWindowCaptureActive) contentRenderNode?.let(::updateConsumerRegions)
                    // recordOnly() already schedules Consumer redraws. Window
                    // records do not, so only those need an explicit invalidate.
                    if (recordScrollWindow) recorder.invalidateConsumers()
                    if (!recordScrollWindow) {
                        LiquidGlassPerfTelemetry.routeRenderNodeRecord()
                        LiquidGlassPerfTelemetry.routeTreeTraversal()
                    }
                    LiquidGlassPerfTelemetry.backdropCapture(
                        providerId = providerId,
                        width = width,
                        height = height,
                        capturedPixelArea = consumerBounds.values.sumOf {
                            it.width().coerceAtLeast(0).toLong() * it.height().coerceAtLeast(0)
                        },
                        mode = if (scrollWindowCaptureActive) "oneShot-pass-through-scroll-window" else "oneShot-pass-through",
                    )
                } else {
                    backdropDirty = true
                    coordinator.sourceRecordDeferred()
                }
            } else if (shouldRecord) {
                coordinator.sourceRecordDeferred()
            }
            // A tab's accent row is sampled by its lens but never belongs in
            // the visible or ancestor scene (otherwise it ghosts through the
            // translucent shell while pressed).
            if (captureOnly) return
            // Keep the normal RN ScrollView draw path on screen. The Glass
            // consumer samples the separately retained one-shot RenderNode.
            LiquidGlassPerfTelemetry.routeTreeTraversal()
            if (sharedPassWanted()) {
                val sharedEntries = sharedPassSurfaceEntries()
                val sharedShapes = sharedEntries.map { it.second }
                if (sharedShapes.size >= com.newhu.liquidglass.core.SharedGlassPass.MIN_SHAPES &&
                    recorder.hasRecording
                ) {
                    sharedEntries.forEach { (surface, _) -> sharedPassEligibleConsumers.add(surface) }
                    setPassConsumersHidden(true, sharedPassEligibleConsumers)
                    dispatchPassThroughScreenTree(canvas)
                    val sharedDrawn = com.newhu.liquidglass.core.SharedGlassPass.draw(
                        canvas,
                        width,
                        height,
                        recorder.contentNode,
                        sharedShapes,
                        recorder.originX,
                        recorder.originY,
                        if (scrollWindowCaptureActive)
                            currentVerticalScrollOffsetY() - recordedScrollOffsetY
                        else 0,
                    )
                    if (sharedDrawn) {
                        PassSurfaceSuppression.arm(passCoveredViews())
                        if (DEBUG_SHARED_PASS) android.util.Log.i(
                            "LiquidGlassShared",
                            "oneShot id=" + providerId + " consumers=" + consumerBounds.size +
                                " shapes=" + sharedShapes.size + " drawn=true",
                        )
                        return
                    }
                    // Rare (first-time shader link failure). Redraw with consumers
                    // visible rather than leave a frame without glass.
                    sharedPassEligibleConsumers.clear()
                    setPassConsumersHidden(false)
                    dispatchPassThroughScreenTree(canvas)
                    return
                }
            }
            dispatchPassThroughScreenTree(canvas)
            return
        }
        if (tracing) LiquidGlassTrace.counter("${traceProviderId()}.drawPath", 2L)
        val shouldRecord = shouldCapture() &&
            (backdropDirty || !recorder.hasRecording || coordinator.shouldRecordSourceNow)
        if (shouldRecord) {
            backdropDirty = false
            if (captureMode == "oneShot") oneShotCaptured = true
        }
        // Use the React portal's explicit z-index and child order before assigning
        // slots: the consumer registry itself is an unordered identity map.
        val sharedShapes = sharedPassSurfaceEntries().map { it.second }
        val useSharedPass = com.newhu.liquidglass.core.SharedGlassPass.ENABLED && sharedShapes.size >= com.newhu.liquidglass.core.SharedGlassPass.MIN_SHAPES
        if (com.newhu.liquidglass.core.SharedGlassPass.ENABLED) {
            if (DEBUG_SHARED_PASS) {
                android.util.Log.i("LiquidGlassShared", "drawShared id=" + providerId + " consumers=" + consumerBounds.size + " shapes=" + sharedShapes.size)
            }
        }
        val sceneContent: (Canvas) -> Unit = if (useSharedPass) {
            { target -> withConsumersHiddenFromScene { dispatchBackdropContent(target) } }
        } else {
            ::dispatchBackdropContent
        }
        // When the shared pass paints, the scene must be recorded but not drawn: the
        // pass composites the recorded scene and the glass together. Drawing the
        // scene separately as well painted every translucent pixel twice, which is
        // what put a visible rectangular tone shift around the shapes.
        val shared = if (useSharedPass) {
            recorder.recordOnly(width, height, drawContent = sceneContent)
            true
        } else {
            recorder.drawShared(canvas, width, height, shouldRecord, sceneContent)
        }
        if (useSharedPass) {
            com.newhu.liquidglass.core.SharedGlassPass.draw(canvas, width, height, recorder.contentNode, sharedShapes)
        }
        if (shared && shouldRecord) {
            coordinator.sourceRecordCompleted()
            if (captureMode == "oneShot" && snapshotBlurRadiusDp > 0f) {
                LiquidGlassPerfTelemetry.frozenSnapshotRequested()
                frozenBackdrop?.release()
                frozenBackdrop = runCatching { FrozenBackdrop(this, providerId, snapshotBlurRadiusDp) }
                    .onSuccess { LiquidGlassPerfTelemetry.frozenSnapshotBlurRecorded() }
                    .onFailure { LiquidGlassPerfTelemetry.frozenSnapshotFailed() }
                    .getOrNull()
            }
            contentRenderNode?.let(::updateConsumerRegions)
            LiquidGlassPerfTelemetry.backdropCapture(
                providerId = providerId,
                width = width,
                height = height,
                capturedPixelArea = consumerBounds.values.sumOf { it.width().coerceAtLeast(0).toLong() * it.height().coerceAtLeast(0) },
                mode = if (captureMode == "live") "render-node-region-slices" else captureMode,
            )
        } else if (shouldRecord) {
            backdropDirty = true
            coordinator.sourceRecordDeferred()
        }
    }

    private fun dispatchBackdropContent(canvas: Canvas) {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("Provider.captureTreeTraversal")
        try {
            underlayProviderId?.let(CoreLiquidGlassRegistry::provider)?.takeIf { it !== this }?.let { underlay ->
                underlay.contentRenderNode?.takeIf { it.hasDisplayList() }?.let { node ->
                    val saved = canvas.save()
                    val underlayView = underlay.sourceView
                    if (underlayView.isAttachedToWindow && isAttachedToWindow) {
                        val underlayLoc = IntArray(2)
                        val selfLoc = IntArray(2)
                        underlayView.getLocationInWindow(underlayLoc)
                        getLocationInWindow(selfLoc)
                        canvas.translate(
                            (underlayLoc[0] + underlay.recordedOriginX - selfLoc[0] - recordedOriginX).toFloat(),
                            (underlayLoc[1] + underlay.recordedOriginY - selfLoc[1] - recordedOriginY).toFloat(),
                        )
                    }
                    canvas.drawRenderNode(node)
                    canvas.restoreToCount(saved)
                }
            }
            super.dispatchDraw(canvas)
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    internal fun dispatchPassThroughScreenTree(canvas: Canvas) {
        val tracing = LiquidGlassTrace.isEnabled()
        if (tracing) LiquidGlassTrace.beginSection("Provider.screenTreeTraversal")
        try {
            super.dispatchDraw(canvas)
        } finally {
            if (tracing) LiquidGlassTrace.endSection()
        }
    }

    private fun shouldCapture(): Boolean = when (captureMode) {
        "live", "static", "livePassThrough" -> true
        "oneShot" -> !oneShotCaptured
        // Pass-through keeps the visible route on the normal View drawing path,
        // while remaining eligible for a source rerecord when the coordinator
        // receives an explicit structure, geometry, or revision dirty. Ordinary
        // descendant paint invalidations stay paint-only in the coordinator.
        "oneShotPassThrough" -> true
        else -> false
    }

    private fun updateConsumerBounds(consumer: View) {
        if (width <= 0 || height <= 0 || consumer.width <= 0 || consumer.height <= 0) return
        getLocationInWindow(sourceLocation)
        consumer.getLocationInWindow(consumerLocation)
        val left = consumerLocation[0] - sourceLocation[0]
        val top = consumerLocation[1] - sourceLocation[1]
        updateConsumerBoundsFromRelative(consumer, left, top, fromLayoutResize = true)
    }

    private fun updateConsumerBoundsFromRelative(
        consumer: View,
        left: Int,
        top: Int,
        fromLayoutResize: Boolean = false,
    ) {
        if (width <= 0 || height <= 0 || consumer.width <= 0 || consumer.height <= 0) return
        val nextLeft = left.coerceIn(0, width)
        val nextTop = top.coerceIn(0, height)
        val nextRight = (left + consumer.width).coerceIn(0, width)
        val nextBottom = (top + consumer.height).coerceIn(0, height)
        val previous = consumerBounds[consumer]
        if (previous != null &&
            previous.left == nextLeft &&
            previous.top == nextTop &&
            previous.right == nextRight &&
            previous.bottom == nextBottom
        ) {
            return
        }
        val sizeChanged = previous == null ||
            previous.width() != (nextRight - nextLeft) ||
            previous.height() != (nextBottom - nextTop)
        val next = previous ?: Rect().also { consumerBounds[consumer] = it }
        next.set(nextLeft, nextTop, nextRight, nextBottom)
        if (DEBUG_SHARED_PASS) android.util.Log.i(
            "LiquidGlassRegistry",
            "bounds id=${consumer.id} ${next.left},${next.top} ${next.width()}x${next.height()} n=${consumerBounds.size} " +
                "surfaceProvider=${(consumer as? ExpoGlassSurfaceCoreView)?.providerId} thisProvider=$providerId",
        )
        if (fromLayoutResize || previous == null) {
            reportProviderGeometry()
        }
        if (scrollWindowCaptureActive) {
            val bounds = scrollWindowBounds
            if (sizeChanged || bounds == null || next.top < bounds.top || next.bottom > bounds.bottom) {
                resetScrollWindow()
                recorder.clearConsumerRegions()
                coordinator.markDirty(GlassBackdropDirtyReason.SOURCE_GEOMETRY)
            }
        } else if (sizeChanged && fromLayoutResize) {
            if (recorder.hasRecording) contentRenderNode?.let(::updateConsumerRegions)
            coordinator.markDirty(GlassBackdropDirtyReason.CONSUMER_GEOMETRY)
        } else {
            recorder.dropConsumerRegion(consumer)
        }
    }

    private fun updateConsumerRegions(source: RenderNode) {
        if (consumerBounds.isEmpty()) return
        recorder.updateConsumerRegions(consumerBounds, source, width, height)
    }

    private fun calculateScrollCaptureBounds(): Rect {
        val bounds = Rect()
        consumerBounds.values.forEach { consumer ->
            if (consumer.width() <= 0 || consumer.height() <= 0) return@forEach
            if (bounds.isEmpty) bounds.set(consumer) else bounds.union(consumer)
        }
        if (bounds.isEmpty) return Rect(0, 0, width, height)
        val margin = (224f * resources.displayMetrics.density).toInt()
        bounds.set(
            0,
            (bounds.top - margin).coerceAtLeast(0),
            width,
            (bounds.bottom + margin).coerceAtMost(height),
        )
        return bounds
    }

    private fun shouldRecordScrollWindow(scrollOffsetY: Int): Boolean {
        if (!recorder.hasRecording) return true
        val bounds = scrollWindowBounds ?: return true
        if (coordinator.hasPendingSourceRerecord) return false
        val deltaY = scrollOffsetY - recordedScrollOffsetY
        val opticalMargin = (48f * resources.displayMetrics.density).toInt()
        for (consumer in consumerBounds.values) {
            val neededTop = (consumer.top - opticalMargin).coerceAtLeast(0) + deltaY
            val neededBottom = (consumer.bottom + opticalMargin).coerceAtMost(height) + deltaY
            if (neededTop < bounds.top || neededBottom > bounds.bottom) return true
        }
        return false
    }

    private fun resolveVerticalScrollView(): ScrollView? {
        val cached = cachedScrollView?.get()
        if (cached != null && cached.isAttachedToWindow) return cached
        if (scrollViewScanned && cached != null && !cached.isAttachedToWindow) {
            scrollViewScanned = false
            cachedScrollView = null
        }
        if (scrollViewScanned && cached != null) return cached
        val found = findVerticalScrollView(this)
        cachedScrollView = found?.let { java.lang.ref.WeakReference(it) }
        scrollViewScanned = true
        return found
    }

    private fun currentVerticalScrollOffsetY(): Int = resolveVerticalScrollView()?.scrollY ?: 0

    private fun findVerticalScrollView(view: View): ScrollView? {
        if (view !== this && view is ScrollView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findVerticalScrollView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun resetScrollWindow() {
        scrollWindowCapturePending = false
        scrollWindowCaptureActive = false
        scrollWindowBounds = null
        // recordedScrollOffsetY is deliberately not zeroed here: callers that keep a
        // recording alive still need the stamp for compensation; callers that replace
        // the recording re-stamp immediately afterwards.
    }

    private fun reportProviderGeometry() {
        LiquidGlassPerfTelemetry.updateProviderGeometry(providerId, width, height, consumerBounds.values)
    }

    /**
     * A glass surface must never sample its own content. With content placed
     * above the glass the visible copy lives in the overlay, so suppressing the
     * consumer for the duration of the scene record removes only the invisible
     * measuring copy - and stops the refraction from duplicating text.
     */
    private inline fun withConsumersHiddenFromScene(block: () -> Unit) {
        for (key in consumerBounds.keys) {
            (key as? ExpoGlassSurfaceCoreView)?.sharedPassHandled = true
        }
        try {
            block()
        } finally {
            for (key in consumerBounds.keys) {
                (key as? ExpoGlassSurfaceCoreView)?.sharedPassHandled = false
            }
        }
    }

    private fun traceProviderId(): String = LiquidGlassTrace.safe(providerId)

    private fun tracingForProvider(): Boolean = LiquidGlassTrace.isEnabled()

    private fun updateScrollObservation() {
        coordinator.setScrollObservationEnabled(
            recorder.hasConsumers && (captureMode == "live" || captureMode == "oneShotPassThrough" || captureMode == "livePassThrough") && isAttachedToWindow,
        )
    }

}
