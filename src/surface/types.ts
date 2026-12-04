import React from 'react';
import { View } from 'react-native';
import type { ColorValue, StyleProp, ViewStyle } from 'react-native';
import type { AnimatedStyle, SharedValue } from 'react-native-reanimated';
import type { NativeGlassSurfaceProps } from '../nativeGlassViews';
import type { GlassMaterialTokens, GlassTokens, GlassVariant } from '../types';
import type { GlassPointerEventSink, GlassValueEventSink } from '../pointerEventBridge';

export type NativeBackdropSurfaceProps = NativeGlassSurfaceProps & {
    /** Direct high-frequency event channel; consumed here and never sent as a native prop. */
    pointerEventSink?: GlassPointerEventSink;
    /** Direct high-frequency knob channel; consumed here and never sent as a native prop. */
    valueEventSink?: GlassValueEventSink;
    animatedProps?: Partial<
        Pick<
            NativeGlassSurfaceProps,
            | 'interactionProgress'
            | 'interactionPointX'
            | 'interactionPointY'
            | 'interactionVelocityX'
            | 'interactionVelocityY'
            | 'motionX'
            | 'motionY'
            | 'toggleFraction'
        >
    >;
};

export interface GlassRuntime {
    tokens: GlassTokens;
    dark: boolean;
    reducedMotion: boolean;
}

export interface SurfaceFrame {
    x: number;
    y: number;
    width: number;
    height: number;
}

export type GlassSamplingSource = 'routeScene' | 'themeBackdrop';

export interface SurfaceEntry {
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

export interface OverlayEntry {
    children: React.ReactNode;
    style?: AnimatedStyle<ViewStyle>;
    frame?: SurfaceFrame;
    scrollOffsets?: readonly SharedValue<number>[];
    routeTransitionX?: SharedValue<number> | null;
    portalOffsetStyle?: AnimatedStyle<ViewStyle>;
    zIndex: number;
}

export interface EntryRegistry<Entry> {
    getSnapshot: () => [string, Entry][];
    subscribe: (listener: () => void) => () => void;
    update: (id: string, entry: Entry, equals: (previous: Entry, next: Entry) => boolean) => void;
    remove: (id: string) => void;
}

export interface GlassHostContextValue {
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

export interface GlassOverlayHostContextValue {
    providerId: string;
    updateOverlay: (id: string, entry: OverlayEntry) => void;
    remove: (id: string) => void;
}
