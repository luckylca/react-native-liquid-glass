import { useTheme } from '../theme';
import React, { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react';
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
    /** Initial normalized position when `fraction` is uncontrolled. */
    defaultFraction?: number;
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
    fraction: fractionProp,
    defaultFraction = 0.5,
    onValueChange,
    onSlidingComplete,
    disabled = false,
    accessibilityLabel,
    style,
}: ReferenceSliderProps) {
    const theme = useTheme();
    const controlled = fractionProp !== undefined;
    const [internalFraction, setInternalFraction] = useState(() => clamp01(defaultFraction));
    const fraction = controlled ? fractionProp : internalFraction;
    const dark = theme.dark;
    const accent = dark ? '#0091FF' : '#0088FF';
    const trackOff = dark ? 'rgba(120,120,128,0.36)' : 'rgba(120,120,128,0.2)';
    const cardBg = dark ? '#121212' : '#FFFFFF';

    const [width, setWidth] = useState(0);
    const [layoutReady, setLayoutReady] = useState(false);
    const w = useSharedValue(0);
    const trackLeft = useSharedValue(0);
    const progress = useSharedValue(clamp01(fraction));
    const knobOffsetX = useSharedValue(0);
    const pressed = useSharedValue(0);
    const dragging = useSharedValue(0);
    const startX = useSharedValue(0);
    const startY = useSharedValue(0);
    const trackRef = useRef<View>(null);
    const lastEmittedFraction = useRef<number | null>(null);

    useEffect(() => {
        const next = clamp01(fraction);
        // Parents commonly mirror every onValueChange into `fraction`. That
        // render must not restart a spring under the finger; the UI-thread
        // gesture already placed the fill and lens at this exact value.
        if (lastEmittedFraction.current != null && Math.abs(lastEmittedFraction.current - next) < 1e-5) {
            lastEmittedFraction.current = null;
            progress.value = next;
            knobOffsetX.value = next * Math.max(w.value - KNOB_WIDTH / 2, 0);
            return;
        }
        progress.value = withSpring(next, { damping: 22, stiffness: 240, mass: 0.6 });
        knobOffsetX.value = withSpring(next * Math.max(w.value - KNOB_WIDTH / 2, 0), { damping: 22, stiffness: 240, mass: 0.6 });
    }, [fraction, knobOffsetX, progress, w]);

    const emit = useCallback((next: number) => {
        lastEmittedFraction.current = next;
        if (!controlled) setInternalFraction(next);
        onValueChange?.(next);
    }, [controlled, onValueChange]);
    const complete = useCallback((next: number) => {
        onSlidingComplete?.(next);
    }, [onSlidingComplete]);

    const onLayout = useCallback((event: LayoutChangeEvent) => {
        const next = event.nativeEvent.layout.width;
        setWidth(next);
        w.value = next;
        // A derived value begins at zero until its worklet has run on the UI
        // thread. The glass knob is rendered in a sibling portal, so its first
        // native frame can be committed before that derived update arrives.
        // Seed the portal's actual position synchronously from the layout and
        // current controlled value to keep its very first frame aligned.
        knobOffsetX.value = clamp01(fraction) * Math.max(next - KNOB_WIDTH / 2, 0);
        trackRef.current?.measureInWindow((x) => {
            trackLeft.value = x;
            // Mount the portaled knob only after the track's window geometry is
            // known. This makes its initial derived translation land on the
            // selected fraction before the first native glass frame is drawn.
            setLayoutReady(true);
        });
    }, [fraction, knobOffsetX, trackLeft, w]);

    const positionToFraction = useCallback((x: number) => {
        'worklet';
        const travel = Math.max(w.value - KNOB_WIDTH / 2, 1);
        const localX = x - trackLeft.value;
        return clamp01((localX - KNOB_OVERHANG) / travel);
    }, [trackLeft, w]);

    const seek = useCallback((x: number) => {
        'worklet';
        const next = positionToFraction(x);
        progress.value = next;
        knobOffsetX.value = next * Math.max(w.value - KNOB_WIDTH / 2, 0);
        runOnJS(emit)(next);
    }, [emit, knobOffsetX, positionToFraction, progress, w]);

    const gesture = useMemo(() => {
        return Gesture.Pan()
            .enabled(!disabled)
            .manualActivation(true)
            .shouldCancelWhenOutside(false)
            .maxPointers(1)
            .onTouchesDown((event, manager) => {
                'worklet';
                const touch = event.changedTouches[0] ?? event.allTouches[0];
                if (!touch) {
                    manager.fail();
                    return;
                }
                startX.value = touch.absoluteX;
                startY.value = touch.absoluteY;
                dragging.value = 0;
                pressed.value = 1;
                manager.begin();
            })
            .onTouchesMove((event, manager) => {
                'worklet';
                const touch = event.changedTouches[0] ?? event.allTouches[0];
                if (!touch) return;
                const dx = touch.absoluteX - startX.value;
                const dy = touch.absoluteY - startY.value;
                if (dragging.value === 0) {
                    if (Math.abs(dy) > 6 && Math.abs(dy) > Math.abs(dx)) {
                        pressed.value = 0;
                        manager.fail();
                        return;
                    }
                    if (Math.abs(dx) <= 3) return;
                    dragging.value = 1;
                    manager.activate();
                }
                seek(touch.absoluteX);
            })
            .onEnd((event) => {
                // Pan's last update can be coalesced with pointer-up. Commit the
                // release coordinate itself so the fill, lens and callback agree.
                seek(event.absoluteX);
                runOnJS(complete)(positionToFraction(event.absoluteX));
            })
            .onUpdate((event) => {
                seek(event.absoluteX);
            })
            .onTouchesUp((_event, manager) => {
                'worklet';
                if (dragging.value === 1) return;
                manager.activate();
                manager.end();
            })
            .onFinalize(() => {
                pressed.value = 0;
                dragging.value = 0;
            })
            .onTouchesCancelled(() => {
                pressed.value = 0;
                dragging.value = 0;
            });
    }, [complete, disabled, dragging, positionToFraction, pressed, progress, seek, startX, startY]);

    const fillStyle = useAnimatedStyle(() => ({
        width: Math.max(0, w.value * progress.value),
    }));

    const adjustByAccessibility = useCallback((direction: -1 | 1) => {
        if (disabled) return;
        const next = clamp01(clamp01(fraction) + 0.01 * direction);
        if (Math.abs(next - clamp01(fraction)) < 1e-6) return;
        progress.value = withSpring(next, { damping: 22, stiffness: 240, mass: 0.6 });
        knobOffsetX.value = withSpring(next * Math.max(w.value - KNOB_WIDTH / 2, 0), { damping: 22, stiffness: 240, mass: 0.6 });
        emit(next);
        complete(next);
    }, [complete, disabled, emit, fraction, knobOffsetX, progress, w]);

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
            ]}
        >
            <GlassSurface
                variant="control"
                positioning="inFlow"
                sampling="backdrop"
                interactive={false}
                pointerEvents="none"
                opticalProgress={pressProgress}
                portalTranslateX={knobOffsetX}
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
                ref={trackRef}
                accessibilityRole="adjustable"
                accessibilityLabel={accessibilityLabel}
                accessibilityState={{ disabled }}
                accessibilityValue={{ min: 0, max: 100, now: Math.round(clamp01(fraction) * 100) }}
                accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
                hitSlop={{ top: 12, bottom: 12 }}
                onAccessibilityAction={(event) => {
                    if (event.nativeEvent.actionName === 'increment') adjustByAccessibility(1);
                    if (event.nativeEvent.actionName === 'decrement') adjustByAccessibility(-1);
                }}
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
                {width > 0 && layoutReady ? knob : null}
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
