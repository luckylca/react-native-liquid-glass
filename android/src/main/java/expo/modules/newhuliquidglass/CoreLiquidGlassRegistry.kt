package expo.modules.newhuliquidglass

import com.newhu.liquidglass.backdrop.LiquidGlassBackdropSource
import com.newhu.liquidglass.backdrop.GlassViewController
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

internal object CoreLiquidGlassRegistry {
    private val providers = ConcurrentHashMap<String, WeakReference<ExpoGlassProviderCoreView>>()
    // Keep weak subscriptions after initial resolution: a pager can hand the
    // same route alias from one native source to another without remounting
    // its bottom bar or changing the consumer's providerId prop.
    private val bindings = CopyOnWriteArrayList<Pair<String, WeakReference<GlassViewController>>>()
    @Volatile private var scrollTelemetryEnabled = false

    fun registerProvider(id: String, provider: ExpoGlassProviderCoreView) {
        providers[id] = WeakReference(provider)
        provider.setDetailedScrollTelemetryEnabled(scrollTelemetryEnabled)
        bindings.removeAll { (wantedId, reference) ->
            val controller = reference.get() ?: return@removeAll true
            if (wantedId != id) return@removeAll false
            controller.provider = provider
            false
        }
    }

    fun unregisterProvider(id: String, provider: ExpoGlassProviderCoreView) {
        if (providers[id]?.get() === provider) {
            providers.remove(id)
            bindings.removeAll { (wantedId, reference) ->
                val controller = reference.get() ?: return@removeAll true
                if (wantedId == id) controller.provider = null
                false
            }
        }
    }

    fun provider(id: String): LiquidGlassBackdropSource? = providers[id]?.get()

    fun setScrollTelemetryEnabled(enabled: Boolean) {
        scrollTelemetryEnabled = enabled
        for (reference in providers.values) reference.get()?.setDetailedScrollTelemetryEnabled(enabled)
    }

    fun resolve(id: String, controller: GlassViewController) {
        cancelWaiting(controller)
        bindings.add(id to WeakReference(controller))
        val provider = providers[id]?.get()
        controller.provider = provider
    }

    fun cancelWaiting(controller: GlassViewController) {
        bindings.removeAll { (_, reference) ->
            val waitingController = reference.get()
            waitingController == null || waitingController === controller
        }
    }

    fun setCaptureMode(id: String, mode: String) {
        for ((providerId, reference) in providers.entries) {
            if (providerId == id || providerId.startsWith("$id:")) {
                reference.get()?.setCaptureModeImperatively(mode)
            }
        }
    }

    fun prepareFrozenBackdrop(id: String, blurRadiusDp: Float) {
        for ((providerId, reference) in providers.entries) {
            if (providerId == id || providerId.startsWith("$id:")) {
                reference.get()?.prepareFrozenBackdropImperatively(blurRadiusDp)
            }
        }
    }
}
