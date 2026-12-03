import React, { memo } from 'react';
import type { ReactNode } from 'react';
import type { AccessibilityState, StyleProp, ViewStyle } from 'react-native';
import { GlassButton } from './GlassButton';
import { DialogAction } from './DialogAction';
import { useIsInsideDialog } from './SurfaceEnvironmentContext';
import { useTheme } from '../theme';

export type ButtonType = 'default' | 'primary';
export interface AppButtonProps {
    type?: ButtonType;
    onPress?: () => void;
    disabled?: boolean;
    accessibilityLabel?: string;
    accessibilityState?: AccessibilityState;
    style?: StyleProp<ViewStyle>;
    contentStyle?: StyleProp<ViewStyle>;
    children?: ReactNode;
}

/** The consumer entry shares the reference renderer, except for dialog actions. */
export const Button = memo(function Button(props: AppButtonProps) {
    const inDialog = useIsInsideDialog();
    const theme = useTheme();
    if (inDialog) return <DialogAction {...props} />;
    const { type = 'default', ...rest } = props;
    return <GlassButton {...rest} appearance={type === 'primary' ? 'tinted' : 'surface'}
        tintColor={theme.colors.primary} />;
});
Button.displayName = 'LiquidGlassButton';
