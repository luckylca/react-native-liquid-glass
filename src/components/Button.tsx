import { PressIndication, Text } from '../primitives';
import { GlassSurface } from '../GlassSurface';
import { useGlassPressMotion } from '../useGlassPressMotion';
import { useTheme } from '../theme';
import { useSurfaceEnvironment } from './SurfaceEnvironmentContext';
import { memo } from 'react';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import Animated, { useAnimatedStyle, useSharedValue } from 'react-native-reanimated';

const AnimatedPressable = Animated.createAnimatedComponent(Pressable);

/**
 * Design System Button.
 *
 * Visual reference:
 *   miuix-vue/src/components/button/Button.vue (Button.kt)
 *
 * minWidth 58, minHeight 40, padding 16x13, radius 16, font 17.
 * Default bg secondaryVariant / text onSecondaryVariant;
 * Primary bg primary / text onPrimary.
 * Disabled Default bg disabledSecondaryVariant / text disabledOnSecondaryVariant;
 * Disabled Primary bg disabledPrimaryButton / text disabledOnPrimaryButton.
 * Press = MiuixIndication alpha overlay (onBackground, 0.10, 120ms linear).
 * NO scale, NO shadow, NO gradient, NO blur.
 */

export type ButtonType = 'default' | 'primary';

export interface AppButtonProps {
    /** 'default' = miuix buttonColors(); 'primary' = buttonColorsPrimary(). */
    type?: ButtonType;
    onPress?: () => void;
    disabled?: boolean;
    style?: StyleProp<ViewStyle>;
    contentStyle?: StyleProp<ViewStyle>;
    children?: ReactNode;
}

export const Button = memo(function Button({ type = 'default', onPress, disabled, style, contentStyle, children }: AppButtonProps) {
    const theme = useTheme();
    const embeddedInGlassOverlay = useSurfaceEnvironment() === 'glassOverlay';
    const c = theme.components.button;
    // An overlay that already paints glass keeps its content flat, so a nested
    // button never stacks a second lens inside the sheet or dialog surface.
    const useGlassMaterial = !embeddedInGlassOverlay;
    const pressMotion = useGlassPressMotion();
    // The native optical driver owns the lens spring. This separate value only
    // feeds the React Native press veil and overlay fallback scale.
    const pressed = useSharedValue(0);
    // Glass buttons keep the native optical press; inside an overlay they have
    // no optics of their own, so the press shows as a small scale plus the veil.
    const pressScaleStyle = useAnimatedStyle(() => ({
        transform: [{ scale: useGlassMaterial ? 1 : 1 - pressed.value * 0.035 }],
    }), [useGlassMaterial, pressed]);

    const backgroundColor = disabled
        ? type === 'primary'
            ? theme.colors.disabledPrimaryButton
            : theme.colors.disabledSecondaryVariant
        : type === 'primary'
            ? theme.colors.primary
            : theme.colors.secondaryVariant;

    const materialTextColor = disabled
        ? type === 'primary'
            ? theme.colors.disabledOnPrimaryButton
            : theme.colors.disabledOnSecondaryVariant
        : type === 'primary'
            ? theme.colors.onPrimary
            : theme.colors.onSecondaryVariant;
    const textColor = useGlassMaterial
        ? disabled ? theme.colors.onGlassMuted : theme.colors.onGlass
        : materialTextColor;

    const isString = typeof children === 'string';
    const placeholderChildren = (
        <View style={{
            minWidth: c.minWidth,
            minHeight: c.minHeight,
            paddingHorizontal: c.paddingHorizontal,
            paddingVertical: c.paddingVertical,
            alignItems: 'center',
            justifyContent: 'center',
        }}>
            {isString ? <Text type="button" color="transparent">{children}</Text> : null}
        </View>
    );

    const button = (
        <AnimatedPressable
            accessibilityRole="button"
            accessibilityState={{ disabled: !!disabled }}
            disabled={disabled}
            onPress={onPress}
            onPressIn={(event) => {
                pressed.value = 1;
                pressMotion.onPressIn(event);
            }}
            onTouchMove={pressMotion.onTouchMove}
            onPressOut={(event) => {
                pressed.value = 0;
                pressMotion.onPressOut(event);
            }}
            style={[
                {
                    minWidth: c.minWidth,
                    minHeight: c.minHeight,
                    paddingHorizontal: c.paddingHorizontal,
                    paddingVertical: c.paddingVertical,
                    borderRadius: c.radius,
                    backgroundColor: useGlassMaterial ? 'transparent' : backgroundColor,
                    alignItems: 'center',
                    justifyContent: 'center',
                    overflow: 'hidden',
                },
                useGlassMaterial ? undefined : style,
                pressScaleStyle,
            ]}
        >
            {useGlassMaterial && type === 'primary' ? (
                <View
                    pointerEvents="none"
                    style={{ position: 'absolute', left: 0, right: 0, top: 0, bottom: 0, borderRadius: c.radius, backgroundColor: theme.colors.primary, opacity: 0.14 }}
                />
            ) : null}
            <PressIndication
                pressed={pressed}
                color={theme.colors.onBackground}
                radius={c.radius}
                // Non-glass buttons have no native optics, so the veil carries
                // the whole press feedback and needs to be visible; the pinned
                // dialog buttons brighten by roughly a fifth on press.
                intensity={useGlassMaterial ? 0.1 : 0.18}
            />
            <View style={[{ flexDirection: 'row', alignItems: 'center', justifyContent: 'center' }, contentStyle]}>
                {isString ? (
                    <Text type="button" color={textColor}>
                        {children}
                    </Text>
                ) : (
                    children
                )}
            </View>
        </AnimatedPressable>
    );

    if (useGlassMaterial) {
        return (
            <GlassSurface
                variant="control"
                positioning="inFlow"
                // A standalone page control reads the actual scene beneath it.
                // Its label is composited above the lens so the route recorder
                // cannot capture the button's own text and refract it twice.
                sampling="backdrop"
                samplingSource="routeScene"
                contentPlacement="aboveGlass"
                interactive={false}
                opticalProgress={pressMotion.progress}
                pointerEvent={pressMotion.pointerEvent}
                pointerEventValue={pressMotion.pointerEventValue}
                pointerEventSink={pressMotion.pointerEventSink}
                opticalPointX={pressMotion.pointX}
                opticalPointY={pressMotion.pointY}
                opticalVelocityX={pressMotion.velocityX}
                opticalVelocityY={pressMotion.velocityY}
                style={style}
                placeholderChildren={placeholderChildren}
            >
                {button}
            </GlassSurface>
        );
    }

    return button;
});
Button.displayName = 'HyperButton';
