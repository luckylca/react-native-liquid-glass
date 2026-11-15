export type GlassVariant = 'surface' | 'card' | 'bar' | 'tabBar' | 'tabBarShell' | 'tabSelectionIdle' | 'tabSelectionInteractive' | 'tabSelectionLens' | 'tabPreview' | 'search' | 'menu' | 'notification' | 'floating' | 'sheet' | 'dialog' | 'control' | 'preferencePanel' | 'lens';
export type GlassQuality = 'high' | 'balanced' | 'fallback';
export type GlassOpticsModel = 'heightField' | 'sdfScaleLens' | 'referenceParity';
export type GlassReferenceHighlightStyle = 'default' | 'ambient' | 'plain';
export type GlassReferenceInteractionProfile = 'button' | 'toggle' | 'slider' | 'tab';
export interface SdfScaleLensMaterial {
    contrast: number;
    brightness: number;
    saturation: number;
    outerShadowAlpha: number;
    outerShadowBlurRadius: number;
    outerShadowOffsetY: number;
    innerShadowAlpha: number;
    innerShadowExtent: number;
}
export interface GlassMaterialTokens {
    /** Renderer selected by the optional Android Core engine. */
    opticsModel?: GlassOpticsModel;
    referenceHighlightStyle?: GlassReferenceHighlightStyle;
    referenceInteractionProfile?: GlassReferenceInteractionProfile;
    /** Backdrop coordinate scale for reference effects such as a magnifier. */
    referenceContentScaleX?: number;
    referenceContentScaleY?: number;
    /** Sample-centre offset in dp, independent of glass-view placement. */
    referenceSampleOffsetX?: number;
    referenceSampleOffsetY?: number;
    /** CombinedBackdrop track colors used by the native toggle reference path. */
    referenceToggleTrackColorOff?: string;
    referenceToggleTrackColorOn?: string;
    referenceToggleTrackWidth?: number;
    referenceToggleTrackHeight?: number;
    /** Optional solid CanvasBackdrop behind a toggle, such as a control card. */
    referenceToggleSolidBackdropColor?: string;
    /** Adds the radial depth normal to the analytic lens gradient. */
    referenceDepthEffect?: boolean;
    surfaceColor?: {
        light: string;
        dark: string;
    };
    /** Exact color-control inputs used by the reference fragment shader. */
    brightness?: number;
    contrast?: number;
    /** Reference highlight parameters. Angle is expressed in degrees. */
    highlightAngle?: number;
    highlightFalloff?: number;
    highlightColor?: {
        light: string;
        dark: string;
    };
    sdfScaleLens?: SdfScaleLensMaterial;
    radius: number;
    /** Multiplies the local procedural material alpha; higher values make a lens denser than its shell. */
    opacity?: number;
    /** Optional role-specific accent hue for local glass, such as a selected lens. */
    accentTint?: {
        light: string;
        dark: string;
    };
    blurRadius: number;
    refractionHeight: number;
    refractionAmount: number;
    /** Broad full-body SDF coordinate remapping in dp. */
    refractionBodyAmount?: number;
    saturation: number;
    chromaticAberration: number;
    highlightAlpha: number;
    highlightWidth: number;
    /** Multiplier for tint alpha on native backdrop materials. */
    tintAlpha?: number;
    /** Gain for the shader-computed specular and Fresnel responses. */
    specularStrength?: number;
    fresnelStrength?: number;
    /** Gain for the dark compression band immediately inside the rim. */
    innerShadowStrength?: number;
    shadowOpacity?: number;
    shadowRadius?: number;
    shadowOffsetY?: number;
    elevation?: number;
}
/** Runtime material configuration, supplied by the app's selected theme. */
export interface GlassTokens {
    enabled: boolean;
    quality: GlassQuality;
    wallpaperScrim: {
        light: string;
        dark: string;
    };
    tint: {
        light: string;
        dark: string;
    };
    fallbackTint: {
        light: string;
        dark: string;
    };
    fallbackBorder: {
        light: string;
        dark: string;
    };
    procedural: {
        baseTint: {
            light: string;
            dark: string;
        };
        accentTint: {
            light: string;
            dark: string;
        };
        highlightTint: {
            light: string;
            dark: string;
        };
        innerShade: {
            light: string;
            dark: string;
        };
        outerShadow: {
            light: string;
            dark: string;
        };
        noiseStrength: number;
    };
    materials: Record<GlassVariant, GlassMaterialTokens>;
    interaction: {
        enabled: boolean;
    };
}
