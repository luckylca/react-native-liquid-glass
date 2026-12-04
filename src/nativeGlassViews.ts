import { requireNativeViewManager } from 'expo-modules-core';
import React from 'react';
import { Platform, processColor } from 'react-native';
import type { ColorValue, View, ViewProps } from 'react-native';
import { LiquidGlassProvider, LiquidGlassView } from 'liquid-glass-kit';
import type { GlassOpticsModel } from './types';

export interface GlassCaptureSourceProps extends ViewProps {
    providerId: string;
    underlayProviderId?: string;
    captureMode?: 'live' | 'static' | 'oneShot' | 'oneShotPassThrough' | 'livePassThrough' | 'frozen';
    /** Record this private pass-through scene without painting it on screen. */
    captureOnly?: boolean;
    snapshotBlurRadiusDp?: number;
    sourceRevision?: string;
    children?: React.ReactNode;
}

export interface NativeGlassSurfaceProps extends ViewProps {
    providerId: string;
    /** Keep the native renderer mounted while its page is hidden (Android Core). */
    renderingEnabled?: boolean;
    /** Portal paint order used by the Android shared multi-surface composite. */
    sharedPassOrder?: number;
    /** Portal z-index used by the Android shared multi-surface composite. */
    sharedPassZIndex?: number;
    /** Sample the provider's shared recording instead of a per-consumer crop. */
    sharedSource?: boolean;
    captureProbe?: boolean;
    opticsModel?: GlassOpticsModel;
    highlightStyle?: 'default' | 'ambient' | 'plain';
    interactionProfile?: 'button' | 'toggle' | 'slider' | 'tab';
    contentScaleX?: number;
    contentScaleY?: number;
    sampleOffsetX?: number;
    sampleOffsetY?: number;
    toggleFraction?: number;
    toggleTrackColorOff?: ColorValue;
    toggleTrackColorOn?: ColorValue;
    toggleTrackWidth?: number;
    toggleTrackHeight?: number;
    toggleSolidBackdropColor?: ColorValue;
    depthEffect?: boolean;
    brightness?: number;
    contrast?: number;
    highlightFalloff?: number;
    sdfContrast?: number;
    sdfBrightness?: number;
    sdfSaturation?: number;
    sdfOuterShadowAlpha?: number;
    sdfOuterShadowBlurRadius?: number;
    sdfOuterShadowOffsetY?: number;
    sdfInnerShadowAlpha?: number;
    sdfInnerShadowExtent?: number;
    cornerRadius?: number;
    blurRadius?: number;
    refractionHeight?: number;
    refractionAmount?: number;
    bodyRefractionAmount?: number;
    interactionProgress?: number;
    saturation?: number;
    tint?: ColorValue;
    surfaceColor?: ColorValue;
    highlightColor?: ColorValue;
    tintAlpha?: number;
    chromaticAberration?: number;
    noiseAlpha?: number;
    highlightAlpha?: number;
    specularStrength?: number;
    fresnelStrength?: number;
    innerShadowStrength?: number;
    shadowOpacity?: number;
    shadowRadius?: number;
    shadowOffsetY?: number;
    highlightWidth?: number;
    lightAngle?: number;
    interactive?: boolean;
    motionX?: number;
    motionY?: number;
    /** Pointer position in dp within the control for reference press optics. */
    interactionPointX?: number;
    interactionPointY?: number;
    /** Gesture velocity in local dp/s for the reference drag spring. */
    interactionVelocityX?: number;
    interactionVelocityY?: number;
    /**
     * Pointer event stream for the native motion driver: "phase,x,y,timeMillis".
     *
     * One string because the four values are only meaningful together; the bridge
     * delivers separate props independently and a phase arriving before its
     * coordinates would place the press at the previous point. The native driver
     * owns the spring, so this carries the gesture rather than a progress value.
     */
    pointerEvent?: string;
    /**
     * Knob value stream: "travel,trackLength,animate,velocity".
     *
     * The switch thumb, slider knob and tab lens are positioned by a value rather
     * than by a pointer, so they cannot use `pointerEvent`. This carries the value
     * and lets the native driver spring to it, which is what keeps the lens's
     * motion in the same integrator as the press and the shear.
     */
    valueEvent?: string;
    displacementOnlyDebug?: boolean;
    sdfDisplacementMapDebug?: boolean;
    continuous?: boolean;
    /** Rasterize the supplied native text into the reference-parity optical mask. Android core only. */
    shapeMaskText?: string;
    shapeMaskFontSize?: number;
    shapeMaskFontWeight?: number;
    /** Fade the reference backdrop vertically like an alpha-masked blur band. */
    progressiveBlurIntensity?: number;
    /** Mirror native interaction transforms onto non-glass foreground sibling content. */
    syncContentTransform?: boolean;
}

type NativeGlassManagerProps = Omit<NativeGlassSurfaceProps, 'tint' | 'surfaceColor' | 'highlightColor' | 'toggleTrackColorOff' | 'toggleTrackColorOn' | 'toggleSolidBackdropColor'> & {
    tint?: ReturnType<typeof processColor>;
    surfaceColor?: ReturnType<typeof processColor>;
    highlightColor?: ReturnType<typeof processColor>;
    toggleTrackColorOff?: ReturnType<typeof processColor>;
    toggleTrackColorOn?: ReturnType<typeof processColor>;
    toggleSolidBackdropColor?: ReturnType<typeof processColor>;
};

export const LegacyGlassSurfaceView = LiquidGlassView as React.ComponentType<NativeGlassSurfaceProps>;
export const LegacyGlassCaptureSource = LiquidGlassProvider as React.ComponentType<GlassCaptureSourceProps>;
export const CoreGlassCaptureSource: React.ComponentType<GlassCaptureSourceProps> | null = Platform.OS === 'android'
    ? requireNativeViewManager<GlassCaptureSourceProps>('NewHuLiquidGlassCore', 'GlassCaptureSource')
    : null;
const CoreGlassSurfaceManager: React.ComponentType<NativeGlassManagerProps & React.RefAttributes<View>> | null = Platform.OS === 'android'
    ? requireNativeViewManager<NativeGlassManagerProps & React.RefAttributes<View>>('NewHuLiquidGlassCore', 'GlassSurface')
    : null;
export const CoreGlassSurfaceView = CoreGlassSurfaceManager
    ? React.forwardRef<View, NativeGlassSurfaceProps>(function CoreGlassSurfaceView({ tint, highlightColor, ...props }, ref) {
    return React.createElement(CoreGlassSurfaceManager, {
        ref,
        ...props,
        tint: tint != null ? processColor(tint) ?? undefined : undefined,
        surfaceColor: props.surfaceColor != null ? processColor(props.surfaceColor) ?? undefined : undefined,
        highlightColor: highlightColor != null ? processColor(highlightColor) ?? undefined : undefined,
        toggleTrackColorOff: props.toggleTrackColorOff != null ? processColor(props.toggleTrackColorOff) ?? undefined : undefined,
        toggleTrackColorOn: props.toggleTrackColorOn != null ? processColor(props.toggleTrackColorOn) ?? undefined : undefined,
        toggleSolidBackdropColor: props.toggleSolidBackdropColor != null ? processColor(props.toggleSolidBackdropColor) ?? undefined : undefined,
    });
    })
    : null;
