package io.github.luckylca.liquidglass.telemetry

import android.os.Build
import android.os.Trace

/** Perfetto-only diagnostics. Calls are inert while Android tracing is disabled. */
public object LiquidGlassTrace {
    @Volatile private var detailedEnabled = true

    /** Keep Activity FrameTimeline/offset probes separate from verbose optical diagnostics. */
    public fun setDetailedEnabled(enabled: Boolean) {
        detailedEnabled = enabled
    }

    public fun isEnabled(): Boolean = detailedEnabled && Build.VERSION.SDK_INT >= 29 && Trace.isEnabled()

    public fun beginSection(name: String) {
        Trace.beginSection("LiquidGlass#$name")
    }

    public fun endSection() {
        Trace.endSection()
    }

    public fun counter(name: String, value: Long) {
        if (isEnabled()) Trace.setCounter("LiquidGlass.$name", value)
    }

    public fun safe(value: String): String = value.replace(Regex("[^A-Za-z0-9_.-]"), "_")
}
