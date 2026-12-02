import { switchThumbOffset, switchThumbScale, switchTrackColor } from '../motion';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import { useTheme } from '../theme';
import React, { useCallback } from 'react';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { runOnJS, useAnimatedStyle, useDerivedValue, useSharedValue, withSpring } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';

/**
 * Design System Switch — self-drawn (not the RN system switch).
 *
 * Visual reference:
 *   miuix-vue/src/components/switch/Switch.vue (Switch.kt)
 *
 * Track 49×28, thumb 20, off left 4, on left 25, travel 21.
 * Three springs from source:
 *   thumb offset: folmeSpring(0.7, 987)
 *   thumb scale:  folmeSpring(0.6, 987)
 *   track color:  folmeSpring(0.99, 438.6)
 * Drag: raw offset accumulates translationX / 2, clamped [-21,0] checked /
 * [0,21] unchecked; snap threshold 10.5 (50%); thumb scales UP to 1.127 on
 * press / hover / drag.
 */

export interface AppSwitchProps {
    value?: boolean;
    /** Initial state when `value` is uncontrolled. */
    defaultValue?: boolean;
    onValueChange?: (value: boolean) => void;
    disabled?: boolean;
    accessibilityLabel?: string;
    /** 在整行可点击时关闭开关自身手势，避免一次点击触发两次切换。 */
    interactive?: boolean;
    /** Solid outer backdrop for the reference CombinedBackdrop path inside a card. */
    referenceBackdropColor?: string;
}

// Pinned LiquidToggle (DampedDragAnimation.kt) drives the knob layer to scale
// 1.5 while pressed — the reason the reference knob visibly balloons under the
// finger.
const SCALE_PRESS = 1.5;

