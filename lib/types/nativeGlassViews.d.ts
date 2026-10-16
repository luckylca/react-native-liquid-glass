import React from 'react';
import type { ColorValue, View, ViewProps } from 'react-native';
import type { GlassOpticsModel } from './types';
export interface GlassCaptureSourceProps extends ViewProps {
    providerId: string;
    underlayProviderId?: string;
    captureMode?: 'live' | 'static' | 'oneShot' | 'oneShotPassThrough' | 'frozen';
    snapshotBlurRadiusDp?: number;
    sourceRevision?: string;
    children?: React.ReactNode;
}
export interface NativeGlassSurfaceProps extends ViewProps {
    providerId: string;
    opticsModel?: GlassOpticsModel;
    highlightStyle?: 'default' | 'ambient' | 'plain';
    interactionProfile?: 'button' | 'toggle' | 'slider' | 'tab';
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
    displacementOnlyDebug?: boolean;
    sdfDisplacementMapDebug?: boolean;
    continuous?: boolean;
}
export declare const LegacyGlassSurfaceView: React.ComponentType<NativeGlassSurfaceProps>;
export declare const LegacyGlassCaptureSource: React.ComponentType<GlassCaptureSourceProps>;
export declare const CoreGlassCaptureSource: React.ComponentType<GlassCaptureSourceProps> | null;
export declare const CoreGlassSurfaceView: React.ForwardRefExoticComponent<NativeGlassSurfaceProps & React.RefAttributes<View>> | null;
