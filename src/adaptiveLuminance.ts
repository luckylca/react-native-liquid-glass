/** WCAG relative-luminance contrast selection for two foreground candidates. */
export function resolveAdaptiveLuminanceForeground(
    luminance: number,
    lightForeground = '#000000',
    darkForeground = '#FFFFFF',
    threshold?: number,
) {
    const sample = Math.max(0, Math.min(1, Number.isFinite(luminance) ? luminance : 0));
    if (threshold != null && Number.isFinite(threshold)) {
        return sample > Math.max(0, Math.min(1, threshold)) ? lightForeground : darkForeground;
    }
    const contrastAgainstBlack = (sample + 0.05) / 0.05;
    const contrastAgainstWhite = 1.05 / (sample + 0.05);
    return contrastAgainstBlack >= contrastAgainstWhite ? lightForeground : darkForeground;
}
