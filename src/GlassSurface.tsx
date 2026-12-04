import React, { createContext, useCallback, useContext, useEffect, useId, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { findNodeHandle, Platform, StyleSheet, View } from 'react-native';
import type { ColorValue, LayoutChangeEvent, StyleProp, ViewProps, ViewStyle } from 'react-native';
import Animated, { useAnimatedProps, useAnimatedStyle } from 'react-native-reanimated';
import type { AnimatedStyle, SharedValue } from 'react-native-reanimated';
import { LocalGlassMaterial } from './LocalGlassMaterial';
import type { GlassSurfaceRole } from './surfaceRendererPolicy';
import { getGlassNativeEngine, subscribeGlassNativeEngine } from './glassNativeEngine';
import type { GlassNativeEngine } from './glassNativeEngine';
import { forwardPointerToSurface, forwardValueToSurface } from './glassController';
import { CoreGlassCaptureSource, CoreGlassSurfaceView, LegacyGlassCaptureSource, LegacyGlassSurfaceView } from './nativeGlassViews';
import type { GlassCaptureSourceProps, NativeGlassSurfaceProps } from './nativeGlassViews';
import type { GlassMaterialTokens, GlassTokens, GlassVariant } from './types';
import type { GlassPointerEventSink, GlassValueEventSink } from './pointerEventBridge';

type NativeBackdropSurfaceProps = NativeGlassSurfaceProps & {
    /** Direct high-frequency event channel; consumed here and never sent as a native prop. */
    pointerEventSink?: GlassPointerEventSink;
    /** Direct high-frequency knob channel; consumed here and never sent as a native prop. */
    valueEventSink?: GlassValueEventSink;
    animatedProps?: Partial<Pick<NativeGlassSurfaceProps, 'interactionProgress' | 'interactionPointX' | 'interactionPointY' | 'interactionVelocityX' | 'interactionVelocityY' | 'motionX' | 'motionY' | 'toggleFraction'>>;
};

const AnimatedLegacyGlassSurfaceView = Animated.createAnimatedComponent(LegacyGlassSurfaceView) as unknown as React.ComponentType<NativeBackdropSurfaceProps>;
const AnimatedCoreGlassSurfaceView = CoreGlassSurfaceView
    ? Animated.createAnimatedComponent(CoreGlassSurfaceView) as unknown as React.ComponentType<NativeBackdropSurfaceProps & React.RefAttributes<View>>
    : null;

export interface GlassRuntime {
    tokens: GlassTokens;
    dark: boolean;
    reducedMotion: boolean;
}

const GlassRuntimeContext = createContext<GlassRuntime | null>(null);
const GlassCaptureSourceContext = createContext<string | null>(null);
const GlassNativeEngineContext = createContext<GlassNativeEngine>('legacy');
const GlassRouteTransitionContext = createContext<SharedValue<number> | null>(null);
const GlassPortalScrollContext = createContext<{
    offsets: readonly SharedValue<number>[];
    layoutRevision: number;
    groupKey: string;
}>({ offsets: [], layoutRevision: 0, groupKey: '' });
const GlassMeasureOnlyContext = createContext<boolean>(false);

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
    const value = useMemo(() => ({
        offsets: [...parent.offsets, scrollOffset],
        layoutRevision: parent.layoutRevision + layoutRevision,
        groupKey: parent.groupKey ? `${parent.groupKey}|${scopeId}` : scopeId,
    }), [layoutRevision, parent, scopeId, scrollOffset]);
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
    return <GlassRouteTransitionContext.Provider value={translateX}>{children}</GlassRouteTransitionContext.Provider>;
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
        : captureSourceProviderId ?? host.routeSceneProviderId ?? host.themeBackdropProviderId;
}

interface SurfaceFrame {
    x: number;
    y: number;
    width: number;
    height: number;
}

export type GlassSamplingSource = 'routeScene' | 'themeBackdrop';

interface SurfaceEntry {
    frame: SurfaceFrame;
    positioning: 'inFlow' | 'floating';
    variant: GlassVariant;
    samplingSource: GlassSamplingSource;
    /** Native provider selected when the source-tree surface was registered. */
    samplingProviderId: string;
    tintColor?: ColorValue;
    portalContent?: React.ReactNode;
    /** Paint the surface's own children above the glass instead of into the scene it samples. */
    contentAboveGlass: boolean;
    content?: React.ReactNode;
    /** Layout applied to the visible copy when content is portaled above the glass. */
    contentStyle?: StyleProp<ViewStyle>;
    interactive: boolean;
    continuous: boolean;
    sharedSource: boolean;
    captureProbe: boolean;
    opticalProgress?: SharedValue<number>;
    scrollGroupKey: string;
    scrollOffsets: readonly SharedValue<number>[];
    routeTransitionX?: SharedValue<number> | null;
    portalOffsetStyle?: AnimatedStyle<ViewStyle>;
    portalTranslateX?: SharedValue<number>;
    portalTranslateY?: SharedValue<number>;
    portalScaleX?: SharedValue<number>;
    portalScaleY?: SharedValue<number>;
    /** Pointer event stream for the native motion driver; it owns the spring. */
    pointerEvent?: SharedValue<string>;
    /** The same stream as plain state; this is what the native prop receives. */
    pointerEventValue?: string;
    /** Direct native path for pointer samples that should not rerender portal surfaces. */
    pointerEventSink?: GlassPointerEventSink;
    /** Knob value stream for value-driven lenses; see useGlassKnobMotion. */
    valueEvent?: string;
    /** Direct native path for knob values that should not rerender portal surfaces. */
    valueEventSink?: GlassValueEventSink;
    opticalToggleFraction?: SharedValue<number>;
    /** Deterministic progress used by reference-capture fixtures. */
    opticalProgressValue?: number;
    opticalPointX?: SharedValue<number>;
    opticalPointY?: SharedValue<number>;
    /** UI-thread pointer velocity in local dp/s for the reference release spring. */
    opticalVelocityX?: SharedValue<number>;
    opticalVelocityY?: SharedValue<number>;
    opticalMotionX?: SharedValue<number>;
    opticalMotionY?: SharedValue<number>;
    materialOverrides?: Partial<GlassMaterialTokens>;
    shapeMaskText?: string;
    shapeMaskFontSize?: number;
    shapeMaskFontWeight?: number;
    progressiveBlurIntensity?: number;
    displacementOnlyDebug: boolean;
    syncContentTransform?: boolean;
    animatedStyle?: AnimatedStyle<ViewStyle>;
    placement?: 'layout' | 'bottom' | 'center';
    bottomInset?: number;
    zIndex: number;
}

interface OverlayEntry {
    children: React.ReactNode;
    style?: AnimatedStyle<ViewStyle>;
    frame?: SurfaceFrame;
    scrollOffsets?: readonly SharedValue<number>[];
    routeTransitionX?: SharedValue<number> | null;
    portalOffsetStyle?: AnimatedStyle<ViewStyle>;
    zIndex: number;
}

interface EntryRegistry<Entry> {
    getSnapshot: () => [string, Entry][];
    subscribe: (listener: () => void) => () => void;
    update: (id: string, entry: Entry, equals: (previous: Entry, next: Entry) => boolean) => void;
    remove: (id: string) => void;
}

function createEntryRegistry<Entry>(): EntryRegistry<Entry> {
    const entries = new Map<string, Entry>();
    const listeners = new Set<() => void>();
    let snapshot: [string, Entry][] = [];
    const publish = () => {
        snapshot = Array.from(entries.entries());
        for (const listener of listeners) listener();
    };
    return {
        getSnapshot: () => snapshot,
        subscribe: (listener) => {
            listeners.add(listener);
            return () => listeners.delete(listener);
        },
        update: (id, entry, equals) => {
            const previous = entries.get(id);
            if (previous !== undefined && equals(previous, entry)) return;
            entries.set(id, entry);
            publish();
        },
        remove: (id) => {
            if (!entries.delete(id)) return;
            publish();
        },
    };
}

function useRegistrySnapshot<Entry>(registry: EntryRegistry<Entry>) {
    return React.useSyncExternalStore(registry.subscribe, registry.getSnapshot, registry.getSnapshot);
}

