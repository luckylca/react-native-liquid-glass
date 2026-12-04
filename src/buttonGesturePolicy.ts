/** A stationary hold takes ownership before a later vertical drag can scroll. */
export const BUTTON_HOLD_DELAY_MS = 180;

export function buttonMoveDisposition(insideScroll: boolean, dx: number, dy: number): 'wait' | 'activate' | 'scroll' {
    'worklet';
    if (!insideScroll) return 'activate';
    if (Math.abs(dy) > 12) return 'scroll';
    if (Math.abs(dx) > 8) return 'activate';
    return 'wait';
}

export function buttonReleaseInside(x: number, y: number, width: number, height: number, hitSlop: number): boolean {
    'worklet';
    return x >= -hitSlop && x <= width + hitSlop && y >= -hitSlop && y <= height + hitSlop;
}
