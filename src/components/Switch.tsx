import React, { memo } from 'react';
import { GlassSwitch } from './GlassSwitch';

export interface AppSwitchProps {
    value?: boolean;
    defaultValue?: boolean;
    onValueChange?: (value: boolean) => void;
    disabled?: boolean;
    accessibilityLabel?: string;
    /** A clickable row owns the action when its trailing switch is passive. */
    interactive?: boolean;
    referenceBackdropColor?: string;
}

export const Switch = memo(function Switch(props: AppSwitchProps) {
    return <GlassSwitch {...props} />;
});
Switch.displayName = 'LiquidGlassSwitch';