function sameSurface(previous: SurfaceEntry, next: SurfaceEntry) {
    return previous.frame.x === next.frame.x && previous.frame.y === next.frame.y &&
        previous.frame.width === next.frame.width && previous.frame.height === next.frame.height &&
        previous.positioning === next.positioning && previous.samplingSource === next.samplingSource &&
        previous.samplingProviderId === next.samplingProviderId &&
        previous.tintColor === next.tintColor && previous.portalContent === next.portalContent &&
        previous.contentAboveGlass === next.contentAboveGlass && previous.content === next.content && previous.contentStyle === next.contentStyle &&
        previous.variant === next.variant && previous.interactive === next.interactive && previous.continuous === next.continuous &&
        previous.sharedSource === next.sharedSource && previous.captureProbe === next.captureProbe &&
        previous.opticalProgress === next.opticalProgress && previous.scrollGroupKey === next.scrollGroupKey && previous.scrollOffsets === next.scrollOffsets && previous.routeTransitionX === next.routeTransitionX && previous.portalOffsetStyle === next.portalOffsetStyle && previous.portalTranslateX === next.portalTranslateX && previous.portalTranslateY === next.portalTranslateY && previous.portalScaleX === next.portalScaleX && previous.portalScaleY === next.portalScaleY && previous.pointerEvent === next.pointerEvent && previous.pointerEventValue === next.pointerEventValue && previous.pointerEventSink === next.pointerEventSink && previous.valueEvent === next.valueEvent && previous.valueEventSink === next.valueEventSink && previous.opticalToggleFraction === next.opticalToggleFraction && previous.opticalProgressValue === next.opticalProgressValue && previous.opticalPointX === next.opticalPointX && previous.opticalPointY === next.opticalPointY && previous.opticalMotionX === next.opticalMotionX && previous.opticalMotionY === next.opticalMotionY &&
        previous.opticalVelocityX === next.opticalVelocityX && previous.opticalVelocityY === next.opticalVelocityY &&
        previous.materialOverrides === next.materialOverrides && previous.displacementOnlyDebug === next.displacementOnlyDebug &&
        previous.syncContentTransform === next.syncContentTransform &&
        previous.shapeMaskText === next.shapeMaskText && previous.shapeMaskFontSize === next.shapeMaskFontSize && previous.shapeMaskFontWeight === next.shapeMaskFontWeight &&
        previous.progressiveBlurIntensity === next.progressiveBlurIntensity &&
        previous.animatedStyle === next.animatedStyle && previous.placement === next.placement &&
        previous.bottomInset === next.bottomInset && previous.zIndex === next.zIndex;
}

function sameOverlay(previous: OverlayEntry, next: OverlayEntry) {
    return previous.children === next.children && previous.style === next.style &&
        previous.frame?.x === next.frame?.x && previous.frame?.y === next.frame?.y &&
        previous.frame?.width === next.frame?.width && previous.frame?.height === next.frame?.height &&
        previous.scrollOffsets === next.scrollOffsets && previous.routeTransitionX === next.routeTransitionX &&
        previous.portalOffsetStyle === next.portalOffsetStyle && previous.zIndex === next.zIndex;
}

function selectBalancedShaderSurfaces(entries: [string, SurfaceEntry][]) {
    // Every mounted backdrop surface keeps the same renderer regardless of
    // quality preset; display cadence is selected by the native provider.
    return new Set(entries.map(([id]) => id));
}

interface GlassHostContextValue {
    providerId: string;
    routeSceneProviderId: string | null;
    themeBackdropProviderId: string;
    inlineBackdropByDefault: boolean;
    hasSeparateBackdrop: boolean;
    defaultSamplingSource: GlassSamplingSource;
    hostRef: React.RefObject<View | null>;
    updateSurface: (id: string, entry: SurfaceEntry) => void;
    updateOverlay: (id: string, entry: OverlayEntry) => void;
    removeOverlay: (id: string) => void;
    remove: (id: string) => void;
}

const GlassHostContext = createContext<GlassHostContextValue | null>(null);

