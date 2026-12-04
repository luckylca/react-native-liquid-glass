import React, { useContext } from 'react';
import { StyleSheet, View } from 'react-native';
import type { ColorValue, StyleProp, ViewStyle } from 'react-native';
import Animated, { useAnimatedProps } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import { LocalGlassMaterial } from '../LocalGlassMaterial';
import type { GlassMaterialTokens, GlassVariant } from '../types';
import type { GlassPointerEventSink, GlassValueEventSink } from '../pointerEventBridge';
import { GlassRuntimeContext } from './contexts';
import { NativeBackdropSurface } from './NativeSurface';
import type { GlassSurfaceProps } from '../GlassSurface';
import { styles } from './styles';

export const InlineBackdropSurface = React.memo(function InlineBackdropSurface({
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
        opticalPointX ||
        opticalPointY ||
        opticalVelocityX ||
        opticalVelocityY ||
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
            interactionProgress: opticalProgress?.value ?? 0,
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
            opticalMotionX,
            opticalMotionY,
        ],
    );
    if (!runtime) return <>{children}</>;
    const { tokens, dark, reducedMotion } = runtime;
    const material = materialOverrides
        ? { ...tokens.materials[variant], ...materialOverrides }
        : tokens.materials[variant];
    const qualityScale =
        material.opticsModel === 'referenceParity'
            ? 1
            : tokens.quality === 'high'
              ? 1.2
              : tokens.quality === 'fallback'
                ? 0.45
                : 1;
    return (
        <View
            collapsable={!syncContentTransform}
            style={intrinsicLayout ? styles.inlineBackdropIntrinsicSurface : styles.inlineBackdropSurface}
        >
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
                chromaticAberration={
                    material.opticsModel === 'referenceParity' ||
                    tokens.quality === 'high' ||
                    variant === 'tabSelectionLens'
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
                shadowOpacity={
                    material.shadowOpacity ?? (material.opticsModel === 'referenceParity' ? 0 : 0.1)
                }
                shadowRadius={material.shadowRadius ?? (material.opticsModel === 'referenceParity' ? 0 : 24)}
                shadowOffsetY={material.shadowOffsetY ?? (material.opticsModel === 'referenceParity' ? 0 : 4)}
                tint={tintColor ?? (dark ? tokens.tint.dark : tokens.tint.light)}
                surfaceColor={
                    material.surfaceColor
                        ? dark
                            ? material.surfaceColor.dark
                            : material.surfaceColor.light
                        : undefined
                }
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
            <View
                style={[
                    intrinsicLayout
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
    );
});

export function LocalGlassSurface({
    variant,
    surfaceRole,
    style,
    contentStyle,
    animatedStyle,
    fallbackAnimatedStyle,
    pointerEvents,
    onLayout,
    children,
}: Pick<
    GlassSurfaceProps,
    | 'variant'
    | 'surfaceRole'
    | 'style'
    | 'contentStyle'
    | 'animatedStyle'
    | 'fallbackAnimatedStyle'
    | 'pointerEvents'
    | 'onLayout'
    | 'children'
>) {
    const runtime = useContext(GlassRuntimeContext);
    if (!runtime?.tokens.enabled)
        return (
            <Animated.View onLayout={onLayout} style={[style, animatedStyle, fallbackAnimatedStyle]}>
                <View style={contentStyle}>{children}</View>
            </Animated.View>
        );
    const { tokens, dark } = runtime;
    const material: GlassMaterialTokens = tokens.materials[variant ?? 'surface'];
    const fallback = tokens.quality === 'fallback';
    return (
        <Animated.View
            pointerEvents={pointerEvents}
            onLayout={onLayout}
            style={[
                styles.localSurface,
                { borderRadius: material.radius, backgroundColor: 'transparent' },
                style,
                animatedStyle,
                fallbackAnimatedStyle,
            ]}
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
                <LocalGlassMaterial
                    tokens={tokens}
                    material={material}
                    dark={dark}
                    surfaceRole={surfaceRole}
                />
            )}
            <View style={[styles.localContent, contentStyle]}>{children}</View>
        </Animated.View>
    );
}
