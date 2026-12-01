/**
 * Left offset for the reference slider's glass knob when it is rendered by the
 * local procedural material path. The Android renderer applies this clamp in
 * its value driver; keeping the same formula here preserves the quarter-knob
 * overhang at both endpoints on renderers without that driver.
 */
export function referenceSliderKnobOffset(progress: number, trackWidth: number, knobWidth = 40): number {
    'worklet';
    if (!Number.isFinite(progress) || !Number.isFinite(trackWidth) || !Number.isFinite(knobWidth) || trackWidth <= 0 || knobWidth <= 0) {
        return 0;
    }
    const fraction = Math.max(0, Math.min(1, progress));
    const left = fraction * trackWidth - knobWidth / 2;
    return Math.max(-knobWidth / 4, Math.min(trackWidth - knobWidth * 3 / 4, left));
}
