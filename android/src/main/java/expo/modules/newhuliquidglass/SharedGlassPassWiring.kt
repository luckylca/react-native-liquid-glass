package expo.modules.newhuliquidglass

import android.graphics.Canvas
import com.newhu.liquidglass.core.SharedGlassPass

/**
 * Glue between the provider view and the shared glass pass.
 *
 * Kept out of the view so the view keeps one responsibility - laying out and
 * drawing RN children - and so the ordering rules that make a pass correct live in
 * one place: parents before children, and a scene recorded once for the pixels the
 * pass samples.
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
        val drawn = SharedGlassPass.draw(canvas, view.width, view.height, view.recordedSceneNode(), entries)
        if (!drawn) {
            view.logSharedPassSkip("draw-false")
            return false
        }
        view.logSharedPassSkip("drawn=" + entries.size)
        view.drawScreenTreeWithPassConsumersHidden(canvas)
        return true
    }
}
