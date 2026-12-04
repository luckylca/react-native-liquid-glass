import React, { useCallback, useContext, useEffect, useId, useRef, useState } from 'react';
import { findNodeHandle, Platform, StyleSheet, View } from 'react-native';
import type { ColorValue, LayoutChangeEvent, StyleProp, ViewProps, ViewStyle } from 'react-native';
import Animated, { useAnimatedStyle } from 'react-native-reanimated';
import type { AnimatedStyle, SharedValue } from 'react-native-reanimated';
import type { GlassSurfaceRole } from './surfaceRendererPolicy';
import type { GlassMaterialTokens, GlassVariant } from './types';
import type { GlassPointerEventSink, GlassValueEventSink } from './pointerEventBridge';
import {
    GlassRuntimeContext,
    GlassCaptureSourceContext,
    GlassRouteTransitionContext,
    GlassPortalScrollContext,
    GlassMeasureOnlyContext,
    GlassHostContext,
    GlassOverlayHostContext,
    GlassScopeActiveContext,
} from './surface/contexts';
import type { SurfaceFrame, GlassSamplingSource } from './surface/types';
import { InlineBackdropSurface, LocalGlassSurface } from './surface/InlineSurface';
import { styles } from './surface/styles';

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
    const hasPortalMotion =
        portalTranslateX != null || portalTranslateY != null || portalScaleX != null || portalScaleY != null;
    const portalOffsetStyle = useAnimatedStyle(
        () => ({
            transform: [
                ...(portalTranslateX ? [{ translateX: portalTranslateX.value }] : []),
                ...(portalTranslateY ? [{ translateY: portalTranslateY.value }] : []),
                ...(portalScaleX ? [{ scaleX: portalScaleX.value }] : []),
                ...(portalScaleY ? [{ scaleY: portalScaleY.value }] : []),
            ],
        }),
        [portalTranslateX, portalTranslateY, portalScaleX, portalScaleY],
    );
    const resolvedPositioning = positioning ?? (renderMode === 'backdrop' ? 'floating' : 'inFlow');
    const themeMaterial = runtime?.tokens.materials[variant];
    const referenceParity = themeMaterial?.opticsModel === 'referenceParity';
    // Sampling and optics are independent. An explicit `sampling` prop always wins;
    // opticsModel only supplies the default for surfaces that never expressed a
    // preference. Before 2026-11-15 a referenceParity material silently promoted
    // every local surface into a real backdrop consumer, which overrode Hyper UI's
    // `sampling="local"` cards and made the local strategy unreachable.
    const resolvedSampling =
        sampling ??
        renderMode ??
        (referenceParity ? 'backdrop' : resolvedPositioning === 'floating' ? 'backdrop' : 'local');
    const resolvedSamplingSource = samplingSource ?? host?.defaultSamplingSource ?? 'routeScene';
    const resolvedSamplingProviderId =
        providerIdOverride != null
            ? providerIdOverride
            : resolvedSamplingSource === 'themeBackdrop'
              ? host?.themeBackdropProviderId
              : (captureSourceProviderId ?? host?.routeSceneProviderId ?? host?.themeBackdropProviderId);
    // A routeScene provider records route content. Keep its consumers outside
    // that source tree or the RenderNode can sample itself recursively.
    // Inline rendering remains valid when it samples the separate theme
    // backdrop provider (including the routeScene fallback without a scope)
    // or an explicit parent/underlay providerIdOverride outside the inner capture scope.
    const samplesOwnCaptureSource =
        captureSourceProviderId !== null &&
        (providerIdOverride != null
            ? providerIdOverride === captureSourceProviderId
            : resolvedSamplingSource === 'routeScene');
    // With a separate `backdrop` the route tree is already a sibling above the
    // capture source, so an in-flow surface can sample it directly through the
    // inline path. That removes the per-surface measureInWindow bridge round
    // trips, the portal re-render and the duplicate hidden measure tree.
    const flatSurfaceStyle = StyleSheet.flatten(style) as { height?: unknown } | undefined;
    const autoInlineBackdrop =
        inlineBackdrop === undefined &&
        host?.hasSeparateBackdrop === true &&
        !samplesOwnCaptureSource &&
        resolvedPositioning === 'inFlow' &&
        placement === 'layout' &&
        portalContent == null &&
        portalInteractionContent == null &&
        frameOverride == null &&
        zIndex <= 1 &&
        !hasPortalMotion;
    const resolvedInlineBackdrop =
        (inlineBackdrop ?? (autoInlineBackdrop || host?.inlineBackdropByDefault === true)) &&
        !samplesOwnCaptureSource;
    const resolvedIntrinsicInlineBackdrop =
        intrinsicInlineBackdrop || (autoInlineBackdrop && typeof flatSurfaceStyle?.height !== 'number');
    const contentAboveGlass = contentPlacement === 'aboveGlass' && resolvedSampling === 'backdrop';
    const resolvedRenderMode =
        runtime?.tokens.enabled &&
        resolvedSampling === 'backdrop' &&
        Platform.OS === 'android' &&
        host &&
        runtime.tokens.quality !== 'fallback'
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
                setFrame((current) =>
                    current &&
                    current.x === next.x &&
                    current.y === next.y &&
                    current.width === width &&
                    current.height === height
                        ? current
                        : next,
                );
            });
        });
    }, [host, portalScroll.offsets, routeTransitionX, resolvedInlineBackdrop]);

    const onLayout = useCallback(
        (event: LayoutChangeEvent) => {
            measure();
            onLayoutProp?.(event);
        },
        [measure, onLayoutProp],
    );

    useEffect(() => {
        measure();
    }, [measure, portalScroll.layoutRevision]);

    useEffect(() => () => host?.remove(id), [host, id]);

    useEffect(() => {
        if (!host) return;
        if (
            measureOnly ||
            !scopeActive ||
            !runtime?.tokens.enabled ||
            resolvedRenderMode !== 'backdrop' ||
            resolvedInlineBackdrop ||
            !frame ||
            frame.width <= 0 ||
            frame.height <= 0
        ) {
            host.remove(id);
            return;
        }
        const publishedFrame = frameOverride
            ? {
                  x: frameOverride.x,
                  y: frameOverride.y,
                  width: frameOverride.width,
                  height: frameOverride.height,
              }
            : frame;
        host.updateSurface(id, {
            frame: publishedFrame,
            positioning: resolvedPositioning,
            samplingSource: resolvedSamplingSource,
            captureProbe,
            samplingProviderId: resolvedSamplingProviderId ?? host.themeBackdropProviderId,
            tintColor,
            portalContent,
            contentAboveGlass:
                contentAboveGlass && resolvedRenderMode === 'backdrop' && !resolvedInlineBackdrop,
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
    }, [
        measureOnly,
        scopeActive,
        runtime?.tokens.enabled,
        resolvedRenderMode,
        resolvedInlineBackdrop,
        host,
        id,
        frame,
        frameOverride,
        resolvedPositioning,
        resolvedSamplingSource,
        resolvedSamplingProviderId,
        tintColor,
        portalContent,
        portalInteractionContent,
        contentAboveGlass,
        children,
        variant,
        interactive,
        continuous,
        sharedSource,
        captureProbe,
        opticalProgress,
        routeTransitionX,
        portalScroll.offsets,
        portalScroll.groupKey,
        hasPortalMotion,
        portalOffsetStyle,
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
    ]);

    if (measureOnly) {
        return (
            <View pointerEvents="none" style={style}>
                <View
                    style={
                        resolvedInlineBackdrop
                            ? resolvedIntrinsicInlineBackdrop
                                ? styles.inlineBackdropIntrinsicSurface
                                : styles.inlineBackdropSurface
                            : undefined
                    }
                >
                    <View
                        style={[
                            contentAboveGlass || resolvedIntrinsicInlineBackdrop
                                ? styles.portalContentIntrinsic
                                : placement === 'layout'
                                  ? styles.portalContentLayout
                                  : styles.portalContentWrap,
                            contentStyle,
                        ]}
                    >
                        {children}
                    </View>
                </View>
            </View>
        );
    }

    if (!runtime?.tokens.enabled) {
        return (
            <Animated.View
                style={[
                    style,
                    animatedStyle,
                    hasPortalMotion ? portalOffsetStyle : undefined,
                    fallbackAnimatedStyle,
                ]}
            >
                <View style={contentStyle}>{children}</View>
            </Animated.View>
        );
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
            <Animated.View
                pointerEvents={pointerEvents}
                onLayout={onLayoutProp}
                style={[style, animatedStyle, hasPortalMotion ? portalOffsetStyle : undefined]}
            >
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
            <View
                style={[
                    contentAboveGlass
                        ? styles.portalContentIntrinsic
                        : placement === 'layout'
                          ? styles.portalContentLayout
                          : styles.portalContentWrap,
                    contentStyle,
                ]}
            >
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
                ) : (
                    children
                )}
            </View>
        </Animated.View>
    );
});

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

export type { GlassRuntime } from './surface/types';

export { GlassPortalScrollScope } from './surface/contexts';

export { GlassRouteTransitionScope } from './surface/contexts';

export { useGlassReducedMotion } from './surface/contexts';

export { useGlassInsideScroll } from './surface/contexts';

export { useGlassInsideCaptureScope } from './surface/contexts';

export { useGlassAppearance } from './surface/contexts';

export { useGlassSamplingProviderId } from './surface/contexts';

export type { GlassSamplingSource } from './surface/types';

export { RouteGlassCaptureScope } from './surface/contexts';

export { RouteGlassCaptureSource } from './surface/contexts';

export type { GlassMaterialProviderProps } from './surface/MaterialProvider';

export type { GlassAppearanceProviderProps } from './surface/MaterialProvider';

export { GlassAppearanceProvider } from './surface/MaterialProvider';

export { GlassMaterialProvider } from './surface/MaterialProvider';
