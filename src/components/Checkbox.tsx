import { checkboxColor, checkboxMarkHide, checkboxMarkShow } from '../motion';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import { useTheme } from '../theme';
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

    React.useEffect(() => {
        checked.value = reduced ? (checkedValue ? 1 : 0) : withTiming(checkedValue ? 1 : 0, checkboxColor);
    }, [checked, checkedValue, reduced]);

    const offFill = usesGlass
        ? (theme.dark ? 'rgba(255,255,255,0.14)' : 'rgba(255,255,255,0.46)')
        : theme.colors.secondary;
    const offBorder = usesGlass
        ? (theme.dark ? 'rgba(255,255,255,0.36)' : 'rgba(255,255,255,0.82)')
        : 'transparent';
    const onFill = usesGlass ? (theme.dark ? 'rgba(10,132,255,0.92)' : 'rgba(0,136,255,0.92)') : theme.colors.primary;
    const onBorder = usesGlass ? 'rgba(255,255,255,0.52)' : 'transparent';

    const containerStyle = useAnimatedStyle(() => ({
        backgroundColor: interpolateColor(
            checked.value,
            [0, 1],
            [disabled ? theme.colors.disabledSecondary : offFill, disabled ? theme.colors.disabledPrimary : onFill],
        ),
        borderColor: interpolateColor(checked.value, [0, 1], [offBorder, onBorder]),
        transform: [{
            scale: reduced
                ? 1
                : withSpring(pressed.value ? 0.84 : 1, GLASS_CHECKBOX_SPRING),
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
            onPressIn={() => (pressed.value = 1)}
            onPressOut={() => (pressed.value = 0)}
        >
            <Animated.View
                style={[
                    {
                        width: 26,
                        height: 26,
                        borderRadius: 13,
                        borderWidth: usesGlass ? 1 : 0,
                        overflow: 'hidden',
                    },
                    containerStyle,
                ]}
            >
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
