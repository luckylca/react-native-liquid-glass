package expo.modules.newhuliquidglass

/** Throttled diagnostic: which surfaces are being kept out of the way, and by what. */
internal object SharedGlassPassProbeLog {
    private var tick = 0

    fun tick(id: String, reason: String): Boolean {
        if (!DEBUG_SURFACE_SUPPRESSION) return false
        if (tick++ % 90 != 0) return false
        android.util.Log.i("LiquidGlassSuppress", "skip id=$id reason=$reason")
        return false
    }
}

private const val DEBUG_SURFACE_SUPPRESSION = false
