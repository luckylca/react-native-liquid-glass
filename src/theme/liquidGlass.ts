import { Platform } from 'react-native';
import { buildLiquidGlassTheme } from './buildTheme';
import type { LiquidGlassTheme, ThemeFonts } from './types';

/**
 * Liquid Glass / pinned reference catalog theme.
 *
 * Base metrics come from the pinned glass reference catalog and are widened
 * here to glass geometry: 20dp cards, 48dp dialogs and 48dp search capsules.
 * The optical materials in `glass` are the values the Android renderer
 * consumes; do not tune them independently of the parity fixtures.
 */

const fonts: ThemeFonts = {
    regular: { fontFamily: Platform.select({ ios: 'System', default: 'sans-serif' })!, fontWeight: '400' },
    medium: { fontFamily: Platform.select({ ios: 'System', default: 'sans-serif-medium' })!, fontWeight: '500' },
    bold: { fontFamily: Platform.select({ ios: 'System', default: 'sans-serif' })!, fontWeight: '700' },
    heavy: { fontFamily: Platform.select({ ios: 'System', default: 'sans-serif' })!, fontWeight: '800' },
};

/** Liquid Glass light theme. */
export const liquidGlassLightTheme: LiquidGlassTheme = buildLiquidGlassTheme(false, fonts);

/** Liquid Glass dark theme. */
export const liquidGlassDarkTheme: LiquidGlassTheme = buildLiquidGlassTheme(true, fonts);
