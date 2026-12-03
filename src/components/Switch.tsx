import React, { memo } from 'react';
import { GlassSwitch } from './GlassSwitch';

export interface AppSwitchProps {
    value?: boolean;
    defaultValue?: boolean;
    onValueChange?: (value: boolean) => void;
    disabled?: boolean;
    accessibilityLabel?: string;
    /** A ListRow owns the action; its trailing switch still supports tap and drag. */
    interactive?: boolean;
    referenceBackdropColor?: string;
}

export const Switch = memo(function Switch(props: AppSwitchProps) {
    return <GlassSwitch {...props} />;
});
Switch.displayName = 'LiquidGlassSwitch';
