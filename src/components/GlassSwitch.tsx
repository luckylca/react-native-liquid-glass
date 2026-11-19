import React, { memo, useCallback, useMemo, useRef } from 'react';
import { View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import { runOnJS } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { useTheme } from '../theme';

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

export const GlassSwitch = memo(function GlassSwitch({
    value,
    defaultValue = false,
    onValueChange,
    disabled = false,
    style,
    trackColorOff,
    trackColorOn,
    accessibilityLabel,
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
    const didDrag = useRef(false);

    const knob = useGlassKnobMotion(checked ? TRAVEL : 0, TRAVEL);

    const commit = useCallback((next: boolean) => {
        if (!controlled) setInternal(next);
        onValueChange?.(next);
    }, [controlled, onValueChange]);

    /**
     * The reference's release rule: nearest end wins, unless the release was a tap,
     * which inverts the current state. A tap never moves the value, so `didDrag` is
     * what distinguishes "let go of a drag" from "tapped the control".
     */
    const settle = useCallback((travelPx: number, velocityNormalised: number) => {
        const flick = Math.abs(velocityNormalised) > 1.5;
        const next = flick
            ? velocityNormalised > 0
            : didDrag.current
                ? travelPx / TRAVEL >= 0.5
                : !checkedRef.current;
        didDrag.current = false;
        commit(next);
    }, [commit]);

    // Gesture callbacks run on the UI thread and must not capture fresh closures per
    // render, or a parent re-render mid-drag would rebuild the gesture under the
    // finger. The refs are stable; the callbacks inside them are not.
    const beginRef = useRef(knob.begin);
    beginRef.current = knob.begin;
    const dragRef = useRef(knob.drag);
    dragRef.current = knob.drag;
    const releaseRef = useRef(knob.release);
    releaseRef.current = knob.release;
    const settleRef = useRef(settle);
    settleRef.current = settle;

    const gesture = useMemo(() => {
        const pan = Gesture.Pan()
            .enabled(!disabled)
            // minDistance 0 so the press spring starts on touch-down, the way the
            // reference's onDragStart fires before any movement.
            .minDistance(0)
            .onBegin((event) => {
                didDrag.current = false;
                runOnJS(beginRef.current)(event.x, Date.now());
            })
            .onUpdate((event) => {
                if (Math.abs(event.translationX) > 0.5) didDrag.current = true;
                const travel = Math.min(TRAVEL, Math.max(0, event.x - INSET - THUMB_WIDTH / 2));
                runOnJS(dragRef.current)(travel, Date.now());
            })
            .onEnd((event) => {
                const travel = Math.min(TRAVEL, Math.max(0, event.x - INSET - THUMB_WIDTH / 2));
                const normalised = TRAVEL > 0 ? (event.velocityX / 1000) / TRAVEL : 0;
                runOnJS(releaseRef.current)(travel, TRAVEL);
                runOnJS(settleRef.current)(travel, normalised);
            });

        const tap = Gesture.Tap()
            .enabled(!disabled)
            .maxDistance(8)
            .onBegin((event) => {
                didDrag.current = false;
                runOnJS(beginRef.current)(event.x, Date.now());
            })
            .onEnd(() => {
                const at = checkedRef.current ? TRAVEL : 0;
                runOnJS(releaseRef.current)(at, TRAVEL);
                runOnJS(settleRef.current)(at, 0);
            });

        return Gesture.Exclusive(pan, tap);
    }, [disabled]);

    // A controlled change from the parent moves the thumb through the same spring, so
    // a programmatic toggle glides instead of jumping while a gesture would not.
    // Depending on `knob` would re-emit on every render and restart the spring under
    // the finger, so the value is the only trigger.
    const setKnobValue = knob.setValue;
    React.useEffect(() => {
        setKnobValue(checked ? 1 : 0, TRAVEL);
    }, [checked, setKnobValue]);

    return (
        <GestureDetector gesture={gesture}>
            <View
                // RNGH needs a real native view to attach its handler to. Without
                // this the View is collapsed away on Android and the gesture has
                // nothing to bind to, so taps never reach it.
                collapsable={false}
                accessibilityRole="switch"
                accessibilityState={{ checked, disabled }}
                accessibilityLabel={accessibilityLabel}
                style={[{ width: RAIL_WIDTH, height: RAIL_HEIGHT }, style]}
            >
                {/* The rail is flat, not glass. Its colour is the only thing that
                    changes with the value here; the thumb refracts a magnified copy of
                    it through the shader. */}
                <View
                    pointerEvents="none"
                    style={{
                        position: 'absolute',
                        left: 0,
                        top: 0,
                        width: RAIL_WIDTH,
                        height: RAIL_HEIGHT,
                        borderRadius: RAIL_HEIGHT / 2,
                        backgroundColor: checked ? accent : railOff,
                    }}
                />

                {/* The thumb stays at the rail's start; the native driver's translation
                    carries it, so the same spring that shears the shape also places it. */}
                <GlassSurface
                    variant="control"
                    positioning="inFlow"
                    sampling="backdrop"
                    interactive={false}
                    pointerEvents="none"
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
                        radius: THUMB_HEIGHT / 2,
                        blurRadius: 8,
                        refractionHeight: 5,
                        refractionAmount: -10,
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
GlassSwitch.displayName = 'GlassSwitch';
