package com.newhu.liquidglass.backdrop

/**
 * Promote a quiescent live source to the shared texture path. A changing source
 * always uses the current RenderNode; this never delays source recording or
 * animation. Revisions also remain mandatory in BackdropRecorder's texture key.
 */
public class StableSceneTexturePolicy(
    private val stableForNs: Long = 32_000_000L,
) {
    private var observedRevision = Long.MIN_VALUE
    private var observedAtNs = 0L

    public fun allows(mode: String, revision: Long, nowNs: Long, sourceDirty: Boolean): Boolean {
        if (mode == "frozen" || sourceDirty || revision < 0L) {
            reset()
            return false
        }
        // A pass-through route can re-record its scroll window every frame.
        // Its explicit capture mode is preserved, but its changing revisions
        // must not start full-scene HardwareRenderer texture copies that will
        // already be obsolete when their images become available.
        if (mode != "live" && mode != "livePassThrough" && mode != "oneShotPassThrough") return true
        if (observedRevision != revision || nowNs < observedAtNs) {
            observedRevision = revision
            observedAtNs = nowNs
            return false
        }
        return nowNs - observedAtNs >= stableForNs
    }

    public fun reset() {
        observedRevision = Long.MIN_VALUE
        observedAtNs = 0L
    }
}
