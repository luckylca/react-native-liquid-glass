import React from 'react';
import { Gesture } from 'react-native-gesture-handler';
import { LONG_PRESS_THRESHOLD_MS, PRE_HOLD_SLOP, DRAG_START_SLOP } from './tabConstants';
import { logGlassTabGesture } from './tabDebug';
import type { TabLensState } from './tabDebug';
import { cancelAnimation, runOnJS, withTiming, withDelay } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';

export function useInlineTabGesture({
    noteGestureDown,
    touchSessionActive,
    phase,
    shellScreenLeft,
    horizontalPadding,
    itemWidth,
    itemCount,
    sessionId,
    touchMovedPastSlop,
    touchedIndex,
    touchStartX,
    touchStartY,
    originSelectedIndex,
    selected,
    hoveredIndex,
    pendingIndex,
    holdCandidate,
    holdActivated,
    panActivated,
    panActivationRequested,
    panUpdateLogged,
    snapStarted,
    interactionActive,
    lastHapticIndex,
    holdTimerProgress,
    activateHoldOnUI,
    onBeginSnap,
    onSelect,
    onDragUpdate,
    resetInteractionOnUI,
}: {
    noteGestureDown: () => void;
    touchSessionActive: SharedValue<boolean>;
    phase: SharedValue<TabLensState>;
    shellScreenLeft: number;
    horizontalPadding: number;
    itemWidth: number;
    itemCount: number;
    sessionId: SharedValue<number>;
    touchMovedPastSlop: SharedValue<boolean>;
    touchedIndex: SharedValue<number>;
    touchStartX: SharedValue<number>;
    touchStartY: SharedValue<number>;
    originSelectedIndex: SharedValue<number>;
    selected: number;
    hoveredIndex: SharedValue<number>;
    pendingIndex: SharedValue<number>;
    holdCandidate: SharedValue<boolean>;
    holdActivated: SharedValue<boolean>;
    panActivated: SharedValue<boolean>;
    panActivationRequested: SharedValue<boolean>;
    panUpdateLogged: SharedValue<boolean>;
    snapStarted: SharedValue<boolean>;
    interactionActive: SharedValue<boolean>;
    lastHapticIndex: SharedValue<number>;
    holdTimerProgress: SharedValue<number>;
    activateHoldOnUI: (expectedSessionId: number, expectedIndex: number) => void;
    onBeginSnap: (velocityX: number, startIndex: number, cancelled?: boolean) => void;
    onSelect: (index: number) => void;
    onDragUpdate: (
        absoluteX: number,
        relativeY: number,
        velocityX: number,
        velocityY: number,
        startIndex: number,
    ) => void;
    resetInteractionOnUI: (targetIndex: number) => void;
}) {
    return React.useMemo(
        () =>
            Gesture.Pan()
                // Horizontal controls must not steal vertical drags: without this the
                // parent page stops scrolling whenever the finger lands on the control.
                .activeOffsetX([-8, 8])
                .failOffsetY([-16, 16])
                .manualActivation(true)
                .shouldCancelWhenOutside(false)
                .maxPointers(1)
                .onTouchesDown((event, manager) => {
                    'worklet';
                    const touch = event.changedTouches[0] ?? event.allTouches[0];
                    if (!touch) {
                        manager.fail();
                        return;
                    }
                    runOnJS(noteGestureDown)();
                    if (touchSessionActive.value || phase.value !== 'idle') {
                        runOnJS(logGlassTabGesture)('INTERACTION_DOWN_BLOCKED', `phase=${phase.value}`);
                        manager.fail();
                        return;
                    }

                    const localX = touch.absoluteX - shellScreenLeft;
                    const rawIndex = Math.floor((localX - horizontalPadding) / Math.max(itemWidth, 1));
                    const hitIndex = Math.max(0, Math.min(itemCount - 1, rawIndex));
                    const nextSessionId = sessionId.value + 1;
                    sessionId.value = nextSessionId;
                    touchSessionActive.value = true;
                    touchMovedPastSlop.value = false;
                    touchedIndex.value = hitIndex;
                    touchStartX.value = touch.absoluteX;
                    touchStartY.value = touch.absoluteY;
                    originSelectedIndex.value = selected;
                    hoveredIndex.value = hitIndex;
                    pendingIndex.value = hitIndex;
                    holdCandidate.value = hitIndex === selected;
                    holdActivated.value = false;
                    panActivated.value = false;
                    panActivationRequested.value = false;
                    panUpdateLogged.value = false;
                    snapStarted.value = false;
                    interactionActive.value = false;
                    lastHapticIndex.value = -1;
                    phase.value = 'pressing';
                    manager.begin();

                    runOnJS(logGlassTabGesture)('INTERACTION_DOWN', `hit=${hitIndex} selected=${selected}`);
                    if (hitIndex === selected) {
                        runOnJS(logGlassTabGesture)('HOLD_BEGIN', `index=${selected}`);
                        holdTimerProgress.value = withDelay(
                            LONG_PRESS_THRESHOLD_MS,
                            withTiming(1, { duration: 1 }, (finished) => {
                                if (finished) activateHoldOnUI(nextSessionId, selected);
                            }),
                        );
                    }
                })
                .onTouchesMove((event, manager) => {
                    'worklet';
                    if (!touchSessionActive.value) return;
                    const touch = event.changedTouches[0] ?? event.allTouches[0];
                    if (!touch) return;
                    const dx = touch.absoluteX - touchStartX.value;
                    const dy = touch.absoluteY - touchStartY.value;
                    const distanceSquared = dx * dx + dy * dy;

                    if (!holdActivated.value) {
                        if (Math.abs(dy) > Math.abs(dx) && distanceSquared > PRE_HOLD_SLOP * PRE_HOLD_SLOP) {
                            touchMovedPastSlop.value = true;
                            holdCandidate.value = false;
                            cancelAnimation(holdTimerProgress);
                            holdTimerProgress.value = 0;
                            manager.fail();
                            return;
                        }
                        if (
                            holdCandidate.value &&
                            Math.abs(dx) >= DRAG_START_SLOP &&
                            Math.abs(dx) >= Math.abs(dy) * 1.25
                        ) {
                            cancelAnimation(holdTimerProgress);
                            holdTimerProgress.value = 0;
                            activateHoldOnUI(sessionId.value, originSelectedIndex.value);
                            if (holdActivated.value) {
                                panActivationRequested.value = true;
                                runOnJS(logGlassTabGesture)('PAN_REQUEST_ACTIVATE', 'immediate');
                                manager.activate();
                            }
                            return;
                        }
                        if (!holdCandidate.value && distanceSquared > PRE_HOLD_SLOP * PRE_HOLD_SLOP) {
                            touchMovedPastSlop.value = true;
                            cancelAnimation(holdTimerProgress);
                            holdTimerProgress.value = 0;
                            manager.fail();
                        }
                        return;
                    }

                    if (
                        distanceSquared >= DRAG_START_SLOP * DRAG_START_SLOP &&
                        !panActivationRequested.value
                    ) {
                        panActivationRequested.value = true;
                        runOnJS(logGlassTabGesture)('PAN_REQUEST_ACTIVATE');
                        manager.activate();
                    }
                })
                .onTouchesUp((event, manager) => {
                    'worklet';
                    if (!touchSessionActive.value) return;
                    runOnJS(logGlassTabGesture)('RELEASE');
                    cancelAnimation(holdTimerProgress);
                    holdTimerProgress.value = 0;

                    if (panActivated.value) {
                        // Pan's normal END event owns snap/commit after activation.
                        touchSessionActive.value = false;
                        return;
                    }

                    const touch = event.changedTouches[0] ?? event.allTouches[0];
                    const localX = touch
                        ? touch.absoluteX - shellScreenLeft
                        : touchStartX.value - shellScreenLeft;
                    const rawIndex = Math.floor((localX - horizontalPadding) / Math.max(itemWidth, 1));
                    const releaseIndex = Math.max(0, Math.min(itemCount - 1, rawIndex));
                    const origin = originSelectedIndex.value;
                    const didHold = holdActivated.value;
                    const wasCancelledByMovement = touchMovedPastSlop.value;
                    touchSessionActive.value = false;

                    if (didHold) {
                        runOnJS(logGlassTabGesture)('HOLD_RELEASE', 'without_drag');
                        onBeginSnap(0, origin, true);
                    } else if (!wasCancelledByMovement) {
                        phase.value = 'idle';
                        holdCandidate.value = false;
                        holdActivated.value = false;
                        interactionActive.value = false;
                        touchedIndex.value = releaseIndex;
                        runOnJS(logGlassTabGesture)('TAP', `target=${releaseIndex}`);
                        runOnJS(onSelect)(releaseIndex);
                    }

                    manager.fail();
                })
                .onStart(() => {
                    'worklet';
                    if (!holdActivated.value || phase.value !== 'inflating') return;
                    panActivated.value = true;
                    phase.value = 'dragging';
                    // Keep the finger offset captured when the hold inflated the lens;
                    // that preserves the initial 3dp of movement instead of jumping.
                    runOnJS(logGlassTabGesture)('PAN_ACTIVE');
                })
                .onUpdate((event) => {
                    'worklet';
                    if (phase.value !== 'dragging') return;
                    if (!panUpdateLogged.value) {
                        panUpdateLogged.value = true;
                        runOnJS(logGlassTabGesture)('PAN_UPDATE_FIRST');
                    }
                    onDragUpdate(
                        event.absoluteX,
                        event.y,
                        event.velocityX,
                        event.velocityY,
                        originSelectedIndex.value,
                    );
                })
                .onEnd((event, success) => {
                    'worklet';
                    if (!success || !panActivated.value) return;
                    touchSessionActive.value = false;
                    cancelAnimation(holdTimerProgress);
                    holdTimerProgress.value = 0;
                    runOnJS(logGlassTabGesture)('PAN_END');
                    onBeginSnap(event.velocityX, originSelectedIndex.value, false);
                })
                .onFinalize((_event, success) => {
                    'worklet';
                    if (success) return;
                    cancelAnimation(holdTimerProgress);
                    holdTimerProgress.value = 0;
                    touchSessionActive.value = false;
                    if (phase.value === 'pressing') {
                        resetInteractionOnUI(originSelectedIndex.value);
                    } else if (phase.value === 'inflating' || phase.value === 'dragging') {
                        runOnJS(logGlassTabGesture)('PAN_END', 'cancel');
                        onBeginSnap(0, originSelectedIndex.value, true);
                    }
                }),
        [
            activateHoldOnUI,
            horizontalPadding,
            holdActivated,
            holdCandidate,
            holdTimerProgress,
            interactionActive,
            itemCount,
            itemWidth,
            lastHapticIndex,
            noteGestureDown,
            onBeginSnap,
            onDragUpdate,
            onSelect,
            originSelectedIndex,
            panActivated,
            panActivationRequested,
            panUpdateLogged,
            pendingIndex,
            phase,
            resetInteractionOnUI,
            selected,
            sessionId,
            shellScreenLeft,
            snapStarted,
            touchMovedPastSlop,
            touchSessionActive,
            touchStartX,
            touchStartY,
            touchedIndex,
            hoveredIndex,
        ],
    );
}
