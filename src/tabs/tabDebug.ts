import * as Haptics from 'expo-haptics';
import { GESTURE_DEBUG_ENABLED } from './tabConstants';

export type TabLensState = 'idle' | 'pressing' | 'inflating' | 'dragging' | 'snapping' | 'settling';

export interface GestureDebugSnapshot {
    phase: TabLensState;
    holdCandidate: boolean;
    holdActivated: boolean;
    dragging: boolean;
    snapStarted: boolean;
    gestureCount: number;
    origin: number;
    hovered: number;
    pending: number;
    touchCount: number;
}

export function logGlassTabGesture(event: string, detail?: string) {
    if (GESTURE_DEBUG_ENABLED) {
        const timestamp = globalThis.performance?.now?.();
        const time = typeof timestamp === 'number' ? timestamp.toFixed(1) : 'n/a';
        console.info(`[GlassTab ${time}ms] ${event}${detail ? ` ${detail}` : ''}`);
    }
}

export function emitTargetHaptic(_index: number) {
    void Haptics.selectionAsync().catch(() => undefined);
}
