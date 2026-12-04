import React, { createContext, useContext, useId, useMemo } from 'react';
import { Platform } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import type { SharedValue } from 'react-native-reanimated';
import type { GlassCaptureSourceProps } from '../nativeGlassViews';
import type {
    GlassRuntime,
    GlassSamplingSource,
    GlassHostContextValue,
    GlassOverlayHostContextValue,
} from './types';
import { GlassCaptureSourceView } from './NativeSurface';
import { GlassSurfacePortalLayer } from './PortalLayers';
import { styles } from './styles';

export const GlassRuntimeContext = createContext<GlassRuntime | null>(null);

export const GlassCaptureSourceContext = createContext<string | null>(null);

export const GlassRouteTransitionContext = createContext<SharedValue<number> | null>(null);

export const GlassPortalScrollContext = createContext<{
    offsets: readonly SharedValue<number>[];
    layoutRevision: number;
    groupKey: string;
}>({ offsets: [], layoutRevision: 0, groupKey: '' });

export const GlassMeasureOnlyContext = createContext<boolean>(false);

/** Keeps backdrop surfaces aligned with content inside a scroll container. */
export function GlassPortalScrollScope({
    scrollOffset,
    layoutRevision = 0,
    children,
}: {
    scrollOffset: SharedValue<number>;
    /** Increment after content reflow so surfaces can refresh their window frames. */
    layoutRevision?: number;
    children: React.ReactNode;
}) {
    const scopeId = useId();
    const parent = useContext(GlassPortalScrollContext);
    const value = useMemo(
        () => ({
            offsets: [...parent.offsets, scrollOffset],
            layoutRevision: parent.layoutRevision + layoutRevision,
            groupKey: parent.groupKey ? `${parent.groupKey}|${scopeId}` : scopeId,
        }),
        [layoutRevision, parent, scopeId, scrollOffset],
    );
    return <GlassPortalScrollContext.Provider value={value}>{children}</GlassPortalScrollContext.Provider>;
}

/**
 * Shares a route's horizontal transition with portaled glass surfaces.
 * Backdrop surfaces live in a host-level overlay, so an ancestor transform is
 * not inherited automatically. This scope keeps their window frames and the
 * visible React Native content on the same animation value.
 */
export function GlassRouteTransitionScope({
    translateX,
    children,
}: {
    translateX: SharedValue<number>;
    children: React.ReactNode;
}) {
    return (
        <GlassRouteTransitionContext.Provider value={translateX}>
            {children}
        </GlassRouteTransitionContext.Provider>
    );
}

export function useGlassReducedMotion() {
    return useContext(GlassRuntimeContext)?.reducedMotion ?? false;
}

export function useGlassInsideScroll() {
    return useContext(GlassPortalScrollContext).offsets.length > 0;
}

export function useGlassInsideCaptureScope() {
    return useContext(GlassCaptureSourceContext) !== null;
}

export function useGlassAppearance() {
    return useContext(GlassRuntimeContext);
}

/** Resolve the provider that represents the visible scene for a glass consumer. */
export function useGlassSamplingProviderId(source: GlassSamplingSource = 'routeScene') {
    const host = useContext(GlassHostContext);
    const captureSourceProviderId = useContext(GlassCaptureSourceContext);
    if (!host) return null;
    return source === 'themeBackdrop'
        ? host.themeBackdropProviderId
        : (captureSourceProviderId ?? host.routeSceneProviderId ?? host.themeBackdropProviderId);
}

export const GlassHostContext = createContext<GlassHostContextValue | null>(null);

export function RouteGlassCaptureScope({
    children,
    active = true,
    scopeId = 'page-content',
}: {
    children: React.ReactNode;
    active?: boolean;
    scopeId?: string;
}) {
    const host = useContext(GlassHostContext);
    const parentActive = useContext(GlassScopeActiveContext);
    const parentProviderId = useContext(GlassCaptureSourceContext);
    const baseId = parentProviderId ?? host?.providerId ?? null;
    const providerId = baseId ? `${baseId}:${scopeId}` : null;
    return (
        <GlassScopeActiveContext.Provider value={active && parentActive}>
            <GlassCaptureSourceContext.Provider value={providerId}>
                {children}
            </GlassCaptureSourceContext.Provider>
        </GlassScopeActiveContext.Provider>
    );
}

export function RouteGlassCaptureSource({
    children,
    captureMode,
    captureOnly = false,
    sourceRevision,
    underlayProviderId,
    style,
}: {
    children: React.ReactNode;
    captureMode?: 'live' | 'oneShotPassThrough' | 'livePassThrough' | 'oneShot' | 'static';
    /** A private pass-through scene used only by other glass consumers. */
    captureOnly?: boolean;
    sourceRevision?: string;
    underlayProviderId?: string | null;
    style?: StyleProp<ViewStyle>;
}) {
    const host = useContext(GlassHostContext);
    const runtime = useContext(GlassRuntimeContext);
    const scopedProviderId = useContext(GlassCaptureSourceContext);
    const scopeActive = useContext(GlassScopeActiveContext);
    const inactiveId = useId();
    // Pager siblings share a route-scene alias. A hidden page must retain its
    // native tree without replacing the visible page in the provider registry.
    const providerId =
        !scopeActive && scopedProviderId ? `${scopedProviderId}:inactive:${inactiveId}` : scopedProviderId;
    if (!host || !providerId || !runtime?.tokens.enabled) return <>{children}</>;
    const resolvedCaptureMode = !scopeActive
        ? 'frozen'
        : (captureMode ?? (Platform.OS === 'android' ? 'oneShotPassThrough' : 'live'));
    const resolvedUnderlay =
        underlayProviderId === null
            ? undefined
            : (underlayProviderId ?? host.routeSceneProviderId ?? host.themeBackdropProviderId);
    return (
        <GlassCaptureSourceView
            providerId={providerId}
            underlayProviderId={resolvedUnderlay}
            captureMode={resolvedCaptureMode as GlassCaptureSourceProps['captureMode']}
            captureOnly={captureOnly}
            sourceRevision={sourceRevision}
            pointerEvents="box-none"
            style={[styles.captureSource, style]}
        >
            {children}
        </GlassCaptureSourceView>
    );
}

export const GlassOverlayHostContext = createContext<GlassOverlayHostContextValue | null>(null);

/**
 * Page-level scope for glass surfaces.
 *
 * Every page under a PagerView shares one provider id (`host.providerId +
 * ':page-content'`) and one registry, and GlassSurfacePortalLayer draws every
 * registered entry in a provider-level layer above page content. So a kept-alive
 * page's surfaces paint on top of whichever page is actually visible: on Home
 * that showed up as an empty 344x55dp panel under the search bar, which turned
 * out to be the User page's segmented control.
 *
 * A surface whose scope is inactive stops publishing. Layout is untouched; only
 * the registry entry goes away, so nothing is drawn for it.
 */
export const GlassScopeActiveContext = createContext<boolean>(true);
