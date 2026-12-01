/** Imperative path for high-frequency pointer samples sent to an Expo view. */
export interface GlassPointerEventSink {
    current: ((payload: string) => boolean) | null;
}

/** Imperative path for high-frequency knob values sent to an Expo view. */
export interface GlassValueEventSink {
    current: ((payload: string) => boolean) | null;
}

/**
 * Keep high-frequency drag packets on the direct path, but publish spring targets
 * through the native view prop. The direct Expo function acknowledges queuing a
 * main-thread callback before it knows whether the view tag still resolves; a
 * dropped release would leave the JS control updated while its native lens stayed
 * at the previous endpoint. A release is rare, so the prop commit is worth the
 * reliable view lookup and also works with legacy renderers.
 */
export function dispatchGlassValueEvent(
    payload: string,
    animate: boolean,
    sink: GlassValueEventSink['current'],
    publishProp: (payload: string) => void,
): void {
    if (!animate && sink?.(payload)) return;
    publishProp(payload);
}
