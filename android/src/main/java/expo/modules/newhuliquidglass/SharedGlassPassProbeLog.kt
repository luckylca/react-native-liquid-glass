package expo.modules.newhuliquidglass

/** Throttled diagnostics for the shared-pass investigation. */
internal object SharedGlassPassProbeLog {
    const val DEBUG_ENABLED = false
    private val counters = HashMap<String, Int>()

    private val seen = HashSet<String>()

    fun tick(key: String, id: String, reason: String) {
        if (!DEBUG_ENABLED) return
        if (!seen.add(key + reason)) return
        android.util.Log.i("LiquidGlassSuppress", "$key id=$id $reason")
    }

    fun log(message: String) {
        if (!DEBUG_ENABLED) return
        val next = (counters["log"] ?: 0) + 1
        counters["log"] = next
        if (next % 60 != 1) return
        android.util.Log.i("LiquidGlassSuppress", message)
    }
}
