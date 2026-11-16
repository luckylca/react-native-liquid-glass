import React, { useMemo } from 'react';
import { StyleSheet, View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { GlassMaterialProvider, GlassAppearanceProvider } from './GlassSurface';
import type { GlassSamplingSource } from './GlassSurface';
import { LiquidGlassThemeProvider, useLiquidGlassTheme } from './theme';
import type { ThemeMode } from './theme';
import type { GlassTokens } from './types';

export interface LiquidGlassProviderProps {
    children: React.ReactNode;
    /** Light / dark / system. Defaults to 'system'. */
    mode?: ThemeMode;
    /** Request reduced motion. */
    reducedMotion?: boolean;
    /**
     * Scene layer recorded behind route content. Supply this when surfaces
     * should refract what is actually rendered behind them — a wallpaper, a
     * photo, a gradient. When omitted the provider still works, but surfaces
     * that ask for `backdrop` sampling have no live scene and render their
     * own tint instead.
     */
    backdrop?: React.ReactNode;
    /** Separate stable backdrop for sheets and other overlays. */
    themeBackdrop?: React.ReactNode;
    /** Changes only when the backdrop image or palette itself changes. */
    themeBackdropRevision?: string;
    /** Render descendant surfaces in place by default (fixed-scene galleries). */
    inlineBackdropByDefault?: boolean;
    defaultSamplingSource?: GlassSamplingSource;
    /** Scope id for the native provider; auto-generated when omitted. */
    providerId?: string;
    /** Optical material override. Defaults to the active theme's material set. */
    tokens?: GlassTokens;
    /** Explicit dark flag; defaults to the resolved theme. */
    dark?: boolean;
    style?: StyleProp<ViewStyle>;
}

/**
 * The single provider an independent application needs.
 *
 * It wires the Liquid Glass theme, the motion preference and the native
 * material provider together. `backdrop` is the scene the glass refracts; a
 * host that wants live route sampling passes the page background here and
 * wraps page content in the tree as children.
 *
 *   <LiquidGlassProvider mode="system" backdrop={<Wallpaper />}>
 *     <PageScaffold topBar={<TopAppBar title="首页" />}>…</PageScaffold>
 *   </LiquidGlassProvider>
 */
export function LiquidGlassProvider({
    children,
    mode = 'system',
    reducedMotion = false,
    backdrop,
    themeBackdrop,
    themeBackdropRevision,
    inlineBackdropByDefault = false,
    defaultSamplingSource = 'routeScene',
    providerId,
    tokens,
    dark,
    style,
}: LiquidGlassProviderProps) {
    return (
        <LiquidGlassThemeProvider mode={mode} reducedMotion={reducedMotion}>
            <LiquidGlassMaterialScope
                backdrop={backdrop}
                themeBackdrop={themeBackdrop}
                themeBackdropRevision={themeBackdropRevision}
                inlineBackdropByDefault={inlineBackdropByDefault}
                defaultSamplingSource={defaultSamplingSource}
                providerId={providerId}
                tokens={tokens}
                dark={dark}
                style={style}
            >
                {children}
            </LiquidGlassMaterialScope>
        </LiquidGlassThemeProvider>
    );
}

function LiquidGlassMaterialScope({
    children,
    backdrop,
    themeBackdrop,
    themeBackdropRevision,
    inlineBackdropByDefault,
    defaultSamplingSource,
    providerId,
    tokens,
    dark,
    style,
}: LiquidGlassProviderProps) {
    const theme = useLiquidGlassTheme();
    const resolvedTokens = tokens ?? theme.glass;
    const resolvedDark = dark ?? theme.dark;
    const rootStyle = useMemo(() => [styles.root, style], [style]);

    // Without a backdrop the provider still needs the theme runtime, but it must
    // not mount a recorder: previews and static galleries use
    // GlassAppearanceProvider so no native capture task is started.
    if (backdrop == null && themeBackdrop == null) {
        return (
            <View style={rootStyle}>
                <GlassAppearanceProvider tokens={resolvedTokens} dark={resolvedDark}>
                    {children}
                </GlassAppearanceProvider>
            </View>
        );
    }

    return (
        <View style={rootStyle}>
            <GlassMaterialProvider
                tokens={resolvedTokens}
                dark={resolvedDark}
                providerId={providerId}
                backdrop={backdrop}
                themeBackdrop={themeBackdrop}
                themeBackdropRevision={themeBackdropRevision}
                inlineBackdropByDefault={inlineBackdropByDefault}
                defaultSamplingSource={defaultSamplingSource}
            >
                {children}
            </GlassMaterialProvider>
        </View>
    );
}

const styles = StyleSheet.create({
    root: { flex: 1 },
});
