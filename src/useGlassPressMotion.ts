import { useCallback, useMemo, useRef, useState } from 'react';
import type { GestureResponderEvent, LayoutChangeEvent } from 'react-native';
import { Gesture } from 'react-native-gesture-handler';
import { runOnJS, useSharedValue } from 'react-native-reanimated';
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
    emitPointerDown: (x: number, y: number, timestampMs: number) => void;
    emitPointerMove: (x: number, y: number, timestampMs: number) => void;
    emitPointerUp: (x: number, y: number, timestampMs: number) => void;
    emitPointerCancel: () => void;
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

    const recordPointerCoords = useCallback((x: number, y: number, timestamp: number, reset = false) => {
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

    const emitCoords = useCallback((phase: number, x: number, y: number, timestamp: number) => {
        const payload = `${phase},${x},${y},${Math.round(timestamp)}`;
        pointerEvent.value = payload;
        // MOVE/continuous pointer samples go straight to the native Expo view when attached.
        if (!pointerEventSink.current?.(payload)) setPointerEventValue(payload);
    }, [pointerEvent, pointerEventSink]);

    const emitPointerDown = useCallback((x: number, y: number, timestamp: number) => {
        samples.current = [];
        recordPointerCoords(x, y, timestamp, true);
        emitCoords(0, x, y, timestamp);
    }, [emitCoords, recordPointerCoords]);

    const emitPointerMove = useCallback((x: number, y: number, timestamp: number) => {
        const previous = samples.current[samples.current.length - 1];
        if (previous && minimumMoveDistance > 0) {
            const dx = x - previous.x;
            const dy = y - previous.y;
            if (dx * dx + dy * dy < minimumMoveDistance * minimumMoveDistance) return;
        }
        recordPointerCoords(x, y, timestamp);
        emitCoords(1, x, y, timestamp);
    }, [emitCoords, minimumMoveDistance, recordPointerCoords]);

    const emitPointerUp = useCallback((x: number, y: number, timestamp: number) => {
        recordPointerCoords(x, y, timestamp);
        emitCoords(2, x, y, timestamp);
    }, [emitCoords, recordPointerCoords]);

    const emitPointerCancel = useCallback(() => {
        samples.current = [];
        velocityX.value = 0;
        velocityY.value = 0;
        emitCoords(3, pointX.value, pointY.value, Date.now());
    }, [emitCoords, pointX, pointY, velocityX, velocityY]);

    const onPressIn = useCallback((event: GestureResponderEvent) => {
        const { locationX, locationY, timestamp } = event.nativeEvent;
        emitPointerDown(locationX, locationY, timestamp);
    }, [emitPointerDown]);

    const onTouchMove = useCallback((event: GestureResponderEvent) => {
        const { locationX, locationY, timestamp } = event.nativeEvent;
        emitPointerMove(locationX, locationY, timestamp);
    }, [emitPointerMove]);

    const onPressOut = useCallback((event: GestureResponderEvent) => {
        const { locationX, locationY, timestamp } = event.nativeEvent;
        emitPointerUp(locationX, locationY, timestamp);
    }, [emitPointerUp]);

    return {
        pointerEvent,
        pointerEventValue,
        pointerEventSink,
        progress,
        pointX,
        pointY,
        velocityX,
        velocityY,
        onPressIn,
        onTouchMove,
        onPressOut,
        emitPointerDown,
        emitPointerMove,
        emitPointerUp,
        emitPointerCancel,
    };
}

export interface GlassButtonGestureOptions {
    disabled?: boolean;
    insideScroll?: boolean;
    defaultWidth: number;
    defaultHeight: number;
    hitSlop?: number;
    pressMotion: GlassPressMotion;
    onPress?: () => void;
    pressed?: SharedValue<number>;
}

/**
 * Shared RNGH Tap + Pan press recognizer for Glass buttons and FABs.
 *
 * `Gesture.Pan().minDistance(0)` alone never transitions to ACTIVE on zero-move
 * taps (`ACTION_DOWN -> ACTION_UP`), which drops `onPress` on synthetic or
 * ultra-crisp clicks. Racing `Tap(maxDuration=60_000)` with `Pan` handles
 * stationary taps, long holds, and vertical/horizontal drags cleanly.
 */
export function useGlassButtonGesture({
    disabled = false,
    insideScroll = false,
    defaultWidth,
    defaultHeight,
    hitSlop = 28,
    pressMotion,
    onPress,
    pressed,
}: GlassButtonGestureOptions) {
    const measuredW = useSharedValue(defaultWidth);
    const measuredH = useSharedValue(defaultHeight);
    const downX = useSharedValue(defaultWidth / 2);
    const downY = useSharedValue(defaultHeight / 2);
    const gestureFinished = useSharedValue(false);
    const panActivated = useSharedValue(false);
    const onPressRef = useRef(onPress);
    onPressRef.current = onPress;
    const pressMotionRef = useRef(pressMotion);
    pressMotionRef.current = pressMotion;

    const onLayout = useCallback((event: LayoutChangeEvent) => {
        measuredW.value = event.nativeEvent.layout.width;
        measuredH.value = event.nativeEvent.layout.height;
    }, [measuredH, measuredW]);

    const handleDown = useCallback((x: number, y: number, ts: number) => {
        pressMotionRef.current.emitPointerDown(x, y, ts);
    }, []);
    const handleMove = useCallback((x: number, y: number, ts: number) => {
        pressMotionRef.current.emitPointerMove(x, y, ts);
    }, []);
    const handleUp = useCallback((x: number, y: number, ts: number, activate: boolean) => {
        pressMotionRef.current.emitPointerUp(x, y, ts);
        if (activate) onPressRef.current?.();
    }, []);
    const handleCancel = useCallback(() => {
        pressMotionRef.current.emitPointerCancel();
    }, []);

    const gesture = useMemo(() => {
        const configuredPan = Gesture.Pan()
            .enabled(!disabled)
            .shouldCancelWhenOutside(false)
            .maxPointers(1);
        // `pan` owns gesture start and cancellation across the entire Race.
        // Putting `onBegin` / `onFinalize` on `tap` too raced `pan.onStart`: when
        // `tap` exceeded `maxDistance(12)` a few milliseconds before `pan` became
        // active, `tap.onFinalize` emitted CANCEL and marked `gestureFinished =
        // true`, so `pan.onEnd` later returned early and left the button stuck
        // displaced after a drag.
        const pan = (insideScroll
            ? configuredPan.activeOffsetX([-8, 8]).failOffsetY([-12, 12])
            : configuredPan.minDistance(4))
            .onBegin((event) => {
                gestureFinished.value = false;
                panActivated.value = false;
                if (pressed) pressed.value = 1;
                const bw = measuredW.value || defaultWidth;
                const bh = measuredH.value || defaultHeight;
                const lx = Math.max(0, Math.min(bw, event.x));
                const ly = Math.max(0, Math.min(bh, event.y));
                downX.value = lx;
                downY.value = ly;
                runOnJS(handleDown)(lx, ly, Date.now());
            })
            .onStart(() => {
                panActivated.value = true;
            })
            .onUpdate((event) => {
                runOnJS(handleMove)(downX.value + event.translationX, downY.value + event.translationY, Date.now());
            })
            .onEnd((event, success) => {
                gestureFinished.value = true;
                if (pressed) pressed.value = 0;
                const x = downX.value + event.translationX;
                const y = downY.value + event.translationY;
                const bw = measuredW.value || defaultWidth;
                const bh = measuredH.value || defaultHeight;
                const within = success && x >= -hitSlop && x <= bw + hitSlop && y >= -hitSlop && y <= bh + hitSlop;
                runOnJS(handleUp)(x, y, Date.now(), within);
            })
            .onFinalize(() => {
                // Only finalize when Pan actually took ownership (`onStart`).
                // On a quick tap RNGH fails `pan` before firing `tap.onEnd`, so
                // setting `gestureFinished` here would drop `tap.onEnd`.
                if (panActivated.value && !gestureFinished.value) {
                    gestureFinished.value = true;
                    if (pressed) pressed.value = 0;
                    runOnJS(handleCancel)();
                }
            });

        const tap = Gesture.Tap()
            .enabled(!disabled)
            .maxDuration(60_000)
            .maxDistance(12)
            .onEnd((_event, success) => {
                if (!success || gestureFinished.value) return;
                gestureFinished.value = true;
                if (pressed) pressed.value = 0;
                runOnJS(handleUp)(downX.value, downY.value, Date.now(), true);
            })
            .onFinalize((_event, success) => {
                if (!success && !panActivated.value && !gestureFinished.value) {
                    gestureFinished.value = true;
                    if (pressed) pressed.value = 0;
                    runOnJS(handleCancel)();
                }
            });

        return Gesture.Race(pan, tap);
    }, [defaultHeight, defaultWidth, disabled, downX, downY, gestureFinished, handleCancel, handleDown, handleMove, handleUp, hitSlop, insideScroll, measuredH, measuredW, panActivated, pressed]);

    return { gesture, onLayout };
}
