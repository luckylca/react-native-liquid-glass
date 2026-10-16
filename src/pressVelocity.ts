/** Release-velocity fit used by the pinned WebGL reference. */
export interface GlassPointerSample {
    timeSeconds: number;
    x: number;
    y: number;
}

/** Least-squares 2D velocity over the newest 100ms/20 samples, in dp/s. */
export function estimateGlassPointerVelocity(
    samples: readonly GlassPointerSample[],
    windowSeconds = 0.1,
): { x: number; y: number } {
    if (samples.length < 2) return { x: 0, y: 0 };
    const now = samples[samples.length - 1].timeSeconds;
    const cutoff = now - windowSeconds;
    let n = 0, sumT = 0, sumTT = 0, sumX = 0, sumY = 0, sumTX = 0, sumTY = 0;
    for (let index = samples.length - 1; index >= 0 && n < 20; index--) {
        const sample = samples[index];
        if (sample.timeSeconds < cutoff) break;
        const t = sample.timeSeconds - now;
        n++;
        sumT += t;
        sumTT += t * t;
        sumX += sample.x;
        sumY += sample.y;
        sumTX += t * sample.x;
        sumTY += t * sample.y;
    }
    if (n < 2) return { x: 0, y: 0 };
    const denominator = n * sumTT - sumT * sumT;
    if (Math.abs(denominator) < 1e-9) return { x: 0, y: 0 };
    return {
        x: (n * sumTX - sumT * sumX) / denominator,
        y: (n * sumTY - sumT * sumY) / denominator,
    };
}
