import { GlassOverlay } from '../GlassSurface';
import { DialogContent } from './DialogContent';
import { dialogContentExit, dialogDimEnter, dialogDimExit, dialogLargeEnter } from '../motion';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import { useTheme } from '../theme';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { BackHandler, Modal, Pressable, StyleSheet, useWindowDimensions } from 'react-native';
import Animated, { runOnJS, useAnimatedStyle, useSharedValue, withSpring, withTiming } from 'react-native-reanimated';

/** Centered Liquid Glass dialog; its card and actions also power inline previews. */

export interface AppDialogProps {
    visible?: boolean;
    onClose?: () => void;
    title?: string;
    summary?: string;
    closeOnClickModal?: boolean;
    children?: ReactNode | ((close: () => void) => ReactNode);
}

const LARGE_MIN_WIDTH = 840;
const LARGE_MIN_HEIGHT = 480;

export const Dialog = React.memo(function Dialog({ visible = false, onClose, title, summary, closeOnClickModal = true, children }: AppDialogProps) {
    const theme = useTheme();
    // The dialog is always a glass overlay; a disabled material provider just
    // stops native sampling and the surface falls back to its own tint.
    const usesGlassMaterial = theme.glass.enabled;
    const reducedMotion = useReducedMotionPreference();
    const c = theme.components.dialog;
    const { width: windowW, height: windowH } = useWindowDimensions();

    // Mounted stays true while the exit animation plays, so the Modal is still
    // on screen when visible flips false.
    const [rendered, setRendered] = useState(visible);
    const visibleRef = useRef(visible);
    visibleRef.current = visible;
    const finishClose = useCallback(() => {
        if (!visibleRef.current) setRendered(false);
    }, []);

    const isLarge = windowW >= LARGE_MIN_WIDTH && windowH >= LARGE_MIN_HEIGHT;

    const dimOpacity = useSharedValue(0);
    const largeScale = useSharedValue(0.8);
    const largeOpacity = useSharedValue(0);

    useEffect(() => {
        if (visible) {
            setRendered(true);
            // Enter.
            dimOpacity.value = withTiming(1, reducedMotion ? { duration: 120 } : dialogDimEnter);
            // Pinned Dialog page centres the card on every screen size and scales
            // it in; the bottom sheet form read as a different component.
            largeOpacity.value = withTiming(1, reducedMotion ? { duration: 120 } : dialogDimEnter);
            largeScale.value = reducedMotion ? 1 : withSpring(1, dialogLargeEnter);
        } else if (rendered) {
            // Exit: content tween 260ms Decelerate(1.5), dim 250ms.
            const finish = (finished: boolean | undefined) => {
                if (finished) runOnJS(finishClose)();
            };
            dimOpacity.value = withTiming(0, reducedMotion ? { duration: 100 } : dialogDimExit);
            largeOpacity.value = withTiming(0, reducedMotion ? { duration: 100 } : dialogContentExit, finish);
            largeScale.value = reducedMotion ? 1 : withTiming(0.8, dialogContentExit);
        }
    }, [visible, rendered, reducedMotion, dimOpacity, largeOpacity, largeScale, finishClose]);

    const dimStyle = useAnimatedStyle(() => ({
        opacity: dimOpacity.value,
        backgroundColor: theme.dark ? 'rgba(18,18,18,0.56)' : 'rgba(41,41,58,0.23)',
    }));

    const largeStyle = useAnimatedStyle(() => ({
        opacity: largeOpacity.value,
        transform: [{ scale: largeScale.value }],
    }));

    const handleClose = useCallback(() => {
        onClose?.();
    }, [onClose]);

    const handleBackdrop = useCallback(() => {
        if (closeOnClickModal) handleClose();
    }, [closeOnClickModal, handleClose]);

    useEffect(() => {
        if (!usesGlassMaterial || !rendered) return;
        const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
            handleClose();
            return true;
        });
        return () => subscription.remove();
    }, [usesGlassMaterial, rendered, handleClose]);

    const content = (
                <Animated.View
                    style={{ flex: 1, padding: 40, justifyContent: 'center' }}
                >
                    <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFillObject, dimStyle]} />
                    <Pressable style={StyleSheet.absoluteFill} onPress={handleBackdrop} />
                    <Animated.View style={[{ width: '100%', maxWidth: c.maxWidth, alignSelf: 'center' }, largeStyle]}>
                        <DialogContent
                            title={title}
                            summary={summary}
                            style={{
                                maxHeight: isLarge ? (windowH * 2) / 3 : windowH - 80,
                            }}
                        >
                            {typeof children === 'function' ? (children as (close: () => void) => ReactNode)(handleClose) : children}
                        </DialogContent>
                    </Animated.View>
                </Animated.View>
    );

    if (usesGlassMaterial) return rendered ? <GlassOverlay zIndex={200}>{content}</GlassOverlay> : null;
    return (
        <Modal
            transparent
            statusBarTranslucent
            animationType="none"
            visible={rendered}
            onRequestClose={handleClose}
        >
            {content}
        </Modal>
    );
});
Dialog.displayName = 'Dialog';
