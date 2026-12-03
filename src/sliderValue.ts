/** Preserve step and magnetic key-point semantics across both public slider APIs. */
export function resolveSliderValue(value: number, min: number, max: number, step = 0,
    keyPoints: readonly number[] = [], magnetThreshold = .02): number {
    const span = max - min;
    if (span <= 0) return min;
    let next = Math.max(min, Math.min(max, value));
    if (step > 0) next = min + Math.round((next - min) / step) * step;
    else {
        let distance = Math.max(0, magnetThreshold) * span;
        let target = next;
        for (const point of keyPoints) {
            if (point < min || point > max || !Number.isFinite(point)) continue;
            const delta = Math.abs(point - next);
            if (delta < distance) { target = point; distance = delta; }
        }
        next = target;
    }
    return Math.max(min, Math.min(max, next));
}
