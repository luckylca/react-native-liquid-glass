import { Text } from '../primitives';
import { GlassSurface } from '../GlassSurface';
import { useTheme } from '../theme';
import React, { memo, useCallback, useEffect, useMemo } from 'react';
import type { AccessibilityActionEvent } from 'react-native';
import { StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { cancelAnimation, runOnJS, useAnimatedStyle, useSharedValue, withSpring } from 'react-native-reanimated';

// Miuix NumberPicker: 45dp rows and five visible rows.
const ITEM_HEIGHT = 45;
const VISIBLE_ITEM_COUNT = 5;
const HALF_VISIBLE_COUNT = Math.floor(VISIBLE_ITEM_COUNT / 2);
const FLING_FRICTION = 8.4;
export interface NumberWheelProps {
    value: number;
    min?: number;
    max: number;
    step?: number;
    accessibilityLabel?: string;
    onChange: (value: number) => void;
}

const SPRING_CONFIG = {
    damping: 42,
    mass: 0.7,
    overshootClamping: true,
    stiffness: 520,
};

type WheelItemProps = {
    index: number;
    value: number;
    currentIndex: ReturnType<typeof useSharedValue<number>>;
    offset: ReturnType<typeof useSharedValue<number>>;
    color: string;
};

const WheelItem = memo(function WheelItem({ index, value, currentIndex, offset, color }: WheelItemProps) {
    const itemStyle = useAnimatedStyle(() => {
        // `distance` is measured in rows from the centered item. This is the
        // same scale/alpha curve used by miuix-vue's NumberPicker.
        // The offset follows the finger: moving up produces a positive offset,
        // so the content also moves up instead of exposing an empty area.
        const distance = index - currentIndex.value - offset.value;
        const normalizedDistance = Math.min(Math.abs(distance) / (HALF_VISIBLE_COUNT + 0.5), 1);
        const alpha =
            (1 - normalizedDistance) *
            (1 - normalizedDistance * 0.5) *
            (1 - normalizedDistance * 0.2);
        const scale = 1 - normalizedDistance * 0.2;

        return {
            opacity: alpha,
            transform: [{ translateY: distance * ITEM_HEIGHT }, { scale }],
        };
    });

    return (
        <Animated.View
            pointerEvents="none"
            style={[
                {
                    position: 'absolute',
                    top: (ITEM_HEIGHT * VISIBLE_ITEM_COUNT) / 2,
                    left: 0,
                    right: 0,
                    height: ITEM_HEIGHT,
                    marginTop: -ITEM_HEIGHT / 2,
                    alignItems: 'center',
                    justifyContent: 'center',
                },
                itemStyle,
            ]}
        >
            <Text type="title1" weight="semibold" color={color}>
                {value}
            </Text>
        </Animated.View>
    );
});

const NumberWheel = React.memo(function NumberWheel({
    value,
    min = 0,
    max,
    step = 5,
    accessibilityLabel = 'Number picker',
    onChange,
}: NumberWheelProps) {
    const theme = useTheme();
    const values = useMemo(() => {
        // A non-positive or non-finite step never advances a `current += step`
        // loop. Fall back to unit steps so malformed input cannot hang rendering.
        const interval = Number.isFinite(step) && step > 0 ? step : 1;
        if (!Number.isFinite(min) || !Number.isFinite(max) || max < min) return [Number.isFinite(min) ? min : 0];
        const ratio = (max - min) / interval;
        const lastIndex = Math.floor(ratio + Number.EPSILON * Math.max(1, Math.abs(ratio)) * 4);
        const result = Array.from({ length: lastIndex + 1 }, (_, index) => min + index * interval);
        return result.length > 0 ? result : [min];
    }, [max, min, step]);

    // The displayed wheel must remain aligned to a legal step when its owner
    // supplies an in-between value (for example value=7 with step=5). Falling
    // back to index 0 made every non-step value jump to the beginning of the
    // range, even when the nearest row was right beside it.
    const selectedIndex = Number.isFinite(value)
        ? values.reduce((nearest, candidate, index) =>
            Math.abs(candidate - value) < Math.abs(values[nearest] - value) ? index : nearest,
        0)
        : 0;
    const currentIndex = useSharedValue(selectedIndex);
    const offset = useSharedValue(0);
    const startOffset = useSharedValue(0);
    const dragging = useSharedValue(0);

    useEffect(() => {
        currentIndex.value = selectedIndex;
        offset.value = 0;
    }, [currentIndex, offset, selectedIndex]);

    const commit = useCallback(
        (rowOffset: number) => {
            const nextIndex = Math.max(0, Math.min(values.length - 1, selectedIndex + Math.round(rowOffset)));
            currentIndex.value = nextIndex;
            offset.value = 0;
            const nextValue = values[nextIndex];
            if (nextValue !== value) onChange(nextValue);
        },
        [currentIndex, offset, onChange, selectedIndex, value, values],
    );

    const onAccessibilityAction = useCallback((event: AccessibilityActionEvent) => {
        if (event.nativeEvent.actionName !== 'increment' && event.nativeEvent.actionName !== 'decrement') return;
        const direction = event.nativeEvent.actionName === 'increment' ? 1 : -1;
        const nextIndex = Math.max(0, Math.min(values.length - 1, selectedIndex + direction));
        const nextValue = values[nextIndex];
        if (nextValue !== value) onChange(nextValue);
    }, [onChange, selectedIndex, value, values]);

    const gesture = useMemo(
        () => {
            const settle = (velocityY: number) => {
                'worklet';
                // Project the fling, then clamp before springing. This keeps
                // the first and last values centered with no blank overscroll.
                const projectedOffset = offset.value + (-velocityY / ITEM_HEIGHT) / FLING_FRICTION;
                const minimum = -currentIndex.value;
                const maximum = values.length - 1 - currentIndex.value;
                const target = Math.max(minimum, Math.min(maximum, Math.round(projectedOffset)));
                offset.value = withSpring(target, SPRING_CONFIG, (finished) => {
                    if (finished) runOnJS(commit)(target);
                });
            };

            const pan = Gesture.Pan()
                .activeOffsetY([-4, 4])
                .maxPointers(1)
                .onStart(() => {
                    // A new drag must always start from the currently visible
                    // position; otherwise an interrupted spring can leave a gap.
                    cancelAnimation(offset);
                    startOffset.value = offset.value;
                    dragging.value = withSpring(1, { damping: 20, stiffness: 420 });
                })
                .onUpdate((event) => {
                    // Positive offset means the finger moved up. The rendered
                    // distance subtracts it, so the number layer follows the drag.
                    const rawOffset = startOffset.value - event.translationY / ITEM_HEIGHT;
                    const minimum = -currentIndex.value;
                    const maximum = values.length - 1 - currentIndex.value;
                    offset.value = Math.max(minimum, Math.min(maximum, rawOffset));
                })
                .onEnd((event) => {
                    dragging.value = withSpring(0, { damping: 22, stiffness: 380 });
                    settle(event.velocityY);
                })
                .onFinalize((...finalizeArgs) => {
                    const success = finalizeArgs[1];
                    dragging.value = withSpring(0, { damping: 22, stiffness: 380 });
                    if (!success) settle(0);
                });

            const tap = Gesture.Tap()
                .maxDuration(400)
                .onEnd((event, success) => {
                    if (!success) return;
                    const rowDelta = Math.round((event.y - (ITEM_HEIGHT * VISIBLE_ITEM_COUNT) / 2) / ITEM_HEIGHT);
                    if (rowDelta === 0) return;
                    const minimum = -currentIndex.value;
                    const maximum = values.length - 1 - currentIndex.value;
                    const target = Math.max(minimum, Math.min(maximum, Math.round(offset.value) + rowDelta));
                    offset.value = withSpring(target, SPRING_CONFIG, (finished) => {
                        if (finished) runOnJS(commit)(target);
                    });
                });

            return Gesture.Race(pan, tap);
        },
        [commit, currentIndex, dragging, offset, startOffset, values.length],
    );

    const items = useMemo(
        () => values.map((item, index) => (
            <WheelItem
                key={item}
                index={index}
                value={item}
                currentIndex={currentIndex}
                offset={offset}
                color={theme.glass.enabled ? theme.colors.onGlass : theme.colors.onSurface}
            />
        )),
        [currentIndex, offset, theme.colors.onGlass, theme.colors.onSurface, theme.glass.enabled, values],
    );

    const wheelWidth = Math.max(108, String(values[values.length - 1]).length * 24 + 40);
    const lensScaleStyle = useAnimatedStyle(() => ({
        transform: [{ scaleX: 1 + 0.045 * dragging.value }, { scaleY: 1 + 0.06 * dragging.value }],
    }), [dragging]);

    return (
        <View
            style={{
                height: ITEM_HEIGHT * VISIBLE_ITEM_COUNT,
                width: '100%',
                alignItems: 'center',
                justifyContent: 'center',
                overflow: 'hidden',
            }}
        >
            <Animated.View
                pointerEvents="none"
                style={[
                    {
                        position: 'absolute',
                        top: ITEM_HEIGHT * HALF_VISIBLE_COUNT,
                        width: wheelWidth,
                        height: ITEM_HEIGHT,
                        borderRadius: ITEM_HEIGHT / 2,
                        overflow: 'hidden',
                        borderWidth: theme.glass.enabled ? 0.75 : StyleSheet.hairlineWidth,
                        borderColor: theme.glass.enabled
                            ? (theme.dark ? 'rgba(255,255,255,0.28)' : 'rgba(255,255,255,0.82)')
                            : theme.colors.dividerLine,
                    },
                    lensScaleStyle,
                ]}
            >
                {theme.glass.enabled ? (
                    <GlassSurface
                        variant="control"
                        positioning="inFlow"
                        sampling="backdrop"
                        samplingSource="themeBackdrop"
                        inlineBackdrop
                        pointerEvents="none"
                        materialOverrides={{
                            opticsModel: 'referenceParity',
                            referenceHighlightStyle: 'default',
                            radius: ITEM_HEIGHT / 2,
                            blurRadius: 8,
                            refractionHeight: 10,
                            refractionAmount: -18,
                            saturation: 1.35,
                            chromaticAberration: 0.4,
                            highlightAlpha: 0.62,
                            highlightWidth: 0.5,
                            shadowOpacity: 0.08,
                            shadowRadius: 12,
                            shadowOffsetY: 2,
                            surfaceColor: {
                                light: 'rgba(255,255,255,0.34)',
                                dark: 'rgba(255,255,255,0.12)',
                            },
                        }}
                        style={StyleSheet.absoluteFillObject}
                    />
                ) : null}
            </Animated.View>
            <GestureDetector gesture={gesture}>
                <View
                    accessible
                    accessibilityRole="adjustable"
                    accessibilityLabel={accessibilityLabel}
                    accessibilityValue={{ min: values[0], max: values[values.length - 1], now: values[selectedIndex] }}
                    accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
                    onAccessibilityAction={onAccessibilityAction}
                    style={{ width: wheelWidth, height: '100%' }}
                >
                    <View pointerEvents="none" style={{ width: '100%', height: '100%' }}>
                        {items}
                    </View>
                </View>
            </GestureDetector>
        </View>
    );
});
NumberWheel.displayName = 'LiquidGlassNumberWheel';
export default NumberWheel;
