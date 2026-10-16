"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.useGlassPressMotion = useGlassPressMotion;
const react_1 = require("react");
const react_native_reanimated_1 = require("react-native-reanimated");
const pressVelocity_1 = require("./pressVelocity");
/**
 * Shared UI-thread values for the native reference press/drag renderer.
 * Pointer velocity follows the pinned reference's least-squares slope over
 * at most 20 samples and 100ms.
 */
function useGlassPressMotion(initialX = 0, initialY = 0) {
    const progress = (0, react_native_reanimated_1.useSharedValue)(0);
    const pointX = (0, react_native_reanimated_1.useSharedValue)(initialX);
    const pointY = (0, react_native_reanimated_1.useSharedValue)(initialY);
    const velocityX = (0, react_native_reanimated_1.useSharedValue)(0);
    const velocityY = (0, react_native_reanimated_1.useSharedValue)(0);
    const samples = (0, react_1.useRef)([]);
    const recordPointer = (0, react_1.useCallback)((event, reset = false) => {
        const { locationX: x, locationY: y, timestamp } = event.nativeEvent;
        const timeSeconds = timestamp / 1000;
        const nextSamples = reset
            ? []
            : samples.current.filter((sample) => timeSeconds - sample.timeSeconds <= 0.1);
        nextSamples.push({ timeSeconds, x, y });
        if (nextSamples.length > 20)
            nextSamples.splice(0, nextSamples.length - 20);
        samples.current = nextSamples;
        pointX.value = x;
        pointY.value = y;
        if (nextSamples.length < 2) {
            velocityX.value = 0;
            velocityY.value = 0;
            return;
        }
        const velocity = (0, pressVelocity_1.estimateGlassPointerVelocity)(nextSamples);
        velocityX.value = velocity.x;
        velocityY.value = velocity.y;
    }, [pointX, pointY, velocityX, velocityY]);
    const onPressIn = (0, react_1.useCallback)((event) => {
        samples.current = [];
        recordPointer(event, true);
        progress.value = 1;
    }, [progress, recordPointer]);
    const onTouchMove = (0, react_1.useCallback)((event) => {
        recordPointer(event);
    }, [recordPointer]);
    const onPressOut = (0, react_1.useCallback)((event) => {
        recordPointer(event);
        progress.value = 0;
    }, [progress, recordPointer]);
    return { progress, pointX, pointY, velocityX, velocityY, onPressIn, onTouchMove, onPressOut };
}
//# sourceMappingURL=useGlassPressMotion.js.map