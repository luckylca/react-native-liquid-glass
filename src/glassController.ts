import { requireNativeModule } from 'expo-modules-core';
import { Platform } from 'react-native';
import { getGlassNativeEngine } from './glassNativeEngine';

type CaptureMode = 'oneShot' | 'frozen' | 'live';

interface LiquidGlassControllerNativeModule {
    setCaptureMode(providerId: string, mode: CaptureMode): void;
    prepareFrozenBackdrop(providerId: string, blurRadiusDp: number): void;
    forwardPointerToSurface?(viewTag: number, payload: string): boolean;
    forwardValueToSurface?(viewTag: number, payload: string): boolean;
    setSharedPassEnabled?(enabled: boolean): void;
    setSharedPassProbe?(enabled: boolean): void;
}

const nativeModule = Platform.OS === 'android'
    ? requireNativeModule<LiquidGlassControllerNativeModule>('ExpoLiquidGlassProvider')
    : null;
const coreNativeModule = Platform.OS === 'android'
    ? requireNativeModule<LiquidGlassControllerNativeModule>('NewHuLiquidGlassCore')
    : null;

function setCaptureMode(providerId: string | null, mode: CaptureMode) {
    if (!providerId) return;
    const module = getGlassNativeEngine() === 'core' ? coreNativeModule : nativeModule;
    module?.setCaptureMode(providerId, mode);
}

/**
 * Switches the shared multi-shape glass pass on or off at runtime.
 *
 * Exists so one build can capture both paths on an identical scene: any visual
 * comparison between the per-surface renderer and the pass is worthless if the
 * content behind the glass changed between the two captures.
 */
export function setSharedPassEnabled(enabled: boolean) {
    coreNativeModule?.setSharedPassEnabled?.(enabled);
}

/** Send one pointer sample to an Android Core surface without updating React props. */
export function forwardPointerToSurface(viewTag: number, payload: string) {
    return coreNativeModule?.forwardPointerToSurface?.(viewTag, payload) ?? false;
}

/** Send one knob value to an Android Core surface without updating React props. */
export function forwardValueToSurface(viewTag: number, payload: string) {
    return coreNativeModule?.forwardValueToSurface?.(viewTag, payload) ?? false;
}

/** Paints the shared pass node a flat colour so a screenshot can prove it is drawing. */
export function setSharedPassProbe(enabled: boolean) {
    coreNativeModule?.setSharedPassProbe?.(enabled);
}

function prepareFrozenBackdrop(providerId: string | null, blurRadiusDp: number) {
    if (!providerId) return;
    const module = getGlassNativeEngine() === 'core' ? coreNativeModule : nativeModule;
    module?.prepareFrozenBackdrop(providerId, blurRadiusDp);
}

export const glassController = {
    oneShot(providerId: string | null) {
        setCaptureMode(providerId, 'oneShot');
    },
    freeze(providerId: string | null) {
        setCaptureMode(providerId, 'frozen');
    },
    resume(providerId: string | null) {
        setCaptureMode(providerId, 'live');
    },
    prepareFrozenBackdrop(providerId: string | null, blurRadiusDp: number) {
        prepareFrozenBackdrop(providerId, blurRadiusDp);
    },
};
