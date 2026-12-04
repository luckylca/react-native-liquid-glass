package io.github.luckylca.liquidglass.backdrop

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

    public fun allows(mode: String, revision: Long, nowNs: Long, sourceDirty: Boolean,
                      sourceMoving: Boolean = false): Boolean {
        // Retained child RenderNodes can scroll without changing the parent's
        // recording revision. A bitmap of that graph would freeze those live
        // properties until the next capture window is recorded.
        if (mode == "frozen" || mode == "oneShotPassThrough" || mode == "livePassThrough" ||
            sourceDirty || sourceMoving || revision < 0L) {
            reset()
            return false
        }
        // Pass-through routes retain native child nodes. Their paint/scroll
        // properties can update independently of this recording's revision,
        // even across a quiescent capture-window boundary. Keep the original
        // RenderNode path for their lifetime, rather than switching to a
        // separately rendered bitmap when a scroll appears to have settled.
        // Independent scene/backdrop providers can still share textures.
        if (mode != "live") return true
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
