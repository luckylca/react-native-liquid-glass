import React, { memo, useCallback, useMemo } from 'react';
import { StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { measure, runOnJS, useAnimatedRef, useAnimatedStyle, useSharedValue, withSpring } from 'react-native-reanimated';
import { Text } from '../primitives';
import { useTheme } from '../theme';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import type { AppButtonProps } from './Button';

// The reference's solid dialog buttons retain the button motion model: 4dp
// growth, bounded drag translation and a critically damped press spring. The
// card supplies the glass; an action does not sample a second backdrop.
const PRESS = { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 };
const POSITION = { damping: Math.sqrt(300), stiffness: 300, mass: 1 };
export type DialogActionProps = AppButtonProps;

export const DialogAction = memo(function DialogAction({
    type = 'default', onPress, disabled = false, style, contentStyle, children, accessibilityLabel, accessibilityState,
}: AppButtonProps) {
    const theme = useTheme();
    const reduced = useReducedMotionPreference();
    const actionRef = useAnimatedRef<View>();
    const width = useSharedValue(1);
    const height = useSharedValue(48);
    const progress = useSharedValue(0);
    const dragX = useSharedValue(0);
    const dragY = useSharedValue(0);
    const finished = useSharedValue(false);
    const activated = useSharedValue(false);
    const downX = useSharedValue(0);
    const downY = useSharedValue(0);
    const activate = useCallback(() => { if (!disabled) onPress?.(); }, [disabled, onPress]);
    const gesture = useMemo(() => {
        const settle = () => {
            'worklet';
            progress.value = withSpring(0, PRESS);
            dragX.value = withSpring(0, POSITION);
            dragY.value = withSpring(0, POSITION);
        };
        const pan = Gesture.Pan().enabled(!disabled).minDistance(4).shouldCancelWhenOutside(false)
            .onBegin((event) => {
                finished.value = false;
                activated.value = false;
                const bounds = measure(actionRef);
                downX.value = bounds ? event.absoluteX - bounds.pageX : event.x;
                downY.value = bounds ? event.absoluteY - bounds.pageY : event.y;
                progress.value = withSpring(1, PRESS);
            })
            .onStart(() => { activated.value = true; })
            .onUpdate((event) => {
                dragX.value = withSpring(event.translationX, POSITION);
                dragY.value = withSpring(event.translationY, POSITION);
            })
            .onEnd((event, success) => {
                finished.value = true;
                const x = downX.value + event.translationX;
                const y = downY.value + event.translationY;
                settle();
                if (success && x >= 0 && x <= width.value && y >= 0 && y <= height.value) runOnJS(activate)();
            })
            .onFinalize(() => {
                if (activated.value && !finished.value) { finished.value = true; settle(); }
            });
        const tap = Gesture.Tap().enabled(!disabled).maxDuration(60_000).maxDistance(12)
            .onEnd((_event, success) => {
                if (!success || finished.value) return;
                finished.value = true;
                settle();
                runOnJS(activate)();
            })
            .onFinalize((_event, success) => {
                if (!success && !activated.value && !finished.value) { finished.value = true; settle(); }
            });
        return Gesture.Race(pan, tap);
    }, [actionRef, activate, activated, disabled, downX, downY, dragX, dragY, finished, height, progress, width]);
    const motionStyle = useAnimatedStyle(() => {
        if (reduced) return { transform: [{ scale: 1 }] };
        const w = Math.max(width.value, 1);
        const h = Math.max(height.value, 1);
        const minimum = Math.min(w, h);
        const maximum = Math.max(w, h);
        const x = dragX.value;
        const y = dragY.value;
        const angle = Math.atan2(y, x);
        const growth = 4 / h;
        const scale = 1 + growth * progress.value;
        return {
            transform: [
                { translateX: minimum * Math.tanh(0.05 * x / minimum) },
                { translateY: minimum * Math.tanh(0.05 * y / minimum) },
                { scaleX: scale + growth * Math.abs(Math.cos(angle) * x / maximum) * Math.min(w / h, 1) },
                { scaleY: scale + growth * Math.abs(Math.sin(angle) * y / maximum) * Math.min(h / w, 1) },
            ],
        };
    }, [reduced]);
    const pressedStyle = useAnimatedStyle(() => ({ opacity: 0.1 * progress.value }));
    const primary = type === 'primary';
    const backgroundColor = disabled
        ? primary ? theme.colors.disabledPrimaryButton : theme.colors.disabledSecondaryVariant
        : primary ? (theme.dark ? '#0091FF' : '#0088FF')
            : theme.dark ? 'rgba(18,18,18,0.2)' : 'rgba(250,250,250,0.2)';
    const color = primary ? '#FFFFFF' : theme.dark ? '#FFFFFF' : '#000000';
    return (
        <GestureDetector gesture={gesture}>
            <Animated.View
                ref={actionRef}
                collapsable={false}
                onLayout={(event) => {
                    width.value = event.nativeEvent.layout.width;
                    height.value = event.nativeEvent.layout.height;
                }}
                accessible
                accessibilityRole="button"
                accessibilityLabel={accessibilityLabel ?? (typeof children === 'string' ? children : undefined)}
                accessibilityState={{ ...accessibilityState, disabled }}
                accessibilityActions={[{ name: 'activate' }]}
                onAccessibilityAction={(event) => { if (event.nativeEvent.actionName === 'activate') activate(); }}
                style={[styles.action, { backgroundColor, opacity: disabled ? 0.5 : 1 }, style, motionStyle]}
            >
                <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFillObject, { backgroundColor: '#FFFFFF' }, pressedStyle]} />
                <View pointerEvents="none" style={[styles.content, contentStyle]}>
                    {typeof children === 'string'
                        ? <Text size={16} weight="normal" color={color} style={{ lineHeight: 20 }}>{children}</Text>
                        : children}
                </View>
            </Animated.View>
        </GestureDetector>
    );
});

const styles = StyleSheet.create({
    action: { height: 48, minWidth: 48, borderRadius: 24, overflow: 'hidden', justifyContent: 'center', alignItems: 'center', paddingHorizontal: 16 },
    content: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 4 },
});
