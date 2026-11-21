import React, { createContext, useCallback, useContext, useEffect, useId, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { findNodeHandle, Platform, StyleSheet, View } from 'react-native';
import type { ColorValue, LayoutChangeEvent, StyleProp, ViewProps, ViewStyle } from 'react-native';
import Animated, { useAnimatedProps } from 'react-native-reanimated';
import type { AnimatedStyle, SharedValue } from 'react-native-reanimated';
import { LocalGlassMaterial } from './LocalGlassMaterial';
import type { GlassSurfaceRole } from './surfaceRendererPolicy';
import { getGlassNativeEngine, subscribeGlassNativeEngine } from './glassNativeEngine';
import type { GlassNativeEngine } from './glassNativeEngine';
import { CoreGlassCaptureSource, CoreGlassSurfaceView, LegacyGlassCaptureSource, LegacyGlassSurfaceView } from './nativeGlassViews';
import type { GlassCaptureSourceProps, NativeGlassSurfaceProps } from './nativeGlassViews';
import type { GlassMaterialTokens, GlassTokens, GlassVariant } from './types';

type NativeBackdropSurfaceProps = NativeGlassSurfaceProps & {
    animatedProps?: Partial<Pick<NativeGlassSurfaceProps, 'interactionProgress' | 'interactionPointX' | 'interactionPointY' | 'interactionVelocityX' | 'interactionVelocityY' | 'motionX' | 'motionY' | 'toggleFraction'>>;
};

const AnimatedLegacyGlassSurfaceView = Animated.createAnimatedComponent(LegacyGlassSurfaceView) as unknown as React.ComponentType<NativeBackdropSurfaceProps>;
const AnimatedCoreGlassSurfaceView = CoreGlassSurfaceView
    ? Animated.createAnimatedComponent(CoreGlassSurfaceView) as unknown as React.ComponentType<NativeBackdropSurfaceProps>
    : null;

export interface GlassRuntime {
    tokens: GlassTokens;
    dark: boolean;
    reducedMotion: boolean;
}

const GlassRuntimeContext = createContext<GlassRuntime | null>(null);
const GlassCaptureSourceContext = createContext<string | null>(null);
const GlassNativeEngineContext = createContext<GlassNativeEngine>('legacy');

export function useGlassReducedMotion() {
    return useContext(GlassRuntimeContext)?.reducedMotion ?? false;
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
    interactive: boolean;
    continuous: boolean;
    sharedSource: boolean;
    captureProbe: boolean;
    opticalProgress?: SharedValue<number>;
    /** Pointer event stream for the native motion driver; it owns the spring. */
    pointerEvent?: SharedValue<string>;
    /** The same stream as plain state; this is what the native prop receives. */
    pointerEventValue?: string;
    /** Knob value stream for value-driven lenses; see useGlassKnobMotion. */
    valueEvent?: string;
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
    displacementOnlyDebug: boolean;
    animatedStyle?: AnimatedStyle<ViewStyle>;
    placement?: 'layout' | 'bottom' | 'center';
    bottomInset?: number;
    zIndex: number;
}

interface OverlayEntry {
    children: React.ReactNode;
    style?: AnimatedStyle<ViewStyle>;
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
        previous.contentAboveGlass === next.contentAboveGlass && previous.content === next.content &&
        previous.variant === next.variant && previous.interactive === next.interactive && previous.continuous === next.continuous &&
        previous.sharedSource === next.sharedSource && previous.captureProbe === next.captureProbe &&
        previous.opticalProgress === next.opticalProgress && previous.pointerEvent === next.pointerEvent && previous.pointerEventValue === next.pointerEventValue && previous.valueEvent === next.valueEvent && previous.opticalToggleFraction === next.opticalToggleFraction && previous.opticalProgressValue === next.opticalProgressValue && previous.opticalPointX === next.opticalPointX && previous.opticalPointY === next.opticalPointY && previous.opticalMotionX === next.opticalMotionX && previous.opticalMotionY === next.opticalMotionY &&
        previous.opticalVelocityX === next.opticalVelocityX && previous.opticalVelocityY === next.opticalVelocityY &&
        previous.materialOverrides === next.materialOverrides && previous.displacementOnlyDebug === next.displacementOnlyDebug &&
        previous.animatedStyle === next.animatedStyle && previous.placement === next.placement &&
        previous.bottomInset === next.bottomInset && previous.zIndex === next.zIndex;
}

function sameOverlay(previous: OverlayEntry, next: OverlayEntry) {
    return previous.children === next.children && previous.style === next.style && previous.zIndex === next.zIndex;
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
    defaultSamplingSource: GlassSamplingSource;
    hostRef: React.RefObject<View | null>;
    updateSurface: (id: string, entry: SurfaceEntry) => void;
    remove: (id: string) => void;
}

const GlassHostContext = createContext<GlassHostContextValue | null>(null);

export function RouteGlassCaptureScope({ children, active = true }: { children: React.ReactNode; active?: boolean }) {
    const host = useContext(GlassHostContext);
    const providerId = host ? `${host.providerId}:page-content` : null;
    return (
        <GlassScopeActiveContext.Provider value={active}>
            <GlassCaptureSourceContext.Provider value={providerId}>{children}</GlassCaptureSourceContext.Provider>
        </GlassScopeActiveContext.Provider>
    );
}

export function RouteGlassCaptureSource({ children }: { children: React.ReactNode }) {
    const host = useContext(GlassHostContext);
    const runtime = useContext(GlassRuntimeContext);
    const providerId = useContext(GlassCaptureSourceContext);
    if (!host || !providerId || !runtime?.tokens.enabled) return <>{children}</>;
    return (
        <GlassCaptureSourceView
            providerId={providerId}
            underlayProviderId={host.themeBackdropProviderId}
            captureMode={Platform.OS === 'android' && getGlassNativeEngine() === 'core' ? 'oneShotPassThrough' : 'live'}
            pointerEvents="box-none"
            style={styles.captureSource}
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
    sharedPassOrder,
    sharedPassZIndex,
    ...props
}: NativeBackdropSurfaceProps) {
    const nativeEngine = useContext(GlassNativeEngineContext);
    // 'core' is the default, but the core view only exists on Android. Falling back
    // to the legacy view there keeps iOS and any missing registration drawing
    // something instead of nothing.
    if (nativeEngine === 'core' && AnimatedCoreGlassSurfaceView) {
        return (
            <AnimatedCoreGlassSurfaceView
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
            />
        );
    }
    return <AnimatedLegacyGlassSurfaceView {...props} />;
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
    const themeBackdropProviderId = useId();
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

    const remove = useCallback((id: string) => {
        surfaceRegistry.remove(id);
        overlayRegistry.remove(id);
    }, [surfaceRegistry, overlayRegistry]);

    const context = useMemo(() => ({ providerId, routeSceneProviderId, themeBackdropProviderId, inlineBackdropByDefault, defaultSamplingSource, hostRef, updateSurface, remove }), [providerId, routeSceneProviderId, themeBackdropProviderId, inlineBackdropByDefault, defaultSamplingSource, updateSurface, remove]);
    const overlayContext = useMemo(() => ({ providerId, updateOverlay, remove }), [providerId, updateOverlay, remove]);
    const hasSeparateBackdrop = backdrop !== undefined;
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
    if (!tokens.enabled) return null;
    return (
        <View pointerEvents="box-none" style={StyleSheet.absoluteFill}>
            {/* The layer itself must not claim the screen, but its portaled
                above-glass content and explicitly interactive native surfaces
                still need to receive touches. Measure-only source copies remain
                hit-transparent. */}
            {entries.map(([id, entry], drawOrder) => (
                <PortalGlassSurface
                    key={id}
                    providerId={entry.samplingProviderId}
                    entry={entry}
                    drawOrder={drawOrder}
                    shaderEnabled={tokens.quality === 'high' || (tokens.quality === 'balanced' && balancedShaderSurfaces.has(id))}
                />
            ))}
        </View>
    );
}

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
    return (
        <Animated.View pointerEvents="box-none" style={[StyleSheet.absoluteFill, entry.style, { zIndex: entry.zIndex }]}>
            {entry.children}
        </Animated.View>
    );
});