export const Switch = React.memo(function Switch({ value: valueProp, defaultValue = false, onValueChange, disabled = false, accessibilityLabel, interactive = true, referenceBackdropColor }: AppSwitchProps) {
    const theme = useTheme();
    const reducedMotion = useReducedMotionPreference();
    const c = theme.components.switch;
    const controlled = valueProp !== undefined;
    const [internalValue, setInternalValue] = React.useState(defaultValue);
    const checked = valueProp ?? internalValue;
    // Liquid Glass track: 64x28 with a 40x24 knob, 24dp of travel.
    const trackWidth = 64;
    const thumbWidth = 40;
    const thumbHeight = 24;
    const thumbInset = (c.height - thumbHeight) / 2;
    const thumbTravel = trackWidth - thumbWidth - 4;
    const dragHalf = thumbTravel / 2;

    const pressed = useSharedValue(0);
    const dragging = useSharedValue(0);
    const didDrag = useSharedValue(0);
    const rawDrag = useSharedValue(0);
    const dragOffset = useSharedValue(0);
    // translationX at the previous onUpdate — used to derive the per-frame
    // delta (RNGH's TS payload doesn't expose changeX on Pan).
    const lastTranslationX = useSharedValue(0);

    const baseX = checked ? thumbTravel : 0;

    const toggle = useCallback(() => {
        if (disabled) return;
        const next = !checked;
        if (!controlled) setInternalValue(next);
        onValueChange?.(next);
    }, [checked, controlled, disabled, onValueChange]);

    // ---- track color (spring-driven) ----
    const referenceTrackOff = theme.dark ? 'rgba(120,120,128,0.36)' : 'rgba(120,120,128,0.2)';
    const referenceTrackOn = theme.dark ? '#30D158' : '#34C759';
    const trackTarget = disabled
        ? checked
            ? theme.colors.disabledPrimary
            : theme.colors.disabledSecondary
        : checked
            ? referenceTrackOn
            : referenceTrackOff;

    const trackStyle = useAnimatedStyle(() => ({
        backgroundColor: reducedMotion ? trackTarget : withSpring(trackTarget, switchTrackColor),
    }));

    // ---- thumb position + scale (spring-driven) ----
    const thumbX = useDerivedValue(() => {
        if (dragging.value === 1) return baseX + dragOffset.value;
        return reducedMotion ? baseX : withSpring(baseX, switchThumbOffset);
    });

    const toggleFraction = useDerivedValue(() => Math.max(0, Math.min(1, thumbX.value / thumbTravel)), [thumbTravel, thumbX]);

    const pressScale = SCALE_PRESS;

    const thumbScale = useDerivedValue(() => {
        if (disabled) return 1;
        const target =
            pressed.value === 1 || dragging.value === 1 || Math.abs(dragOffset.value) > 0.01
                ? pressScale
                : 1;
        return reducedMotion ? 1 : withSpring(target, switchThumbScale);
    });

    const thumbStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: thumbX.value }, { scale: thumbScale.value }],
    }));

    const glassPressProgress = useDerivedValue(() => {
        const interactionIsActive = pressed.value === 1 || dragging.value === 1 || Math.abs(thumbX.value - baseX) > 0.5;
        const target: number = interactionIsActive ? 1 : 0;
        return reducedMotion ? target : withSpring(target, { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 });
    }, [baseX, dragging, pressed, reducedMotion, thumbX]);

    const thumbColor = disabled
        ? checked
            ? theme.colors.disabledOnPrimary
            : theme.colors.disabledOnSecondary
        : checked
            ? theme.colors.onPrimary
            : theme.colors.onSecondary;

    // ---- drag + tap gestures ----
    const pan = Gesture.Pan()
        .enabled(!disabled)
        .activeOffsetX([-3, 3])
        .failOffsetY([-12, 12])
        .onBegin(() => {
            pressed.value = 1;
            lastTranslationX.value = 0;
        })
        .onUpdate((e) => {
            dragging.value = 1;
            const change = e.translationX - lastTranslationX.value;
            lastTranslationX.value = e.translationX;
            // Gesture translation is the total distance from pointer-down. Testing
            // the per-frame delta made slow drags look like taps because each MOVE
            // was smaller than 3dp even after the thumb had crossed the snap point.
            if (Math.abs(e.translationX) > 3) didDrag.value = 1;
            rawDrag.value += change / 2;
            dragOffset.value = checked
                ? Math.max(-thumbTravel, Math.min(0, rawDrag.value))
                : Math.max(0, Math.min(thumbTravel, rawDrag.value));
        })
        .onFinalize(() => {
            const wasDrag = didDrag.value === 1;
            const snapped = Math.abs(dragOffset.value) > dragHalf;
            pressed.value = 0;
            dragging.value = 0;
            didDrag.value = 0;
            rawDrag.value = 0;
            dragOffset.value = 0;
            if (wasDrag && snapped) runOnJS(toggle)();
        });

    const tap = Gesture.Tap()
        .enabled(!disabled)
        .maxDuration(60_000)
        .maxDistance(10)
        .onBegin(() => {
            pressed.value = 1;
        })
        .onFinalize(() => {
            pressed.value = 0;
        })
        .onEnd(() => {
            runOnJS(toggle)();
        });

    const gesture = Gesture.Exclusive(pan, tap);

    const content = (
        <Animated.View
            accessibilityRole="switch"
            accessibilityState={{ checked, disabled }}
            accessibilityLabel={accessibilityLabel}
            pointerEvents={interactive ? 'auto' : 'none'}
            style={[
                {
                    width: trackWidth,
                    height: c.height,
                    borderRadius: theme.radius.full,
                    justifyContent: 'center',
                },
                trackStyle,
            ]}
        >
            <Animated.View
                style={[
                    {
                        position: 'absolute',
                        top: thumbInset,
                        left: thumbInset,
                        width: thumbWidth,
                        height: thumbHeight,
                        borderRadius: thumbHeight / 2,
                        backgroundColor: 'transparent',
                    },
                    thumbStyle,
                ]}
            >
                <GlassSurface
                        variant="control"
                        positioning="inFlow"
                        sampling="backdrop"
                        interactive={false}
                        pointerEvents="none"
                        opticalProgress={glassPressProgress}
                        opticalToggleFraction={toggleFraction}
                        materialOverrides={{
                            opticsModel: 'referenceParity',
                            referenceHighlightStyle: 'ambient',
                            referenceInteractionProfile: 'toggle',
                            referenceToggleTrackColorOff: referenceTrackOff,
                            referenceToggleTrackColorOn: referenceTrackOn,
                            referenceToggleTrackWidth: trackWidth,
                            referenceToggleTrackHeight: c.height,
                            referenceToggleSolidBackdropColor: referenceBackdropColor,
                            radius: 12,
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
                        style={{ position: 'absolute', left: 0, top: 0, width: thumbWidth, height: thumbHeight, borderRadius: thumbHeight / 2 }}
                />
            </Animated.View>
            {!checked ? (
                <Animated.View
                    pointerEvents="none"
                    style={{
                        position: 'absolute',
                        top: 0,
                        right: 0,
                        bottom: 0,
                        left: 0,
                        borderWidth: 1,
                        borderColor: theme.colors.outline,
                        borderRadius: theme.radius.full,
                    }}
                />
            ) : null}
        </Animated.View>
    );

    return interactive ? <GestureDetector gesture={gesture}>{content}</GestureDetector> : content;
});
Switch.displayName = 'HyperSwitch';
