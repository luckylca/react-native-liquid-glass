import { useCallback, useRef } from 'react';
import type { GestureResponderEvent } from 'react-native';
import { useSharedValue } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';

interface PointerSample {
    timeSeconds: number;
    x: number;
    y: number;
}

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
 * Pointer velocity uses the WebGL renderer's release estimate: the first
 * and latest samples in a 20-sample, 100ms window.
 */
export function useGlassPressMotion(initialX = 0, initialY = 0): GlassPressMotion {
    const progress = useSharedValue(0);
    const pointX = useSharedValue(initialX);
    const pointY = useSharedValue(initialY);
    const velocityX = useSharedValue(0);
    const velocityY = useSharedValue(0);
    const samples = useRef<PointerSample[]>([]);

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
        const first = nextSamples[0];
        const latest = nextSamples[nextSamples.length - 1];
        const elapsed = latest.timeSeconds - first.timeSeconds;
        velocityX.value = elapsed >= 0.001 ? (latest.x - first.x) / elapsed : 0;
        velocityY.value = elapsed >= 0.001 ? (latest.y - first.y) / elapsed : 0;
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
