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
    withDelay,
    withSpring,
} from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { referenceSliderKnobOffset } from '../fallbackKnobGeometry';
import { pointerXInView } from '../pointerGeometry';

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
 * The public Slider shares these optics through GlassSlider while preserving
 * its range, step and magnetic key-point API. This entry uses normalized values.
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
const VALUE_SPRING = { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 };
const PRESS_RELEASE_DELAY_MS = 180;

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
    const widthRef = useRef(0);
    widthRef.current = width;
    const [layoutReady, setLayoutReady] = useState(false);
    const w = useSharedValue(0);
    const trackLeft = useSharedValue(0);
    const progress = useSharedValue(clamp01(fraction));
    const pressed = useSharedValue(0);
    const dragging = useSharedValue(0);
    const didDrag = useSharedValue(false);
    const gestureFinished = useSharedValue(false);
    const panActivated = useSharedValue(false);
    const grabOffsetPx = useSharedValue(0);
    const lastDragPx = useSharedValue(0);
    const trackRef = useRef<View>(null);
    const lastEmittedFraction = useRef<number | null>(null);
    const draggingRef = useRef(false);

    const knobMotion = useGlassKnobMotion(clamp01(fraction), width);
    const knobRef = useRef(knobMotion);
    knobRef.current = knobMotion;
    const setKnobValue = knobMotion.setValue;
    const fallbackKnobStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: referenceSliderKnobOffset(knobMotion.fallbackProgress.value, width, KNOB_WIDTH) }],
    }), [knobMotion.fallbackProgress, width]);

    useEffect(() => {
        if (draggingRef.current || width <= 0) return;
        const next = clamp01(fraction);
        if (lastEmittedFraction.current != null && Math.abs(lastEmittedFraction.current - next) < 1e-5) {
            lastEmittedFraction.current = null;
            return;
        }
        lastEmittedFraction.current = null;
        progress.value = withSpring(next, VALUE_SPRING);
        setKnobValue(next, width);
    }, [fraction, progress, setKnobValue, width]);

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
        trackRef.current?.measureInWindow((x) => {
            trackLeft.value = x;
            setLayoutReady(true);
        });
    }, [trackLeft, w]);

    const beginNative = useCallback(() => {
        draggingRef.current = true;
        knobRef.current.begin(progress.value * widthRef.current, Date.now());
    }, [progress]);
    const dragNative = useCallback((px: number) => {
        draggingRef.current = true;
        const tw = widthRef.current;
        if (tw <= 0) return;
        const next = clamp01(px / tw);
        progress.value = withSpring(next, VALUE_SPRING);
        knobRef.current.drag(next * tw, Date.now());
        emit(next);
    }, [emit, progress]);
    const releaseNative = useCallback((px: number) => {
        draggingRef.current = false;
        const tw = widthRef.current;
        if (tw <= 0) return;
        const next = clamp01(px / tw);
        progress.value = withSpring(next, VALUE_SPRING);
        knobRef.current.release(next * tw, tw);
        emit(next);
        complete(next);
    }, [complete, emit, progress]);
    const cancelNative = useCallback((px: number, moved: boolean) => {
        draggingRef.current = false;
        const tw = widthRef.current;
        if (tw <= 0) return;
        if (moved) {
            const next = clamp01(px / tw);
            progress.value = withSpring(next, VALUE_SPRING);
            knobRef.current.release(next * tw, tw);
            emit(next);
            return;
        }
        const resting = clamp01(fraction);
        progress.value = withSpring(resting, VALUE_SPRING);
        knobRef.current.release(resting * tw, tw);
    }, [emit, fraction, progress]);

    const gesture = useMemo(() => {
        const pan = Gesture.Pan()
            .enabled(!disabled)
            .activeOffsetX([-3, 3])
            .failOffsetY([-14, 14])
            .shouldCancelWhenOutside(false)
            .onBegin((event) => {
                gestureFinished.value = false;
                panActivated.value = false;
                didDrag.value = false;
                pressed.value = 1;
                dragging.value = 1;
                const tw = Math.max(w.value, 1);
                const pointerLocal = pointerXInView(event.absoluteX, trackLeft.value, tw);
                const knobCenter = progress.value * tw;
                const nearKnob = Math.abs(pointerLocal - knobCenter) <= KNOB_WIDTH * 0.7;
                grabOffsetPx.value = nearKnob ? pointerLocal - knobCenter : 0;
                lastDragPx.value = nearKnob ? knobCenter : pointerLocal;
                runOnJS(beginNative)();
            })
            .onStart(() => {
                panActivated.value = true;
            })
            .onUpdate((event) => {
                didDrag.value = true;
                const tw = Math.max(w.value, 1);
                const pointerLocal = pointerXInView(event.absoluteX, trackLeft.value, tw);
                const px = Math.min(tw, Math.max(0, pointerLocal - grabOffsetPx.value));
                lastDragPx.value = px;
                runOnJS(dragNative)(px);
            })
            .onEnd((event) => {
                gestureFinished.value = true;
                const tw = Math.max(w.value, 1);
                const pointerLocal = pointerXInView(event.absoluteX, trackLeft.value, tw);
                const px = Math.min(tw, Math.max(0, pointerLocal - grabOffsetPx.value));
                lastDragPx.value = px;
                runOnJS(releaseNative)(px);
            })
            .onFinalize(() => {
                if (!gestureFinished.value) {
                    gestureFinished.value = true;
                    runOnJS(cancelNative)(lastDragPx.value, didDrag.value);
                }
                pressed.value = withDelay(PRESS_RELEASE_DELAY_MS, withSpring(0, VALUE_SPRING));
                dragging.value = 0;
            });

        const tap = Gesture.Tap()
            .enabled(!disabled)
            .maxDistance(10)
            .maxDuration(60_000)
            .onEnd((event) => {
                gestureFinished.value = true;
                const tw = Math.max(w.value, 1);
                const px = pointerXInView(event.absoluteX, trackLeft.value, tw);
                lastDragPx.value = px;
                runOnJS(releaseNative)(px);
            })
            .onFinalize(() => {
                if (!panActivated.value) {
                    pressed.value = withDelay(PRESS_RELEASE_DELAY_MS, withSpring(0, VALUE_SPRING));
                    dragging.value = 0;
                }
            });

        return Gesture.Race(pan, tap);
    }, [beginNative, cancelNative, didDrag, disabled, dragNative, dragging, gestureFinished, grabOffsetPx, lastDragPx, panActivated, pressed, progress, releaseNative, trackLeft, w]);

    const fillStyle = useAnimatedStyle(() => ({
        width: Math.max(0, w.value * progress.value),
    }));

    const adjustByAccessibility = useCallback((direction: -1 | 1) => {
        if (disabled) return;
        const next = clamp01(clamp01(fraction) + 0.01 * direction);
        if (Math.abs(next - clamp01(fraction)) < 1e-6) return;
        progress.value = withSpring(next, VALUE_SPRING);
        setKnobValue(next, width);
        emit(next);
        complete(next);
    }, [complete, disabled, emit, fraction, progress, setKnobValue, width]);

    const pressProgress = useDerivedValue<number>(() => {
        const active = pressed.value === 1 || dragging.value === 1;
        return withSpring(active ? 1 : 0, VALUE_SPRING);
    }, [dragging, pressed]);

    const knob = (
        <View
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
                fallbackAnimatedStyle={fallbackKnobStyle}
                valueEvent={knobMotion.valueEvent}
                valueEventSink={knobMotion.valueEventSink}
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
        </View>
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
        left: 0,
        top: (TRACK_HEIGHT - KNOB_HEIGHT) / 2,
    },
});
