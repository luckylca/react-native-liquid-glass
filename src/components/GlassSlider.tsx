import React, { memo, useCallback, useMemo, useRef } from 'react';
import { View } from 'react-native';
import type { LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { runOnJS, useAnimatedStyle, useSharedValue, withDelay, withSpring } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { useTheme } from '../theme';
import { pointerXInView } from '../pointerGeometry';
import { referenceSliderKnobOffset } from '../fallbackKnobGeometry';
import { resolveSliderValue } from '../sliderValue';

/**
 * Liquid Glass slider — pinned reference `LiquidSlider`.
 *
 * Geometry is the reference's, in dp: rail 6 tall and full width, knob 40×24, both
 * capsules. The knob's offset is not an inset from the start: the reference places it
 * at `-knobWidth/2 + trackWidth * progress` and then clamps that to
 * `(-knobWidth/4, trackWidth - 3*knobWidth/4)`, so at either end the knob overhangs
 * the rail by a quarter of its width rather than sitting inside it. That clamp lives
 * in `InteractionDeformation`, not here, so the spring and the position have one
 * author.
 *
 * Layering matches `LiquidToggle`: the rail and its filled portion are flat capsules
 * drawn as views; the *knob* is the glass, and its backdrop is the scene plus a
 * magnified copy of the rail. The magnification differs from the switch on purpose —
 * the reference opens a slider knob from `lerp(2/3, 1, press)` rather than
 * `lerp(2/3, 0.75, press)`, because a slider's knob covers a longer stretch of rail
 * and needs to show more of it.
 *
 * The value is one number in 0..1 of the range. It lives in `GlassMotionDriver`: a
 * drag retargets the value spring (the reference's `updateValue` → `animateTo`, which
 * is why its lens trails the finger), a release keeps the finger's velocity, a tap on
 * the rail animates to that point. This component owns the range mapping, the step
 * quantisation and the controlled contract.
 */
export interface GlassSliderProps {
    /** Controlled value in [min, max]. */
    value?: number;
    /** Initial value when uncontrolled. */
    defaultValue?: number;
    onValueChange?: (value: number) => void;
    /** Fired once when the finger lifts, after settling. */
    onSlidingComplete?: (value: number) => void;
    min?: number;
    max?: number;
    /** Quantise to multiples of this. 0 keeps the value continuous. */
    step?: number;
    showKeyPoints?: boolean;
    keyPoints?: number[];
    magnetThreshold?: number;
    disabled?: boolean;
    style?: StyleProp<ViewStyle>;
    trackColorOff?: string;
    trackColorOn?: string;
    accessibilityLabel?: string;
}

const RAIL_HEIGHT = 6;
const KNOB_WIDTH = 40;
const KNOB_HEIGHT = 24;

/** Reference `LiquidSlider`: 0xFF0088FF light, 0xFF0091FF dark. */
const ACCENT_LIGHT = '#0088FF';
const ACCENT_DARK = '#0091FF';
/** Reference rail: 0xFF787878 at 20% light, 0xFF787880 at 36% dark. */
const RAIL_OFF_LIGHT = 'rgba(120,120,120,0.20)';
const RAIL_OFF_DARK = 'rgba(120,120,128,0.36)';
const PRESS_SPRING = { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 };
const PRESS_RELEASE_DELAY_MS = 180;
const EMPTY_KEY_POINTS: number[] = [];

export const GlassSlider = memo(function GlassSlider({
    value,
    defaultValue,
    onValueChange,
    onSlidingComplete,
    min = 0,
    max = 1,
    step = 0,
    showKeyPoints = false,
    keyPoints = EMPTY_KEY_POINTS,
    magnetThreshold = .02,
    disabled = false,
    style,
    trackColorOff,
    trackColorOn,
    accessibilityLabel,
}: GlassSliderProps) {
    const theme = useTheme();
    const isDark = theme.dark;
    const accent = trackColorOn ?? (isDark ? ACCENT_DARK : ACCENT_LIGHT);
    const railOff = trackColorOff ?? (isDark ? RAIL_OFF_DARK : RAIL_OFF_LIGHT);

    const span = max - min;
    const clamp = useCallback((next: number) => {
        return resolveSliderValue(next, min, max, step);
    }, [min, max, span, step]);

    const controlled = value !== undefined;
    const [internal, setInternal] = React.useState(() => clamp(defaultValue ?? min));
    const current = controlled ? clamp(value) : internal;
    const initialProgress = span > 0 ? (current - min) / span : 0;
    const pendingGestureValue = useRef<number | null>(null);
    const draggingRef = useRef(false);
    const pressProgress = useSharedValue(0);
    const railProgress = useSharedValue(initialProgress);
    const railWidthShared = useSharedValue(0);
    const gestureFinished = useSharedValue(false);
    const panActivated = useSharedValue(false);
    const didDrag = useSharedValue(false);
    const grabbedKnob = useSharedValue(false);
    const grabOffsetPx = useSharedValue(0);
    const lastDragPx = useSharedValue(0);

    const [railWidth, setRailWidth] = React.useState(0);
    const railRef = useRef(railWidth);
    railRef.current = railWidth;
    const railLeft = useSharedValue(0);
    // The driver needs a value the moment layout produces a track. Emitting from an
    // effect keyed on `travel` is not enough on the first pass: `useGlassKnobMotion`
    // returns a new object every render, and the effect's deps include a value derived
    // from a ref that was still 0 when the gesture captured it. Sending it here makes
    // layout the trigger, which is the event that actually creates the track.
    // The value's position is measured along the whole rail, not along rail-minus-knob.
    // The reference uses one fraction for both the fill width (`maxWidth * progress`)
    // and the knob's centre (`trackWidth * progress`), then clamps the knob's offset so
    // it overhangs each end by a quarter of its own width. Measuring the knob along a
    // shorter range made it lag the fill by up to a knob width — visible as a blue tip
    // poking out past the lens at 83%.
    const travel = railWidth;
    const knob = useGlassKnobMotion(
        span > 0 ? (current - min) / span : 0,
        travel,
    );
    const fallbackKnobStyle = useAnimatedStyle(() => {
        return {
            transform: [{ translateX: referenceSliderKnobOffset(knob.fallbackProgress.value, railWidth, KNOB_WIDTH) }],
        };
    }, [knob.fallbackProgress, railWidth]);
    const knobRef = useRef(knob);
    knobRef.current = knob;

    const commit = useCallback((next: number, fromGesture = false) => {
        if (fromGesture) {
            pendingGestureValue.current = next;
            requestAnimationFrame(() => {
                if (pendingGestureValue.current === next) pendingGestureValue.current = null;
            });
        }
        if (!controlled) setInternal(next);
        onValueChange?.(next);
    }, [controlled, onValueChange]);

    const resolve = useCallback((progress: number) => resolveSliderValue(min + span * progress,
        min, max, step, keyPoints, magnetThreshold), [min, max, step, span, keyPoints, magnetThreshold]);

    const pageX = useRef(0);
    const railViewRef = useRef<View>(null);

    const onLayout = useCallback((event: LayoutChangeEvent) => {
        const width = event.nativeEvent.layout.width;
        setRailWidth(width);
        railWidthShared.value = width;
        // RNGH reports `event.x` relative to the view the detector wraps, but on
        // Fabric that view can report the screen coordinate instead. Measuring the
        // window position once lets a local x be derived from either, so the control
        // cannot invert horizontally when the gesture container moves.
        railViewRef.current?.measureInWindow((x) => {
            pageX.current = x;
            railLeft.value = x;
        });
    }, [railLeft, railWidthShared]);

    // Reads the measured width through the ref, not the closure. The gesture callbacks
    // are reassigned every render but the ones a running gesture captured are the ones
    // it calls; a captured `railWidth` from before the first layout is 0, and a guard on
    // 0 returned the minimum for every touch. Measured on device: a tap at 245 of a
    // 313dp rail reported v0.00.
    const valueForPx = useCallback((px: number) => {
        const width = railRef.current;
        if (width <= 0) return min;
        return resolve(px / width);
    }, [min, resolve]);

    /**
     * Local x inside the rail, from an absolute pointer x.
     *
     * `absoluteX` is measured against the window and `pageX` is the rail's own window
     * origin, so the difference is local by construction. `event.x` was tried first and
     * measured wrong on device — it reported values outside the rail's range for a
     * pointer well inside it — which put the value at 0% for every touch on the right
     * half.
     */
    const localX = useCallback((absolute: number) => {
        const width = railRef.current;
        if (width <= 0) return 0;
        return pointerXInView(absolute, pageX.current, width);
    }, []);

    const valueForPxRef = useRef(valueForPx);
    valueForPxRef.current = valueForPx;
    const commitRef = useRef(commit);
    commitRef.current = commit;
    const onSlidingCompleteRef = useRef(onSlidingComplete);
    onSlidingCompleteRef.current = onSlidingComplete;
    const emitPointer = useCallback((raw: number) => {
        draggingRef.current = true;
        knobRef.current.begin(localX(raw), Date.now());
    }, [localX]);
    const dragToPx = useCallback((px: number) => {
        draggingRef.current = true;
        const clampedPx = Math.min(railRef.current, Math.max(0, px));
        const next = valueForPxRef.current(clampedPx);
        const targetPx = span > 0 ? ((next - min) / span) * railRef.current : clampedPx;
        railProgress.value = railRef.current > 0 ? withSpring(targetPx / railRef.current, PRESS_SPRING) : 0;
        knobRef.current.drag(targetPx, Date.now());
        commitRef.current(next, true);
    }, [min, railProgress, span]);
    const releaseToPx = useCallback((px: number) => {
        draggingRef.current = false;
        const clampedPx = Math.min(railRef.current, Math.max(0, px));
        const next = valueForPxRef.current(clampedPx);
        const targetPx = span > 0 ? ((next - min) / span) * railRef.current : clampedPx;
        railProgress.value = railRef.current > 0 ? withSpring(targetPx / railRef.current, PRESS_SPRING) : 0;
        knobRef.current.release(targetPx, railRef.current);
        commitRef.current(next, true);
        onSlidingCompleteRef.current?.(next);
    }, [min, railProgress, span]);

    const cancelPointer = useCallback((px: number, dragged: boolean) => {
        draggingRef.current = false;
        if (dragged) {
            const clampedPx = Math.min(railRef.current, Math.max(0, px));
            const next = valueForPxRef.current(clampedPx);
            const targetPx = span > 0 ? ((next - min) / span) * railRef.current : clampedPx;
            railProgress.value = railRef.current > 0 ? withSpring(targetPx / railRef.current, PRESS_SPRING) : 0;
            knobRef.current.release(targetPx, railRef.current);
            commitRef.current(next, true);
            return;
        }
        const progress = span > 0 ? (current - min) / span : 0;
        railProgress.value = withSpring(progress, PRESS_SPRING);
        knobRef.current.release(progress * railRef.current, railRef.current);
    }, [current, min, railProgress, span]);

    const gesture = useMemo(() => {
        const pan = Gesture.Pan()
            .enabled(!disabled)
            // Claim only clear horizontal movement. This keeps a slider inside a
            // vertical PageScrollView draggable without stealing page scrolling.
            .activeOffsetX([-3, 3])
            .failOffsetY([-14, 14])
            .shouldCancelWhenOutside(false)
            .onBegin((event) => {
                gestureFinished.value = false;
                panActivated.value = false;
                didDrag.value = false;
                const width = Math.max(railWidthShared.value, 1);
                const pointerLocal = pointerXInView(event.absoluteX, railLeft.value, width);
                const knobCenter = railProgress.value * width;
                const nearKnob = Math.abs(pointerLocal - knobCenter) <= KNOB_WIDTH * 0.7;
                grabbedKnob.value = nearKnob;
                grabOffsetPx.value = nearKnob ? pointerLocal - knobCenter : 0;
                lastDragPx.value = nearKnob ? knobCenter : pointerLocal;
                pressProgress.value = withSpring(1, PRESS_SPRING);
                runOnJS(emitPointer)(event.absoluteX);
            })
            .onStart(() => {
                panActivated.value = true;
            })
            .onUpdate((event) => {
                didDrag.value = true;
                const width = Math.max(railWidthShared.value, 1);
                const pointerLocal = pointerXInView(event.absoluteX, railLeft.value, width);
                const px = Math.min(width, Math.max(0, pointerLocal - grabOffsetPx.value));
                lastDragPx.value = px;
                runOnJS(dragToPx)(px);
            })
            .onEnd((event) => {
                gestureFinished.value = true;
                const width = Math.max(railWidthShared.value, 1);
                const pointerLocal = pointerXInView(event.absoluteX, railLeft.value, width);
                const px = Math.min(width, Math.max(0, pointerLocal - grabOffsetPx.value));
                lastDragPx.value = px;
                runOnJS(releaseToPx)(px);
            })
            .onFinalize(() => {
                if (!gestureFinished.value) {
                    gestureFinished.value = true;
                    runOnJS(cancelPointer)(lastDragPx.value, didDrag.value);
                }
                pressProgress.value = withDelay(PRESS_RELEASE_DELAY_MS, withSpring(0, PRESS_SPRING));
            });

        const tap = Gesture.Tap()
            .enabled(!disabled)
            .maxDistance(10)
            // Match pointer-up semantics from the reference for long stationary
            // holds; the slider tap still commits only after the finger lifts.
            .maxDuration(60_000)
            .onEnd((event) => {
                gestureFinished.value = true;
                const width = Math.max(railWidthShared.value, 1);
                const px = pointerXInView(event.absoluteX, railLeft.value, width);
                lastDragPx.value = px;
                runOnJS(releaseToPx)(px);
            })
            .onFinalize(() => {
                if (!panActivated.value) {
                    pressProgress.value = withDelay(PRESS_RELEASE_DELAY_MS, withSpring(0, PRESS_SPRING));
                }
            });

        return Gesture.Race(pan, tap);
    }, [cancelPointer, disabled, didDrag, dragToPx, emitPointer, gestureFinished, grabOffsetPx, grabbedKnob, lastDragPx, panActivated, pressProgress, railLeft, railProgress, railWidthShared, releaseToPx]);

    // A controlled change (or a step change from the parent) re-aims the spring. The
    // knob is the only trigger so a parent re-render mid-drag cannot restart it.
    // Re-aim the spring whenever either the value or the geometry changes. The track
    // length is 0 until layout runs, so keying only on the value would emit a target of
    // 0 and never correct it: measured on device, the knob stayed at the rail's start
    // while the fill and the label both read 35%.
    const setKnobValue = knob.setValue;
    React.useEffect(() => {
        if (draggingRef.current) return;
        if (travel <= 0) return;
        if (pendingGestureValue.current != null && Math.abs(pendingGestureValue.current - current) < 1e-6) {
            pendingGestureValue.current = null;
            return;
        }
        pendingGestureValue.current = null;
        const progressValue = span > 0 ? (current - min) / span : 0;
        railProgress.value = withSpring(progressValue, PRESS_SPRING);
        // The first emission after layout must not animate from nowhere: the knob is
        // already at its value and should appear there, not slide in from the start.
        setKnobValue(progressValue, travel);
    }, [current, min, railProgress, span, travel, setKnobValue]);

    const adjustByAccessibility = useCallback((direction: -1 | 1) => {
        const increment = step > 0 ? step : Math.max(span / 100, 0.01);
        const next = clamp(current + increment * direction);
        if (Math.abs(next - current) < 1e-6) return;
        const progressValue = span > 0 ? (next - min) / span : 0;
        railProgress.value = withSpring(progressValue, PRESS_SPRING);
        setKnobValue(progressValue, travel);
        commit(next, true);
        onSlidingComplete?.(next);
    }, [clamp, commit, current, min, onSlidingComplete, railProgress, setKnobValue, span, step, travel]);

    const fillStyle = useAnimatedStyle(() => ({
        width: Math.max(0, railWidthShared.value * railProgress.value),
    }), [railProgress, railWidthShared]);

    return (
        <GestureDetector gesture={gesture}>
            <View
                ref={railViewRef}
                onLayout={onLayout}
                collapsable={false}
                accessibilityRole="adjustable"
                accessibilityValue={{ min, max, now: current }}
                accessibilityLabel={accessibilityLabel}
                accessibilityState={{ disabled }}
                accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
                hitSlop={{ top: 12, bottom: 12 }}
                onAccessibilityAction={(event) => {
                    if (disabled) return;
                    if (event.nativeEvent.actionName === 'increment') adjustByAccessibility(1);
                    if (event.nativeEvent.actionName === 'decrement') adjustByAccessibility(-1);
                }}
                style={[{ height: KNOB_HEIGHT, alignSelf: 'stretch', justifyContent: 'center', opacity: disabled ? .5 : 1 }, style]}
            >
                <View
                    pointerEvents="none"
                    style={{
                        height: RAIL_HEIGHT,
                        borderRadius: RAIL_HEIGHT / 2,
                        backgroundColor: railOff,
                    }}
                />
                <Animated.View
                    pointerEvents="none"
                    style={[{
                        position: 'absolute',
                        left: 0,
                        top: (KNOB_HEIGHT - RAIL_HEIGHT) / 2,
                        height: RAIL_HEIGHT,
                        borderRadius: RAIL_HEIGHT / 2,
                        backgroundColor: accent,
                    }, fillStyle]}
                />

                {/* The knob sits at the rail's start; the driver's spring carries it, and
                    the native clamp keeps it a quarter-knob past each end. */}
                {showKeyPoints && span > 0 ? keyPoints.filter(point => Number.isFinite(point) && point >= min && point <= max).map((point, index) => (
                    <View key={`${point}:${index}`} pointerEvents="none" style={{ position: 'absolute',
                        left: (point - min) / span * railWidth - 1.5, top: (KNOB_HEIGHT - 3) / 2,
                        width: 3, height: 3, borderRadius: 1.5, backgroundColor: theme.colors.onGlassMuted }} />
                )) : null}
                <GlassSurface
                    variant="control"
                    positioning="inFlow"
                    sampling="backdrop"
                    interactive={false}
                    pointerEvents="none"
                    opticalProgress={pressProgress}
                    fallbackAnimatedStyle={fallbackKnobStyle}
                    style={{
                        position: 'absolute',
                        left: 0,
                        top: 0,
                        width: KNOB_WIDTH,
                        height: KNOB_HEIGHT,
                        borderRadius: KNOB_HEIGHT / 2,
                    }}
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'ambient',
                        referenceInteractionProfile: 'slider',
                        referenceToggleTrackColorOff: railOff,
                        referenceToggleTrackColorOn: accent,
                        referenceToggleTrackWidth: railWidth,
                        referenceToggleTrackHeight: RAIL_HEIGHT,
                        radius: KNOB_HEIGHT / 2,
                        blurRadius: 8,
                        refractionHeight: 10,
                        refractionAmount: -14,
                        saturation: 1,
                        chromaticAberration: 1,
                        highlightAlpha: 1,
                        highlightWidth: 0.5 / 1.5,
                        // Pinned build-slider.ts settles at 0.3; 0.15 was too
                        // faint against the frosted rest-state pebble.
                        innerShadowStrength: 0.3,
                        shadowOpacity: 0.14,
                        shadowRadius: 10,
                        shadowOffsetY: 2,
                        surfaceColor: { light: '#FFFFFF', dark: '#FFFFFF' },
                    }}
                    valueEvent={knob.valueEvent}
                    valueEventSink={knob.valueEventSink}
                />
            </View>
        </GestureDetector>
    );
});
GlassSlider.displayName = 'GlassSlider';
