/** Release-velocity fit used by the pinned WebGL reference. */
export interface GlassPointerSample {
    timeSeconds: number;
    x: number;
    y: number;
}
/** Least-squares 2D velocity over the newest 100ms/20 samples, in dp/s. */
export declare function estimateGlassPointerVelocity(samples: readonly GlassPointerSample[], windowSeconds?: number): {
    x: number;
    y: number;
};
