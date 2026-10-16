import { useCallback, useRef } from 'react';
import type { GestureResponderEvent } from 'react-native';
import { useSharedValue } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import { estimateGlassPointerVelocity } from './pressVelocity';
import type { GlassPointerSample } from './pressVelocity';

export interface GlassPressMotion {
    progress: SharedValue<number>;
    pointX: SharedValue<number>;
    pointY: SharedValue<number>;
    velocityX: SharedValue<number>;
    velocityY: SharedValue<number>;
    onPressIn: (event: GestureResponderEvent) => void;
    onTouchMove: (event: GestureResponderEvent) => void;
    onPressOut: (event: GestureResponderEvent) => void;
}

/**
 * Shared UI-thread values for the native reference press/drag renderer.
 * Pointer velocity follows the pinned reference's least-squares slope over
 * at most 20 samples and 100ms.
 */
export function useGlassPressMotion(initialX = 0, initialY = 0): GlassPressMotion {
    const progress = useSharedValue(0);
    const pointX = useSharedValue(initialX);
    const pointY = useSharedValue(initialY);
    const velocityX = useSharedValue(0);
    const velocityY = useSharedValue(0);
    const samples = useRef<GlassPointerSample[]>([]);

    const recordPointer = useCallback((event: GestureResponderEvent, reset = false) => {
        const { locationX: x, locationY: y, timestamp } = event.nativeEvent;
        const timeSeconds = timestamp / 1000;
        const nextSamples = reset
            ? []
            : samples.current.filter((sample) => timeSeconds - sample.timeSeconds <= 0.1);
        nextSamples.push({ timeSeconds, x, y });
        if (nextSamples.length > 20) nextSamples.splice(0, nextSamples.length - 20);
        samples.current = nextSamples;
        pointX.value = x;
        pointY.value = y;

        if (nextSamples.length < 2) {
            velocityX.value = 0;
            velocityY.value = 0;
            return;
        }
        const velocity = estimateGlassPointerVelocity(nextSamples);
        velocityX.value = velocity.x;
        velocityY.value = velocity.y;
    }, [pointX, pointY, velocityX, velocityY]);

    const onPressIn = useCallback((event: GestureResponderEvent) => {
        samples.current = [];
        recordPointer(event, true);
        progress.value = 1;
    }, [progress, recordPointer]);

    const onTouchMove = useCallback((event: GestureResponderEvent) => {
        recordPointer(event);
    }, [recordPointer]);

    const onPressOut = useCallback((event: GestureResponderEvent) => {
        recordPointer(event);
        progress.value = 0;
    }, [progress, recordPointer]);

    return { progress, pointX, pointY, velocityX, velocityY, onPressIn, onTouchMove, onPressOut };
}
