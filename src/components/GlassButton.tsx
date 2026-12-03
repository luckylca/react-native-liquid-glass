import React, { memo } from 'react';
import type { ReactNode } from 'react';
import { StyleSheet, View } from 'react-native';
import type { AccessibilityState, StyleProp, ViewStyle } from 'react-native';
import { GestureDetector } from 'react-native-gesture-handler';
import { GlassSurface, useGlassInsideScroll } from '../GlassSurface';
import { useGlassButtonGesture, useGlassPressMotion } from '../useGlassPressMotion';
import { useTheme } from '../theme';
import type { GlassMaterialTokens } from '../types';
import { Text } from '../primitives';

export type GlassButtonAppearance = 'transparent' | 'surface' | 'tinted';
export type GlassButtonSize = 'small' | 'medium' | 'large';
export type GlassButtonShape = 'capsule' | 'rounded' | 'circle';

export interface GlassButtonProps {
    appearance?: GlassButtonAppearance;
    tintColor?: string;
    /** Override the surface fill for catalogs that pin a reference color across themes. */
    surfaceColor?: string;
    samplingSource?: 'routeScene' | 'themeBackdrop';
    displacementOnlyDebug?: boolean;
    size?: GlassButtonSize;
    /** Override the standard height while keeping the selected shape's glass geometry in sync. */
    height?: number;
    /** Fix the content and touch target width, useful when matching a reference control. */
    width?: number;
    shape?: GlassButtonShape;
    /** Horizontal inset applied to the label or icon hit target. */
    contentPaddingHorizontal?: number;
    /** Fixed label size for catalog controls that use a custom typography scale. */
    labelFontSize?: number;
    /** Small platform font-metric correction for tightly measured reference labels. */
    labelLetterSpacing?: number;
    /** Horizontal glyph scale for matching canvases with narrower system fonts. */
    labelScaleX?: number;
    /** Turn off the edge highlight for utility chrome, matching the reference back/theme buttons. */
    highlight?: boolean;
    disabled?: boolean;
    accessibilityLabel?: string;
    accessibilityState?: AccessibilityState;
    onPress?: () => void;
    style?: StyleProp<ViewStyle>;
    contentStyle?: StyleProp<ViewStyle>;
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
    surfaceColor,
    // A button should refract the stable page backdrop, which keeps the visible
    // lens and its content in the same native scroll/transform tree. Callers
    // that want the live route captured behind the control can opt into
    // `routeScene`; that mode uses the provider portal by design.
    samplingSource = 'themeBackdrop',
    displacementOnlyDebug = false,
    size = 'medium',
    height: heightOverride,
    width: widthOverride,
    shape = 'capsule',
    contentPaddingHorizontal,
    labelFontSize,
    labelLetterSpacing,
    labelScaleX,
    highlight = true,
    disabled = false,
    accessibilityLabel,
    accessibilityState,
    onPress,
    style,
    contentStyle,
    children,
}: GlassButtonProps) {
    const theme = useTheme();
    const height = heightOverride ?? BUTTON_HEIGHT[size];
    const width = shape === 'circle' ? height : widthOverride;
    const radius = shape === 'circle' ? height / 2 : shape === 'rounded' ? Math.min(16, height * 0.32) : height / 2;
    // Ignore zero-distance and sub-pixel MOVE callbacks. Android may emit them
    // repeatedly while a finger is held still; forwarding each one invalidates
    // every route backdrop consumer even though the optical pointer did not move.
    const pressMotion = useGlassPressMotion(height / 2, height / 2, 0.5);
    const fill = surfaceColor ?? (appearance === 'surface'
        // The reference button catalog pins the surface swatch to white @ 0.3
        // in both themes. Only the page background changes with dark mode.
        ? 'rgba(255,255,255,0.3)'
        : 'rgba(0,0,0,0)');
    const materialOverrides: Partial<GlassMaterialTokens> = {
        opticsModel: 'referenceParity',
        referenceHighlightStyle: highlight ? 'default' : 'plain',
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
        highlightAlpha: highlight ? 0.5 : 0,
        highlightWidth: highlight ? 0.5 : 0,
        innerShadowStrength: 0,
        shadowOpacity: 0.1,
        shadowRadius: 24,
        shadowOffsetY: 4,
        tintAlpha: appearance === 'tinted' ? 1 : 0,
    };
    const labelColor = appearance === 'tinted' ? '#FFFFFF' : '#000000';
    const label = typeof children === 'string' ? children : null;
    const insideScroll = useGlassInsideScroll();
    const { gesture: pressGesture, onLayout: handleButtonLayout } = useGlassButtonGesture({
        disabled,
        insideScroll,
        defaultWidth: width ?? height,
        defaultHeight: height,
        pressMotion,
        onPress,
    });

    const buttonContent = label ? (
        <Text
            type={BUTTON_FONT[size]}
            size={labelFontSize ?? BUTTON_FONT_SIZE[size]}
            color={labelColor}
            numberOfLines={1}
            style={[
                labelLetterSpacing == null ? undefined : { letterSpacing: labelLetterSpacing },
                labelScaleX == null ? undefined : { transform: [{ scaleX: labelScaleX }] },
            ]}
        >
            {label}
        </Text>
    ) : children;
    const buttonContentStyle = {
        width,
        minHeight: height,
        minWidth: width ?? (!label ? height : undefined),
        paddingHorizontal: shape === 'circle' ? 0 : contentPaddingHorizontal ?? (size === 'large' ? 16 : 18),
        alignItems: 'center' as const,
        justifyContent: 'center' as const,
        opacity: disabled ? 0.5 : 1,
    };
    const portalInteractionContent = (
        <GestureDetector gesture={pressGesture}>
            <View
                onLayout={handleButtonLayout}
                accessible
                accessibilityRole="button"
                accessibilityLabel={accessibilityLabel ?? label ?? undefined}
                accessibilityState={{ ...accessibilityState, disabled }}
                style={StyleSheet.absoluteFillObject}
            />
        </GestureDetector>
    );
    const inlineInteractionBody = (
        <GestureDetector gesture={pressGesture}>
            <View
                onLayout={handleButtonLayout}
                accessible
                accessibilityRole="button"
                accessibilityLabel={accessibilityLabel ?? label ?? undefined}
                accessibilityState={{ ...accessibilityState, disabled }}
                style={[buttonContentStyle, contentStyle]}
            >
                {buttonContent}
            </View>
        </GestureDetector>
    );
    const portalVisualBody = (
        <View
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            pointerEvents="none"
            style={[buttonContentStyle, contentStyle]}
        >
            {buttonContent}
        </View>
    );

    const isInlineBackdrop = samplingSource === 'themeBackdrop';
    return (
        <GlassSurface
            variant="control"
            positioning="inFlow"
            sampling="backdrop"
            samplingSource={samplingSource}
            tintColor={appearance === 'tinted' ? tintColor : undefined}
            // Draw the label above the lens and keep its layout-only source copy
            // transparent. Otherwise routeScene captures the label underneath the
            // glass and the lens refracts its own text/icon a second time.
            contentPlacement="aboveGlass"
            portalInteractionContent={portalInteractionContent}
            displacementOnlyDebug={displacementOnlyDebug}
            inlineBackdrop={isInlineBackdrop}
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
            materialOverrides={materialOverrides}
            style={[{ alignSelf: 'center', width, height, minHeight: height, borderRadius: radius }, style]}
        >
            {isInlineBackdrop ? inlineInteractionBody : portalVisualBody}
        </GlassSurface>
    );
});

GlassButton.displayName = 'GlassButton';
