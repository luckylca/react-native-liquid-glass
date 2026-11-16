import { useTheme } from '../theme';
import React, { memo, useCallback, useEffect, useState } from 'react';
import type { LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
    runOnJS,
    useAnimatedStyle,
    useDerivedValue,
    useSharedValue,
    withSpring,
} from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';

/**
 * Reference-parity Liquid Glass slider.
 *
 * Mirrors the pinned catalog `LiquidSlider` geometry and optics:
 *   - 6dp capsule track (off #787878 @ 0.2 light / #787880 @ 0.36 dark)
 *   - accent fill #0088FF light / #0091FF dark
 *   - 40x24 glass knob; 1/4 of the knob hangs off each end of the track
 *   - rest: blurred (8dp) solid white pebble, no lens/highlight/inner shadow
 *   - pressed: clear lens (10dp, -14dp), ambient highlight, inner shadow
 *
 * The knob's press modulation is implemented natively by
 * `referenceInteractionProfile: 'slider'`, so this component only supplies
 * geometry, colors and the animated progress value.
 *
 * The business `Slider` intentionally keeps the Miuix 28dp pill look. This
 * component exists for surfaces that must match the pinned reference catalog.
 */
export interface ReferenceSliderProps {
    /** Normalized position in [0, 1]. */
    fraction?: number;
    onValueChange?: (fraction: number) => void;
    onSlidingComplete?: (fraction: number) => void;
    disabled?: boolean;
    accessibilityLabel?: string;
    style?: StyleProp<ViewStyle>;
}

const TRACK_HEIGHT = 6;
const KNOB_WIDTH = 40;
const KNOB_HEIGHT = 24;
const KNOB_OVERHANG = KNOB_WIDTH / 4; // 10dp off each end

