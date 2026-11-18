package com.newhu.liquidglass.rendering

/**
 * Which optical renderer a surface draws through.
 *
 * This exists to make the A/B measurable, not to become a permanent mode switch.
 * The contract forbids keeping competing production backends, so the plan is:
 *
 *  1. both paths available in one APK, so the same content can be measured on
 *     the same build against the code the new engine replaces;
 *  2. once the visual, animation and performance gates are met on device, the old
 *     chain is deleted and this flag goes with it.
 *
 * It is deliberately a plain object rather than a system property read per draw:
 * the decision is made once at surface creation, so no per-frame branch is added
 * to the hot path.
 */
public object GlassEngineSelection {

    /**
     * Set once at process start by the host that owns the configuration: the
     * Expo module reads its build-time constant, the native benchmark activity
     * sets it directly.
     */
    @Volatile
    public var useV3: Boolean = true

    /** True when the v3 engine can run: AGSL needs API 33 for RuntimeShader. */
    public fun supportsEngine(sdkInt: Int): Boolean = sdkInt >= 33
}
