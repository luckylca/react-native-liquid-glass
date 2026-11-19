import React, { memo } from 'react';
import type { ReactNode } from 'react';
import { Pressable } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { GlassSurface } from '../GlassSurface';
import { useGlassPressMotion } from '../useGlassPressMotion';
import type { GlassMaterialTokens } from '../types';
import { Text } from '../primitives';

export type GlassButtonAppearance = 'transparent' | 'surface' | 'tinted';
export type GlassButtonSize = 'small' | 'medium' | 'large';
export type GlassButtonShape = 'capsule' | 'rounded' | 'circle';

export interface GlassButtonProps {
    appearance?: GlassButtonAppearance;
    tintColor?: string;
    samplingSource?: 'routeScene' | 'themeBackdrop';
    displacementOnlyDebug?: boolean;
    size?: GlassButtonSize;
    shape?: GlassButtonShape;
    disabled?: boolean;
    onPress?: () => void;
    style?: StyleProp<ViewStyle>;
    children?: ReactNode;
}

const BUTTON_HEIGHT: Record<GlassButtonSize, number> = { small: 32, medium: 42, large: 48 };
const BUTTON_FONT: Record<GlassButtonSize, 'body2' | 'body1' | 'headline1'> = {
    small: 'body2',
    medium: 'body1',
    large: 'body1',
};
const BUTTON_FONT_SIZE: Record<GlassButtonSize, number | undefined> = { small: undefined, medium: undefined, large: 15 };

export const GlassButton = memo(function GlassButton({
    appearance = 'transparent',
    tintColor = '#0088FF',
    samplingSource = 'routeScene',
    displacementOnlyDebug = false,
    size = 'medium',
    shape = 'capsule',
    disabled = false,
    onPress,
    style,
    children,
}: GlassButtonProps) {
    const height = BUTTON_HEIGHT[size];
    const radius = shape === 'circle' ? height / 2 : shape === 'rounded' ? Math.min(16, height * 0.32) : height / 2;
    const pressMotion = useGlassPressMotion(height / 2, height / 2);
    const fill = appearance === 'surface' ? 'rgba(255,255,255,0.3)' : 'rgba(0,0,0,0)';
    const materialOverrides: Partial<GlassMaterialTokens> = {
        opticsModel: 'referenceParity',
        referenceHighlightStyle: 'default',
        referenceInteractionProfile: 'button',
        radius,
        surfaceColor: { light: fill, dark: fill },
        opacity: 1,
        blurRadius: 2,
        refractionHeight: 12,
        refractionAmount: -24,
        saturation: 1.5,
        // Pinned catalog values (build-buttons.ts / helpers-elements.ts):
        // dispersion is a switch, Highlight.Default alpha is 0.5, buttons carry
        // no inner shadow, and the default outer shadow is radius 24 / y 4.
        chromaticAberration: 0,
        highlightAlpha: 0.5,
        highlightWidth: 0.5,
        innerShadowStrength: 0,
        shadowOpacity: 0.1,
        shadowRadius: 24,
        shadowOffsetY: 4,
        tintAlpha: appearance === 'tinted' ? 1 : 0,
    };
    const labelColor = appearance === 'tinted' ? '#FFFFFF' : '#000000';
    const label = typeof children === 'string' ? children : null;
    const portalContent = label ? <Text type={BUTTON_FONT[size]} size={BUTTON_FONT_SIZE[size]} color={labelColor}>{label}</Text> : children;

    return (
        <GlassSurface
            variant="control"
            positioning="inFlow"
            sampling="backdrop"
            samplingSource={samplingSource}
            tintColor={appearance === 'tinted' ? tintColor : undefined}
            portalContent={portalContent}
            displacementOnlyDebug={displacementOnlyDebug}
            inlineBackdrop={false}
            interactive
            opticalProgress={pressMotion.progress}
            pointerEvent={pressMotion.pointerEvent}
            pointerEventValue={pressMotion.pointerEventValue}
            opticalPointX={pressMotion.pointX}
            opticalPointY={pressMotion.pointY}
            opticalVelocityX={pressMotion.velocityX}
            opticalVelocityY={pressMotion.velocityY}
            materialOverrides={materialOverrides}
            style={[{ alignSelf: 'center', height, minHeight: height, borderRadius: radius }, style]}
        >
            <Pressable
                accessibilityRole="button"
                accessibilityLabel={label ?? undefined}
                accessibilityState={{ disabled }}
                disabled={disabled}
                onPress={onPress}
                onPressIn={pressMotion.onPressIn}
                onTouchMove={pressMotion.onTouchMove}
                onPressOut={pressMotion.onPressOut}
                style={{ minHeight: height, minWidth: label ? undefined : height, paddingHorizontal: size === 'large' ? 16 : 18, alignItems: 'center', justifyContent: 'center', opacity: disabled ? 0.5 : 1 }}
            >
                {/* The label is painted once by the portal content layer. This
                    box only reserves the text metrics; hiding it from
                    accessibility prevents a duplicate announcement. */}
                {label ? (
                    <Text
                        type={BUTTON_FONT[size]}
                        size={BUTTON_FONT_SIZE[size]}
                        color="transparent"
                        style={{ opacity: 0 }}
                        accessible={false}
                        importantForAccessibility="no-hide-descendants"
                    >
                        {label}
                    </Text>
                ) : children}
            </Pressable>
        </GlassSurface>
    );
});

GlassButton.displayName = 'GlassButton';