const PortalGlassSurface = React.memo(function PortalGlassSurface({ providerId, entry, drawOrder, shaderEnabled }: { providerId: string; entry: SurfaceEntry; drawOrder: number; shaderEnabled: boolean }) {
    const runtime = useContext(GlassRuntimeContext);
    const opticalProgress = entry.opticalProgress;
    const pointerEvent = entry.pointerEvent;
    const pointerEventValue = entry.pointerEventValue;
    const valueEvent = entry.valueEvent;
    const opticalToggleFraction = entry.opticalToggleFraction;
    const opticalProgressValue = entry.opticalProgressValue;
    const opticalPointX = entry.opticalPointX;
    const opticalPointY = entry.opticalPointY;
    const opticalVelocityX = entry.opticalVelocityX;
    const opticalVelocityY = entry.opticalVelocityY;
    const opticalMotionX = entry.opticalMotionX;
    const opticalMotionY = entry.opticalMotionY;
    const animatedOptics = useAnimatedProps(() => ({
        interactionVelocityX: opticalVelocityX?.value,
        interactionVelocityY: opticalVelocityY?.value,
        interactionPointX: opticalPointX?.value,
        interactionPointY: opticalPointY?.value,
        interactionProgress: opticalProgressValue ?? opticalProgress?.value ?? 0,
        pointerEvent: pointerEvent?.value,
        toggleFraction: opticalToggleFraction?.value ?? 0,
        motionX: opticalMotionX ? Math.max(-1, Math.min(1, opticalMotionX.value / 1800)) : undefined,
        motionY: opticalMotionY ? Math.max(-1, Math.min(1, opticalMotionY.value / 1800)) : undefined,
    }), [opticalPointX, opticalPointY, opticalVelocityX, opticalVelocityY, opticalProgress, pointerEvent, pointerEventValue, valueEvent, opticalToggleFraction, opticalProgressValue, opticalMotionX, opticalMotionY]);
    if (!runtime) return null;
    const { tokens, dark, reducedMotion } = runtime;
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
            valueEvent={entry.valueEvent}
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
            animatedProps={animatedOptics}
            style={[
                styles.nativeSurface,
                entry.placement === 'layout'
                    ? StyleSheet.absoluteFillObject
                    : { width: entry.frame.width > 0 ? entry.frame.width : undefined },
                { borderRadius: material.radius },
            ]}
        />
    );

    if (entry.placement === 'bottom' || entry.placement === 'center') {
        return (
            <Animated.View
                pointerEvents="box-none"
                style={[
                    StyleSheet.absoluteFill,
                    entry.placement === 'center' ? styles.centerPlacement : styles.bottomPlacement,
                    entry.placement === 'bottom' && entry.bottomInset != null ? { paddingBottom: entry.bottomInset } : undefined,
                    entry.animatedStyle,
                    { zIndex: entry.zIndex },
                ]}
            >
                {nativeSurface}
            </Animated.View>
        );
    }

    const portalContent = entry.portalContent && entry.placement === 'layout' ? (
        <View
            pointerEvents="none"
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={[StyleSheet.absoluteFillObject, styles.portalContentOverlay, { borderRadius: material.radius }]}
        >
            {entry.portalContent}
        </View>
    ) : null;

    return (
        <Animated.View
            pointerEvents="box-none"
            style={[
                styles.portalSurface,
                { left: entry.frame.x, top: entry.frame.y, width: entry.frame.width, height: entry.frame.height },
                entry.positioning === 'floating' ? entry.animatedStyle : undefined,
                { zIndex: entry.zIndex },
            ]}
        >
            {nativeSurface}
            {entry.contentAboveGlass && entry.content ? (
                <View
                    pointerEvents="box-none"
                    style={[StyleSheet.absoluteFillObject, { borderRadius: material.radius }, styles.contentAboveGlass]}
                >
                    {entry.content}
                </View>
            ) : null}
            {portalContent}
        </Animated.View>
    );
});

