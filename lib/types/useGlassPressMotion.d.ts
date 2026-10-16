import type { GestureResponderEvent } from 'react-native';
import type { SharedValue } from 'react-native-reanimated';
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
export declare function useGlassPressMotion(initialX?: number, initialY?: number): GlassPressMotion;
