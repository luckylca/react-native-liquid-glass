package expo.modules.newhuliquidglass

import android.view.Choreographer
import android.view.View
import java.util.Collections
import java.util.WeakHashMap

/**
 * Which surfaces a shared pass has painted this frame.
 *
 * A process-wide boolean was tried and is wrong: it hides surfaces that no pass covers -
 * the tab bar vanished while the search bar was being composited. The suppression has to
 * name the views, and it has to outlive the provider that armed it, because the covered
 * surfaces are drawn afterwards by the parent traversal. It is released at the start of
 * the next frame, so a frame that runs no pass leaves every surface drawing normally.
 */
internal object PassSurfaceSuppression {
    private val views = Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    @Volatile
    private var armed = false

    private var releasePending = false

    fun arm(covered: Collection<View>) {
        if (covered.isEmpty()) return
        views.addAll(covered)
        armed = true
        if (releasePending) return
        releasePending = true
        Choreographer.getInstance().postFrameCallback {
            armed = false
            views.clear()
            releasePending = false
        }
    }

    fun isSuppressed(view: View): Boolean = armed && views.contains(view)
}
