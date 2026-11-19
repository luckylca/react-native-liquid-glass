import React, { memo, useCallback, useMemo, useRef } from 'react';
import { View } from 'react-native';
import type { LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import { runOnJS } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { useTheme } from '../theme';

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

export const GlassSlider = memo(function GlassSlider({
    value,
    defaultValue,
    onValueChange,
    onSlidingComplete,
    min = 0,
    max = 1,
    step = 0,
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
        if (span <= 0) return min;
        let resolved = Math.min(max, Math.max(min, next));
        if (step > 0) resolved = min + Math.round((resolved - min) / step) * step;
        return Math.min(max, Math.max(min, resolved));
    }, [min, max, span, step]);

    const controlled = value !== undefined;
    const [internal, setInternal] = React.useState(() => clamp(defaultValue ?? min));
    const current = controlled ? clamp(value) : internal;
    const currentRef = useRef(current);
    currentRef.current = current;

    const [railWidth, setRailWidth] = React.useState(0);
    const railRef = useRef(railWidth);
    railRef.current = railWidth;
    // The driver needs a value the moment layout produces a track. Emitting from an
    // effect keyed on `travel` is not enough on the first pass: `useGlassKnobMotion`
    // returns a new object every render, and the effect's deps include a value derived
    // from a ref that was still 0 when the gesture captured it. Sending it here makes
    // layout the trigger, which is the event that actually creates the track.
    const readyRef = useRef(false);

    // The value's position is measured along the whole rail, not along rail-minus-knob.
    // The reference uses one fraction for both the fill width (`maxWidth * progress`)
    // and the knob's centre (`trackWidth * progress`), then clamps the knob's offset so
    // it overhangs each end by a quarter of its own width. Measuring the knob along a
    // shorter range made it lag the fill by up to a knob width — visible as a blue tip
    // poking out past the lens at 83%.
    const travel = railWidth;
    const knob = useGlassKnobMotion(
        span > 0 ? ((current - min) / span) * travel : 0,
        travel,
    );
    const knobRef = useRef(knob);
    knobRef.current = knob;

    const commit = useCallback((next: number) => {
        if (!controlled) setInternal(next);
        onValueChange?.(next);
    }, [controlled, onValueChange]);

    const resolve = useCallback((progress: number) => clamp(min + span * progress), [clamp, min, span]);

    const pageX = useRef(0);
    const railViewRef = useRef<View>(null);

    const onLayout = useCallback((event: LayoutChangeEvent) => {
        const width = event.nativeEvent.layout.width;
        setRailWidth(width);
        // RNGH reports `event.x` relative to the view the detector wraps, but on
        // Fabric that view can report the screen coordinate instead. Measuring the
        // window position once lets a local x be derived from either, so the control
        // cannot invert horizontally when the gesture container moves.
        railViewRef.current?.measureInWindow((x) => {
            pageX.current = x;
        });
    }, []);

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
        return Math.min(width, Math.max(0, absolute - pageX.current));
    }, []);

    const emitRef = useRef<(px: number) => void>(() => {});
    emitRef.current = (raw: number) => {
        knob.begin(localX(raw), Date.now());
    };
    const dragRef = useRef<(raw: number) => void>(() => {});
    dragRef.current = (raw: number) => {
        const px = localX(raw);
        const next = valueForPx(px);
        knob.drag(px, Date.now());
        commit(next);
    };
    const releaseRef = useRef<(raw: number) => void>(() => {});
    releaseRef.current = (raw: number) => {
        const px = localX(raw);
        const next = valueForPx(px);
        knob.release(px, travel);
        // Released position is authoritative. A tap on the rail never produces an
        // onUpdate, so committing only from the drag callback left a tap with the old
        // value and a knob the spring had moved — the label and the lens disagreed.
        commit(next);
        onSlidingComplete?.(next);
    };

    const gesture = useMemo(() => {
        const pan = Gesture.Pan()
            .enabled(!disabled)
            .minDistance(0)
            .onBegin((event) => {
                runOnJS(emitRef.current)(event.absoluteX);
            })
            .onUpdate((event) => {
                // Absolute position, not an accumulated delta: an accumulated sum
                // drifts away from the finger after a direction change, and the
                // reference tracks the pointer position directly.
                runOnJS(dragRef.current)(event.absoluteX);
            })
            .onEnd((event) => {
                runOnJS(releaseRef.current)(event.absoluteX);
            });

        const tap = Gesture.Tap()
            .enabled(!disabled)
            .maxDistance(10)
            .onBegin((event) => {
                runOnJS(emitRef.current)(event.absoluteX);
            })
            .onEnd((event) => {
                runOnJS(dragRef.current)(event.absoluteX);
                runOnJS(releaseRef.current)(event.absoluteX);
            });

        return Gesture.Exclusive(pan, tap);
    }, [disabled]);

    // A controlled change (or a step change from the parent) re-aims the spring. The
    // knob is the only trigger so a parent re-render mid-drag cannot restart it.
    // Re-aim the spring whenever either the value or the geometry changes. The track
    // length is 0 until layout runs, so keying only on the value would emit a target of
    // 0 and never correct it: measured on device, the knob stayed at the rail's start
    // while the fill and the label both read 35%.
    const setKnobValue = knob.setValue;
    React.useEffect(() => {
        if (travel <= 0) {
            readyRef.current = false;
            return;
        }
        const progressValue = span > 0 ? (current - min) / span : 0;
        // The first emission after layout must not animate from nowhere: the knob is
        // already at its value and should appear there, not slide in from the start.
        setKnobValue(progressValue, travel);
        readyRef.current = true;
    }, [current, min, span, travel, setKnobValue]);

    const fillWidth = span > 0 ? ((current - min) / span) * railWidth : 0;

    return (
        <GestureDetector gesture={gesture}>
            <View
                ref={railViewRef}
                onLayout={onLayout}
                collapsable={false}
                accessibilityRole="adjustable"
                accessibilityValue={{ min, max, now: current }}
                accessibilityLabel={accessibilityLabel}
                style={[{ height: KNOB_HEIGHT, alignSelf: 'stretch', justifyContent: 'center' }, style]}
            >
                <View
                    pointerEvents="none"
                    style={{
                        height: RAIL_HEIGHT,
                        borderRadius: RAIL_HEIGHT / 2,
                        backgroundColor: railOff,
                    }}
                />
                <View
                    pointerEvents="none"
                    style={{
                        position: 'absolute',
                        left: 0,
                        top: (KNOB_HEIGHT - RAIL_HEIGHT) / 2,
                        height: RAIL_HEIGHT,
                        width: fillWidth,
                        borderRadius: RAIL_HEIGHT / 2,
                        backgroundColor: accent,
                    }}
                />

                {/* The knob sits at the rail's start; the driver's spring carries it, and
                    the native clamp keeps it a quarter-knob past each end. */}
                <GlassSurface
                    variant="control"
                    positioning="inFlow"
                    sampling="backdrop"
                    interactive={false}
                    pointerEvents="none"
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
                        innerShadowStrength: 0.15,
                        shadowOpacity: 0.05,
                        shadowRadius: 4,
                        shadowOffsetY: 4 / 6,
                        surfaceColor: { light: '#FFFFFF', dark: '#FFFFFF' },
                    }}
                    valueEvent={knob.valueEvent}
                />
            </View>
        </GestureDetector>
    );
});
GlassSlider.displayName = 'GlassSlider';
