import { PressIndication, Text } from '../primitives';
import { GlassSurface, useGlassInsideScroll } from '../GlassSurface';
import { useGlassButtonGesture, useGlassPressMotion } from '../useGlassPressMotion';
import { useTheme } from '../theme';
import { useIsInsideDialog, useSurfaceEnvironment } from './SurfaceEnvironmentContext';
import { DialogAction } from './DialogAction';
import { memo } from 'react';
import type { ReactNode } from 'react';
import { View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { GestureDetector } from 'react-native-gesture-handler';
import Animated, { useAnimatedStyle, useSharedValue, withSpring } from 'react-native-reanimated';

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

export const Button = memo(function Button(props: AppButtonProps) {
    const inDialog = useIsInsideDialog();
    return inDialog ? <DialogAction {...props} /> : <DefaultButton {...props} />;
});

const DefaultButton = memo(function DefaultButton({ type = 'default', onPress, disabled, style, contentStyle, children }: AppButtonProps) {
    const theme = useTheme();
    const embeddedInGlassOverlay = useSurfaceEnvironment() === 'glassOverlay';
    const c = theme.components.button;
    const insideScroll = useGlassInsideScroll();
    // An overlay that already paints glass keeps its content flat, so a nested
    // button never stacks a second lens inside the sheet or dialog surface.
    const useGlassMaterial = !embeddedInGlassOverlay;
    const pressMotion = useGlassPressMotion();
    const pressed = useSharedValue(0);
    const { gesture, onLayout: handleLayout } = useGlassButtonGesture({
        disabled,
        insideScroll,
        defaultWidth: c.minWidth,
        defaultHeight: c.minHeight,
        pressMotion,
        onPress,
        pressed,
    });

    const overlayGlassPill = embeddedInGlassOverlay && theme.glass.enabled;
    const overlayHeight = Math.max(c.minHeight, 46);
    const overlayRadius = theme.radius.full;
    const pressScaleStyle = useAnimatedStyle(() => ({
        transform: [{
            scale: useGlassMaterial
                ? 1
                : withSpring(pressed.value ? (overlayGlassPill ? 0.95 : 0.96) : 1, { damping: 24, stiffness: 500, mass: 0.7 }),
        }],
    }), [overlayGlassPill, useGlassMaterial, pressed]);

    const backgroundColor = disabled
        ? type === 'primary'
            ? theme.colors.disabledPrimaryButton
            : theme.colors.disabledSecondaryVariant
        : overlayGlassPill
            ? type === 'primary'
                ? (theme.dark ? '#0A84FF' : '#0088FF')
                : (theme.dark ? 'rgba(255,255,255,0.16)' : 'rgba(255,255,255,0.44)')
            : type === 'primary'
                ? theme.colors.primary
                : theme.colors.secondaryVariant;

    const materialTextColor = disabled
        ? type === 'primary'
            ? theme.colors.disabledOnPrimaryButton
            : theme.colors.disabledOnSecondaryVariant
        : type === 'primary'
            ? '#FFFFFF'
            : overlayGlassPill
                ? theme.colors.onGlass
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
        <GestureDetector gesture={gesture}>
            <Animated.View
                onLayout={handleLayout}
                accessible
                accessibilityRole="button"
                accessibilityState={{ disabled: !!disabled }}
                style={[
                    {
                        minWidth: c.minWidth,
                        minHeight: overlayGlassPill ? overlayHeight : c.minHeight,
                        paddingHorizontal: overlayGlassPill ? 20 : c.paddingHorizontal,
                        paddingVertical: overlayGlassPill ? 12 : c.paddingVertical,
                        borderRadius: overlayGlassPill ? overlayRadius : c.radius,
                        borderWidth: overlayGlassPill ? 0.75 : 0,
                        borderColor: overlayGlassPill
                            ? (type === 'primary'
                                ? 'rgba(255,255,255,0.34)'
                                : (theme.dark ? 'rgba(255,255,255,0.22)' : 'rgba(255,255,255,0.75)'))
                            : 'transparent',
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
                {overlayGlassPill && !disabled ? (
                    <View
                        pointerEvents="none"
                        style={{
                            position: 'absolute',
                            top: 0,
                            left: 0,
                            right: 0,
                            height: '50%',
                            backgroundColor: 'rgba(255,255,255,0.16)',
                        }}
                    />
                ) : null}
                <PressIndication
                    pressed={pressed}
                    color={overlayGlassPill ? '#FFFFFF' : theme.colors.onBackground}
                    radius={overlayGlassPill ? overlayRadius : c.radius}
                    intensity={useGlassMaterial ? 0.1 : overlayGlassPill ? 0.22 : 0.18}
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
            </Animated.View>
        </GestureDetector>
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
                syncContentTransform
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
