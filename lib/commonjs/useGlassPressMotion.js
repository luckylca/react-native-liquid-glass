"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.useGlassPressMotion = useGlassPressMotion;
const react_1 = require("react");
const react_native_reanimated_1 = require("react-native-reanimated");
/**
 * Shared UI-thread values for the native reference press/drag renderer.
 * Pointer velocity uses the WebGL renderer's release estimate: the first
 * and latest samples in a 20-sample, 100ms window.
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
        const first = nextSamples[0];
        const latest = nextSamples[nextSamples.length - 1];
        const elapsed = latest.timeSeconds - first.timeSeconds;
        velocityX.value = elapsed >= 0.001 ? (latest.x - first.x) / elapsed : 0;
        velocityY.value = elapsed >= 0.001 ? (latest.y - first.y) / elapsed : 0;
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