const PortalFallbackSurface = React.memo(function PortalFallbackSurface({ entry }: { entry: SurfaceEntry }) {
    const runtime = useContext(GlassRuntimeContext);
    if (!runtime) return null;
    const { tokens, dark } = runtime;
    const material = tokens.materials[entry.variant];
    const fallbackSurface = (
        <View
            style={[
                styles.fallbackSurface,
                entry.placement === 'layout'
                    ? StyleSheet.absoluteFillObject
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
                pointerEvents="box-none"
                style={[
                    StyleSheet.absoluteFill,
                    entry.placement === 'center' ? styles.centerPlacement : styles.bottomPlacement,
                    entry.placement === 'bottom' && entry.bottomInset != null ? { paddingBottom: entry.bottomInset } : undefined,
                    entry.animatedStyle,
                    { zIndex: entry.zIndex },
                ]}
            >
                {fallbackSurface}
            </Animated.View>
        );
    }

    return (
        <Animated.View
            pointerEvents="box-none"
            style={[
                styles.portalSurface,
                { left: entry.frame.x, top: entry.frame.y, width: entry.frame.width, height: entry.frame.height },
                entry.animatedStyle,
                { zIndex: entry.zIndex },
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
    /**
     * `aboveGlass` keeps the children out of the scene the glass samples, so a
     * content-bearing surface refracts what is behind it instead of its own text.
     * The surface must then size itself; children no longer drive its height.
     */
    contentPlacement?: 'inFlow' | 'aboveGlass';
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
    /** Knob value stream for value-driven lenses; see useGlassKnobMotion. */
    valueEvent?: string;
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
    /** Native material overrides, primarily used by the optical debug screen. */
    materialOverrides?: Partial<GlassMaterialTokens>;
    /** Show only the re-sampled backdrop, with tint and lighting removed. */
    displacementOnlyDebug?: boolean;
    style?: StyleProp<ViewStyle>;
    contentStyle?: StyleProp<ViewStyle>;
    animatedStyle?: AnimatedStyle<ViewStyle>;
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
    contentPlacement = 'inFlow',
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
    valueEvent,
    opticalToggleFraction,
    opticalProgressValue,
    opticalPointX,
    opticalPointY,
    opticalVelocityX,
    opticalVelocityY,
    opticalMotionX,
    opticalMotionY,
    materialOverrides,
    displacementOnlyDebug = false,
    style,
    contentStyle,
    animatedStyle,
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
    // A routeScene provider records route content. Keep its consumers outside
    // that source tree or the RenderNode can sample itself recursively.
    // Inline rendering remains valid when it samples the separate theme
    // backdrop provider (including the routeScene fallback without a scope).
    const resolvedInlineBackdrop = (inlineBackdrop ?? (host?.inlineBackdropByDefault === true)) &&
        !(resolvedSamplingSource === 'routeScene' && captureSourceProviderId !== null);
    const contentAboveGlass = contentPlacement === 'aboveGlass' && resolvedSampling === 'backdrop';
    const resolvedRenderMode = runtime?.tokens.enabled && resolvedSampling === 'backdrop' && Platform.OS === 'android' && host && runtime.tokens.quality !== 'fallback'
        ? 'backdrop'
        : 'local';
    const id = useId();
    const viewRef = useRef<View>(null);
    const [frame, setFrame] = useState<SurfaceFrame | null>(null);

    const measure = useCallback(() => {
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
                const next = { x: viewX - hostX, y: viewY - hostY, width, height };
                setFrame((current) => current && current.x === next.x && current.y === next.y && current.width === width && current.height === height
                    ? current
                    : next);
            });
        });
    }, [host]);

    const onLayout = useCallback((_event: LayoutChangeEvent) => measure(), [measure]);

    useEffect(() => () => host?.remove(id), [host, id]);

    useEffect(() => {
        if (!host) return;
        if (!runtime?.tokens.enabled || resolvedRenderMode !== 'backdrop' || resolvedInlineBackdrop || !frame || frame.width <= 0 || frame.height <= 0) {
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
            samplingProviderId: resolvedSamplingSource === 'themeBackdrop'
                ? host.themeBackdropProviderId
                : captureSourceProviderId ?? host.routeSceneProviderId ?? host.themeBackdropProviderId,
            tintColor,
            portalContent,
            contentAboveGlass: contentAboveGlass && resolvedRenderMode === 'backdrop' && !resolvedInlineBackdrop,
            sharedSource,
            content: contentAboveGlass ? children : undefined,
            variant,
            interactive,
            continuous,
            opticalProgress,
            pointerEvent,
            pointerEventValue,
            valueEvent,
            opticalToggleFraction,
            opticalProgressValue,
            opticalPointX,
            opticalPointY,
            opticalVelocityX,
            opticalVelocityY,
            opticalMotionX,
            opticalMotionY,
            materialOverrides,
            displacementOnlyDebug,
            animatedStyle,
            placement,
            bottomInset,
            zIndex,
        });
    }, [scopeActive, runtime?.tokens.enabled, resolvedRenderMode, resolvedInlineBackdrop, host, id, frame, frameOverride, resolvedPositioning, resolvedSamplingSource, tintColor, portalContent, contentAboveGlass, children, variant, interactive, continuous, sharedSource, captureProbe, opticalProgress, pointerEvent, pointerEventValue, valueEvent, opticalToggleFraction, opticalProgressValue, opticalPointX, opticalPointY, opticalVelocityX, opticalVelocityY, opticalMotionX, opticalMotionY, materialOverrides, displacementOnlyDebug, animatedStyle, placement, bottomInset, zIndex]);

    if (!runtime?.tokens.enabled) {
        return <Animated.View style={[style, animatedStyle]}><View style={contentStyle}>{children}</View></Animated.View>;
    }

    // An inactive page scope must not paint glass at all. Suppressing only the
    // registry entry was not enough: the surface's own native view still drew a
    // backdrop-sampling panel in place, which is what left an empty 344x55dp
    // pill on Home belonging to the User page. Fall back to the local material so
    // layout and content are untouched while the page is off-screen.
    // The inline path samples a provider id directly and needs no host, so it must
    // be checked before the host guard. Ordered the other way, a provider that
    // supplies no backdrop recorder could never reach its own inline material:
    // every surface fell through to the local renderer and no native view, no
    // motion driver and no press animation was ever created.
    if (resolvedInlineBackdrop && scopeActive) {
        return (
            <Animated.View pointerEvents={pointerEvents} style={[style, animatedStyle]}>
                <InlineBackdropSurface
                    providerId={resolvedSamplingSource === 'themeBackdrop' ? host?.themeBackdropProviderId ?? '' : captureSourceProviderId ?? host?.routeSceneProviderId ?? host?.themeBackdropProviderId ?? ''}
                    variant={variant}
                    tintColor={tintColor}
                    interactive={interactive}
                    continuous={continuous}
                    sharedSource={sharedSource}
                    captureProbe={captureProbe}
                    opticalProgress={opticalProgress}
                    pointerEvent={pointerEvent}
                    pointerEventValue={pointerEventValue}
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
                    intrinsicLayout={intrinsicInlineBackdrop}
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
                animatedStyle={animatedStyle}
                pointerEvents={pointerEvents}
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
            <View style={[placement === 'layout' ? styles.portalContentLayout : styles.portalContentWrap, contentStyle]}>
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
                        {children}
                    </View>
                ) : children}
            </View>
        </Animated.View>
    );
});

