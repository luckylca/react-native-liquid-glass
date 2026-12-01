import {
    sliderDragOverlay,
    sliderProgressDrag,
    sliderProgressIdle,
    sliderThumbScale,
} from '../motion';
import { GlassSurface } from '../GlassSurface';
import { useSurfaceEnvironment } from './SurfaceEnvironmentContext';
import { useTheme } from '../theme';
import React, { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { AccessibilityActionEvent, LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
    runOnJS,
    useAnimatedReaction,
    useAnimatedStyle,
    useDerivedValue,
    useSharedValue,
    withSpring,
    withTiming,
} from 'react-native-reanimated';

/**
 * Miuix / HyperOS Slider.
 *
 * Geometry and motion are ported from Slider.kt via the local miuix-vue
 * reference: 28dp pill track, knobR = thumbR × 0.72, active scale 1.127.
 */
export interface AppSliderProps {
    value?: number;
    /** Initial value when `value` is uncontrolled. */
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

const ACTIVE_SCALE = 1.127;
const EMPTY_KEY_POINTS: number[] = [];

export const Slider = memo(function Slider({
    value: valueProp,
    defaultValue = 0,
    minimumValue = 0,
    maximumValue = 100,
    step = 0,
    disabled = false,
    showKeyPoints = false,
    keyPoints = EMPTY_KEY_POINTS,
    magnetThreshold = 0.02,
    onValueChange,
    onSlidingComplete,
    accessibilityLabel,
    style,
}: AppSliderProps) {
    const theme = useTheme();
    const controlled = valueProp !== undefined;
    const [internalValue, setInternalValue] = useState(defaultValue);
    const value = controlled ? valueProp : internalValue;
    const embeddedInGlassOverlay = useSurfaceEnvironment() === 'glassOverlay';
    const tokens = theme.components.slider;
    // A slider inside a glass overlay keeps a solid knob: a nested lens would
    // refract the overlay's own body instead of the scene.
    const useGlassThumb = !embeddedInGlassOverlay;
    const trackHeight = tokens.height;
    const range = Math.max(maximumValue - minimumValue, 0);
    const clampedValue = clamp(value, minimumValue, maximumValue);
    const initialFraction = range > 0 ? (clampedValue - minimumValue) / range : 0;

    const [trackWidth, setTrackWidth] = useState(0);
    const width = useSharedValue(0);
    const progress = useSharedValue(initialFraction);
    const currentValue = useSharedValue(clampedValue);
    const active = useSharedValue(0);
    const glassPressProgress = useSharedValue(0);
    useAnimatedReaction(
        () => {
            const valueTarget = range > 0
                ? clamp((currentValue.value - minimumValue) / range, 0, 1)
                : 0;
            const valueIsSettling = Math.abs(progress.value - valueTarget) > 0.002;
            return active.value === 1 || valueIsSettling ? 1 : 0;
        },
        (target, previous) => {
            if (target === previous) return;
            glassPressProgress.value = withSpring(
                target,
                { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 },
            );
        },
        [active, currentValue, glassPressProgress, minimumValue, progress, range],
    );
    const startX = useSharedValue(0);
    const startY = useSharedValue(0);
    const activated = useSharedValue(0);
    const lastEmitted = useRef(clampedValue);

    const emitChange = useCallback((next: number) => {
        lastEmitted.current = next;
        if (!controlled) setInternalValue(next);
        onValueChange?.(next);
    }, [controlled, onValueChange]);

    const emitComplete = useCallback((next: number) => {
        onSlidingComplete?.(next);
    }, [onSlidingComplete]);

    useEffect(() => {
        currentValue.value = clampedValue;
        if (Math.abs(clampedValue - lastEmitted.current) < 0.000001) return;
        progress.value = withSpring(
            range > 0 ? (clampedValue - minimumValue) / range : 0,
            sliderProgressIdle,
        );
    }, [clampedValue, currentValue, minimumValue, progress, range]);

    const setValueFromPosition = useCallback((position: number) => {
        'worklet';
        const thumbRadius = trackHeight / 2;
        const available = Math.max(width.value - trackHeight, 0);
        const fraction = available > 0
            ? Math.max(0, Math.min(1, (position - thumbRadius) / available))
            : 0;

        let next = minimumValue + fraction * range;
        if (step > 0) {
            next = minimumValue + Math.round((next - minimumValue) / step) * step;
        } else if (keyPoints.length > 0 && range > 0) {
            let nearest = keyPoints[0] ?? next;
            let distance = Math.abs((nearest - minimumValue) / range - fraction);
            for (let i = 1; i < keyPoints.length; i += 1) {
                const point = keyPoints[i] ?? next;
                const nextDistance = Math.abs((point - minimumValue) / range - fraction);
                if (nextDistance < distance) {
                    nearest = point;
                    distance = nextDistance;
                }
            }
            if (distance < magnetThreshold) next = nearest;
        }

        next = Math.max(minimumValue, Math.min(maximumValue, next));
        const nextFraction = range > 0 ? (next - minimumValue) / range : 0;
        progress.value = withSpring(nextFraction, sliderProgressDrag);

        if (Math.abs(next - currentValue.value) > 0.000001) {
            currentValue.value = next;
            runOnJS(emitChange)(next);
        }
    }, [currentValue, emitChange, keyPoints, magnetThreshold, maximumValue, minimumValue, progress, range, step, trackHeight, width]);

    const finishInteraction = useCallback(() => {
        'worklet';
        active.value = 0;
        const settledFraction = range > 0
            ? (currentValue.value - minimumValue) / range
            : 0;
        progress.value = withSpring(settledFraction, sliderProgressIdle);
        runOnJS(emitComplete)(currentValue.value);
    }, [active, currentValue, emitComplete, minimumValue, progress, range]);

    const gesture = useMemo(() => Gesture.Pan()
        .enabled(!disabled)
        .manualActivation(true)
        .onTouchesDown((event) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            startX.value = touch.x;
            startY.value = touch.y;
            activated.value = 0;
            active.value = 1;
        })
        .onTouchesMove((event, state) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            const dx = touch.x - startX.value;
            const dy = touch.y - startY.value;

            if (Math.abs(dy) > 6 && Math.abs(dy) > Math.abs(dx)) {
                active.value = 0;
                state.fail();
                return;
            }
            if (Math.abs(dx) > 3) {
                activated.value = 1;
                state.activate();
                setValueFromPosition(touch.x);
            }
        })
        .onUpdate((event) => {
            setValueFromPosition(event.x);
        })
        .onTouchesUp((event, state) => {
            const touch = event.changedTouches[0];
            if (!touch || activated.value === 1) return;
            setValueFromPosition(touch.x);
            state.activate();
            state.end();
        })
        .onEnd(finishInteraction)
        .onFinalize(() => {
            active.value = 0;
            activated.value = 0;
        })
        .onTouchesCancelled(() => {
            active.value = 0;
            activated.value = 0;
        }), [active, activated, disabled, finishInteraction, setValueFromPosition, startX, startY]);

    const fillStyle = useAnimatedStyle(() => {
        const thumbRadius = trackHeight / 2;
        const available = Math.max(width.value - trackHeight, 0);
        return { width: thumbRadius + progress.value * available + thumbRadius };
    });

    const knobRadius = trackHeight / 2 * tokens.knobRatio;
    const knobStyle = useAnimatedStyle(() => {
        const thumbRadius = trackHeight / 2;
        const available = Math.max(width.value - trackHeight, 0);
        const center = thumbRadius + progress.value * available;
        return {
            transform: [
                { translateX: center - knobRadius },
                { scale: withSpring(active.value ? ACTIVE_SCALE : 1, sliderThumbScale) },
            ],
        };
    });

    const overlayStyle = useAnimatedStyle(() => ({
        opacity: withTiming(active.value ? 0.044 : 0, sliderDragOverlay),
    }));

    const visiblePoints = useMemo(() => keyPoints.length > 0
        ? keyPoints
        : showKeyPoints && step > 0
            ? createStepPoints(minimumValue, maximumValue, step)
            : EMPTY_KEY_POINTS,
    [keyPoints, maximumValue, minimumValue, showKeyPoints, step]);
    const valueFraction = range > 0 ? (clampedValue - minimumValue) / range : 0;

    const onLayout = (event: LayoutChangeEvent) => {
        const nextWidth = event.nativeEvent.layout.width;
        setTrackWidth(nextWidth);
        width.value = nextWidth;
    };

    const onAccessibilityAction = (event: AccessibilityActionEvent) => {
        if (disabled || range <= 0) return;
        const amount = step > 0 ? step : range / 20;
        const direction = event.nativeEvent.actionName === 'increment' ? 1 : -1;
        const next = clamp(clampedValue + amount * direction, minimumValue, maximumValue);
        if (Math.abs(next - clampedValue) < 0.000001) return;
        if (!controlled) {
            currentValue.value = next;
            progress.value = withSpring((next - minimumValue) / range, sliderProgressIdle);
        }
        emitChange(next);
        emitComplete(next);
    };

    return (
        <GestureDetector gesture={gesture}>
            <Animated.View
                accessibilityRole="adjustable"
                accessibilityLabel={accessibilityLabel}
                accessibilityState={{ disabled }}
                accessibilityValue={{ min: minimumValue, max: maximumValue, now: clampedValue }}
                accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
                onAccessibilityAction={onAccessibilityAction}
                onLayout={onLayout}
                style={[
                    styles.track,
                    {
                        height: tokens.height,
                        borderRadius: theme.radius.full,
                        backgroundColor: disabled
                            ? theme.colors.disabledSecondary
                            : theme.colors.sliderBackground,
                    },
                    style,
                ]}
            >
                <Animated.View
                    style={[
                        StyleSheet.absoluteFill,
                        {
                            right: undefined,
                            borderRadius: theme.radius.full,
                            backgroundColor: disabled
                                ? theme.colors.disabledPrimarySlider
                                : theme.colors.primary,
                        },
                        fillStyle,
                    ]}
                />
                <Animated.View
                    pointerEvents="none"
                    style={[StyleSheet.absoluteFill, styles.dragOverlay, overlayStyle]}
                />
                {visiblePoints.map((point, index) => {
                    const fraction = range > 0
                        ? clamp((point - minimumValue) / range, 0, 1)
                        : 0;
                    const radius = tokens.height / tokens.keyPointDivisor;
                    const left = tokens.height / 2 + fraction * Math.max(trackWidth - tokens.height, 0) - radius;
                    return (
                        <SliderKeyPoint
                            key={`${point}-${index}`}
                            left={left}
                            top={tokens.height / 2 - radius}
                            size={radius * 2}
                            radius={radius}
                            active={fraction <= valueFraction}
                            activeColor={theme.colors.sliderKeyPointForeground}
                            inactiveColor={theme.colors.sliderKeyPoint}
                        />
                    );
                })}
                <Animated.View
                    pointerEvents="none"
                    style={[
                        styles.knob,
                        {
                            top: tokens.height / 2 - knobRadius,
                            width: knobRadius * 2,
                            height: knobRadius * 2,
                            borderRadius: knobRadius,
                            backgroundColor: useGlassThumb
                                ? 'transparent'
                                : disabled
                                    ? theme.colors.disabledOnPrimary
                                    : theme.colors.onPrimary,
                        },
                        knobStyle,
                    ]}
                >
                    {useGlassThumb ? (
                        <GlassSurface
                            variant="tabSelectionLens"
                            positioning="inFlow"
                            // The thumb is a small optical control over the route.
                            // Sample the visible scene instead of the local
                            // procedural material used by non-optical fallbacks.
                            sampling="backdrop"
                            samplingSource="routeScene"
                            pointerEvents="none"
                            opticalProgress={glassPressProgress}
                            materialOverrides={{
                                referenceInteractionProfile: 'slider',
                                referenceHighlightStyle: 'ambient',
                                radius: 12,
                                blurRadius: 8,
                                refractionHeight: 10,
                                refractionAmount: -14,
                                saturation: 1,
                                chromaticAberration: 1,
                                highlightAlpha: 1,
                                highlightWidth: 0.5 / 1.5,
                                innerShadowStrength: 0.15,
                                shadowOpacity: 0.05,
                                shadowRadius: 4,
                                shadowOffsetY: 4 / 6,
                                surfaceColor: { light: '#FFFFFF', dark: '#FFFFFF' },
                            }}
                            style={{ width: knobRadius * 2, height: knobRadius * 2, borderRadius: knobRadius }}
                        />
                    ) : null}
                </Animated.View>
            </Animated.View>
        </GestureDetector>
    );
});
Slider.displayName = 'HyperSlider';

const SliderKeyPoint = memo(function SliderKeyPoint({
    left,
    top,
    size,
    radius,
    active,
    activeColor,
    inactiveColor,
}: {
    left: number;
    top: number;
    size: number;
    radius: number;
    active: boolean;
    activeColor: string;
    inactiveColor: string;
}) {
    return (
        <View
            pointerEvents="none"
            style={{
                position: 'absolute',
                left,
                top,
                width: size,
                height: size,
                borderRadius: radius,
                backgroundColor: active ? activeColor : inactiveColor,
            }}
        />
    );
});

function clamp(value: number, minimum: number, maximum: number) {
    'worklet';
    return Math.max(minimum, Math.min(maximum, value));
}

function createStepPoints(minimum: number, maximum: number, step: number) {
    const points: number[] = [];
    for (let value = minimum; value <= maximum + step * 0.000001; value += step) {
        points.push(clamp(value, minimum, maximum));
    }
    return points;
}

const styles = StyleSheet.create({
    track: {
        width: '100%',
        overflow: 'hidden',
    },
    dragOverlay: {
        backgroundColor: '#000000',
    },
    knob: {
        position: 'absolute',
        left: 0,
    },
});
