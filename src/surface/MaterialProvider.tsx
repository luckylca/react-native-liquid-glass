import React, { useCallback, useId, useMemo, useRef } from 'react';
import { StyleSheet, View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import type { GlassTokens } from '../types';
import {
    GlassRuntimeContext,
    GlassHostContext,
    GlassOverlayHostContext,
    GlassScopeActiveContext,
} from './contexts';
import type { GlassSamplingSource, SurfaceEntry, OverlayEntry, EntryRegistry } from './types';
import { createEntryRegistry, sameSurface, sameOverlay } from './registry';
import { GlassCaptureSourceView } from './NativeSurface';
import { GlassSurfacePortalLayer, GlassRouteOverlayLayer } from './PortalLayers';
import { styles } from './styles';

/**
 * A route-scoped host for backdrop-mode surfaces. Theme capability controls
 * whether Glass surfaces exist; capture mode is controlled imperatively by
 * the native provider without changing the React surface tree.
 */
export interface GlassMaterialProviderProps {
    children: React.ReactNode;
    /** Scene layer recorded behind route content. When supplied, route views render as normal siblings. */
    backdrop?: React.ReactNode;
    /** Separate visible backdrop/source used by sheets and other stable overlays. */
    themeBackdrop?: React.ReactNode;
    /** Changes only when the theme backdrop image or palette itself changes. */
    themeBackdropRevision?: string;
    /** Render descendant surfaces in place by default. Useful for fixed-scene preview galleries. */
    inlineBackdropByDefault?: boolean;
    /** Default sampling scene for descendants that do not select one explicitly. */
    defaultSamplingSource?: GlassSamplingSource;
    providerId?: string;
    style?: StyleProp<ViewStyle>;
    tokens: GlassTokens;
    dark: boolean;
    reducedMotion?: boolean;
    /**
     * Whether this provider's family is the one the host resolved.
     *
     * A host that keeps several material scopes mounted must pass `false` for the
     * inactive ones. An inactive provider publishes the same contexts and renders
     * the same tree, but records nothing: capture sources attach no native
     * provider and the surface layers stay empty, so there is exactly one
     * recorder in the window.
     */
    active?: boolean;
}

/** Supplies preview optics without mounting another native backdrop recorder. */
export interface GlassAppearanceProviderProps {
    children: React.ReactNode;
    tokens: GlassTokens;
    dark: boolean;
    reducedMotion?: boolean;
}

export function GlassAppearanceProvider({
    children,
    tokens,
    dark,
    reducedMotion = false,
}: GlassAppearanceProviderProps) {
    const runtime = useMemo(() => ({ tokens, dark, reducedMotion }), [tokens, dark, reducedMotion]);
    return <GlassRuntimeContext.Provider value={runtime}>{children}</GlassRuntimeContext.Provider>;
}

export function GlassMaterialProvider({
    children,
    backdrop,
    themeBackdrop,
    themeBackdropRevision,
    inlineBackdropByDefault = false,
    defaultSamplingSource = 'routeScene',
    providerId: providerIdProp,
    style,
    tokens,
    dark,
    reducedMotion = false,
    active = true,
}: GlassMaterialProviderProps) {
    const hostRef = useRef<View>(null);
    const generatedProviderId = useId();
    const providerId = providerIdProp ?? generatedProviderId;
    const routeSceneProviderId = backdrop !== undefined ? providerId : null;
    const generatedThemeBackdropProviderId = useId();
    // When a separate stable theme backdrop was not supplied, the provider's
    // base backdrop is the stable scene. Aliasing its id avoids recording that
    // exact scene into a second native source just to support inline lenses.
    const themeBackdropProviderId =
        themeBackdrop !== undefined ? generatedThemeBackdropProviderId : providerId;
    const surfaceRegistryRef = useRef<EntryRegistry<SurfaceEntry> | null>(null);
    const overlayRegistryRef = useRef<EntryRegistry<OverlayEntry> | null>(null);
    if (!surfaceRegistryRef.current) surfaceRegistryRef.current = createEntryRegistry();
    if (!overlayRegistryRef.current) overlayRegistryRef.current = createEntryRegistry();
    const surfaceRegistry = surfaceRegistryRef.current;
    const overlayRegistry = overlayRegistryRef.current;
    const runtime = useMemo(() => ({ tokens, dark, reducedMotion }), [tokens, dark, reducedMotion]);

    const updateSurface = useCallback(
        (id: string, entry: SurfaceEntry) => {
            surfaceRegistry.update(id, entry, sameSurface);
        },
        [surfaceRegistry],
    );

    const updateOverlay = useCallback(
        (id: string, entry: OverlayEntry) => {
            overlayRegistry.update(id, entry, sameOverlay);
        },
        [overlayRegistry],
    );

    const removeOverlay = useCallback(
        (id: string) => {
            overlayRegistry.remove(id);
        },
        [overlayRegistry],
    );

    const remove = useCallback(
        (id: string) => {
            surfaceRegistry.remove(id);
            overlayRegistry.remove(id);
        },
        [surfaceRegistry, overlayRegistry],
    );

    const hasSeparateBackdrop = backdrop !== undefined;
    const context = useMemo(
        () => ({
            providerId,
            routeSceneProviderId,
            themeBackdropProviderId,
            inlineBackdropByDefault,
            hasSeparateBackdrop,
            defaultSamplingSource,
            hostRef,
            updateSurface,
            updateOverlay,
            removeOverlay,
            remove,
        }),
        [
            providerId,
            routeSceneProviderId,
            themeBackdropProviderId,
            inlineBackdropByDefault,
            hasSeparateBackdrop,
            defaultSamplingSource,
            updateSurface,
            updateOverlay,
            removeOverlay,
            remove,
        ],
    );
    const overlayContext = useMemo(
        () => ({ providerId, updateOverlay, remove }),
        [providerId, updateOverlay, remove],
    );
    const recording = active && tokens.enabled;

    return (
        <GlassRuntimeContext.Provider value={runtime}>
            <GlassHostContext.Provider value={context}>
                <GlassOverlayHostContext.Provider value={overlayContext}>
                    <View ref={hostRef} collapsable={false} style={[styles.root, style]}>
                        <GlassScopeActiveContext.Provider value={recording}>
                            {recording && themeBackdrop !== undefined ? (
                                <GlassCaptureSourceView
                                    providerId={themeBackdropProviderId}
                                    captureMode="static"
                                    sourceRevision={themeBackdropRevision}
                                    pointerEvents="none"
                                    style={StyleSheet.absoluteFill}
                                >
                                    {themeBackdrop}
                                </GlassCaptureSourceView>
                            ) : null}
                            {/*
                        Exactly one parent for the route tree, always of the same
                        element type. Choosing between a capture source and a plain
                        View here would change the element type at the children
                        position, and React unmounts a subtree whose parent type
                        changes — the route rebuilt itself on every switch even
                        though the host above was stable.

                        Inactive or disabled, the capture source stays mounted in
                        `frozen` mode: the native recorder stops capturing and the
                        page renders through it untouched.
                    */}
                            {hasSeparateBackdrop ? (
                                <>
                                    {/*
                                Separate-backdrop mode: the capture source records
                                the supplied scene only. `children` appears exactly
                                once, in the layer below — previously it was passed
                                here as well and the route tree mounted twice.
                            */}
                                    <GlassCaptureSourceView
                                        providerId={providerId}
                                        underlayProviderId={
                                            themeBackdrop !== undefined ? themeBackdropProviderId : undefined
                                        }
                                        captureMode={recording ? 'live' : 'frozen'}
                                        style={StyleSheet.absoluteFill}
                                    >
                                        {backdrop}
                                    </GlassCaptureSourceView>
                                    <View pointerEvents="box-none" style={StyleSheet.absoluteFill}>
                                        {children}
                                    </View>
                                </>
                            ) : (
                                <GlassCaptureSourceView
                                    providerId={providerId}
                                    underlayProviderId={
                                        themeBackdrop !== undefined ? themeBackdropProviderId : undefined
                                    }
                                    captureMode={recording ? 'live' : 'frozen'}
                                    style={StyleSheet.absoluteFill}
                                >
                                    {children}
                                </GlassCaptureSourceView>
                            )}
                            <GlassSurfacePortalLayer registry={surfaceRegistry} tokens={tokens} />
                            <GlassRouteOverlayLayer registry={overlayRegistry} enabled={recording} />
                        </GlassScopeActiveContext.Provider>
                    </View>
                </GlassOverlayHostContext.Provider>
            </GlassHostContext.Provider>
        </GlassRuntimeContext.Provider>
    );
}
