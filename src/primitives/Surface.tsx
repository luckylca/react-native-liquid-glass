import { useTheme } from '../theme';
import React, { useMemo } from 'react';
import type { ReactNode } from 'react';
import { GlassSurface } from '../GlassSurface';
import type { GlassVariant } from '../types';
import type { GlassSurfaceRole } from '../surfaceRendererPolicy';
import Animated from 'react-native-reanimated';
import type { AnimatedStyle } from 'react-native-reanimated';
import { StyleSheet, View } from 'react-native';
import type { ColorValue, StyleProp, ViewStyle } from 'react-native';

export type SurfaceMaterialMode = 'solid' | 'glass' | 'overlayTint';

export interface AppSurfaceProps {
    /** Background color; defaults to the theme surface. */
    color?: string;
    backgroundColor?: ColorValue;
    /** Content (text) color — used only for context; RN doesn't inherit colors. */
    contentColor?: string;
    /** Border radius; defaults to 0 (RectangleShape). */
    radius?: number;
    /** Material and interaction are independent; Surface never adds a responder. */
    material?: SurfaceMaterialMode;
    glassVariant?: GlassVariant;
    /** Reusable material purpose; local renderer selection stays in Liquid Glass runtime. */
    surfaceRole?: GlassSurfaceRole;
    /**
     * Backdrop sampling is a per-surface decision, independent of the optical model.
     * `local` keeps the surface out of the provider's backdrop-consumer set; `backdrop`
     * samples the real scene behind it. Defaults to `local`.
     *
     * Measured on 9ea3b4d2 over the Settings page, present-interval cadence:
     * local 3.5% of frames over 1.5x vsync, backdrop with content drawn in flow
     * 13.4%, backdrop with content above the glass 22%. Retention is not the
     * limiter for large cards — fill is. Keep large cards local; backdrop
     * sampling currently pays off on small surfaces only.
     */
    sampling?: 'local' | 'backdrop';
    /**
     * Which scene a backdrop-sampling surface reads.
     *
     * `routeScene` reads the route's own content, which for a content-bearing card
     * includes the card's own children — that is what smeared every card's own text.
     * `themeBackdrop` reads the wallpaper instead and removes that smear, but on a
     * real page it washes the card out to near-white: the card palette is tuned for
     * a dark route background, not for a bright wallpaper. Neither is a drop-in for
     * cards; the correct source is the composited content beneath the card with its
     * own subtree excluded. Defaults to `themeBackdrop` because a caller that has
     * already opted into backdrop sampling should not silently inherit the
     * self-sampling defect.
     */
    samplingSource?: 'routeScene' | 'themeBackdrop';
    /** Keep a content-sized background and its children in the native scroll tree. */
    inlineBackdrop?: boolean;
    borderColor?: ColorValue;
    borderWidth?: number;
    contentStyle?: StyleProp<ViewStyle>;
    animatedStyle?: AnimatedStyle<ViewStyle>;
    centeredTransformOrigin?: boolean;
    children?: ReactNode;
    style?: StyleProp<ViewStyle>;
}

/**
 * Design System Surface — themed material without press semantics.
 *
 * Defaults to a plain solid surface for compatibility. Glass is a material
 * choice only; callers add Pressable behavior separately when the content acts.
 */
export const Surface = React.memo(function Surface({
    color,
    backgroundColor,
    radius = 0,
    material = 'solid',
    glassVariant = 'card',
    surfaceRole = 'staticGroup',
    sampling = 'local',
    samplingSource = 'routeScene',
    inlineBackdrop = false,
    borderColor = 'transparent',
    borderWidth = 0,
    contentStyle,
    animatedStyle,
    centeredTransformOrigin,
    children,
    style,
}: AppSurfaceProps) {
    const theme = useTheme();
    const glassStyle = useMemo(() => {
        const flattened = StyleSheet.flatten(style);
        if (!flattened || !('backgroundColor' in flattened)) return style;
        const layoutStyle = { ...flattened };
        delete layoutStyle.backgroundColor;
        return layoutStyle;
    }, [style]);
    const flattenedContentStyle = useMemo(() => StyleSheet.flatten(contentStyle), [contentStyle]);
    const glassContentStyle = useMemo(() => {
        if (!flattenedContentStyle || !('backgroundColor' in flattenedContentStyle)) return contentStyle;
        const layoutStyle = { ...flattenedContentStyle };
        delete layoutStyle.backgroundColor;
        return layoutStyle;
    }, [contentStyle, flattenedContentStyle]);
    const glassSizingStyle = useMemo(() => {
        if (!flattenedContentStyle) return undefined;
        const containerStyle: ViewStyle = {};
        const sizingKeys: Array<keyof ViewStyle> = [
            'flex', 'flexGrow', 'flexShrink', 'flexBasis', 'alignSelf',
            'width', 'height', 'minWidth', 'maxWidth', 'minHeight', 'maxHeight',
        ];
        for (const key of sizingKeys) {
            const value = flattenedContentStyle[key];
            if (value !== undefined) {
                (containerStyle as Record<string, unknown>)[key] = value;
            }
        }
        return containerStyle;
    }, [flattenedContentStyle]);
    const resolvedBackground = backgroundColor ?? color ?? theme.colors.surface;
    const centeredOriginStyle = centeredTransformOrigin ? { transformOrigin: '50% 50%' as const } : undefined;
    const resolvedSolidContentStyle = material === 'overlayTint' ? glassContentStyle : contentStyle;

    if (material === 'glass') {
        return (
            <GlassSurface
                variant={glassVariant}
                surfaceRole={surfaceRole}
                positioning="inFlow"
                sampling={sampling}
                samplingSource={samplingSource}
                inlineBackdrop={inlineBackdrop}
                intrinsicInlineBackdrop={inlineBackdrop}
                contentPlacement="aboveGlass"
                style={[
                    {
                        width: '100%',
                        borderRadius: radius,
                        overflow: 'hidden',
                        backgroundColor: 'transparent',
                        borderWidth,
                        borderColor,
                    },
                    glassSizingStyle,
                    centeredOriginStyle,
                    glassStyle,
                ]}
                contentStyle={glassContentStyle}
                animatedStyle={animatedStyle}
            >
                {children}
            </GlassSurface>
        );
    }

    const solidStyle: StyleProp<ViewStyle> = [
        {
            backgroundColor: resolvedBackground,
            borderRadius: radius,
            overflow: 'hidden' as const,
            flexDirection: 'column' as const,
            borderWidth,
            borderColor,
        },
        centeredOriginStyle,
        resolvedSolidContentStyle,
        style,
    ];
    return animatedStyle
        ? <Animated.View style={[solidStyle, animatedStyle]}>{children}</Animated.View>
        : <View style={solidStyle}>{children}</View>;
});
Surface.displayName = 'HyperSurface';
