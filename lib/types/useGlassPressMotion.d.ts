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
 * Pointer velocity uses the WebGL renderer's release estimate: the first
 * and latest samples in a 20-sample, 100ms window.
 */
export declare function useGlassPressMotion(initialX?: number, initialY?: number): GlassPressMotion;
