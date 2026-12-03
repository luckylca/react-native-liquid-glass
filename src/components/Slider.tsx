import React, { memo } from 'react';
import type { StyleProp, ViewStyle } from 'react-native';
import { GlassSlider } from './GlassSlider';

export interface AppSliderProps {
    value?: number;
    defaultValue?: number;
    minimumValue?: number;
    maximumValue?: number;
    step?: number;
    disabled?: boolean;
    showKeyPoints?: boolean;
    keyPoints?: number[];
    magnetThreshold?: number;
    onValueChange?: (value: number) => void;
    onSlidingComplete?: (value: number) => void;
    accessibilityLabel?: string;
    style?: StyleProp<ViewStyle>;
}

/** Preserve the application range API while sharing the actual glass slider. */
export const Slider = memo(function Slider({ minimumValue = 0, maximumValue = 100, ...props }: AppSliderProps) {
    return <GlassSlider {...props} min={minimumValue} max={maximumValue} />;
});
Slider.displayName = 'LiquidGlassSlider';
