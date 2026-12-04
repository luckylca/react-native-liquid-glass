import React, { memo, useCallback, useMemo, useRef, useState, type ReactNode } from 'react';
import type { StyleProp, ViewStyle } from 'react-native';
import { View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { runOnJS, useAnimatedStyle, useSharedValue } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import type { GlassMaterialTokens } from '../types';
import { useLiquidGlassTheme } from '../theme';

export interface GlassMagnifierProps {
    /** Deprecated circular lens size. Prefer width and height for the catalog capsule. */
    size?: number;
    /** Width of the refracting capsule in dp. */
    width?: number;
    /** Height of the refracting capsule in dp. */
    height?: number;
    /** Strength of the magnification, from 0.5 to 2. */
    magnification?: number;
    /** Accessible name of the interactive lens. */
    accessibilityLabel?: string;
    /** Optional content painted above the lens. */
    children?: ReactNode;
    /** Called when a drag of the lens begins. */
    onDragStart?: () => void;
    /** Cumulative drag offset relative to the current touch origin. */
    onDrag?: (offset: { x: number; y: number }) => void;
    /** Called when dragging the lens ends or is cancelled. */
    onDragEnd?: () => void;
    /** Optional shared position for composition with other UI-thread content. */
    dragPosition?: { x: SharedValue<number>; y: SharedValue<number> };
    /** Show the draggable text cursor 80dp below the optical center. */
    showCursor?: boolean;
    style?: StyleProp<ViewStyle>;
}

/**
 * A touch-responsive capsule magnifier. The lens samples the live route scene,
 * scales the content underneath it and moves entirely on the UI thread.
 * The legacy onDrag-only API leaves positioning to its owner; new consumers
 * can omit it, or supply dragPosition to coordinate UI-thread content.
 */
export const GlassMagnifier = memo(function GlassMagnifier({
    size,
    width = 128,
    height = 96,
    magnification = 1,
    accessibilityLabel = 'Liquid Glass magnifier',
    children,
    onDragStart,
    onDrag,
    onDragEnd,
    dragPosition,
    showCursor = false,
    style,
}: GlassMagnifierProps) {
    const lensWidth = Math.max(size === undefined ? 64 : 48, size ?? width);
    const lensHeight = Math.max(size === undefined ? 48 : 48, size ?? height);
    const strength = Math.max(0.5, Math.min(2, magnification));
    const theme = useLiquidGlassTheme();
    const internalX = useSharedValue(0);
    const internalY = useSharedValue(0);
    const x = dragPosition?.x ?? internalX;
    const y = dragPosition?.y ?? internalY;
    const originX = useSharedValue(0);
    const originY = useSharedValue(0);
    const ownsPosition = dragPosition !== undefined || onDrag === undefined;
    const hasDragCallback = onDrag !== undefined;
    const [interacting, setInteracting] = useState(false);
    const translation = useAnimatedStyle(() => ({
        transform: [{ translateX: ownsPosition ? x.value : 0 }, { translateY: ownsPosition ? y.value : 0 }],
    }), [ownsPosition, x, y]);
    const callbacksRef = useRef({ onDragStart, onDrag, onDragEnd });
    callbacksRef.current = { onDragStart, onDrag, onDragEnd };
    const emitDragStart = useCallback(() => {
        setInteracting(true);
        callbacksRef.current.onDragStart?.();
    }, []);
    const emitDrag = useCallback((dx: number, dy: number) => callbacksRef.current.onDrag?.({ x: dx, y: dy }), []);
    const emitDragEnd = useCallback(() => {
        setInteracting(false);
        callbacksRef.current.onDragEnd?.();
    }, []);
    const [dragGesture, cursorGesture] = useMemo(() => {
        const create = () => Gesture.Pan()
        .minDistance(0)
        .shouldCancelWhenOutside(false)
        .onBegin(() => {
            originX.value = x.value;
            originY.value = y.value;
            runOnJS(emitDragStart)();
        })
        .onUpdate((event) => {
            if (ownsPosition) {
                x.value = originX.value + event.translationX;
                y.value = originY.value + event.translationY;
            }
            if (hasDragCallback) runOnJS(emitDrag)(event.translationX, event.translationY);
        })
        .onFinalize(() => {
            runOnJS(emitDragEnd)();
        });
        return [create(), create()];
    }, [emitDrag, emitDragEnd, emitDragStart, hasDragCallback, originX, originY, ownsPosition, x, y]);
    const material = useMemo<Partial<GlassMaterialTokens>>(() => ({
        opticsModel: 'referenceParity',
        referenceHighlightStyle: 'default',
        referenceDepthEffect: true,
        // The Android shader maps a screen coordinate back into the sampled
        // backdrop. A 1.5× magnifier therefore uses the inverse coordinate
        // scale (2/3), matching the source Canvas transform's zoom about the
        // lens center. Values above 1 would sample farther away and shrink the
        // scene; they are not a zoom factor in this API.
        referenceContentScaleX: 1 / (strength * 1.5),
        referenceContentScaleY: 1 / (strength * 1.5),
        referenceSampleOffsetY: 80,
        radius: lensHeight / 2,
        surfaceColor: { light: 'rgba(255,255,255,0)', dark: 'rgba(18,18,18,0)' },
        opacity: 1,
        blurRadius: 0,
        refractionHeight: 8 * strength,
        refractionAmount: -24 * strength,
        saturation: 1,
        chromaticAberration: 1,
        // The reference magnifier uses the default highlight at full alpha.
        highlightAlpha: 1,
        highlightWidth: 0.5,
        innerShadowStrength: 0.15,
        shadowOpacity: 0.1,
        shadowRadius: 24,
        shadowOffsetY: 4,
        tintAlpha: 0,
    }), [lensHeight, strength]);

    return (
        <View collapsable={false} style={[{ width: lensWidth, height: showCursor ? Math.max(lensHeight, lensHeight / 2 + 104) : lensHeight }, style]}>
            <GlassSurface
                variant="lens"
                positioning="inFlow"
                sampling="backdrop"
                // The gesture target travels in the same portal as the lens.
                // Keep the native glass hit-transparent beneath that target.
                interactive={false}
                continuous={interacting}
                portalTranslateX={ownsPosition ? x : undefined}
                portalTranslateY={ownsPosition ? y : undefined}
                contentPlacement="aboveGlass"
                materialOverrides={material}
                style={{ width: lensWidth, height: lensHeight, borderRadius: lensHeight / 2, backgroundColor: 'transparent' }}
            >
                <GestureDetector gesture={dragGesture}>
                    <View
                        accessible
                        accessibilityRole="button"
                        accessibilityLabel={accessibilityLabel}
                        collapsable={false}
                        style={{ width: lensWidth, height: lensHeight, alignItems: 'center', justifyContent: 'center', borderRadius: lensHeight / 2 }}
                    >
                        {children}
                    </View>
                </GestureDetector>
            </GlassSurface>
            {showCursor ? (
                <GestureDetector gesture={cursorGesture}>
                    <Animated.View
                        collapsable={false}
                        accessible accessibilityRole="button" accessibilityLabel="Drag the magnifier cursor"
                        style={[{ position: 'absolute', left: lensWidth / 2 - 24, top: lensHeight / 2 + 80 - 24, width: 48, height: 48 }, translation]}
                    >
                        <View pointerEvents="none" style={{ position: 'absolute', left: 22, top: 12, width: 4, height: 24, borderRadius: 2, backgroundColor: theme.dark ? '#0091FF' : '#0088FF' }} />
                    </Animated.View>
                </GestureDetector>
            ) : null}
        </View>
    );
});

GlassMagnifier.displayName = 'GlassMagnifier';
