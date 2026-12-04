import React, { useContext, useMemo } from 'react';
import { StyleSheet, View } from 'react-native';
import Animated, { useAnimatedProps, useAnimatedStyle } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import type { GlassTokens } from '../types';
import { GlassRuntimeContext } from './contexts';
import type { SurfaceEntry, OverlayEntry, EntryRegistry } from './types';
import { useRegistrySnapshot, selectBalancedShaderSurfaces } from './registry';
import { NativeBackdropSurface } from './NativeSurface';
import { styles } from './styles';

export function GlassSurfacePortalLayer({
    registry,
    tokens,
}: {
    registry: EntryRegistry<SurfaceEntry>;
    tokens: GlassTokens;
}) {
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
                        shaderEnabled={
                            tokens.quality === 'high' ||
                            (tokens.quality === 'balanced' && balancedShaderSurfaces.has(id))
                        }
                    />
                ));
                if (group.offsets.length === 0 && !group.routeTransitionX) {
                    return (
                        <View
                            key={group.key}
                            pointerEvents="box-none"
                            style={[StyleSheet.absoluteFill, { zIndex: group.zIndex }]}
                        >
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

export const sharedValueGroupIds = new WeakMap<object, number>();

export let nextSharedValueGroupId = 1;

export function getSharedValueId(value: SharedValue<number> | null | undefined): number {
    if (!value) return 0;
    let id = sharedValueGroupIds.get(value);
    if (id == null) {
        id = nextSharedValueGroupId++;
        sharedValueGroupIds.set(value, id);
    }
    return id;
}

export const PortalScrollGroupContainer = React.memo(function PortalScrollGroupContainer({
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
            transform: [{ translateX: routeTransitionX?.value ?? 0 }, { translateY: -scrollY }],
        };
    }, [offsets, routeTransitionX]);

    return (
        <Animated.View
            pointerEvents="box-none"
            style={[StyleSheet.absoluteFill, groupTransformStyle, { zIndex }]}
        >
            {children}
        </Animated.View>
    );
});

export function GlassRouteOverlayLayer({
    registry,
    enabled,
}: {
    registry: EntryRegistry<OverlayEntry>;
    enabled: boolean;
}) {
    const entries = useRegistrySnapshot(registry);
    if (!enabled) return null;
    return (
        <View pointerEvents="box-none" style={StyleSheet.absoluteFill}>
            {entries.map(([id, entry]) => (
                <RouteOverlayView key={id} entry={entry} />
            ))}
        </View>
    );
}

export const RouteOverlayView = React.memo(function RouteOverlayView({ entry }: { entry: OverlayEntry }) {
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
            transform: [{ translateX: routeTransitionX?.value ?? 0 }, { translateY: -scrollY }],
        };
    }, [offsets, routeTransitionX]);
    const hasScrollOrRoute = (offsets != null && offsets.length > 0) || routeTransitionX != null;
    return (
        <Animated.View
            pointerEvents="box-none"
            style={[StyleSheet.absoluteFill, entry.style, { zIndex: entry.zIndex }]}
        >
            {entry.frame ? (
                <Animated.View
                    pointerEvents="box-none"
                    style={[
                        {
                            position: 'absolute',
                            left: entry.frame.x,
                            top: entry.frame.y,
                            width: entry.frame.width,
                            height: entry.frame.height,
                        },
                        hasScrollOrRoute ? scrollTransformStyle : undefined,
                        entry.portalOffsetStyle,
                    ]}
                >
                    {entry.children}
                </Animated.View>
            ) : (
                entry.children
            )}
        </Animated.View>
    );
});

