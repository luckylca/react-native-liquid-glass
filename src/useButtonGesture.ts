import { useCallback, useEffect, useMemo, useRef } from 'react';
import type { LayoutChangeEvent } from 'react-native';
import { Gesture } from 'react-native-gesture-handler';
import { cancelAnimation, runOnJS, useSharedValue, withDelay, withTiming } from 'react-native-reanimated';
import { BUTTON_HOLD_DELAY_MS, buttonMoveDisposition, buttonReleaseInside } from './buttonGesturePolicy';

/** Feedback callbacks run on the UI runtime, including sub-slop pointer moves. */
export interface ButtonGestureFeedback {
    down: (x: number, y: number, timestamp: number) => void;
    move: (x: number, y: number, timestamp: number) => void;
    up: (x: number, y: number, timestamp: number) => void;
    cancel: () => void;
}

interface ButtonGestureOptions {
    disabled?: boolean;
    insideScroll?: boolean;
    defaultWidth: number;
    defaultHeight: number;
    hitSlop?: number;
    onPress?: () => void;
    feedback: ButtonGestureFeedback;
}

/**
 * One owner for down/move/up/cancel. A pending tap still reports every pointer
 * sample; gesture ownership and pressed feedback are separate concerns.
 * Fast vertical motion yields to scrolling. A stationary hold claims the
 * stream on the UI runtime and keeps it even outside the original hit rect.
 */
export function useButtonGesture({
    disabled = false, insideScroll = false, defaultWidth, defaultHeight,
    hitSlop = 28, onPress, feedback,
}: ButtonGestureOptions) {
    const width = useSharedValue(defaultWidth);
    const height = useSharedValue(defaultHeight);
    const downX = useSharedValue(0);
    const downY = useSharedValue(0);
    const absoluteX = useSharedValue(0);
    const absoluteY = useSharedValue(0);
    const pointerId = useSharedValue(-1);
    const tracking = useSharedValue(false);
    const ownsTouch = useSharedValue(false);
    const holdTimer = useSharedValue(0);
    const pressRef = useRef(onPress);
    const disabledRef = useRef(disabled);
    pressRef.current = onPress;
    disabledRef.current = disabled;
    const activate = useCallback(() => { if (!disabledRef.current) pressRef.current?.(); }, []);
    const onLayout = useCallback((event: LayoutChangeEvent) => {
        width.value = event.nativeEvent.layout.width;
        height.value = event.nativeEvent.layout.height;
    }, [height, width]);
    useEffect(() => () => cancelAnimation(holdTimer), [holdTimer]);

    const gesture = useMemo(() => {
        const cancel = () => {
            'worklet';
            cancelAnimation(holdTimer);
            if (!tracking.value) return;
            tracking.value = false;
            ownsTouch.value = false;
            feedback.cancel();
        };
        return Gesture.Manual().enabled(!disabled).shouldCancelWhenOutside(false)
            .onTouchesDown((event, manager) => {
                if (tracking.value || event.numberOfTouches !== 1) {
                    cancel();
                    manager.fail();
                    return;
                }
                const touch = event.changedTouches[0];
                if (!touch) { manager.fail(); return; }
                cancelAnimation(holdTimer);
                holdTimer.value = 0;
                tracking.value = true;
                ownsTouch.value = !insideScroll;
                pointerId.value = touch.id;
                downX.value = Math.max(0, Math.min(width.value, touch.x));
                downY.value = Math.max(0, Math.min(height.value, touch.y));
                absoluteX.value = touch.absoluteX;
                absoluteY.value = touch.absoluteY;
                manager.begin();
                feedback.down(downX.value, downY.value, Date.now());
                if (!insideScroll) {
                    manager.activate();
                } else {
                    holdTimer.value = withDelay(BUTTON_HOLD_DELAY_MS, withTiming(1, { duration: 0 }, finished => {
                        if (finished && tracking.value) {
                            ownsTouch.value = true;
                            manager.activate();
                        }
                    }));
                }
            })
            .onTouchesMove((event, manager) => {
                if (!tracking.value) return;
                const touch = event.allTouches.find(point => point.id === pointerId.value);
                if (!touch || event.numberOfTouches !== 1) { cancel(); manager.fail(); return; }
                // Absolute deltas keep the pointer stable while the native
                // button body scales/translates under the finger.
                const dx = touch.absoluteX - absoluteX.value;
                const dy = touch.absoluteY - absoluteY.value;
                if (!ownsTouch.value) {
                    const disposition = buttonMoveDisposition(insideScroll, dx, dy);
                    if (disposition === 'scroll') { cancel(); manager.fail(); return; }
                    if (disposition === 'activate') {
                        cancelAnimation(holdTimer);
                        ownsTouch.value = true;
                        manager.activate();
                    }
                }
                feedback.move(downX.value + dx, downY.value + dy, Date.now());
            })
            .onTouchesUp((event, manager) => {
                if (!tracking.value) return;
                const touch = event.changedTouches.find(point => point.id === pointerId.value);
                if (!touch) { cancel(); manager.fail(); return; }
                cancelAnimation(holdTimer);
                tracking.value = false;
                const x = downX.value + touch.absoluteX - absoluteX.value;
                const y = downY.value + touch.absoluteY - absoluteY.value;
                feedback.up(x, y, Date.now());
                if (!ownsTouch.value) manager.activate();
                ownsTouch.value = false;
                manager.end();
                if (buttonReleaseInside(x, y, width.value, height.value, hitSlop)) runOnJS(activate)();
            })
            .onTouchesCancelled(() => cancel())
            .onFinalize(() => cancel());
    }, [absoluteX, absoluteY, activate, disabled, downX, downY, feedback, height, hitSlop, holdTimer, insideScroll, ownsTouch, pointerId, tracking, width]);

    return { gesture, onLayout, width, height };
}
