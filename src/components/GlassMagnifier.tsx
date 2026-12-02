import React, { memo, useMemo, useRef, type ReactNode } from 'react';
import type { StyleProp, ViewStyle } from 'react-native';
import { View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import { runOnJS } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import type { GlassMaterialTokens } from '../types';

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
    style?: StyleProp<ViewStyle>;
}

/**
 * A touch-responsive capsule magnifier. The lens samples the live route scene,
 * scales the content underneath it, and reports drag offsets to its owner.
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
    style,
}: GlassMagnifierProps) {
    const lensWidth = Math.max(size === undefined ? 64 : 48, size ?? width);
    const lensHeight = Math.max(size === undefined ? 48 : 48, size ?? height);
    const strength = Math.max(0.5, Math.min(2, magnification));
    const callbacksRef = useRef({ onDragStart, onDrag, onDragEnd });
    callbacksRef.current = { onDragStart, onDrag, onDragEnd };
    const emitDragStart = () => callbacksRef.current.onDragStart?.();
    const emitDrag = (x: number, y: number) => callbacksRef.current.onDrag?.({ x, y });
    const emitDragEnd = () => callbacksRef.current.onDragEnd?.();
    const dragGesture = useMemo(() => Gesture.Pan()
        .minDistance(0)
        .shouldCancelWhenOutside(false)
        .onBegin(() => {
            runOnJS(emitDragStart)();
        })
        .onUpdate((event) => {
            runOnJS(emitDrag)(event.translationX, event.translationY);
        })
        .onFinalize(() => {
            runOnJS(emitDragEnd)();
        }), []);
    const material: Partial<GlassMaterialTokens> = {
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
    };

    return (
        <View style={[{ width: lensWidth, height: lensHeight }, style]}>
            <GlassSurface
                variant="lens"
                positioning="inFlow"
                sampling="backdrop"
                // Drag events are forwarded by this Pressable. Keep the native
                // glass overlay hit-transparent so it cannot steal the gesture.
                interactive={false}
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
        </View>
    );
});

GlassMagnifier.displayName = 'GlassMagnifier';
