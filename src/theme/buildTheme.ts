import { componentTokens, darkColors, lightColors, opacity, spacing, typography } from './tokens';
import { liquidGlassForegroundColors } from './glassColors';
import { liquidGlassPresentation } from './presentation';
import { liquidGlassWallpaperTokens } from './wallpaper';
import type { GlassTokens } from '../types';
import type { LiquidGlassTheme, ThemeFonts, ThemeRadius } from './types';

/**
 * Pure theme builder.
 *
 * Split from `liquidGlass.ts` so the palette, geometry and optical materials
 * can be asserted without importing React Native. The platform font stack is
 * supplied by the caller.
 */

const radius: ThemeRadius = {
    component: 20,
    tab: 16,
    tabContour: 12,
    bottomSheet: 32,
    dialog: 48,
    full: 9999,
};

const glass: GlassTokens = {
    enabled: true,
    quality: 'balanced',
    wallpaperScrim: { light: 'rgba(235,242,251,0.28)', dark: 'rgba(16,23,34,0.32)' },
    tint: { light: 'rgba(238,246,255,0.12)', dark: 'rgba(26,37,53,0.18)' },
    fallbackTint: { light: 'rgba(237,244,252,0.94)', dark: 'rgba(31,42,58,0.96)' },
    fallbackBorder: { light: 'rgba(255,255,255,0.78)', dark: 'rgba(216,230,248,0.2)' },
    procedural: {
        baseTint: { light: 'rgba(247,251,255,0.28)', dark: 'rgba(24,38,58,0.34)' },
        accentTint: { light: 'rgba(175,205,252,0.24)', dark: 'rgba(103,158,235,0.2)' },
        highlightTint: { light: 'rgba(255,255,255,0.94)', dark: 'rgba(207,228,255,0.62)' },
        innerShade: { light: 'rgba(33,62,101,0.19)', dark: 'rgba(0,4,12,0.68)' },
        outerShadow: { light: 'rgba(49,71,102,0.2)', dark: 'rgba(0,2,9,0.54)' },
        noiseStrength: 0.014,
    },
    materials: {
        // Reference-Parity profiles map each semantic role to the closest upstream component.
        // Their signed refraction values use the WebGL shader's screenCoord + amount * outwardNormal convention.
        surface: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', radius: 20, opacity: 0.86, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        card: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', radius: 20, opacity: 1, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 1, highlightAlpha: 0.5, highlightWidth: 0.5, highlightAngle: 45, highlightFalloff: 1, tintAlpha: 0, surfaceColor: { light: 'rgba(0,0,0,0)', dark: 'rgba(0,0,0,0)' }, innerShadowStrength: 0, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        preferencePanel: { opticsModel: 'referenceParity', referenceHighlightStyle: 'plain', surfaceColor: { light: 'rgba(250,252,255,0.34)', dark: 'rgba(18,18,18,0.4)' }, radius: 22, opacity: 1, accentTint: { light: 'rgba(156,193,249,0.22)', dark: 'rgba(78,130,205,0.22)' }, blurRadius: 16, refractionHeight: 24, refractionAmount: -48, refractionBodyAmount: 1.2, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.42, highlightWidth: 0.5, tintAlpha: 0.85, specularStrength: 0.82, fresnelStrength: 0.78, innerShadowStrength: 0.14, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        bar: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', surfaceColor: { light: 'rgba(255,255,255,0.3)', dark: 'rgba(18,18,18,0.4)' }, radius: 0, opacity: 0.78, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        search: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', referenceInteractionProfile: 'button', surfaceColor: { light: 'rgba(255,255,255,0.3)', dark: 'rgba(255,255,255,0.3)' }, radius: 9999, opacity: 1, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, innerShadowStrength: 0, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        menu: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', surfaceColor: { light: 'rgba(250,250,250,0.4)', dark: 'rgba(18,18,18,0.4)' }, radius: 20, opacity: 1, blurRadius: 8, refractionHeight: 24, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4, elevation: 8 },
        notification: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', radius: 20, opacity: 0.84, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.18, shadowRadius: 12, shadowOffsetY: 4, elevation: 6 },
        tabBar: { opticsModel: 'referenceParity', referenceDepthEffect: true, referenceHighlightStyle: 'default', surfaceColor: { light: 'rgba(250,250,250,0.4)', dark: 'rgba(18,18,18,0.4)' }, radius: 34, opacity: 0.62, blurRadius: 8, refractionHeight: 24, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4, elevation: 8 },
        tabBarShell: { opticsModel: 'referenceParity', referenceDepthEffect: true, referenceHighlightStyle: 'default', surfaceColor: { light: 'rgba(250,250,250,0.4)', dark: 'rgba(18,18,18,0.4)' }, radius: 33, opacity: 0.52, blurRadius: 8, refractionHeight: 24, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4, elevation: 6 },
        tabSelectionIdle: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', referenceInteractionProfile: 'tab', radius: 24, opacity: 0.68, accentTint: { light: 'rgba(171,208,255,0.13)', dark: 'rgba(125,176,244,0.16)' }, blurRadius: 0, refractionHeight: 10, refractionAmount: -14, saturation: 1, chromaticAberration: 1, highlightAlpha: 0.5, highlightWidth: 0.5 },
        tabSelectionInteractive: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', referenceInteractionProfile: 'tab', radius: 27, opacity: 0.92, accentTint: { light: 'rgba(171,208,255,0.22)', dark: 'rgba(125,176,244,0.24)' }, blurRadius: 0, refractionHeight: 10, refractionAmount: -14, saturation: 1, chromaticAberration: 1, highlightAlpha: 1, highlightWidth: 0.5 },
        tabSelectionLens: {
            opticsModel: 'referenceParity',
            referenceHighlightStyle: 'default',
            referenceInteractionProfile: 'tab',
            // Reference BottomTabs dimColor = black in light, white in dark.
            // It is composited as an idle post-pass, not a body tint.
            surfaceColor: { light: 'rgba(0,0,0,0.1)', dark: 'rgba(255,255,255,0.1)' },
            radius: 24,
            opacity: 1,
            blurRadius: 0,
            // Native shader values are dp and become physical px at device
            // density. Keep idle offsets to low single-digit dp; the former
            // double-digit dp rim offset over-compressed text at phone density.
            refractionHeight: 10,
            refractionAmount: -14,
            refractionBodyAmount: 1.5,
            saturation: 1.02,
            chromaticAberration: 1,
            highlightAlpha: 0.5,
            highlightWidth: 0.5,
            tintAlpha: 0.08,
            specularStrength: 0.95,
            fresnelStrength: 0.72,
            innerShadowStrength: 0.2,
            shadowOpacity: 0.05,
            shadowRadius: 4,
            shadowOffsetY: 4 / 6,
        },
        tabPreview: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', radius: 22, opacity: 0.84, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5 },
        floating: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', surfaceColor: { light: 'rgba(255,255,255,0.3)', dark: 'rgba(18,18,18,0.4)' }, radius: 24, opacity: 0.88, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        sheet: { opticsModel: 'referenceParity', referenceHighlightStyle: 'plain', surfaceColor: { light: 'rgba(250,250,250,0.6)', dark: 'rgba(18,18,18,0.4)' }, radius: 32, blurRadius: 16, refractionHeight: 24, refractionAmount: -48, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.38, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        // WebGL build-dialog.ts: RoundedRectangle(48dp), lens(24,-48),
        // Highlight.Plain@0.38, surface #FAFAFA@0.6 / #121212@0.4.
        // Blur and brightness are theme-dependent (set in liquidGlassTheme).
        dialog: { opticsModel: 'referenceParity', referenceDepthEffect: true, referenceHighlightStyle: 'plain', surfaceColor: { light: 'rgba(250,250,250,0.6)', dark: 'rgba(18,18,18,0.4)' }, radius: 48, blurRadius: 16, refractionHeight: 24, refractionAmount: -48, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.38, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        control: { opticsModel: 'referenceParity', referenceHighlightStyle: 'default', radius: 9999, opacity: 0.76, blurRadius: 2, refractionHeight: 12, refractionAmount: -24, saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4 },
        lens: {
            opticsModel: 'referenceParity',
            referenceHighlightStyle: 'default',
            radius: 22,
            opacity: 1.38,
            accentTint: { light: 'rgba(171,208,255,0.3)', dark: 'rgba(125,176,244,0.34)' },
            blurRadius: 4,
            refractionHeight: 14,
            refractionAmount: 24,
            saturation: 1.18,
            chromaticAberration: 0.24,
            highlightAlpha: 0.98,
            highlightWidth: 2.6,
        },
    },
    interaction: { enabled: true },
};

/**
 * Glass foreground roles override the opaque-surface text roles.
 *
 * Light glass is a bright lens, so its text stays dark; dark glass stays
 * light. Using the plain palette's onSurface roles here measured unreadable
 * on a mid-grey lens, so the dedicated glass roles always win.
 */
function glassColors(dark: boolean) {
    const base = dark ? darkColors : lightColors;
    const foreground = dark ? liquidGlassForegroundColors.dark : liquidGlassForegroundColors.light;
    return { ...base, ...foreground };
}

/** Build the Liquid Glass theme for one appearance. */
export function buildLiquidGlassTheme(dark: boolean, fonts: ThemeFonts): LiquidGlassTheme {
    return {
        name: 'liquidGlass',
        dark,
        colors: glassColors(dark),
        typography,
        spacing,
        radius,
        opacity,
        components: {
            ...componentTokens,
            button: { ...componentTokens.button, radius: 20 },
            card: { radius: 20 },
            searchBar: { ...componentTokens.searchBar, minHeight: 48 },
            tabRow: { ...componentTokens.tabRow, height: 46, radius: 16 },
            bottomSheet: { ...componentTokens.bottomSheet, radius: 32 },
            dialog: { ...componentTokens.dialog, radius: 48 },
        },
        presentation: liquidGlassPresentation,
        wallpaper: liquidGlassWallpaperTokens,
        glass: {
            ...glass,
            materials: {
                ...glass.materials,
                dialog: {
                    ...glass.materials.dialog,
                    blurRadius: dark ? 8 : 16,
                    brightness: dark ? 0 : 0.2,
                },
            },
        },
        fonts,
    };
}

/** Optical material tokens for one appearance, without the surrounding theme. */
export function liquidGlassMaterialTokens(dark: boolean): GlassTokens {
    return buildLiquidGlassTheme(dark, {} as ThemeFonts).glass;
}