export const PortalGlassSurface = React.memo(function PortalGlassSurface({
    providerId,
    entry,
    drawOrder,
    shaderEnabled,
}: {
    providerId: string;
    entry: SurfaceEntry;
    drawOrder: number;
    shaderEnabled: boolean;
}) {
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
        opticalPointX ||
        opticalPointY ||
        opticalVelocityX ||
        opticalVelocityY ||
        opticalProgressValue != null ||
        opticalProgress ||
        opticalToggleFraction ||
        opticalMotionX ||
        opticalMotionY,
    );
    const animatedOptics = useAnimatedProps(
        () => ({
            interactionVelocityX: opticalVelocityX?.value,
            interactionVelocityY: opticalVelocityY?.value,
            interactionPointX: opticalPointX?.value,
            interactionPointY: opticalPointY?.value,
            interactionProgress: opticalProgressValue ?? opticalProgress?.value ?? 0,
            toggleFraction: opticalToggleFraction?.value ?? 0,
            motionX: opticalMotionX ? Math.max(-1, Math.min(1, opticalMotionX.value / 1800)) : undefined,
            motionY: opticalMotionY ? Math.max(-1, Math.min(1, opticalMotionY.value / 1800)) : undefined,
        }),
        [
            opticalPointX,
            opticalPointY,
            opticalVelocityX,
            opticalVelocityY,
            opticalProgress,
            pointerEventValue,
            valueEvent,
            opticalToggleFraction,
            opticalProgressValue,
            opticalMotionX,
            opticalMotionY,
        ],
    );
    if (!runtime) return null;
    const { tokens, dark, reducedMotion } = runtime;
    // Backdrop glass is drawn in a sibling overlay, above the actual control.
    // Some native render backends still participate in Android hit testing even
    // with pointerEvents="none" on the native view itself, so make the whole
    // portal subtree untargetable for passive lenses. Keep box-none where its
    // React content or an explicitly interactive surface needs to receive input.
    const portalPointerEvents =
        entry.interactive || entry.portalContent || entry.contentAboveGlass ? 'box-none' : 'none';
    const material = entry.materialOverrides
        ? { ...tokens.materials[entry.variant], ...entry.materialOverrides }
        : tokens.materials[entry.variant];
    const qualityScale =
        material.opticsModel === 'referenceParity'
            ? 1
            : tokens.quality === 'high'
              ? 1.2
              : tokens.quality === 'fallback'
                ? 0.45
                : 1;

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
            chromaticAberration={
                material.opticsModel === 'referenceParity' ||
                tokens.quality === 'high' ||
                entry.variant === 'tabSelectionLens'
                    ? material.chromaticAberration
                    : 0
            }
            highlightAlpha={material.highlightAlpha}
            highlightWidth={material.highlightWidth}
            lightAngle={material.highlightAngle ?? 45}
            highlightColor={
                material.highlightColor
                    ? dark
                        ? material.highlightColor.dark
                        : material.highlightColor.light
                    : undefined
            }
            tintAlpha={material.tintAlpha ?? 1}
            specularStrength={material.specularStrength ?? 1}
            fresnelStrength={material.fresnelStrength ?? 0.85}
            innerShadowStrength={
                material.innerShadowStrength ?? (material.opticsModel === 'referenceParity' ? 0 : 0.18)
            }
            shadowOpacity={material.shadowOpacity ?? (material.opticsModel === 'referenceParity' ? 0 : 0.1)}
            shadowRadius={material.shadowRadius ?? (material.opticsModel === 'referenceParity' ? 0 : 24)}
            shadowOffsetY={material.shadowOffsetY ?? (material.opticsModel === 'referenceParity' ? 0 : 4)}
            tint={entry.tintColor ?? (dark ? tokens.tint.dark : tokens.tint.light)}
            surfaceColor={
                material.surfaceColor
                    ? dark
                        ? material.surfaceColor.dark
                        : material.surfaceColor.light
                    : undefined
            }
            interactive={entry.interactive && tokens.interaction.enabled && !reducedMotion}
            pointerEvents={
                entry.interactive && tokens.interaction.enabled && !reducedMotion ? 'auto' : 'none'
            }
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
                        entry.placement === 'bottom' && entry.bottomInset != null
                            ? { paddingBottom: entry.bottomInset }
                            : undefined,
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
                    entry.placement === 'bottom' && entry.bottomInset != null
                        ? { paddingBottom: entry.bottomInset }
                        : undefined,
                    entry.animatedStyle,
                    entry.portalOffsetStyle,
                ]}
            >
                {nativeSurface}
            </Animated.View>
        );
    }

    const portalContent =
        entry.portalContent && entry.placement === 'layout' ? (
            <View
                pointerEvents="box-none"
                accessible={false}
                accessibilityElementsHidden
                importantForAccessibility="no-hide-descendants"
                style={[
                    StyleSheet.absoluteFill,
                    styles.portalContentOverlay,
                    { borderRadius: material.radius },
                ]}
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
                    style={[
                        StyleSheet.absoluteFill,
                        { borderRadius: material.radius },
                        styles.contentAboveGlass,
                    ]}
                >
                    <View style={entry.contentStyle}>{entry.content}</View>
                </View>
            ) : null}
            {portalContent}
        </>
    );

    const hasMotion =
        (entry.positioning === 'floating' && entry.animatedStyle != null) || entry.portalOffsetStyle != null;
    if (!hasMotion) {
        return (
            <View
                pointerEvents={portalPointerEvents}
                collapsable={!entry.syncContentTransform}
                style={[
                    styles.portalSurface,
                    {
                        left: entry.frame.x,
                        top: entry.frame.y,
                        width: entry.frame.width,
                        height: entry.frame.height,
                    },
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
                {
                    left: entry.frame.x,
                    top: entry.frame.y,
                    width: entry.frame.width,
                    height: entry.frame.height,
                },
                entry.positioning === 'floating' ? entry.animatedStyle : undefined,
                entry.portalOffsetStyle,
            ]}
        >
            {innerContent}
        </Animated.View>
    );
});

export const PortalFallbackSurface = React.memo(function PortalFallbackSurface({
    entry,
}: {
    entry: SurfaceEntry;
}) {
    const runtime = useContext(GlassRuntimeContext);
    if (!runtime) return null;
    const { tokens, dark } = runtime;
    const portalPointerEvents =
        entry.interactive || entry.portalContent || entry.contentAboveGlass ? 'box-none' : 'none';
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
        ></View>
    );

    if (entry.placement === 'bottom' || entry.placement === 'center') {
        return (
            <Animated.View
                pointerEvents={portalPointerEvents}
                style={[
                    StyleSheet.absoluteFill,
                    entry.placement === 'center' ? styles.centerPlacement : styles.bottomPlacement,
                    entry.placement === 'bottom' && entry.bottomInset != null
                        ? { paddingBottom: entry.bottomInset }
                        : undefined,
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
                {
                    left: entry.frame.x,
                    top: entry.frame.y,
                    width: entry.frame.width,
                    height: entry.frame.height,
                },
                entry.animatedStyle,
                entry.portalOffsetStyle,
            ]}
        >
            {fallbackSurface}
        </Animated.View>
    );
});
