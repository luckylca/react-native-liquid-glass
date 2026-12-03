import React, { memo, useCallback, useLayoutEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, View, useWindowDimensions } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import Animated, { runOnJS, useAnimatedStyle, useSharedValue, withSpring, withTiming } from 'react-native-reanimated';
import { GlassOverlay, GlassSurface } from '../GlassSurface';
import { Icon, Text } from '../primitives';
import { useTheme } from '../theme';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import { GlassButton } from './GlassButton';

export interface ToastProps {
    visible?: boolean;
    message?: string;
    tone?: 'info' | 'success' | 'error';
    actionLabel?: string;
    onAction?: () => void;
    withDismissAction?: boolean;
    onDismiss?: () => void;
    /** Absolute bottom clearance. The default clears the kit's floating tabs. */
    bottomInset?: number;
}

const SPRING = { damping: 25, stiffness: 380, mass: .8 };

/** Compact transient feedback; the caller owns notification timing and actions. */
export const Toast = memo(function Toast(props: ToastProps) {
    const { visible = false, bottomInset } = props;
    const theme = useTheme();
    const reduced = useReducedMotionPreference();
    const insets = useSafeAreaInsets();
    const { width } = useWindowDimensions();
    const [rendered, setRendered] = useState(visible);
    const visibleRef = useRef(visible);
    visibleRef.current = visible;
    // Retain the outgoing content: clearing a notification must not animate an
    // empty capsule. A new notification can also interrupt an unfinished exit.
    const payload = useRef(props);
    if (visible) payload.current = props;
    const progress = useSharedValue(0);
    const finishExit = useCallback(() => {
        if (!visibleRef.current) setRendered(false);
    }, []);
    useLayoutEffect(() => {
        if (visible) {
            setRendered(true);
            progress.value = reduced ? withTiming(1, { duration: 120 }) : withSpring(1, SPRING);
        } else {
            progress.value = withTiming(0, { duration: reduced ? 100 : 180 }, finished => {
                if (finished) runOnJS(finishExit)();
            });
        }
    }, [finishExit, progress, reduced, visible]);
    const motionStyle = useAnimatedStyle(() => ({
        opacity: Math.min(1, Math.max(0, progress.value)),
        transform: reduced ? [] : [
            { translateY: 18 * (1 - progress.value) },
            { scale: .96 + .04 * progress.value },
        ],
    }), [reduced]);
    if (!visible && !rendered) return null;
    const { message, tone = 'info', actionLabel, onAction, withDismissAction, onDismiss } = payload.current;
    const accent = tone === 'error' ? theme.colors.error : theme.colors.primary;
    const icon = tone === 'success' ? 'check' : tone === 'error' ? 'exclamation' : 'information-variant';
    const maxWidth = Math.max(0, Math.min(420, width - 40 - insets.left - insets.right));
    return (
        <GlassOverlay zIndex={110}>
        <View pointerEvents={visible ? 'box-none' : 'none'} style={StyleSheet.absoluteFill}>
            <View pointerEvents="box-none" style={[styles.host, { bottom: bottomInset ?? insets.bottom + 84 }]}>
                <Animated.View style={[{ maxWidth, minWidth: Math.min(220, maxWidth) }, motionStyle]}>
                    <GlassSurface variant="notification" positioning="inFlow" sampling="backdrop"
                        samplingSource="routeScene" inlineBackdrop interactive={false}
                        style={{ minHeight: 56, borderRadius: 28 }}
                        contentStyle={styles.content}
                        materialOverrides={{
                            opticsModel: 'referenceParity', radius: 28,
                            referenceHighlightStyle: 'ambient',
                            blurRadius: 16, refractionHeight: 10, refractionAmount: -14,
                            saturation: 1.3, highlightAlpha: .5, highlightWidth: .5,
                            surfaceColor: { light: 'rgba(255,255,255,0.66)', dark: 'rgba(28,30,38,0.76)' },
                        }}>
                        <View style={[styles.status, { backgroundColor: theme.dark ? 'rgba(255,255,255,0.10)' : 'rgba(0,136,255,0.09)' }]}>
                            <Icon name={icon} size={20} color={accent} />
                        </View>
                        <Text type="body2" weight="medium" color={theme.colors.onGlass}
                            accessibilityLiveRegion="polite" numberOfLines={3} style={styles.message}>
                            {message}
                        </Text>
                        {actionLabel ? <GlassButton size="small" appearance="surface" onPress={onAction}
                            style={{ marginLeft: 4 }}>{actionLabel}</GlassButton> : null}
                        {withDismissAction ? <Pressable accessibilityRole="button" accessibilityLabel="关闭提示"
                            onPress={onDismiss} hitSlop={8} style={styles.dismiss}>
                            <Icon name="close" size={17} color={theme.colors.onGlassSecondary} />
                        </Pressable> : null}
                    </GlassSurface>
                </Animated.View>
            </View>
        </View>
        </GlassOverlay>
    );
});
Toast.displayName = 'LiquidGlassToast';

const styles = StyleSheet.create({
    host: { position: 'absolute', left: 20, right: 20, alignItems: 'center' },
    content: { minHeight: 56, paddingVertical: 12, paddingLeft: 12, paddingRight: 16,
        flexDirection: 'row', alignItems: 'center', gap: 10 },
    status: { width: 30, height: 30, borderRadius: 15, alignItems: 'center', justifyContent: 'center' },
    message: { flexShrink: 1, minWidth: 0 },
    dismiss: { width: 28, height: 28, alignItems: 'center', justifyContent: 'center', borderRadius: 14 },
});
