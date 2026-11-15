package expo.modules.newhuliquidglass

import android.graphics.Canvas
import android.graphics.RectF
import com.newhu.liquidglass.core.SharedGlassPass

/**
 * Glue between the provider view and the shared glass pass.
 *
 * Kept out of the view so the view keeps one responsibility - laying out and
 * drawing RN children - and so the ordering rules that make a pass correct live in
 * one place: parents before children, a scene recorded once for the pixels the pass
 * samples, and the surfaces hidden for the whole of it.
 */
internal object SharedGlassPassWiring {
    fun drawOnce(view: ExpoGlassProviderCoreView, canvas: Canvas): Boolean {
        val entries = view.sharedPassEntries()
        if (entries.size < SharedGlassPass.MIN_SHAPES) {
            view.logSharedPassSkip("entries=" + entries.size)
            return false
        }
        if (!view.ensureSharedPassScene()) {
            view.logSharedPassSkip("no-scene")
            return false
        }
        // The live scene goes down first, then the pass paints over it. Releasing the
        // hidden flags before the pass drew let the per-surface glass cover the pass
        // node: a flat-colour probe then showed green only *outside* the shapes, with
        // ordinary glass inside them, which is how this was caught.
        // The surfaces that a pass covers are drawn *after* this call within the same
        // frame, by the parent traversal, so the flag cannot be cleared here. It is
        // cleared at the start of the next dispatchDraw instead: clear, decide, set.
        view.setPassConsumersHidden(true)
        view.dispatchPassThroughScreenTree(canvas)
        if (SharedGlassPass.draw(canvas, view.width, view.height, view.recordedSceneNode(), entries)) {
            // Only the views this pass actually painted. A global flag hid the tab bar
            // while the search bar was composited.
            // Only the surfaces the node actually covers. A provider whose pass covers a
            // small shape must not silence a whole bar - the tab bar vanished that way.
            val painted = view.passConsumerViews().filter { candidate ->
                if (candidate.width <= 0 || candidate.height <= 0) return@filter false
                val location = IntArray(2)
                candidate.getLocationInWindow(location)
                val rect = SharedGlassPass.lastPassRect
                val left = location[0].toFloat()
                val top = location[1].toFloat()
                left >= rect.left - 1f && top >= rect.top - 1f &&
                    left + candidate.width <= rect.right + 1f &&
                    top + candidate.height <= rect.bottom + 1f
            }
            PassSurfaceSuppression.arm(painted)
            view.logSharedPassSkip("drawn=" + entries.size)
            return true
        }
        view.setPassConsumersHidden(false)
        view.logSharedPassSkip("draw-false")
        return false
    }
}