export function RouteGlassCaptureScope({ children, active = true, scopeId = 'page-content' }: { children: React.ReactNode; active?: boolean; scopeId?: string }) {
    const host = useContext(GlassHostContext);
    const parentActive = useContext(GlassScopeActiveContext);
    const parentProviderId = useContext(GlassCaptureSourceContext);
    const baseId = parentProviderId ?? host?.providerId ?? null;
    const providerId = baseId ? `${baseId}:${scopeId}` : null;
    return (
        <GlassScopeActiveContext.Provider value={active && parentActive}>
            <GlassCaptureSourceContext.Provider value={providerId}>{children}</GlassCaptureSourceContext.Provider>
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
    const providerId = !scopeActive && scopedProviderId
        ? `${scopedProviderId}:inactive:${inactiveId}`
        : scopedProviderId;
    if (!host || !providerId || !runtime?.tokens.enabled) return <>{children}</>;
    const resolvedCaptureMode = !scopeActive ? 'frozen'
        : captureMode ?? (Platform.OS === 'android' && getGlassNativeEngine() === 'core' ? 'oneShotPassThrough' : 'live');
    const resolvedUnderlay = underlayProviderId === null
        ? undefined
        : underlayProviderId ?? host.routeSceneProviderId ?? host.themeBackdropProviderId;
    return (
        <GlassCaptureSourceView
            providerId={providerId}
            underlayProviderId={resolvedUnderlay}
            captureMode={resolvedCaptureMode as GlassCaptureSourceProps['captureMode']}
            captureOnly={getGlassNativeEngine() === 'core' ? captureOnly : undefined}
            sourceRevision={sourceRevision}
            pointerEvents="box-none"
            style={[styles.captureSource, style]}
        >
            {children}
        </GlassCaptureSourceView>
    );
}

function NativeBackdropSurface({
    opticsModel,
    sdfDisplacementMapDebug,
    sdfContrast,
    sdfBrightness,
    sdfSaturation,
    sdfOuterShadowAlpha,
    sdfOuterShadowBlurRadius,
    sdfOuterShadowOffsetY,
    sdfInnerShadowAlpha,
    sdfInnerShadowExtent,
    shapeMaskText,
    shapeMaskFontSize,
    shapeMaskFontWeight,
    sharedPassOrder,
    sharedPassZIndex,
    pointerEventSink,
    valueEventSink,
    syncContentTransform,
    renderingEnabled = true,
    ...props
}: NativeBackdropSurfaceProps) {
    const nativeEngine = useContext(GlassNativeEngineContext);
    const nativeViewRef = useRef<View>(null);
    useEffect(() => {
        const viewTag = nativeEngine === 'core' && nativeViewRef.current
            ? findNodeHandle(nativeViewRef.current)
            : null;
        if (pointerEventSink) {
            pointerEventSink.current = viewTag == null
                ? null
                : (payload) => forwardPointerToSurface(viewTag, payload);
        }
        if (valueEventSink) {
            valueEventSink.current = viewTag == null
                ? null
                : (payload) => forwardValueToSurface(viewTag, payload);
        }
        return () => {
            if (pointerEventSink) pointerEventSink.current = null;
            if (valueEventSink) valueEventSink.current = null;
        };
    }, [nativeEngine, pointerEventSink, valueEventSink]);
    // 'core' is the default, but the core view only exists on Android. Falling back
    // to the legacy view there keeps iOS and any missing registration drawing
    // something instead of nothing.
    if (nativeEngine === 'core') {
        if (props.animatedProps == null && CoreGlassSurfaceView) {
            const { animatedProps: _unused, ...staticProps } = props;
            return (
                <CoreGlassSurfaceView
                    ref={nativeViewRef}
                    renderingEnabled={renderingEnabled}
                    {...staticProps}
                    sharedPassOrder={sharedPassOrder}
                    sharedPassZIndex={sharedPassZIndex}
                    opticsModel={opticsModel}
                    sdfDisplacementMapDebug={sdfDisplacementMapDebug}
                    sdfContrast={sdfContrast}
                    sdfBrightness={sdfBrightness}
                    sdfSaturation={sdfSaturation}
                    sdfOuterShadowAlpha={sdfOuterShadowAlpha}
                    sdfOuterShadowBlurRadius={sdfOuterShadowBlurRadius}
                    sdfOuterShadowOffsetY={sdfOuterShadowOffsetY}
                    sdfInnerShadowAlpha={sdfInnerShadowAlpha}
                    sdfInnerShadowExtent={sdfInnerShadowExtent}
                    shapeMaskText={shapeMaskText}
                    shapeMaskFontSize={shapeMaskFontSize}
                    shapeMaskFontWeight={shapeMaskFontWeight}
                    syncContentTransform={syncContentTransform}
                />
            );
        }
        if (AnimatedCoreGlassSurfaceView) {
            return (
                <AnimatedCoreGlassSurfaceView
                    ref={nativeViewRef}
                    renderingEnabled={renderingEnabled}
                    {...props}
                    sharedPassOrder={sharedPassOrder}
                    sharedPassZIndex={sharedPassZIndex}
                    opticsModel={opticsModel}
                    sdfDisplacementMapDebug={sdfDisplacementMapDebug}
                    sdfContrast={sdfContrast}
                    sdfBrightness={sdfBrightness}
                    sdfSaturation={sdfSaturation}
                    sdfOuterShadowAlpha={sdfOuterShadowAlpha}
                    sdfOuterShadowBlurRadius={sdfOuterShadowBlurRadius}
                    sdfOuterShadowOffsetY={sdfOuterShadowOffsetY}
                    sdfInnerShadowAlpha={sdfInnerShadowAlpha}
                    sdfInnerShadowExtent={sdfInnerShadowExtent}
                    shapeMaskText={shapeMaskText}
                    shapeMaskFontSize={shapeMaskFontSize}
                    shapeMaskFontWeight={shapeMaskFontWeight}
                    syncContentTransform={syncContentTransform}
                />
            );
        }
    }
    return <AnimatedLegacyGlassSurfaceView {...props} style={[props.style, !renderingEnabled ? { opacity: 0 } : undefined]} />;
}

function GlassCaptureSourceView({ children, ...props }: GlassCaptureSourceProps) {
    const nativeEngine = useContext(GlassNativeEngineContext);
    if (nativeEngine === 'core' && CoreGlassCaptureSource) {
        return <CoreGlassCaptureSource {...props}>{children}</CoreGlassCaptureSource>;
    }
    return <LegacyGlassCaptureSource {...props}>{children}</LegacyGlassCaptureSource>;
}

interface GlassOverlayHostContextValue {
    providerId: string;
    updateOverlay: (id: string, entry: OverlayEntry) => void;
    remove: (id: string) => void;
}

const GlassOverlayHostContext = createContext<GlassOverlayHostContextValue | null>(null);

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
const GlassScopeActiveContext = createContext<boolean>(true);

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

export function GlassAppearanceProvider({ children, tokens, dark, reducedMotion = false }: GlassAppearanceProviderProps) {
    const runtime = useMemo(() => ({ tokens, dark, reducedMotion }), [tokens, dark, reducedMotion]);
    return <GlassRuntimeContext.Provider value={runtime}>{children}</GlassRuntimeContext.Provider>;
}

export function GlassMaterialProvider({ children, backdrop, themeBackdrop, themeBackdropRevision, inlineBackdropByDefault = false, defaultSamplingSource = 'routeScene', providerId: providerIdProp, style, tokens, dark, reducedMotion = false, active = true }: GlassMaterialProviderProps) {
    const hostRef = useRef<View>(null);
    const generatedProviderId = useId();
    const providerId = providerIdProp ?? generatedProviderId;
    const routeSceneProviderId = backdrop !== undefined ? providerId : null;
    const generatedThemeBackdropProviderId = useId();
    // When a separate stable theme backdrop was not supplied, the provider's
    // base backdrop is the stable scene. Aliasing its id avoids recording that
    // exact scene into a second native source just to support inline lenses.
    const themeBackdropProviderId = themeBackdrop !== undefined ? generatedThemeBackdropProviderId : providerId;
    const surfaceRegistryRef = useRef<EntryRegistry<SurfaceEntry> | null>(null);
    const overlayRegistryRef = useRef<EntryRegistry<OverlayEntry> | null>(null);
    if (!surfaceRegistryRef.current) surfaceRegistryRef.current = createEntryRegistry();
    if (!overlayRegistryRef.current) overlayRegistryRef.current = createEntryRegistry();
    const surfaceRegistry = surfaceRegistryRef.current;
    const overlayRegistry = overlayRegistryRef.current;
    const runtime = useMemo(() => ({ tokens, dark, reducedMotion }), [tokens, dark, reducedMotion]);
    const nativeEngine = useSyncExternalStore(subscribeGlassNativeEngine, getGlassNativeEngine, getGlassNativeEngine);

    const updateSurface = useCallback((id: string, entry: SurfaceEntry) => {
        surfaceRegistry.update(id, entry, sameSurface);
    }, [surfaceRegistry]);

    const updateOverlay = useCallback((id: string, entry: OverlayEntry) => {
        overlayRegistry.update(id, entry, sameOverlay);
    }, [overlayRegistry]);

    const removeOverlay = useCallback((id: string) => {
        overlayRegistry.remove(id);
    }, [overlayRegistry]);

    const remove = useCallback((id: string) => {
        surfaceRegistry.remove(id);
        overlayRegistry.remove(id);
    }, [surfaceRegistry, overlayRegistry]);

    const hasSeparateBackdrop = backdrop !== undefined;
    const context = useMemo(() => ({ providerId, routeSceneProviderId, themeBackdropProviderId, inlineBackdropByDefault, hasSeparateBackdrop, defaultSamplingSource, hostRef, updateSurface, updateOverlay, removeOverlay, remove }), [providerId, routeSceneProviderId, themeBackdropProviderId, inlineBackdropByDefault, hasSeparateBackdrop, defaultSamplingSource, updateSurface, updateOverlay, removeOverlay, remove]);
    const overlayContext = useMemo(() => ({ providerId, updateOverlay, remove }), [providerId, updateOverlay, remove]);
    const recording = active && tokens.enabled;

    return (
        <GlassNativeEngineContext.Provider value={nativeEngine}>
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
                                underlayProviderId={themeBackdrop !== undefined ? themeBackdropProviderId : undefined}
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
                            underlayProviderId={themeBackdrop !== undefined ? themeBackdropProviderId : undefined}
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
        </GlassNativeEngineContext.Provider>
    );
}

function GlassSurfacePortalLayer({ registry, tokens }: { registry: EntryRegistry<SurfaceEntry>; tokens: GlassTokens }) {
    const entries = useRegistrySnapshot(registry);
    const balancedShaderSurfaces = useMemo(() => selectBalancedShaderSurfaces(entries), [entries]);
    const groups = useMemo(() => {
        const list: {
            key: string;
            zIndex: number;
            offsets: readonly SharedValue<number>[];
            routeTransitionX?: SharedValue<number> | null;
            items: [string, SurfaceEntry][];
        }[] = [];
        const byKey = new Map<string, (typeof list)[number]>();
        for (let i = 0; i < entries.length; i += 1) {
            const pair = entries[i];
            const entry = pair[1];
            const routeId = getSharedValueId(entry.routeTransitionX);
            const key = `${entry.zIndex}::${entry.scrollGroupKey}::${routeId}`;
            let group = byKey.get(key);
            if (!group) {
                group = {
                    key,
                    zIndex: entry.zIndex,
                    offsets: entry.scrollOffsets,
                    routeTransitionX: entry.routeTransitionX,
                    items: [],
                };
                byKey.set(key, group);
                list.push(group);
            }
            group.items.push(pair);
        }
        return list;
    }, [entries]);
    if (!tokens.enabled) return null;
    return (
        <View pointerEvents="box-none" style={StyleSheet.absoluteFill}>
            {/* The layer itself must not claim the screen, but its portaled
                above-glass content and explicitly interactive native surfaces
                still need to receive touches. Grouping by scroll scope drives
                every scrolled card in lockstep via one Reanimated worklet instead
                of N per-item worklets on every frame. */}
            {groups.map((group) => {
                const content = group.items.map(([id, entry]) => (
                    <PortalGlassSurface
                        key={id}
                        providerId={entry.samplingProviderId}
                        entry={entry}
                        drawOrder={0}
                        shaderEnabled={tokens.quality === 'high' || (tokens.quality === 'balanced' && balancedShaderSurfaces.has(id))}
                    />
                ));
                if (group.offsets.length === 0 && !group.routeTransitionX) {
                    return (
                        <View key={group.key} pointerEvents="box-none" style={[StyleSheet.absoluteFill, { zIndex: group.zIndex }]}>
                            {content}
                        </View>
                    );
                }
                return (
                    <PortalScrollGroupContainer
                        key={group.key}
                        offsets={group.offsets}
                        routeTransitionX={group.routeTransitionX}
                        zIndex={group.zIndex}
                    >
                        {content}
                    </PortalScrollGroupContainer>
                );
            })}
        </View>
    );
}

const sharedValueGroupIds = new WeakMap<object, number>();
let nextSharedValueGroupId = 1;

function getSharedValueId(value: SharedValue<number> | null | undefined): number {
    if (!value) return 0;
    let id = sharedValueGroupIds.get(value);
    if (id == null) {
        id = nextSharedValueGroupId++;
        sharedValueGroupIds.set(value, id);
    }
    return id;
}

const PortalScrollGroupContainer = React.memo(function PortalScrollGroupContainer({
    offsets,
    routeTransitionX,
    zIndex,
    children,
}: {
    offsets: readonly SharedValue<number>[];
    routeTransitionX?: SharedValue<number> | null;
    zIndex: number;
    children: React.ReactNode;
}) {
    const groupTransformStyle = useAnimatedStyle(() => {
        let scrollY = 0;
        for (let index = 0; index < offsets.length; index += 1) {
            scrollY += offsets[index].value;
        }
        return {
            transform: [
                { translateX: routeTransitionX?.value ?? 0 },
                { translateY: -scrollY },
            ],
        };
    }, [offsets, routeTransitionX]);

    return (
        <Animated.View pointerEvents="box-none" style={[StyleSheet.absoluteFill, groupTransformStyle, { zIndex }]}>
            {children}
        </Animated.View>
    );
});

function GlassRouteOverlayLayer({ registry, enabled }: { registry: EntryRegistry<OverlayEntry>; enabled: boolean }) {
    const entries = useRegistrySnapshot(registry);
    if (!enabled) return null;
    return (
        <View pointerEvents="box-none" style={StyleSheet.absoluteFill}>
            {entries.map(([id, entry]) => <RouteOverlayView key={id} entry={entry} />)}
        </View>
    );
}

const RouteOverlayView = React.memo(function RouteOverlayView({ entry }: { entry: OverlayEntry }) {
    const offsets = entry.scrollOffsets;
    const routeTransitionX = entry.routeTransitionX;
    const scrollTransformStyle = useAnimatedStyle(() => {
        let scrollY = 0;
        if (offsets) {
            for (let index = 0; index < offsets.length; index += 1) {
                scrollY += offsets[index].value;
            }
        }
        return {
            transform: [
                { translateX: routeTransitionX?.value ?? 0 },
                { translateY: -scrollY },
            ],
        };
    }, [offsets, routeTransitionX]);
    const hasScrollOrRoute = (offsets != null && offsets.length > 0) || routeTransitionX != null;
    return (
        <Animated.View pointerEvents="box-none" style={[StyleSheet.absoluteFill, entry.style, { zIndex: entry.zIndex }]}>
            {entry.frame ? (
                <Animated.View
                    pointerEvents="box-none"
                    style={[
                        { position: 'absolute', left: entry.frame.x, top: entry.frame.y, width: entry.frame.width, height: entry.frame.height },
                        hasScrollOrRoute ? scrollTransformStyle : undefined,
                        entry.portalOffsetStyle,
                    ]}
                >
                    {entry.children}
                </Animated.View>
            ) : entry.children}
        </Animated.View>
    );
});

const PortalGlassSurface = React.memo(function PortalGlassSurface({ providerId, entry, drawOrder, shaderEnabled }: { providerId: string; entry: SurfaceEntry; drawOrder: number; shaderEnabled: boolean }) {
    const runtime = useContext(GlassRuntimeContext);
    const opticalProgress = entry.opticalProgress;
    const pointerEvent = entry.pointerEvent;
    const pointerEventValue = entry.pointerEventValue;
    const pointerEventSink = entry.pointerEventSink;
    const valueEvent = entry.valueEvent;
    const valueEventSink = entry.valueEventSink;
    const opticalToggleFraction = entry.opticalToggleFraction;
    const opticalProgressValue = entry.opticalProgressValue;
    const opticalPointX = entry.opticalPointX;
    const opticalPointY = entry.opticalPointY;
    const opticalVelocityX = entry.opticalVelocityX;
    const opticalVelocityY = entry.opticalVelocityY;
    const opticalMotionX = entry.opticalMotionX;
    const opticalMotionY = entry.opticalMotionY;
    const hasAnimatedOptics = Boolean(
        opticalPointX || opticalPointY || opticalVelocityX || opticalVelocityY ||
        opticalProgressValue != null || opticalProgress || opticalToggleFraction ||
        opticalMotionX || opticalMotionY,
    );
    const animatedOptics = useAnimatedProps(() => ({
        interactionVelocityX: opticalVelocityX?.value,
        interactionVelocityY: opticalVelocityY?.value,
        interactionPointX: opticalPointX?.value,
        interactionPointY: opticalPointY?.value,
        interactionProgress: opticalProgressValue ?? opticalProgress?.value ?? 0,
        toggleFraction: opticalToggleFraction?.value ?? 0,
        motionX: opticalMotionX ? Math.max(-1, Math.min(1, opticalMotionX.value / 1800)) : undefined,
        motionY: opticalMotionY ? Math.max(-1, Math.min(1, opticalMotionY.value / 1800)) : undefined,
    }), [opticalPointX, opticalPointY, opticalVelocityX, opticalVelocityY, opticalProgress, pointerEventValue, valueEvent, opticalToggleFraction, opticalProgressValue, opticalMotionX, opticalMotionY]);
    if (!runtime) return null;
    const { tokens, dark, reducedMotion } = runtime;
    // Backdrop glass is drawn in a sibling overlay, above the actual control.
    // Some native render backends still participate in Android hit testing even
    // with pointerEvents="none" on the native view itself, so make the whole
    // portal subtree untargetable for passive lenses. Keep box-none where its
    // React content or an explicitly interactive surface needs to receive input.
    const portalPointerEvents = entry.interactive || entry.portalContent || entry.contentAboveGlass
        ? 'box-none'
        : 'none';
    const material = entry.materialOverrides
        ? { ...tokens.materials[entry.variant], ...entry.materialOverrides }
        : tokens.materials[entry.variant];
    const qualityScale = material.opticsModel === 'referenceParity'
        ? 1
        : tokens.quality === 'high' ? 1.2 : tokens.quality === 'fallback' ? 0.45 : 1;

    if (!shaderEnabled) return <PortalFallbackSurface entry={entry} />;

    const nativeSurface = (
        <NativeBackdropSurface
            providerId={providerId}
            sharedPassZIndex={entry.zIndex}
            sharedPassOrder={drawOrder}
            opticsModel={material.opticsModel}
            shapeMaskText={entry.shapeMaskText}
            shapeMaskFontSize={entry.shapeMaskFontSize}
            shapeMaskFontWeight={entry.shapeMaskFontWeight}
            progressiveBlurIntensity={entry.progressiveBlurIntensity}
            depthEffect={material.referenceDepthEffect ?? false}
            highlightStyle={material.referenceHighlightStyle}
            interactionProfile={material.referenceInteractionProfile}
            contentScaleX={material.referenceContentScaleX}
            contentScaleY={material.referenceContentScaleY}
            sampleOffsetX={material.referenceSampleOffsetX}
            sampleOffsetY={material.referenceSampleOffsetY}
            toggleTrackColorOff={material.referenceToggleTrackColorOff}
            toggleTrackColorOn={material.referenceToggleTrackColorOn}
            toggleTrackWidth={material.referenceToggleTrackWidth}
            toggleTrackHeight={material.referenceToggleTrackHeight}
            toggleSolidBackdropColor={material.referenceToggleSolidBackdropColor}
            brightness={material.brightness ?? 0}
            contrast={material.contrast ?? 1}
            highlightFalloff={material.highlightFalloff ?? 1}
            sdfContrast={material.sdfScaleLens?.contrast}
            sdfBrightness={material.sdfScaleLens?.brightness}
            sdfSaturation={material.sdfScaleLens?.saturation}
            sdfOuterShadowAlpha={material.sdfScaleLens?.outerShadowAlpha}
            sdfOuterShadowBlurRadius={material.sdfScaleLens?.outerShadowBlurRadius}
            sdfOuterShadowOffsetY={material.sdfScaleLens?.outerShadowOffsetY}
            sdfInnerShadowAlpha={material.sdfScaleLens?.innerShadowAlpha}
            sdfInnerShadowExtent={material.sdfScaleLens?.innerShadowExtent}
            cornerRadius={material.radius}
            blurRadius={material.blurRadius * qualityScale}
            refractionHeight={material.refractionHeight * qualityScale}
            refractionAmount={material.refractionAmount * qualityScale}
            bodyRefractionAmount={(material.refractionBodyAmount ?? 2.5) * qualityScale}
            interactionProgress={opticalProgressValue ?? 0}
            // The pointer stream must be a real prop, not only an animated one:
            // Reanimated's animatedProps path does not reach an Expo Modules view's
            // prop setter, so a gesture sent only there is silently dropped and the
            // native driver never sees a single event.
            pointerEvent={entry.pointerEventValue}
            pointerEventSink={pointerEventSink}
            valueEvent={entry.valueEvent}
            valueEventSink={valueEventSink}
            saturation={material.saturation}
            chromaticAberration={material.opticsModel === 'referenceParity' || tokens.quality === 'high' || entry.variant === 'tabSelectionLens'
                ? material.chromaticAberration
                : 0}
            highlightAlpha={material.highlightAlpha}
            highlightWidth={material.highlightWidth}
            lightAngle={material.highlightAngle ?? 45}
            highlightColor={material.highlightColor ? (dark ? material.highlightColor.dark : material.highlightColor.light) : undefined}
            tintAlpha={material.tintAlpha ?? 1}
            specularStrength={material.specularStrength ?? 1}
            fresnelStrength={material.fresnelStrength ?? 0.85}
            innerShadowStrength={material.innerShadowStrength ?? (material.opticsModel === 'referenceParity' ? 0 : 0.18)}
            shadowOpacity={material.shadowOpacity ?? (material.opticsModel === 'referenceParity' ? 0 : 0.1)}
            shadowRadius={material.shadowRadius ?? (material.opticsModel === 'referenceParity' ? 0 : 24)}
            shadowOffsetY={material.shadowOffsetY ?? (material.opticsModel === 'referenceParity' ? 0 : 4)}
            tint={entry.tintColor ?? (dark ? tokens.tint.dark : tokens.tint.light)}
            surfaceColor={material.surfaceColor ? (dark ? material.surfaceColor.dark : material.surfaceColor.light) : undefined}
            interactive={entry.interactive && tokens.interaction.enabled && !reducedMotion}
            pointerEvents={entry.interactive && tokens.interaction.enabled && !reducedMotion ? 'auto' : 'none'}
            continuous={entry.continuous}
            sharedSource={entry.sharedSource}
            captureProbe={entry.captureProbe}
            motionX={undefined}
            motionY={undefined}
            displacementOnlyDebug={entry.displacementOnlyDebug}
            syncContentTransform={entry.syncContentTransform}
            animatedProps={hasAnimatedOptics ? animatedOptics : undefined}
            style={[
                styles.nativeSurface,
                entry.placement === 'layout'
                    ? StyleSheet.absoluteFill
                    : { width: entry.frame.width > 0 ? entry.frame.width : undefined },
                { borderRadius: material.radius },
            ]}
        />
    );

    if (entry.placement === 'bottom' || entry.placement === 'center') {
        const hasMotion = entry.animatedStyle != null || entry.portalOffsetStyle != null;
        if (!hasMotion) {
            return (
                <View
                    pointerEvents={portalPointerEvents}
                    style={[
                        StyleSheet.absoluteFill,
                        entry.placement === 'center' ? styles.centerPlacement : styles.bottomPlacement,
                        entry.placement === 'bottom' && entry.bottomInset != null ? { paddingBottom: entry.bottomInset } : undefined,
                    ]}
                >
                    {nativeSurface}
                </View>
            );
        }
        return (
            <Animated.View
                pointerEvents={portalPointerEvents}
                style={[
                    StyleSheet.absoluteFill,
                    entry.placement === 'center' ? styles.centerPlacement : styles.bottomPlacement,
                    entry.placement === 'bottom' && entry.bottomInset != null ? { paddingBottom: entry.bottomInset } : undefined,
                    entry.animatedStyle,
                    entry.portalOffsetStyle,
                ]}
            >
                {nativeSurface}
            </Animated.View>
        );
    }

    const portalContent = entry.portalContent && entry.placement === 'layout' ? (
        <View
            pointerEvents="box-none"
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={[StyleSheet.absoluteFill, styles.portalContentOverlay, { borderRadius: material.radius }]}
        >
            {entry.portalContent}
        </View>
    ) : null;

    const innerContent = (
        <>
            {nativeSurface}
            {entry.contentAboveGlass && entry.content ? (
                <View
                    pointerEvents="box-none"
                    style={[StyleSheet.absoluteFill, { borderRadius: material.radius }, styles.contentAboveGlass]}
                >
                    <View style={entry.contentStyle}>{entry.content}</View>
                </View>
            ) : null}
            {portalContent}
        </>
    );

    const hasMotion = (entry.positioning === 'floating' && entry.animatedStyle != null) || entry.portalOffsetStyle != null;
    if (!hasMotion) {
        return (
            <View
                pointerEvents={portalPointerEvents}
                collapsable={!entry.syncContentTransform}
                style={[
                    styles.portalSurface,
                    { left: entry.frame.x, top: entry.frame.y, width: entry.frame.width, height: entry.frame.height },
                ]}
            >
                {innerContent}
            </View>
        );
    }

    return (
        <Animated.View
            pointerEvents={portalPointerEvents}
            collapsable={!entry.syncContentTransform}
            style={[
                styles.portalSurface,
                { left: entry.frame.x, top: entry.frame.y, width: entry.frame.width, height: entry.frame.height },
                entry.positioning === 'floating' ? entry.animatedStyle : undefined,
                entry.portalOffsetStyle,
            ]}
        >
            {innerContent}
        </Animated.View>
    );
});

const PortalFallbackSurface = React.memo(function PortalFallbackSurface({ entry }: { entry: SurfaceEntry }) {
    const runtime = useContext(GlassRuntimeContext);
    if (!runtime) return null;
    const { tokens, dark } = runtime;
    const portalPointerEvents = entry.interactive || entry.portalContent || entry.contentAboveGlass
        ? 'box-none'
        : 'none';
    const material = tokens.materials[entry.variant];
    const fallbackSurface = (
        <View
            pointerEvents="none"
            style={[
                styles.fallbackSurface,
                entry.placement === 'layout'
                    ? StyleSheet.absoluteFill
                    : { width: entry.frame.width > 0 ? entry.frame.width : undefined },
                {
                    backgroundColor: dark ? tokens.fallbackTint.dark : tokens.fallbackTint.light,
                    borderColor: dark ? tokens.fallbackBorder.dark : tokens.fallbackBorder.light,
                    borderRadius: material.radius,
                },
            ]}
        >
        </View>
    );

    if (entry.placement === 'bottom' || entry.placement === 'center') {
        return (
            <Animated.View
                pointerEvents={portalPointerEvents}
                style={[
                    StyleSheet.absoluteFill,
                    entry.placement === 'center' ? styles.centerPlacement : styles.bottomPlacement,
                    entry.placement === 'bottom' && entry.bottomInset != null ? { paddingBottom: entry.bottomInset } : undefined,
                    entry.animatedStyle,
                    entry.portalOffsetStyle,
                ]}
            >
                {fallbackSurface}
            </Animated.View>
        );
    }

    return (
        <Animated.View
            pointerEvents={portalPointerEvents}
            style={[
                styles.portalSurface,
                { left: entry.frame.x, top: entry.frame.y, width: entry.frame.width, height: entry.frame.height },
                entry.animatedStyle,
                entry.portalOffsetStyle,
            ]}
        >
            {fallbackSurface}
        </Animated.View>
    );
});

export interface GlassSurfaceProps {
    variant?: GlassVariant;
    /** Surface purpose used by the shared local renderer policy. */
    surfaceRole?: GlassSurfaceRole;
    /** Semantic placement role. The parent owns actual layout and coordinates. */
    positioning?: 'inFlow' | 'floating';
    /** Optical sampling source. Backdrop sampling is explicitly opt-in. */
    sampling?: 'local' | 'backdrop';
    /** Select live route content for bars or the stable ThemeBackdrop for sheets. */
    samplingSource?: GlassSamplingSource;
    /** Optional per-surface hue tint, separate from the material surface-color overlay. */
    tintColor?: ColorValue;
    /** Content drawn above a portaled glass body, such as a control label. */
    portalContent?: React.ReactNode;
    /** Touch/accessibility content hosted above the glass portal's native view. */
    portalInteractionContent?: React.ReactNode;
    /**
     * `aboveGlass` keeps the children out of the scene the glass samples, so a
     * content-bearing surface refracts what is behind it instead of its own text.
     * The surface must then size itself; children no longer drive its height.
     */
    contentPlacement?: 'inFlow' | 'aboveGlass';
    /** Passive layout placeholder for stateful content mounted above the glass. */
    measurementContent?: React.ReactNode;
    /** Draw the optical backing in place beneath its ordinary route children. */
    inlineBackdrop?: boolean;
    /** Keep intrinsic content height for inline backdrops with no fixed parent height. */
    intrinsicInlineBackdrop?: boolean;
    /** @deprecated Use sampling; kept for source compatibility. */
    renderMode?: 'local' | 'backdrop';
    pointerEvents?: ViewProps['pointerEvents'];
    interactive?: boolean;
    /** Request fresh backdrop frames while this surface is mounted. */
    continuous?: boolean;
    /** Sample the provider's shared recording instead of a per-consumer crop. */
    sharedSource?: boolean;
    /** Experimental: capture the provider scene to a texture once per frame. */
    captureProbe?: boolean;
    /** UI-thread optical morph shared with native AGSL uniforms. */
    opticalProgress?: SharedValue<number>;
    /** Pointer event stream for the native motion driver; it owns the spring. */
    pointerEvent?: SharedValue<string>;
    /** The same stream as plain state; this is what the native prop receives. */
    pointerEventValue?: string;
    /** Direct native path for pointer samples that should not rerender portal surfaces. */
    pointerEventSink?: GlassPointerEventSink;
    /** Knob value stream for value-driven lenses; see useGlassKnobMotion. */
    valueEvent?: string;
    /** Direct native path for knob values that should not rerender portal surfaces. */
    valueEventSink?: GlassValueEventSink;
    /** Live thumb fraction for CombinedBackdrop controls such as Toggle. */
    opticalToggleFraction?: SharedValue<number>;
    /** Controlled static progress for deterministic reference snapshots. */
    opticalProgressValue?: number;
    /** UI-thread pointer location in local dp for the reference press highlight. */
    opticalPointX?: SharedValue<number>;
    opticalPointY?: SharedValue<number>;
    /** UI-thread pointer velocity in local dp/s for the reference release spring. */
    opticalVelocityX?: SharedValue<number>;
    opticalVelocityY?: SharedValue<number>;
    /** UI-thread horizontal velocity in dp/s, forwarded without React renders. */
    opticalMotionX?: SharedValue<number>;
    /** UI-thread vertical velocity in dp/s, forwarded without React renders. */
    opticalMotionY?: SharedValue<number>;
    /** UI-thread motion applied only when the procedural local renderer is used. */
    fallbackAnimatedStyle?: AnimatedStyle<ViewStyle>;
    /** Native material overrides, primarily used by the optical debug screen. */
    materialOverrides?: Partial<GlassMaterialTokens>;
    /** Text silhouette sampled as an SDF mask for custom glass lettering (Android core). */
    shapeMaskText?: string;
    shapeMaskFontSize?: number;
    shapeMaskFontWeight?: number;
    /** Alpha-mask reference blur from opaque at the top to clear at the bottom. */
    progressiveBlurIntensity?: number;
    /** Show only the re-sampled backdrop, with tint and lighting removed. */
    displacementOnlyDebug?: boolean;
    /** Mirror native interaction transforms onto non-glass sibling foreground content. */
    syncContentTransform?: boolean;
    /** Explicitly sample a specific native backdrop provider (e.g. a parent underlay behind a nested capture source). */
    providerIdOverride?: string | null;
    style?: StyleProp<ViewStyle>;
    contentStyle?: StyleProp<ViewStyle>;
    /** Observe the measured surface bounds without replacing portal measurement. */
    onLayout?: ViewProps['onLayout'];
    animatedStyle?: AnimatedStyle<ViewStyle>;
    /** UI-thread translation for the portaled backing, independent of its measured frame. */
    portalTranslateX?: SharedValue<number>;
    /** UI-thread vertical translation for both the portaled lens and its hit target. */
    portalTranslateY?: SharedValue<number>;
    /** UI-thread horizontal scale for the portaled backing, independent of layout measurement. */
    portalScaleX?: SharedValue<number>;
    /** UI-thread vertical scale for the portaled backing, independent of layout measurement. */
    portalScaleY?: SharedValue<number>;
    placement?: 'layout' | 'bottom' | 'center';
    bottomInset?: number;
    zIndex?: number;
    /**
     * Explicit surface rect in window coordinates.
     *
     * `measureInWindow` is not reliable for a view that lives inside the
     * floating glass overlay on Fabric: the tab bar shell measured itself at
     * (16,169)dp while the bar sat at the bottom of the screen, which put an
     * empty 344x55dp glass panel under the search bar and robbed the bar of its
     * own shell. Callers that already know their geometry pass it here instead.
     */
    frameOverride?: { x: number; y: number; width: number; height: number } | null;
    placeholderChildren?: React.ReactNode;
    children?: React.ReactNode;
}

/** Theme-driven glass material. Callers select a role; all optical settings live in AppTheme. */
export const GlassSurface = React.memo(function GlassSurface({
    variant = 'surface',
    surfaceRole = 'staticGroup',
    positioning,
    sampling,
    samplingSource,
    tintColor,
    portalContent,
    portalInteractionContent,
    contentPlacement = 'inFlow',
    measurementContent,
    inlineBackdrop,
    intrinsicInlineBackdrop = false,
    renderMode,
    pointerEvents,
    interactive = false,
    continuous = false,
    sharedSource = false,
    captureProbe = false,
    opticalProgress,
    pointerEvent,
    pointerEventValue,
    pointerEventSink,
    valueEvent,
    valueEventSink,
    opticalToggleFraction,
    opticalProgressValue,
    opticalPointX,
    opticalPointY,
    opticalVelocityX,
    opticalVelocityY,
    opticalMotionX,
    opticalMotionY,
    fallbackAnimatedStyle,
    materialOverrides,
    shapeMaskText,
    shapeMaskFontSize = 0,
    shapeMaskFontWeight = 700,
    progressiveBlurIntensity = 0,
    displacementOnlyDebug = false,
    syncContentTransform = false,
    providerIdOverride = null,
    style,
    contentStyle,
    onLayout: onLayoutProp,
    animatedStyle,
    portalTranslateX,
    portalTranslateY,
    portalScaleX,
    portalScaleY,
    placement = 'layout',
    bottomInset,
    zIndex = 1,
    children,
    frameOverride,
}: GlassSurfaceProps) {
    const runtime = useContext(GlassRuntimeContext);
    const host = useContext(GlassHostContext);
    const captureSourceProviderId = useContext(GlassCaptureSourceContext);
    const scopeActive = useContext(GlassScopeActiveContext);
    const routeTransitionX = useContext(GlassRouteTransitionContext);
    const portalScroll = useContext(GlassPortalScrollContext);
    const measureOnly = useContext(GlassMeasureOnlyContext);
    const hasPortalMotion = portalTranslateX != null || portalTranslateY != null || portalScaleX != null || portalScaleY != null;
    const portalOffsetStyle = useAnimatedStyle(() => ({
        transform: [
            ...(portalTranslateX ? [{ translateX: portalTranslateX.value }] : []),
            ...(portalTranslateY ? [{ translateY: portalTranslateY.value }] : []),
            ...(portalScaleX ? [{ scaleX: portalScaleX.value }] : []),
            ...(portalScaleY ? [{ scaleY: portalScaleY.value }] : []),
        ],
    }), [portalTranslateX, portalTranslateY, portalScaleX, portalScaleY]);
    const resolvedPositioning = positioning ?? (renderMode === 'backdrop' ? 'floating' : 'inFlow');
    const themeMaterial = runtime?.tokens.materials[variant];
    const referenceParity = themeMaterial?.opticsModel === 'referenceParity';
    // Sampling and optics are independent. An explicit `sampling` prop always wins;
    // opticsModel only supplies the default for surfaces that never expressed a
    // preference. Before 2026-11-15 a referenceParity material silently promoted
    // every local surface into a real backdrop consumer, which overrode Hyper UI's
    // `sampling="local"` cards and made the local strategy unreachable.
    const resolvedSampling = sampling ?? (renderMode ?? (referenceParity
        ? 'backdrop'
        : resolvedPositioning === 'floating' ? 'backdrop' : 'local'));
    const resolvedSamplingSource = samplingSource ?? host?.defaultSamplingSource ?? 'routeScene';
    const resolvedSamplingProviderId = providerIdOverride != null
        ? providerIdOverride
        : resolvedSamplingSource === 'themeBackdrop'
            ? host?.themeBackdropProviderId
            : captureSourceProviderId ?? host?.routeSceneProviderId ?? host?.themeBackdropProviderId;
    // A routeScene provider records route content. Keep its consumers outside
    // that source tree or the RenderNode can sample itself recursively.
    // Inline rendering remains valid when it samples the separate theme
    // backdrop provider (including the routeScene fallback without a scope)
    // or an explicit parent/underlay providerIdOverride outside the inner capture scope.
    const samplesOwnCaptureSource = captureSourceProviderId !== null && (
        providerIdOverride != null
            ? providerIdOverride === captureSourceProviderId
            : resolvedSamplingSource === 'routeScene'
    );
    // With a separate `backdrop` the route tree is already a sibling above the
    // capture source, so an in-flow surface can sample it directly through the
    // inline path. That removes the per-surface measureInWindow bridge round
    // trips, the portal re-render and the duplicate hidden measure tree.
    const flatSurfaceStyle = StyleSheet.flatten(style) as { height?: unknown } | undefined;
    const autoInlineBackdrop = inlineBackdrop === undefined &&
        host?.hasSeparateBackdrop === true &&
        !samplesOwnCaptureSource &&
        resolvedPositioning === 'inFlow' &&
        placement === 'layout' &&
        portalContent == null &&
        portalInteractionContent == null &&
        frameOverride == null &&
        zIndex <= 1 &&
        !hasPortalMotion;
    const resolvedInlineBackdrop = (inlineBackdrop ?? (autoInlineBackdrop || host?.inlineBackdropByDefault === true)) &&
        !samplesOwnCaptureSource;
    const resolvedIntrinsicInlineBackdrop = intrinsicInlineBackdrop ||
        (autoInlineBackdrop && typeof flatSurfaceStyle?.height !== 'number');
    const contentAboveGlass = contentPlacement === 'aboveGlass' && resolvedSampling === 'backdrop';
    const resolvedRenderMode = runtime?.tokens.enabled && resolvedSampling === 'backdrop' && Platform.OS === 'android' && host && runtime.tokens.quality !== 'fallback'
        ? 'backdrop'
        : 'local';
    const id = useId();
    const viewRef = useRef<View>(null);
    const [frame, setFrame] = useState<SurfaceFrame | null>(null);

    const measure = useCallback(() => {
        if (resolvedInlineBackdrop) return;
        const view = viewRef.current;
        const hostNode = host?.hostRef.current;
        if (!view || !hostNode) return;
        if (findNodeHandle(view) == null || findNodeHandle(hostNode) == null) return;

        // Native-stack/Fabric can place a route view in a different native
        // branch from the app-level glass host. measureLayout requires a true
        // native ancestor and silently loses the surface when that is false.
        // Same-window coordinates work across those branches and map directly
        // to the full-screen sibling overlay.
        view.measureInWindow((viewX, viewY, width, height) => {
            hostNode.measureInWindow((hostX, hostY) => {
                // measureInWindow includes the route container's transform.
                // Keep the registered base frame untransformed, then apply that
                // same shared value to the host-level glass overlay below.
                const scrollOffsetY = portalScroll.offsets.reduce((offset, value) => offset + value.value, 0);
                const next = {
                    x: viewX - hostX - (routeTransitionX?.value ?? 0),
                    y: viewY - hostY + scrollOffsetY,
                    width,
                    height,
                };
                setFrame((current) => current && current.x === next.x && current.y === next.y && current.width === width && current.height === height
                    ? current
                    : next);
            });
        });
    }, [host, portalScroll.offsets, routeTransitionX, resolvedInlineBackdrop]);

    const onLayout = useCallback((event: LayoutChangeEvent) => {
        measure();
        onLayoutProp?.(event);
    }, [measure, onLayoutProp]);

    useEffect(() => {
        measure();
    }, [measure, portalScroll.layoutRevision]);

    useEffect(() => () => host?.remove(id), [host, id]);

    useEffect(() => {
        if (!host) return;
        if (measureOnly || !scopeActive || !runtime?.tokens.enabled || resolvedRenderMode !== 'backdrop' || resolvedInlineBackdrop || !frame || frame.width <= 0 || frame.height <= 0) {
            host.remove(id);
            return;
        }
        const publishedFrame = frameOverride
            ? { x: frameOverride.x, y: frameOverride.y, width: frameOverride.width, height: frameOverride.height }
            : frame;
        host.updateSurface(id, {
            frame: publishedFrame,
            positioning: resolvedPositioning,
            samplingSource: resolvedSamplingSource,
            captureProbe,
            samplingProviderId: resolvedSamplingProviderId ?? host.themeBackdropProviderId,
            tintColor,
            portalContent,
            contentAboveGlass: contentAboveGlass && resolvedRenderMode === 'backdrop' && !resolvedInlineBackdrop,
            sharedSource,
            content: contentAboveGlass ? children : undefined,
            contentStyle: contentAboveGlass ? contentStyle : undefined,
            variant,
            interactive,
            continuous,
            opticalProgress,
            scrollGroupKey: portalScroll.offsets.length > 0 ? portalScroll.groupKey : '',
            scrollOffsets: portalScroll.offsets,
            routeTransitionX,
            portalOffsetStyle: hasPortalMotion ? portalOffsetStyle : undefined,
            portalTranslateX,
            portalTranslateY,
            portalScaleX,
            portalScaleY,
            pointerEvent,
            pointerEventValue,
            pointerEventSink,
            valueEvent,
            valueEventSink,
            opticalToggleFraction,
            opticalProgressValue,
            opticalPointX,
            opticalPointY,
            opticalVelocityX,
            opticalVelocityY,
            opticalMotionX,
            opticalMotionY,
            materialOverrides,
            shapeMaskText,
            shapeMaskFontSize,
            shapeMaskFontWeight,
            progressiveBlurIntensity,
            displacementOnlyDebug,
            syncContentTransform,
            animatedStyle,
            placement,
            bottomInset,
            zIndex,
        });
        if (portalInteractionContent) {
            host.updateOverlay(id, {
                children: portalInteractionContent,
                frame: publishedFrame,
                scrollOffsets: portalScroll.offsets.length > 0 ? portalScroll.offsets : undefined,
                routeTransitionX,
                portalOffsetStyle: hasPortalMotion ? portalOffsetStyle : undefined,
                zIndex: 10000 + zIndex,
            });
        } else {
            host.removeOverlay(id);
        }
    }, [measureOnly, scopeActive, runtime?.tokens.enabled, resolvedRenderMode, resolvedInlineBackdrop, host, id, frame, frameOverride, resolvedPositioning, resolvedSamplingSource, resolvedSamplingProviderId, tintColor, portalContent, portalInteractionContent, contentAboveGlass, children, variant, interactive, continuous, sharedSource, captureProbe, opticalProgress, routeTransitionX, portalScroll.offsets, portalScroll.groupKey, hasPortalMotion, portalOffsetStyle, portalTranslateX, portalTranslateY, portalScaleX, portalScaleY, pointerEvent, pointerEventValue, pointerEventSink, valueEvent, valueEventSink, opticalToggleFraction, opticalProgressValue, opticalPointX, opticalPointY, opticalVelocityX, opticalVelocityY, opticalMotionX, opticalMotionY, materialOverrides, shapeMaskText, shapeMaskFontSize, shapeMaskFontWeight, progressiveBlurIntensity, displacementOnlyDebug, syncContentTransform, animatedStyle, placement, bottomInset, zIndex]);

    if (measureOnly) {
        return (
            <View pointerEvents="none" style={style}>
                <View style={resolvedInlineBackdrop ? (resolvedIntrinsicInlineBackdrop ? styles.inlineBackdropIntrinsicSurface : styles.inlineBackdropSurface) : undefined}>
                    <View style={[contentAboveGlass || resolvedIntrinsicInlineBackdrop ? styles.portalContentIntrinsic : placement === 'layout' ? styles.portalContentLayout : styles.portalContentWrap, contentStyle]}>
                        {children}
                    </View>
                </View>
            </View>
        );
    }

    if (!runtime?.tokens.enabled) {
        return <Animated.View style={[style, animatedStyle, hasPortalMotion ? portalOffsetStyle : undefined, fallbackAnimatedStyle]}><View style={contentStyle}>{children}</View></Animated.View>;
    }

    // Keep inline renderers and their foreground subtrees mounted across page
    // activation. Replacing this branch with LocalGlassSurface rebuilt text,
    // gestures and native renderers on every tab selection. Hidden native
    // lenses are INVISIBLE; portaled surfaces still unpublish below so another
    // page can never paint a hidden page's pill.
    // The inline path samples a provider id directly and needs no host, so it must
    // be checked before the host guard. Ordered the other way, a provider that
    // supplies no backdrop recorder could never reach its own inline material:
    // every surface fell through to the local renderer and no native view, no
    // motion driver and no press animation was ever created.
    if (resolvedInlineBackdrop) {
        return (
            <Animated.View pointerEvents={pointerEvents} onLayout={onLayoutProp} style={[style, animatedStyle, hasPortalMotion ? portalOffsetStyle : undefined]}>
                <InlineBackdropSurface
                    renderingEnabled={scopeActive}
                    providerId={resolvedSamplingProviderId ?? ''}
                    variant={variant}
                    tintColor={tintColor}
                    interactive={interactive}
                    continuous={continuous}
                    sharedSource={sharedSource}
                    captureProbe={captureProbe}
                    opticalProgress={opticalProgress}
                    pointerEvent={pointerEvent}
                    pointerEventValue={pointerEventValue}
                    pointerEventSink={pointerEventSink}
                    valueEventSink={valueEventSink}
                    valueEvent={valueEvent}
                    opticalToggleFraction={opticalToggleFraction}
                    opticalPointX={opticalPointX}
                    opticalPointY={opticalPointY}
                    opticalVelocityX={opticalVelocityX}
                    opticalVelocityY={opticalVelocityY}
                    opticalMotionX={opticalMotionX}
                    opticalMotionY={opticalMotionY}
                    materialOverrides={materialOverrides}
                    displacementOnlyDebug={displacementOnlyDebug}
                    syncContentTransform={syncContentTransform}
                    intrinsicLayout={resolvedIntrinsicInlineBackdrop}
                    contentStyle={contentStyle}
                    placement={placement}
                >
                    {children}
                </InlineBackdropSurface>
            </Animated.View>
        );
    }

    if (resolvedRenderMode === 'local' || !host || !scopeActive) {
        return (
            <LocalGlassSurface
                variant={variant}
                surfaceRole={surfaceRole}
                style={style}
                contentStyle={contentStyle}
                animatedStyle={hasPortalMotion ? portalOffsetStyle : animatedStyle}
                fallbackAnimatedStyle={fallbackAnimatedStyle}
                pointerEvents={pointerEvents}
                onLayout={onLayout}
            >
                {children}
            </LocalGlassSurface>
        );
    }

    return (
        <Animated.View
            ref={viewRef}
            collapsable={false}
            pointerEvents={pointerEvents}
            onLayout={onLayout}
            style={[style, animatedStyle, styles.measureOnly]}
        >
            <View style={[contentAboveGlass ? styles.portalContentIntrinsic : placement === 'layout' ? styles.portalContentLayout : styles.portalContentWrap, contentStyle]}>
                {contentAboveGlass ? (
                    // The visible copy lives in the overlay; this one only exists
                    // so a content-sized surface still measures. alpha 0 keeps it
                    // out of the recorded scene, which is the whole point.
                    <View
                        pointerEvents="none"
                        accessible={false}
                        accessibilityElementsHidden
                        importantForAccessibility="no-hide-descendants"
                        style={[styles.contentAboveGlassMeasure, { opacity: 0 }]}
                    >
                        <GlassMeasureOnlyContext.Provider value={true}>
                            {measurementContent ?? children}
                        </GlassMeasureOnlyContext.Provider>
                    </View>
                ) : children}
            </View>
        </Animated.View>
    );
});

const InlineBackdropSurface = React.memo(function InlineBackdropSurface({
    renderingEnabled,
    providerId,
    variant,
    tintColor,
    interactive,
    continuous,
    sharedSource,
    captureProbe,
    opticalProgress,
    pointerEvent,
    pointerEventValue,
    pointerEventSink,
    valueEventSink,
    valueEvent,
    opticalToggleFraction,
    opticalPointX,
    opticalPointY,
    opticalVelocityX,
    opticalVelocityY,
    opticalMotionX,
    opticalMotionY,
    materialOverrides,
    displacementOnlyDebug,
    syncContentTransform,
    intrinsicLayout,
    contentStyle,
    placement,
    children,
}: {
    renderingEnabled: boolean;
    providerId: string;
    variant: GlassVariant;
    tintColor?: ColorValue;
    interactive: boolean;
    continuous: boolean;
    opticalProgress?: SharedValue<number>;
    /** Pointer event stream for the native motion driver; it owns the spring. */
    pointerEvent?: SharedValue<string>;
    /** The same stream as plain state; this is what the native prop receives. */
    pointerEventValue?: string;
    /** Direct native path for pointer samples that should not rerender inline surfaces. */
    pointerEventSink?: GlassPointerEventSink;
    /** Knob value stream for value-driven lenses; see useGlassKnobMotion. */
    valueEvent?: string;
    /** Direct native path for knob values that should not rerender portal surfaces. */
    valueEventSink?: GlassValueEventSink;
    opticalToggleFraction?: SharedValue<number>;
    opticalPointX?: SharedValue<number>;
    opticalPointY?: SharedValue<number>;
    opticalVelocityX?: SharedValue<number>;
    opticalVelocityY?: SharedValue<number>;
    opticalMotionX?: SharedValue<number>;
    opticalMotionY?: SharedValue<number>;
    materialOverrides?: Partial<GlassMaterialTokens>;
    displacementOnlyDebug: boolean;
    syncContentTransform?: boolean;
    intrinsicLayout: boolean;
    sharedSource?: boolean;
    captureProbe?: boolean;
    contentStyle?: StyleProp<ViewStyle>;
    placement: 'layout' | 'bottom' | 'center';
    children?: React.ReactNode;
}) {
    const runtime = useContext(GlassRuntimeContext);
    const hasAnimatedOptics = Boolean(
        opticalPointX || opticalPointY || opticalVelocityX || opticalVelocityY ||
        opticalProgress || opticalToggleFraction || opticalMotionX || opticalMotionY,
    );
    const animatedOptics = useAnimatedProps(() => ({
        interactionVelocityX: opticalVelocityX?.value,
        interactionVelocityY: opticalVelocityY?.value,
        interactionPointX: opticalPointX?.value,
        interactionPointY: opticalPointY?.value,
        interactionProgress: opticalProgress?.value ?? 0,
        toggleFraction: opticalToggleFraction?.value ?? 0,
        motionX: opticalMotionX ? Math.max(-1, Math.min(1, opticalMotionX.value / 1800)) : undefined,
        motionY: opticalMotionY ? Math.max(-1, Math.min(1, opticalMotionY.value / 1800)) : undefined,
    }), [opticalPointX, opticalPointY, opticalVelocityX, opticalVelocityY, opticalProgress, pointerEventValue, valueEvent, opticalToggleFraction, opticalMotionX, opticalMotionY]);
    if (!runtime) return <>{children}</>;
    const { tokens, dark, reducedMotion } = runtime;
    const material = materialOverrides
        ? { ...tokens.materials[variant], ...materialOverrides }
        : tokens.materials[variant];
    const qualityScale = material.opticsModel === 'referenceParity'
        ? 1
        : tokens.quality === 'high' ? 1.2 : tokens.quality === 'fallback' ? 0.45 : 1;
    return (
        <View collapsable={!syncContentTransform} style={intrinsicLayout ? styles.inlineBackdropIntrinsicSurface : styles.inlineBackdropSurface}>
            <NativeBackdropSurface
                renderingEnabled={renderingEnabled}
                providerId={providerId}
                opticsModel={material.opticsModel}
                depthEffect={material.referenceDepthEffect ?? false}
                highlightStyle={material.referenceHighlightStyle}
                interactionProfile={material.referenceInteractionProfile}
                contentScaleX={material.referenceContentScaleX}
                contentScaleY={material.referenceContentScaleY}
                sampleOffsetX={material.referenceSampleOffsetX}
                sampleOffsetY={material.referenceSampleOffsetY}
                toggleTrackColorOff={material.referenceToggleTrackColorOff}
                toggleTrackColorOn={material.referenceToggleTrackColorOn}
                toggleTrackWidth={material.referenceToggleTrackWidth}
                toggleTrackHeight={material.referenceToggleTrackHeight}
                toggleSolidBackdropColor={material.referenceToggleSolidBackdropColor}
                brightness={material.brightness ?? 0}
                contrast={material.contrast ?? 1}
                highlightFalloff={material.highlightFalloff ?? 1}
                sdfContrast={material.sdfScaleLens?.contrast}
                sdfBrightness={material.sdfScaleLens?.brightness}
                sdfSaturation={material.sdfScaleLens?.saturation}
                sdfOuterShadowAlpha={material.sdfScaleLens?.outerShadowAlpha}
                sdfOuterShadowBlurRadius={material.sdfScaleLens?.outerShadowBlurRadius}
                sdfOuterShadowOffsetY={material.sdfScaleLens?.outerShadowOffsetY}
                sdfInnerShadowAlpha={material.sdfScaleLens?.innerShadowAlpha}
                sdfInnerShadowExtent={material.sdfScaleLens?.innerShadowExtent}
                cornerRadius={material.radius}
                blurRadius={material.blurRadius * qualityScale}
                refractionHeight={material.refractionHeight * qualityScale}
                refractionAmount={material.refractionAmount * qualityScale}
                bodyRefractionAmount={(material.refractionBodyAmount ?? 2.5) * qualityScale}
                interactionProgress={0}
                pointerEvent={pointerEventValue}
                pointerEventSink={pointerEventSink}
                valueEventSink={valueEventSink}
                valueEvent={valueEvent}
                saturation={material.saturation}
                chromaticAberration={material.opticsModel === 'referenceParity' || tokens.quality === 'high' || variant === 'tabSelectionLens' ? material.chromaticAberration : 0}
                highlightAlpha={material.highlightAlpha}
                highlightWidth={material.highlightWidth}
                lightAngle={material.highlightAngle ?? 45}
                highlightColor={material.highlightColor ? (dark ? material.highlightColor.dark : material.highlightColor.light) : undefined}
                tintAlpha={material.tintAlpha ?? 1}
                specularStrength={material.specularStrength ?? 1}
                fresnelStrength={material.fresnelStrength ?? 0.85}
                innerShadowStrength={material.innerShadowStrength ?? (material.opticsModel === 'referenceParity' ? 0 : 0.18)}
                shadowOpacity={material.shadowOpacity ?? (material.opticsModel === 'referenceParity' ? 0 : 0.1)}
                shadowRadius={material.shadowRadius ?? (material.opticsModel === 'referenceParity' ? 0 : 24)}
                shadowOffsetY={material.shadowOffsetY ?? (material.opticsModel === 'referenceParity' ? 0 : 4)}
                tint={tintColor ?? (dark ? tokens.tint.dark : tokens.tint.light)}
                surfaceColor={material.surfaceColor ? (dark ? material.surfaceColor.dark : material.surfaceColor.light) : undefined}
                interactive={interactive && tokens.interaction.enabled && !reducedMotion}
                continuous={continuous}
                sharedSource={sharedSource}
                captureProbe={captureProbe}
                displacementOnlyDebug={displacementOnlyDebug}
                syncContentTransform={syncContentTransform}
                animatedProps={hasAnimatedOptics ? animatedOptics : undefined}
                pointerEvents={interactive ? undefined : 'none'}
                style={[StyleSheet.absoluteFill, { borderRadius: material.radius }]}
            />
            <View style={[intrinsicLayout ? styles.portalContentIntrinsic : placement === 'layout' ? styles.portalContentLayout : styles.portalContentWrap, contentStyle]}>
                {children}
            </View>
        </View>
    );
});

function LocalGlassSurface({
    variant,
    surfaceRole,
    style,
    contentStyle,
    animatedStyle,
    fallbackAnimatedStyle,
    pointerEvents,
    onLayout,
    children,
}: Pick<GlassSurfaceProps, 'variant' | 'surfaceRole' | 'style' | 'contentStyle' | 'animatedStyle' | 'fallbackAnimatedStyle' | 'pointerEvents' | 'onLayout' | 'children'>) {
    const runtime = useContext(GlassRuntimeContext);
    if (!runtime?.tokens.enabled) return <Animated.View onLayout={onLayout} style={[style, animatedStyle, fallbackAnimatedStyle]}><View style={contentStyle}>{children}</View></Animated.View>;
    const { tokens, dark } = runtime;
    const material: GlassMaterialTokens = tokens.materials[variant ?? 'surface'];
    const fallback = tokens.quality === 'fallback';
    return (
        <Animated.View
            pointerEvents={pointerEvents}
            onLayout={onLayout}
            style={[styles.localSurface, { borderRadius: material.radius, backgroundColor: 'transparent' }, style, animatedStyle, fallbackAnimatedStyle]}
        >
            {fallback ? (
                <View
                    pointerEvents="none"
                    style={[
                        StyleSheet.absoluteFill,
                        {
                            backgroundColor: dark ? tokens.fallbackTint.dark : tokens.fallbackTint.light,
                            borderColor: dark ? tokens.fallbackBorder.dark : tokens.fallbackBorder.light,
                            borderWidth: StyleSheet.hairlineWidth,
                            borderRadius: material.radius,
                        },
                    ]}
                />
            ) : (
                <LocalGlassMaterial tokens={tokens} material={material} dark={dark} surfaceRole={surfaceRole} />
            )}
            <View style={[styles.localContent, contentStyle]}>{children}</View>
        </Animated.View>
    );
}

export function useGlassProviderId() {
    return useContext(GlassHostContext)?.providerId ?? null;
}

/** Ref for converting window-measured anchors into the route overlay's local coordinates. */
export function useGlassOverlayHostRef() {
    return useContext(GlassHostContext)?.hostRef ?? null;
}

/** Route-level view overlay for sheets/dialogs; its children remain ordinary native views. */
export function GlassOverlay({ children, zIndex = 100 }: { children: React.ReactNode; zIndex?: number }) {
    const runtime = useContext(GlassRuntimeContext);
    const host = useContext(GlassOverlayHostContext);
    const id = useId();

    useEffect(() => () => host?.remove(id), [host, id]);
    useEffect(() => {
        if (!host) return;
        if (runtime?.tokens.enabled) host.updateOverlay(id, { children, zIndex });
        else host.remove(id);
    }, [runtime?.tokens.enabled, host, id, children, zIndex]);

    if (!runtime?.tokens.enabled || !host) return <>{children}</>;
    return null;
}

const styles = StyleSheet.create({
    root: { flex: 1 },
    routeContent: { ...StyleSheet.flatten(StyleSheet.absoluteFill) },
    measureOnly: {},
    localSurface: { position: 'relative', overflow: 'hidden' },
    // In-flow local surfaces wrap their content by default. A default flex:1
    // makes controls inside a virtualized list header consume the viewport,
    // pushing the actual feed cells below the visible area. Callers that need
    // a filling surface opt into flex through contentStyle.
    localContent: { overflow: 'hidden' },
    portalSurface: { position: 'absolute', overflow: 'visible' },
    portalContentOverlay: { alignItems: 'center', justifyContent: 'center', overflow: 'hidden' },
    contentAboveGlass: { overflow: 'hidden' },
    contentAboveGlassMeasure: { alignSelf: 'stretch' },
    nativeSurface: { backgroundColor: 'transparent', overflow: 'hidden' },
    fallbackSurface: { backgroundColor: 'transparent', borderWidth: StyleSheet.hairlineWidth, overflow: 'hidden' },
    portalContentLayout: { flex: 1, overflow: 'hidden' },
    portalContentWrap: { flexGrow: 1, flexShrink: 1, overflow: 'hidden' },
    portalContentIntrinsic: { alignSelf: 'stretch', overflow: 'hidden' },
    captureSource: { flex: 1 },
    inlineBackdropSurface: { flex: 1 },
    inlineBackdropIntrinsicSurface: { flexGrow: 1 },
    bottomPlacement: { alignItems: 'center', justifyContent: 'flex-end' },
    centerPlacement: { alignItems: 'center', justifyContent: 'center' },
});
