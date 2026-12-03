import React, { memo } from 'react';
import { Toast } from './Toast';
import type { ToastProps } from './Toast';

/** Compatibility entry; all transient glass feedback shares the Toast renderer. */
export type AppSnackbarProps = Omit<ToastProps, 'tone'>;
export const Snackbar = memo(function Snackbar(props: AppSnackbarProps) {
    return <Toast {...props} />;
});
Snackbar.displayName = 'LiquidGlassSnackbar';
