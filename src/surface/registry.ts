import React, { useSyncExternalStore } from 'react';
import type { SurfaceEntry, OverlayEntry, EntryRegistry } from './types';

export function createEntryRegistry<Entry>(): EntryRegistry<Entry> {
    const entries = new Map<string, Entry>();
    const listeners = new Set<() => void>();
    let snapshot: [string, Entry][] = [];
    const publish = () => {
        snapshot = Array.from(entries.entries());
        for (const listener of listeners) listener();
    };
    return {
        getSnapshot: () => snapshot,
        subscribe: (listener) => {
            listeners.add(listener);
            return () => listeners.delete(listener);
        },
        update: (id, entry, equals) => {
            const previous = entries.get(id);
            if (previous !== undefined && equals(previous, entry)) return;
            entries.set(id, entry);
            publish();
        },
        remove: (id) => {
            if (!entries.delete(id)) return;
            publish();
        },
    };
}

export function useRegistrySnapshot<Entry>(registry: EntryRegistry<Entry>) {
    return React.useSyncExternalStore(registry.subscribe, registry.getSnapshot, registry.getSnapshot);
}

export function sameSurface(previous: SurfaceEntry, next: SurfaceEntry) {
    return (
        previous.frame.x === next.frame.x &&
        previous.frame.y === next.frame.y &&
        previous.frame.width === next.frame.width &&
        previous.frame.height === next.frame.height &&
        previous.positioning === next.positioning &&
        previous.samplingSource === next.samplingSource &&
        previous.samplingProviderId === next.samplingProviderId &&
        previous.tintColor === next.tintColor &&
        previous.portalContent === next.portalContent &&
        previous.contentAboveGlass === next.contentAboveGlass &&
        previous.content === next.content &&
        previous.contentStyle === next.contentStyle &&
        previous.variant === next.variant &&
        previous.interactive === next.interactive &&
        previous.continuous === next.continuous &&
        previous.sharedSource === next.sharedSource &&
        previous.captureProbe === next.captureProbe &&
        previous.opticalProgress === next.opticalProgress &&
        previous.scrollGroupKey === next.scrollGroupKey &&
        previous.scrollOffsets === next.scrollOffsets &&
        previous.routeTransitionX === next.routeTransitionX &&
        previous.portalOffsetStyle === next.portalOffsetStyle &&
        previous.portalTranslateX === next.portalTranslateX &&
        previous.portalTranslateY === next.portalTranslateY &&
        previous.portalScaleX === next.portalScaleX &&
        previous.portalScaleY === next.portalScaleY &&
        previous.pointerEvent === next.pointerEvent &&
        previous.pointerEventValue === next.pointerEventValue &&
        previous.pointerEventSink === next.pointerEventSink &&
        previous.valueEvent === next.valueEvent &&
        previous.valueEventSink === next.valueEventSink &&
        previous.opticalToggleFraction === next.opticalToggleFraction &&
        previous.opticalProgressValue === next.opticalProgressValue &&
        previous.opticalPointX === next.opticalPointX &&
        previous.opticalPointY === next.opticalPointY &&
        previous.opticalMotionX === next.opticalMotionX &&
        previous.opticalMotionY === next.opticalMotionY &&
        previous.opticalVelocityX === next.opticalVelocityX &&
        previous.opticalVelocityY === next.opticalVelocityY &&
        previous.materialOverrides === next.materialOverrides &&
        previous.displacementOnlyDebug === next.displacementOnlyDebug &&
        previous.syncContentTransform === next.syncContentTransform &&
        previous.shapeMaskText === next.shapeMaskText &&
        previous.shapeMaskFontSize === next.shapeMaskFontSize &&
        previous.shapeMaskFontWeight === next.shapeMaskFontWeight &&
        previous.progressiveBlurIntensity === next.progressiveBlurIntensity &&
        previous.animatedStyle === next.animatedStyle &&
        previous.placement === next.placement &&
        previous.bottomInset === next.bottomInset &&
        previous.zIndex === next.zIndex
    );
}

export function sameOverlay(previous: OverlayEntry, next: OverlayEntry) {
    return (
        previous.children === next.children &&
        previous.style === next.style &&
        previous.frame?.x === next.frame?.x &&
        previous.frame?.y === next.frame?.y &&
        previous.frame?.width === next.frame?.width &&
        previous.frame?.height === next.frame?.height &&
        previous.scrollOffsets === next.scrollOffsets &&
        previous.routeTransitionX === next.routeTransitionX &&
        previous.portalOffsetStyle === next.portalOffsetStyle &&
        previous.zIndex === next.zIndex
    );
}

export function selectBalancedShaderSurfaces(entries: [string, SurfaceEntry][]) {
    // Every mounted backdrop surface keeps the same renderer regardless of
    // quality preset; display cadence is selected by the native provider.
    return new Set(entries.map(([id]) => id));
}
