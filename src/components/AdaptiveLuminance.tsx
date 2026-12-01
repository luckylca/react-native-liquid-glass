import React, { memo } from 'react';
import type { ReactNode } from 'react';
import type { StyleProp, ViewStyle } from 'react-native';
import { View } from 'react-native';
import { resolveAdaptiveLuminanceForeground } from '../adaptiveLuminance';

export { resolveAdaptiveLuminanceForeground } from '../adaptiveLuminance';

export interface AdaptiveLuminanceProps {
    /** Relative luminance of the pixels behind the content, normalized to [0, 1]. */
    luminance: number;
    /** Foreground used over a bright sample. Defaults to black. */
    lightForeground?: string;
    /** Foreground used over a dark sample. Defaults to white. */
    darkForeground?: string;
    /** Optional fixed switch point; omit to choose whichever foreground has more contrast. */
    threshold?: number;
    /** Render content with the foreground that has the stronger contrast. */
    children: (foreground: string) => ReactNode;
    style?: StyleProp<ViewStyle>;
}

/**
 * Selects a readable foreground from a caller-supplied backdrop luminance.
 * The optical renderer owns scene sampling; this component stays platform
 * agnostic and can be fed a value from an image, sensor, or application model.
 */
export const AdaptiveLuminance = memo(function AdaptiveLuminance({
    luminance,
    lightForeground = '#000000',
    darkForeground = '#FFFFFF',
    threshold,
    children,
    style,
}: AdaptiveLuminanceProps) {
    const foreground = resolveAdaptiveLuminanceForeground(luminance, lightForeground, darkForeground, threshold);
    return <View style={style}>{children(foreground)}</View>;
});

AdaptiveLuminance.displayName = 'AdaptiveLuminance';
