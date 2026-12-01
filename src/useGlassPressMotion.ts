import { useCallback, useRef, useState } from 'react';
import type { GestureResponderEvent } from 'react-native';
import { useSharedValue } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import { estimateGlassPointerVelocity } from './pressVelocity';
import type { GlassPointerSample } from './pressVelocity';
import type { GlassPointerEventSink } from './pointerEventBridge';

export interface GlassPressMotion {
    /**
     * Serialised pointer event for the native motion driver.
     *
     * The JS layer is an event source, not an animator: it reports where and when
     * the finger is and the native driver remains the only place a spring is
     * evaluated. Sending a progress value instead would put a second spring on the
     * UI runtime and reintroduce the double animation this engine removes.
     */
    pointerEvent: SharedValue<string>;
    /** The same stream as plain state, for the native prop that must receive it. */
    pointerEventValue: string;
    /** Direct native-prop sink for pointer moves; avoids a React render per sample. */
    pointerEventSink: GlassPointerEventSink;
    /**
     * Press progress, kept for the surfaces that still read it.
     *
     * With a native motion driver present this is no longer the authority: it is
     * set to 0/1 as a discrete hint and the driver's own spring decides the value
     * that reaches the shader. It remains because the local material path and the
     * reduced-motion fallback consume it without a native driver.
     */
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
export function useGlassPressMotion(initialX = 0, initialY = 0, minimumMoveDistance = 0): GlassPressMotion {
    const pointerEvent = useSharedValue('');
    // A plain React state alongside the shared value.
    //
    // Reanimated's animatedProps channel does not reach an Expo Modules view's prop
    // setter, so a value written only to the shared value never arrives natively.
    // The state copy is what the prop actually reads; the shared value stays for
    // the paths that do go through Reanimated.
    const [pointerEventValue, setPointerEventValue] = useState('');
    const pointerEventSink = useRef<GlassPointerEventSink['current']>(null);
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

    const emit = useCallback((phase: number, event: GestureResponderEvent) => {
        const { locationX, locationY, timestamp } = event.nativeEvent;
        const payload = `${phase},${locationX},${locationY},${Math.round(timestamp)}`;
        pointerEvent.value = payload;
        // MOVE can arrive every frame. Send it straight to the native Expo view
        // so the React portal tree and all sibling glass surfaces stay mounted.
        // Down/up still use state as a reliable fallback before the native ref is
        // attached and for non-core renderers.
        if (!pointerEventSink.current?.(payload)) setPointerEventValue(payload);
    }, [pointerEvent, pointerEventSink]);

    const onPressIn = useCallback((event: GestureResponderEvent) => {
        samples.current = [];
        recordPointer(event, true);
        emit(0, event);
    }, [emit, recordPointer]);

    // `progress` is intentionally not written on down/up any more: writing 1 and 0
    // here is what made the JS layer a second spring for the same quantity. The
    // driver owns it; the value stays at 0 so a surface without a driver shows no
    // press rather than a stepped one.

    const onTouchMove = useCallback((event: GestureResponderEvent) => {
        const { locationX, locationY } = event.nativeEvent;
        const previous = samples.current[samples.current.length - 1];
        if (previous && minimumMoveDistance > 0) {
            const dx = locationX - previous.x;
            const dy = locationY - previous.y;
            if (dx * dx + dy * dy < minimumMoveDistance * minimumMoveDistance) return;
        }
        recordPointer(event);
        emit(1, event);
    }, [emit, minimumMoveDistance, recordPointer]);

    const onPressOut = useCallback((event: GestureResponderEvent) => {
        recordPointer(event);
        emit(2, event);
    }, [emit, recordPointer]);

    return { pointerEvent, pointerEventValue, pointerEventSink, progress, pointX, pointY, velocityX, velocityY, onPressIn, onTouchMove, onPressOut };
}
