import React, { useEffect, useRef } from 'react';
import { findNodeHandle, View } from 'react-native';
import Animated from 'react-native-reanimated';
import { forwardPointerToSurface, forwardValueToSurface } from '../glassController';
import { NativeGlassCaptureSource, NativeGlassSurfaceView } from '../nativeGlassViews';
import type { GlassCaptureSourceProps } from '../nativeGlassViews';
import type { NativeBackdropSurfaceProps } from './types';

export const AnimatedNativeGlassSurfaceView = NativeGlassSurfaceView
    ? (Animated.createAnimatedComponent(NativeGlassSurfaceView) as unknown as React.ComponentType<
          NativeBackdropSurfaceProps & React.RefAttributes<View>
      >)
    : null;

export function NativeBackdropSurface({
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
    const nativeViewRef = useRef<View>(null);
    useEffect(() => {
        const viewTag = nativeViewRef.current ? findNodeHandle(nativeViewRef.current) : null;
        if (pointerEventSink) {
            pointerEventSink.current =
                viewTag == null ? null : (payload) => forwardPointerToSurface(viewTag, payload);
        }
        if (valueEventSink) {
            valueEventSink.current =
                viewTag == null ? null : (payload) => forwardValueToSurface(viewTag, payload);
        }
        return () => {
            if (pointerEventSink) pointerEventSink.current = null;
            if (valueEventSink) valueEventSink.current = null;
        };
    }, [pointerEventSink, valueEventSink]);
    // Android owns live backdrop optics. Other platforms keep the material fallback.
    {
        if (props.animatedProps == null && NativeGlassSurfaceView) {
            const { animatedProps: _unused, ...staticProps } = props;
            return (
                <NativeGlassSurfaceView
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
        if (AnimatedNativeGlassSurfaceView) {
            return (
                <AnimatedNativeGlassSurfaceView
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
    return <View {...props} style={[props.style, !renderingEnabled ? { opacity: 0 } : undefined]} />;
}

export function GlassCaptureSourceView({ children, ...props }: GlassCaptureSourceProps) {
    if (NativeGlassCaptureSource) {
        return <NativeGlassCaptureSource {...props}>{children}</NativeGlassCaptureSource>;
    }
    return <View {...props}>{children}</View>;
}
