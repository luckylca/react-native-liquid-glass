import { liquidGlassDarkTheme, liquidGlassLightTheme } from './liquidGlass';
import { resolveThemeVariant } from './selectVariant';
import type { LiquidGlassTheme } from './types';

export { resolveThemeVariant };

/** The only appearance variant table this package owns. */
export const liquidGlassThemeVariants: Readonly<Record<'light' | 'dark', LiquidGlassTheme>> = {
    light: liquidGlassLightTheme,
    dark: liquidGlassDarkTheme,
};

/** Resolve the Liquid Glass theme for the current appearance. */
export function resolveLiquidGlassTheme(dark: boolean): LiquidGlassTheme {
    return resolveThemeVariant(liquidGlassThemeVariants, dark);
}
