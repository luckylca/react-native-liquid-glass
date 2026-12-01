/** Convert a window-space pointer coordinate into a clamped view-local x. */
export function pointerXInView(absoluteX: number, viewLeft: number, viewWidth: number): number {
    'worklet';
    if (!Number.isFinite(absoluteX) || !Number.isFinite(viewLeft) || !Number.isFinite(viewWidth) || viewWidth <= 0) {
        return 0;
    }
    return Math.min(viewWidth, Math.max(0, absoluteX - viewLeft));
}
