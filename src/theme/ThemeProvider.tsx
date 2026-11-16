import React, { createContext, useContext, useMemo } from 'react';
import { useColorScheme } from 'react-native';
import { resolveLiquidGlassTheme } from './registry';
import { MotionProvider } from '../motion/MotionProvider';
import type { LiquidGlassTheme } from './types';

export type ThemeMode = 'system' | 'light' | 'dark';

export interface LiquidGlassThemeProviderProps {
    /** Light / dark / system resolution. Defaults to 'system'. */
    mode?: ThemeMode;
    /** Request reduced motion from a consumer setting. */
    reducedMotion?: boolean;
    /** Explicit theme instance; wins over `mode`. */
    value?: LiquidGlassTheme;
    children: React.ReactNode;
}

const ThemeContext = createContext<LiquidGlassTheme>(resolveLiquidGlassTheme(false));

/**
 * Theme and motion scope for Liquid Glass components.
 *
 * This provider only resolves appearance and motion preference. It does not
 * mount a backdrop recorder: surfaces that sample the scene need
 * `GlassMaterialProvider` (or `LiquidGlassProvider`, which nests both) so the
 * component library can be used for static previews without starting native
 * capture.
 */
export function LiquidGlassThemeProvider({ mode = 'system', reducedMotion = false, value, children }: LiquidGlassThemeProviderProps) {
    const systemScheme = useColorScheme();

    const resolved = useMemo(() => {
        if (value) return value;
        const dark = mode === 'dark' || (mode === 'system' && systemScheme === 'dark');
        return resolveLiquidGlassTheme(dark);
    }, [value, mode, systemScheme]);

    return (
        <ThemeContext.Provider value={resolved}>
            <MotionProvider reduced={reducedMotion}>{children}</MotionProvider>
        </ThemeContext.Provider>
    );
}

/** Read the current Liquid Glass theme. */
export function useLiquidGlassTheme(): LiquidGlassTheme {
    return useContext(ThemeContext);
}

/** @deprecated Use {@link useLiquidGlassTheme}. */
export const useTheme = useLiquidGlassTheme;
