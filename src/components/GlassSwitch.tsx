import React, { memo, useCallback, useEffect, useMemo, useRef } from 'react';
import { View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { interpolateColor, runOnJS, useAnimatedReaction, useAnimatedStyle, useSharedValue, withDelay, withSpring } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { useTheme } from '../theme';
import { useControlPress } from './ControlPressContext';

/**
 * Liquid Glass switch — pinned reference `LiquidToggle`.
 *
 * Geometry is the reference's, in dp: rail 64×28, thumb 40×24, inset 2, travel 20.
 *
 * The layering is the reference's too, and it is not "a glass track with a solid
 * thumb". It is the opposite: the rail is a flat coloured capsule drawn with
 * `drawBehind`, and the *thumb* is the glass. The thumb's backdrop is a composite of
 * the scene and a magnified copy of that rail, so what the glass refracts is the
 * rail's colour scaled up under it — which is why the thumb reads as a lens sliding
 * over a rail rather than a bubble sitting on one. Making the whole track a glass
 * surface instead would put the rail behind glass and the thumb behind nothing, and
 * no amount of tuning would recover the reference's look.
 *
 * The single fraction drives everything, from one place:
 *
 *  - rail colour   = lerp(off, on, fraction)
 *  - thumb position = the driver's translation, fraction × travel
 *  - rail inside the thumb = scaled by lerp(2/3, 0.75, press) × lerp(0, 0.75, press)
 *  - white overlay = 1 - press, so at rest the thumb is an opaque white pebble that
 *    shows no rail, and pressing opens the rail up inside it
 *
 * The fraction and the press both live in `GlassMotionDriver`. A drag writes the value
 * straight through so the thumb cannot lag the finger; a release springs to the nearer
 * end carrying the finger's velocity; the press spring that opens the rail is the same
 * one that shears the thumb. This component owns the gesture and the
 * controlled/uncontrolled contract, nothing else.
 */
export interface GlassSwitchProps {
    /** Controlled value. Omit to let the switch own its state. */
    value?: boolean;
    /** Initial value when uncontrolled. */
    defaultValue?: boolean;
    onValueChange?: (value: boolean) => void;
    disabled?: boolean;
    style?: StyleProp<ViewStyle>;
    trackColorOff?: string;
    trackColorOn?: string;
    accessibilityLabel?: string;
    /** False delegates changes to a surrounding ListRow, including horizontal drags. */
    interactive?: boolean;
    referenceBackdropColor?: string;
}

const RAIL_WIDTH = 64;
const RAIL_HEIGHT = 28;
const THUMB_WIDTH = 40;
const THUMB_HEIGHT = 24;
const INSET = (RAIL_HEIGHT - THUMB_HEIGHT) / 2;
const TRAVEL = RAIL_WIDTH - THUMB_WIDTH - INSET * 2;

/** Reference `LiquidToggle`: 0xFF34C759 light, 0xFF30D158 dark. */
const ACCENT_LIGHT = '#34C759';
const ACCENT_DARK = '#30D158';
/** Reference rail: 0xFF787878 at 20% light, 0xFF787880 at 36% dark. */
const RAIL_OFF_LIGHT = 'rgba(120,120,120,0.20)';
const RAIL_OFF_DARK = 'rgba(120,120,128,0.36)';
const VALUE_SPRING = { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 };
const PRESS_RELEASE_DELAY_MS = 180;

export const GlassSwitch = memo(function GlassSwitch({
    value,
    defaultValue = false,
    onValueChange,
    disabled = false,
    style,
    trackColorOff,
    trackColorOn,
    accessibilityLabel,
    interactive = true,
    referenceBackdropColor,
}: GlassSwitchProps) {
    const theme = useTheme();
    const isDark = theme.dark;
    const accent = trackColorOn ?? (isDark ? ACCENT_DARK : ACCENT_LIGHT);
    const railOff = trackColorOff ?? (isDark ? RAIL_OFF_DARK : RAIL_OFF_LIGHT);

    const controlled = value !== undefined;
    const [internal, setInternal] = React.useState(defaultValue);
    const checked = controlled ? value : internal;
    const checkedRef = useRef(checked);
    checkedRef.current = checked;
    const row = useControlPress();
    const rowBound = !interactive && row?.onPress != null;
    const handlesGesture = !disabled && (interactive || rowBound);
    const rowPress = row?.pressed;
    const suppressRowPress = row?.suppressPress;
    const ownsTouch = useSharedValue(false);
    const didDrag = useSharedValue(false);
    const startFraction = useSharedValue(checked ? 1 : 0);
    const startTouchX = useSharedValue(0);
    const railProgress = useSharedValue(checked ? 1 : 0);
    const pressProgress = useSharedValue(0);
    const gestureFinished = useSharedValue(false);
    const panActivated = useSharedValue(false);
    const pendingGestureValue = useRef<boolean | null>(null);

    const knob = useGlassKnobMotion(checked ? 1 : 0, TRAVEL);
    const releaseKnob = knob.release;
    const setKnobValue = knob.setValue;
    const fallbackThumbStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: knob.fallbackProgress.value * TRAVEL }],
    }), [knob.fallbackProgress]);

    const commit = useCallback((next: boolean) => {
        if (rowBound) {
            // Existing consumers let the row toggle a controlled value. A drag
            // back to its original end (or a cancelled gesture) is not a toggle.
            if (next !== checkedRef.current) row?.onPress?.();
            return;
        }
        if (!controlled) setInternal(next);
        onValueChange?.(next);
    }, [controlled, onValueChange, row, rowBound]);

    /**
     * The reference's release rule: nearest end wins, unless the release was a tap,
     * which inverts the current state. A tap never moves the value, so `didDrag` is
     * what distinguishes "let go of a drag" from "tapped the control".
     */
    const settle = useCallback((travelPx: number, velocityNormalised: number, dragged: boolean, wasChecked: boolean) => {
        const flick = Math.abs(velocityNormalised) > 1.5;
        const next = flick
            ? velocityNormalised > 0
            : dragged
                ? travelPx / TRAVEL >= 0.5
                : !wasChecked;
        pendingGestureValue.current = next;
        // The native release spring targets the selected endpoint and inherits
        // the sampled finger velocity. Sending the raw release position here
        // left the thumb between endpoints once the controlled-value sync was
        // correctly suppressed below.
        releaseKnob(next ? TRAVEL : 0, TRAVEL);
        commit(next);
    }, [commit, releaseKnob]);

    // runOnJS callbacks are captured as JS functions. Refs are only read inside
    // these JS callbacks; the UI worklet never dereferences a React ref.
    const begin = knob.begin;
    const drag = knob.drag;
    const beginAt = useCallback((fractionAtDown: number) => {
        const clamped = Math.min(1, Math.max(0, fractionAtDown));
        begin(clamped * TRAVEL, Date.now());
    }, [begin]);
    const dragAt = useCallback((travelPx: number) => drag(travelPx, Date.now()), [drag]);
    const toggleFromAccessibility = useCallback(() => {
        if (!handlesGesture) return;
        const next = !checked;
        pendingGestureValue.current = next;
        railProgress.value = withSpring(next ? 1 : 0, VALUE_SPRING);
        setKnobValue(next ? 1 : 0, TRAVEL);
        commit(next);
    }, [checked, commit, handlesGesture, railProgress, setKnobValue]);

    const cancelGesture = useCallback(() => {
        railProgress.value = withSpring(checked ? 1 : 0, VALUE_SPRING);
        releaseKnob(checked ? TRAVEL : 0, TRAVEL);
    }, [checked, railProgress, releaseKnob]);

    // Touches on the row's label share the lens feedback. Touches on the switch
    // itself own their press/release so cancellation of the parent Pressable
    // cannot reset a horizontal drag halfway through.
    const syncRowPress = useCallback((down: boolean) => {
        const travel = checkedRef.current ? TRAVEL : 0;
        if (down) begin(travel, Date.now());
        else releaseKnob(travel, TRAVEL);
    }, [begin, releaseKnob]);
    useAnimatedReaction(
        () => !interactive && !disabled && rowPress && !ownsTouch.value ? rowPress.value : null,
        (down, previous) => {
            if (down === null || down === previous || (previous === null && down === 0)) return;
            pressProgress.value = down
                ? withSpring(1, VALUE_SPRING)
                : withDelay(PRESS_RELEASE_DELAY_MS, withSpring(0, VALUE_SPRING));
            runOnJS(syncRowPress)(down !== 0);
        },
        [disabled, interactive, ownsTouch, rowPress, syncRowPress],
    );

    const gesture = useMemo(() => {
        const pan = Gesture.Pan()
            .enabled(handlesGesture)
            // Claim clear horizontal drags while letting the surrounding vertical
            // PageScrollView keep ownership of vertical movement. Tap's onBegin
            // still starts the press spring immediately on touch-down.
            .activeOffsetX([-3, 3])
            .failOffsetY([-14, 14])
            .shouldCancelWhenOutside(false)
            .onBegin((event) => {
                ownsTouch.value = true;
                if (suppressRowPress) suppressRowPress.value = true;
                didDrag.value = false;
                gestureFinished.value = false;
                panActivated.value = false;
                startFraction.value = railProgress.value;
                startTouchX.value = event.absoluteX;
                pressProgress.value = withSpring(1, VALUE_SPRING);
                runOnJS(beginAt)(startFraction.value);
            })
            .onStart(() => {
                panActivated.value = true;
                if (suppressRowPress) suppressRowPress.value = true;
            })
            .onUpdate((event) => {
                if (Math.abs(event.translationX) >= 2) didDrag.value = true;
                // Relative drag from the thumb's resting/current fraction prevents
                // jumping to the finger's X when starting a slide after long-press.
                const nextFraction = Math.min(1, Math.max(0, startFraction.value + (event.absoluteX - startTouchX.value) / TRAVEL));
                railProgress.value = nextFraction;
                runOnJS(dragAt)(nextFraction * TRAVEL);
            })
            .onEnd((event, success) => {
                if (!success) return;
                gestureFinished.value = true;
                const nextFraction = Math.min(1, Math.max(0, startFraction.value + (event.absoluteX - startTouchX.value) / TRAVEL));
                const travel = nextFraction * TRAVEL;
                const normalised = TRAVEL > 0 ? event.velocityX / TRAVEL : 0;
                const dragged = didDrag.value;
                const flick = Math.abs(normalised) > 1.5;
                const next = flick
                    ? normalised > 0
                    : dragged
                        ? nextFraction >= 0.5
                        : !checked;
                railProgress.value = withSpring(next ? 1 : 0, VALUE_SPRING);
                runOnJS(settle)(travel, normalised, dragged, checked);
                didDrag.value = false;
            })
            .onFinalize(() => {
                // Failed vertical drags also belong to this touch sequence.
                // RN Pressable can retain its expanded press rectangle when a
                // short settings page cannot scroll; it must not toggle on UP.
                if (suppressRowPress) suppressRowPress.value = true;
                if (!gestureFinished.value) {
                    gestureFinished.value = true;
                    runOnJS(cancelGesture)();
                }
                pressProgress.value = withDelay(PRESS_RELEASE_DELAY_MS, withSpring(0, VALUE_SPRING));
                ownsTouch.value = false;
            });

        const tap = Gesture.Tap()
            .enabled(handlesGesture)
            .maxDistance(8)
            // The web reference ends its press on pointer-up regardless of hold
            // time. Keep a stationary touch from timing out and leaving the
            // native knob's press spring without a matching release.
            .maxDuration(60_000)
            .onStart(() => {
                if (suppressRowPress) suppressRowPress.value = true;
            })
            .onEnd((_event, success) => {
                if (!success) return;
                gestureFinished.value = true;
                const at = checked ? TRAVEL : 0;
                railProgress.value = withSpring(checked ? 0 : 1, VALUE_SPRING);
                runOnJS(settle)(at, 0, false, checked);
            })
            .onFinalize(() => {
                if (!panActivated.value) {
                    pressProgress.value = withDelay(PRESS_RELEASE_DELAY_MS, withSpring(0, VALUE_SPRING));
                }
            });

        return Gesture.Race(pan, tap);
    }, [beginAt, cancelGesture, checked, didDrag, handlesGesture, dragAt, gestureFinished, ownsTouch, panActivated, pressProgress, railProgress, settle, startFraction, startTouchX, suppressRowPress]);

    const railStyle = useAnimatedStyle(() => ({
        backgroundColor: interpolateColor(railProgress.value, [0, 1], [railOff, accent]),
    }), [accent, railOff, railProgress]);

    // A controlled change from the parent moves the thumb through the same spring, so
    // a programmatic toggle glides instead of jumping while a gesture would not.
    // Depending on `knob` would re-emit on every render and restart the spring under
    // the finger, so the value is the only trigger.
    useEffect(() => {
        if (pendingGestureValue.current === checked) {
            pendingGestureValue.current = null;
            // A gesture updates the rail on the UI thread while it owns the
            // finger. Re-sync the settled rail from the controlled value as
            // well: otherwise a tap can move the glass thumb to `checked` while
            // the backdrop rail keeps the previous color on some Fabric/RNGH
            // release paths. The knob already received its release event, so
            // leave that native spring alone here.
            railProgress.value = withSpring(checked ? 1 : 0, VALUE_SPRING);
            return;
        }
        pendingGestureValue.current = null;
        railProgress.value = withSpring(checked ? 1 : 0, VALUE_SPRING);
        setKnobValue(checked ? 1 : 0, TRAVEL);
    }, [checked, railProgress, setKnobValue]);

    return (
        <GestureDetector gesture={gesture}>
            <View
                // RNGH needs a real native view to attach its handler to. Without
                // this the View is collapsed away on Android and the gesture has
                // nothing to bind to, so taps never reach it.
                collapsable={false}
                pointerEvents={handlesGesture ? 'auto' : 'none'}
                accessibilityRole="switch"
                accessibilityState={{ checked, disabled }}
                accessibilityLabel={accessibilityLabel}
                accessibilityActions={[{ name: 'activate', label: 'Toggle' }]}
                onAccessibilityAction={(event) => {
                    if (event.nativeEvent.actionName === 'activate') toggleFromAccessibility();
                }}
                style={[{ width: RAIL_WIDTH, height: RAIL_HEIGHT, opacity: disabled ? .5 : 1 }, style]}
            >
                {/* The rail is flat, not glass. Its colour is the only thing that
                    changes with the value here; the thumb refracts a magnified copy of
                    it through the shader. */}
                <Animated.View
                    pointerEvents="none"
                    style={[{
                        position: 'absolute',
                        left: 0,
                        top: 0,
                        width: RAIL_WIDTH,
                        height: RAIL_HEIGHT,
                        borderRadius: RAIL_HEIGHT / 2,
                    }, railStyle]}
                />

                {/* The thumb stays at the rail's start; the native driver's translation
                    carries it, so the same spring that shears the shape also places it. */}
                <GlassSurface
                    variant="control"
                    positioning="inFlow"
                    sampling="backdrop"
                    // Keep the lens in the same native scroll tree as its rail.
                    // The shader composites the magnified rail over the real
                    // backdrop; the thumb never needs to sample its own row.
                    samplingSource="themeBackdrop"
                    inlineBackdrop
                    interactive={false}
                    pointerEvents="none"
                    opticalProgress={pressProgress}
                    fallbackAnimatedStyle={fallbackThumbStyle}
                    style={{
                        position: 'absolute',
                        left: INSET,
                        top: INSET,
                        width: THUMB_WIDTH,
                        height: THUMB_HEIGHT,
                        borderRadius: THUMB_HEIGHT / 2,
                    }}
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'ambient',
                        referenceInteractionProfile: 'toggle',
                        referenceToggleTrackColorOff: railOff,
                        referenceToggleTrackColorOn: accent,
                        referenceToggleTrackWidth: RAIL_WIDTH,
                        referenceToggleTrackHeight: RAIL_HEIGHT,
                        referenceToggleSolidBackdropColor: referenceBackdropColor,
                        radius: THUMB_HEIGHT / 2,
                        blurRadius: 8,
                        refractionHeight: 5,
                        refractionAmount: -10,
                        saturation: 1,
                        chromaticAberration: 1,
                        highlightAlpha: 1,
                        highlightWidth: 0.5 / 1.5,
                        // The upstream toggle calibration raised this from the
                        // Android source default so the pressed glass rim stays
                        // visible against both the rail and the wallpaper.
                        innerShadowStrength: 0.3,
                        shadowOpacity: 0.05,
                        shadowRadius: 4,
                        shadowOffsetY: 4 / 6,
                        surfaceColor: { light: '#FFFFFF', dark: '#FFFFFF' },
                    }}
                    valueEvent={knob.valueEvent}
                    valueEventSink={knob.valueEventSink}
                />
            </View>
        </GestureDetector>
    );
});
GlassSwitch.displayName = 'GlassSwitch';