const InlineBackdropSurface = React.memo(function InlineBackdropSurface({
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
    intrinsicLayout,
    contentStyle,
    placement,
    children,
}: {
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
    /** Knob value stream for value-driven lenses; see useGlassKnobMotion. */
    valueEvent?: string;
    opticalToggleFraction?: SharedValue<number>;
    opticalPointX?: SharedValue<number>;
    opticalPointY?: SharedValue<number>;
    opticalVelocityX?: SharedValue<number>;
    opticalVelocityY?: SharedValue<number>;
    opticalMotionX?: SharedValue<number>;
    opticalMotionY?: SharedValue<number>;
    materialOverrides?: Partial<GlassMaterialTokens>;
    displacementOnlyDebug: boolean;
    intrinsicLayout: boolean;
    sharedSource?: boolean;
    captureProbe?: boolean;
    contentStyle?: StyleProp<ViewStyle>;
    placement: 'layout' | 'bottom' | 'center';
    children?: React.ReactNode;
}) {
    const runtime = useContext(GlassRuntimeContext);
    const animatedOptics = useAnimatedProps(() => ({
        interactionVelocityX: opticalVelocityX?.value,
        interactionVelocityY: opticalVelocityY?.value,
        interactionPointX: opticalPointX?.value,
        interactionPointY: opticalPointY?.value,
        interactionProgress: opticalProgress?.value ?? 0,
        pointerEvent: pointerEvent?.value,
        toggleFraction: opticalToggleFraction?.value ?? 0,
        motionX: opticalMotionX ? Math.max(-1, Math.min(1, opticalMotionX.value / 1800)) : undefined,
        motionY: opticalMotionY ? Math.max(-1, Math.min(1, opticalMotionY.value / 1800)) : undefined,
    }), [opticalPointX, opticalPointY, opticalVelocityX, opticalVelocityY, opticalProgress, pointerEvent, pointerEventValue, valueEvent, opticalToggleFraction, opticalMotionX, opticalMotionY]);
    if (!runtime) return <>{children}</>;
    const { tokens, dark, reducedMotion } = runtime;
    const material = materialOverrides
        ? { ...tokens.materials[variant], ...materialOverrides }
        : tokens.materials[variant];
    const qualityScale = material.opticsModel === 'referenceParity'
        ? 1
        : tokens.quality === 'high' ? 1.2 : tokens.quality === 'fallback' ? 0.45 : 1;
    return (
        <View style={intrinsicLayout ? styles.inlineBackdropIntrinsicSurface : styles.inlineBackdropSurface}>
            <NativeBackdropSurface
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
                animatedProps={animatedOptics}
                pointerEvents={interactive ? undefined : 'none'}
                style={[StyleSheet.absoluteFillObject, { borderRadius: material.radius }]}
            />
            <View style={[placement === 'layout' ? styles.portalContentLayout : styles.portalContentWrap, contentStyle]}>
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
    pointerEvents,
    children,
}: Pick<GlassSurfaceProps, 'variant' | 'surfaceRole' | 'style' | 'contentStyle' | 'animatedStyle' | 'pointerEvents' | 'children'>) {
    const runtime = useContext(GlassRuntimeContext);
    if (!runtime?.tokens.enabled) return <Animated.View style={[style, animatedStyle]}><View style={contentStyle}>{children}</View></Animated.View>;
    const { tokens, dark } = runtime;
    const material: GlassMaterialTokens = tokens.materials[variant ?? 'surface'];
    const fallback = tokens.quality === 'fallback';
    return (
        <Animated.View
            pointerEvents={pointerEvents}
            style={[styles.localSurface, { borderRadius: material.radius, backgroundColor: 'transparent' }, style, animatedStyle]}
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
    routeContent: { ...StyleSheet.absoluteFillObject },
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
    captureSource: { flex: 1 },
    inlineBackdropSurface: { flex: 1 },
    inlineBackdropIntrinsicSurface: { flexGrow: 1 },
    bottomPlacement: { alignItems: 'center', justifyContent: 'flex-end' },
    centerPlacement: { alignItems: 'center', justifyContent: 'center' },
});