export const ReferenceSlider = memo(function ReferenceSlider({
    fraction = 0.5,
    onValueChange,
    onSlidingComplete,
    disabled = false,
    accessibilityLabel,
    style,
}: ReferenceSliderProps) {
    const theme = useTheme();
    const dark = theme.dark;
    const accent = dark ? '#0091FF' : '#0088FF';
    const trackOff = dark ? 'rgba(120,120,128,0.36)' : 'rgba(120,120,128,0.2)';
    const cardBg = dark ? '#121212' : '#FFFFFF';

    const [width, setWidth] = useState(0);
    const w = useSharedValue(0);
    const progress = useSharedValue(clamp01(fraction));
    const pressed = useSharedValue(0);
    const dragging = useSharedValue(0);
    const startX = useSharedValue(0);
    const moved = useSharedValue(0);

    useEffect(() => {
        const next = clamp01(fraction);
        progress.value = withSpring(next, { damping: 22, stiffness: 240, mass: 0.6 });
    }, [fraction, progress]);

    const emit = useCallback((next: number) => {
        onValueChange?.(next);
    }, [onValueChange]);
    const complete = useCallback((next: number) => {
        onSlidingComplete?.(next);
    }, [onSlidingComplete]);

    const onLayout = (event: LayoutChangeEvent) => {
        const next = event.nativeEvent.layout.width;
        setWidth(next);
        w.value = next;
    };

    const positionToFraction = useCallback((x: number) => {
        'worklet';
        const travel = Math.max(w.value - KNOB_WIDTH / 2, 1);
        return clamp01((x - KNOB_OVERHANG) / travel);
    }, [w]);

    const seek = useCallback((x: number) => {
        'worklet';
        const next = positionToFraction(x);
        progress.value = next;
        runOnJS(emit)(next);
    }, [emit, positionToFraction, progress]);

    const gesture = Gesture.Pan()
            // Horizontal controls must not steal vertical drags: without this the
            // parent page stops scrolling whenever the finger lands on the control.
            .activeOffsetX([-8, 8])
            .failOffsetY([-16, 16])
        .enabled(!disabled)
        .manualActivation(true)
        .onTouchesDown((event) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            startX.value = touch.x;
            moved.value = 0;
            pressed.value = 1;
        })
        .onTouchesMove((event, state) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            if (moved.value === 0) {
                if (Math.abs(touch.x - startX.value) < 3) return;
                moved.value = 1;
                dragging.value = 1;
                state.activate();
            }
            seek(touch.x);
        })
        .onUpdate((event) => {
            seek(event.x);
        })
        .onTouchesUp((event, state) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            if (moved.value === 0) {
                seek(touch.x);
                state.activate();
                state.end();
            }
        })
        .onFinalize(() => {
            pressed.value = 0;
            dragging.value = 0;
            moved.value = 0;
            const settled = progress.value;
            runOnJS(complete)(settled);
        });

    const fillStyle = useAnimatedStyle(() => ({
        width: Math.max(TRACK_HEIGHT, w.value * progress.value),
    }));

    const knobStyle = useAnimatedStyle(() => ({
        transform: [
            { translateX: progress.value * Math.max(w.value - KNOB_WIDTH / 2, 0) },
        ],
    }));

    const pressProgress = useDerivedValue<number>(() => {
        const active = pressed.value === 1 || dragging.value === 1;
        return withSpring(active ? 1 : 0, { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 });
    }, [dragging, pressed]);

    const knob = (
        <Animated.View
            pointerEvents="none"
            style={[
                styles.knob,
                { width: KNOB_WIDTH, height: KNOB_HEIGHT },
                knobStyle,
            ]}
        >
            <GlassSurface
                variant="control"
                positioning="inFlow"
                sampling="backdrop"
                interactive={false}
                pointerEvents="none"
                opticalProgress={pressProgress}
                materialOverrides={{
                    opticsModel: 'referenceParity',
                    referenceHighlightStyle: 'ambient',
                    referenceInteractionProfile: 'slider',
                    radius: KNOB_HEIGHT / 2,
                    blurRadius: 8,
                    refractionHeight: 10,
                    refractionAmount: -14,
                    saturation: 1,
                    chromaticAberration: 1,
                    highlightAlpha: 1,
                    highlightWidth: 0.5 / 1.5,
                    innerShadowStrength: 0.3,
                    shadowOpacity: 0.05,
                    shadowRadius: 4,
                    shadowOffsetY: 4 / 6,
                    surfaceColor: { light: cardBg, dark: cardBg },
                }}
                style={{ position: 'absolute', left: 0, top: 0, width: KNOB_WIDTH, height: KNOB_HEIGHT, borderRadius: KNOB_HEIGHT / 2 }}
            />
        </Animated.View>
    );

    return (
        <GestureDetector gesture={gesture}>
            <Animated.View
                accessibilityRole="adjustable"
                accessibilityLabel={accessibilityLabel}
                accessibilityState={{ disabled }}
                accessibilityValue={{ min: 0, max: 100, now: Math.round(clamp01(fraction) * 100) }}
                onLayout={onLayout}
                style={[styles.hitArea, style]}
            >
                <View
                    pointerEvents="none"
                    style={[styles.track, { backgroundColor: trackOff }]}
                />
                <Animated.View
                    pointerEvents="none"
                    style={[styles.fill, { backgroundColor: accent }, fillStyle]}
                />
                {width > 0 ? knob : null}
            </Animated.View>
        </GestureDetector>
    );
});
ReferenceSlider.displayName = 'ReferenceSlider';

// Marked as a worklet: `positionToFraction` / `seek` run on the UI thread and
// call it while dragging. Without the directive Reanimated throws
// "[Worklets] Tried to synchronously call a non-worklet function" and the
// process aborts the moment the knob is grabbed.
function clamp01(value: number) {
    'worklet';
    return Math.max(0, Math.min(1, value));
}

const styles = StyleSheet.create({
    // Layout box top = track top (24dp tall); the knob is centered on the
    // track and overflows 9dp above the box, matching the pinned reference.
    hitArea: {
        height: KNOB_HEIGHT,
    },
    track: {
        position: 'absolute',
        left: 0,
        right: 0,
        top: 0,
        height: TRACK_HEIGHT,
        borderRadius: TRACK_HEIGHT / 2,
    },
    fill: {
        position: 'absolute',
        left: 0,
        top: 0,
        height: TRACK_HEIGHT,
        borderRadius: TRACK_HEIGHT / 2,
    },
    knob: {
        position: 'absolute',
        left: -KNOB_OVERHANG,
        top: (TRACK_HEIGHT - KNOB_HEIGHT) / 2,
    },
});
