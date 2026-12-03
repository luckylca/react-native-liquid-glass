import { checkboxColor, checkboxMarkHide, checkboxMarkShow } from '../motion';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import { useTheme } from '../theme';
import { GlassSurface } from '../GlassSurface';
import { useGlassPressMotion } from '../useGlassPressMotion';
import { glassControlMaterial } from './glassControlMaterial';
import React from 'react';
import { Pressable, View } from 'react-native';
import Animated, { interpolateColor, useAnimatedProps, useAnimatedStyle, useSharedValue, withSpring, withTiming } from 'react-native-reanimated';
import Svg, { Path } from 'react-native-svg';

const AnimatedPath = Animated.createAnimatedComponent(Path);
const GLASS_CHECKBOX_SPRING = { damping: 14, stiffness: 520, mass: 0.7 };

export interface AppCheckboxProps {
    value?: boolean;
    /** Initial state when `value` is uncontrolled. */
    defaultValue?: boolean;
    onValueChange?: (value: boolean) => void;
    disabled?: boolean;
    accessibilityLabel?: string;
}

/** 26dp Liquid Glass circular checkbox with frosted rim, spring pop, and animated checkmark. */
export const Checkbox = React.memo(function Checkbox({ value, defaultValue = false, onValueChange, disabled = false, accessibilityLabel }: AppCheckboxProps) {
    const theme = useTheme();
    const usesGlass = theme.glass.enabled;
    const reduced = useReducedMotionPreference();
    const controlled = value !== undefined;
    const [internalValue, setInternalValue] = React.useState(defaultValue);
    const checkedValue = value ?? internalValue;
    const checked = useSharedValue(checkedValue ? 1 : 0);
    const pressed = useSharedValue(0);
    const motion = useGlassPressMotion(13, 13, 0.5);

    React.useEffect(() => {
        checked.value = reduced ? (checkedValue ? 1 : 0) : withTiming(checkedValue ? 1 : 0, checkboxColor);
    }, [checked, checkedValue, reduced]);

    const offFill = usesGlass
        ? 'rgba(255,255,255,0.02)'
        : theme.colors.secondary;
    const offBorder = usesGlass
        ? (theme.dark ? 'rgba(255,255,255,0.36)' : 'rgba(255,255,255,0.82)')
        : 'transparent';
    const onFill = usesGlass ? (theme.dark ? 'rgba(10,132,255,0.92)' : 'rgba(0,136,255,0.92)') : theme.colors.primary;
    const onBorder = usesGlass ? 'rgba(255,255,255,0.52)' : 'transparent';

    const fillStyle = useAnimatedStyle(() => ({
        backgroundColor: interpolateColor(
            checked.value,
            [0, 1],
            [disabled ? theme.colors.disabledSecondary : offFill, disabled ? theme.colors.disabledPrimary : onFill],
        ),
    }), [checked, disabled, offFill, onFill, theme.colors.disabledPrimary, theme.colors.disabledSecondary]);
    const containerStyle = useAnimatedStyle(() => ({
        borderColor: interpolateColor(checked.value, [0, 1], [offBorder, onBorder]),
        transform: [{
            scale: reduced
                ? 1
                : withSpring(pressed.value ? 0.94 : 1, GLASS_CHECKBOX_SPRING),
        }],
    }), [disabled, offBorder, offFill, onBorder, onFill, pressed, reduced]);

    const markProps = useAnimatedProps(() => ({
        strokeDashoffset: reduced
            ? (checked.value ? 0 : 30)
            : withTiming(checked.value ? 0 : 30, checked.value ? checkboxMarkShow : checkboxMarkHide),
        opacity: checked.value,
    }));

    return (
        <Pressable
            accessibilityRole="checkbox"
            accessibilityLabel={accessibilityLabel}
            accessibilityState={{ checked: checkedValue, disabled }}
            disabled={disabled}
            hitSlop={10}
            onPress={() => {
                const next = !checkedValue;
                if (!controlled) setInternalValue(next);
                onValueChange?.(next);
            }}
            onPressIn={(event) => { pressed.value = 1; if (!reduced) motion.onPressIn(event); }}
            onTouchMove={reduced ? undefined : motion.onTouchMove}
            onPressOut={(event) => { pressed.value = 0; if (!reduced) motion.onPressOut(event); }}
        >
            <Animated.View
                style={[
                    {
                        width: 26,
                        height: 26,
                        borderRadius: 13,
                        borderWidth: usesGlass ? 1 : 0,
                        overflow: 'visible',
                    },
                    containerStyle,
                ]}
            >
                {usesGlass ? <GlassSurface variant="control" positioning="inFlow" sampling="backdrop"
                    samplingSource="themeBackdrop" inlineBackdrop pointerEvents="none"
                    pointerEvent={motion.pointerEvent} pointerEventValue={motion.pointerEventValue}
                    pointerEventSink={motion.pointerEventSink} opticalProgress={motion.progress}
                    materialOverrides={{ ...glassControlMaterial, radius: 13, shadowOpacity: 0.05,
                        shadowRadius: 8, shadowOffsetY: 2 }}
                    style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }} /> : null}
                <Animated.View pointerEvents="none" style={[{
                    position: 'absolute', top: 0, right: 0, bottom: 0, left: 0, borderRadius: 13,
                }, fillStyle]} />
                {usesGlass ? (
                    <View
                        pointerEvents="none"
                        style={{
                            position: 'absolute',
                            top: 1,
                            left: 2,
                            right: 2,
                            height: 11,
                            borderTopLeftRadius: 11,
                            borderTopRightRadius: 11,
                            backgroundColor: 'rgba(255,255,255,0.28)',
                        }}
                    />
                ) : null}
                <Svg width={26} height={26} viewBox="0 0 26 26">
                    <AnimatedPath
                        animatedProps={markProps}
                        d="M6.9 12.1 L11.8 17.2 L19.1 7.8"
                        fill="none"
                        stroke={disabled ? theme.colors.disabledOnPrimary : theme.colors.onPrimary}
                        strokeWidth={2.34}
                        strokeLinecap="round"
                        strokeLinejoin="round"
                        strokeDasharray={30}
                    />
                </Svg>
            </Animated.View>
        </Pressable>
    );
});
Checkbox.displayName = 'HyperCheckbox';
