import React from 'react';
import type { StyleProp, ViewStyle } from 'react-native';
import { GlassSurface } from '../GlassSurface';
import { useLiquidGlassTheme } from '../theme';

export interface ProgressiveBlurProps {
    children?: React.ReactNode;
    style?: StyleProp<ViewStyle>;
    height?: number;
    blurRadius?: number;
    tintIntensity?: number;
    samplingSource?: 'routeScene' | 'themeBackdrop';
}

/** A backdrop blur band that fades from opaque at its top to clear at its bottom. */
export function ProgressiveBlur({
    children,
    style,
    height = 128,
    blurRadius = 4,
    tintIntensity = 0.8,
    samplingSource = 'routeScene',
}: ProgressiveBlurProps) {
    const theme = useLiquidGlassTheme();
    const tint = theme.dark ? 'rgba(128,128,128,1)' : 'rgba(255,255,255,1)';

    return (
        <GlassSurface
            variant="surface"
            sampling="backdrop"
            samplingSource={samplingSource}
            contentPlacement="aboveGlass"
            progressiveBlurIntensity={tintIntensity}
            materialOverrides={{
                opticsModel: 'referenceParity',
                radius: 0,
                surfaceColor: { light: tint, dark: tint },
                opacity: 1,
                blurRadius,
                refractionHeight: 0,
                refractionAmount: 0,
                saturation: 1,
                chromaticAberration: 0,
                highlightAlpha: 0,
                highlightWidth: 0,
                innerShadowStrength: 0,
                shadowOpacity: 0,
                shadowRadius: 0,
                shadowOffsetY: 0,
            }}
            style={[{ height, borderRadius: 0, overflow: 'hidden' }, style]}
        >
            {children}
        </GlassSurface>
    );
}
