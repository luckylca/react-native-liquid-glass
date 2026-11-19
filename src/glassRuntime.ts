export type GlassRuntimeEngine = 'legacy' | 'core';

export interface GlassRuntimeConfig {
    engine: GlassRuntimeEngine;
}

// The v3 optical core is the renderer: it owns the motion springs, the AGSL
// shader and the deformation transform. 'legacy' remains only as the fallback for
// surfaces the core cannot host, so defaulting to it meant every control rendered
// through a view that has no motion driver at all — the button drew its material
// and never animated, because nothing was listening.
let runtime: GlassRuntimeConfig = { engine: 'core' };
const listeners = new Set<() => void>();

export function getGlassRuntime(): GlassRuntimeConfig {
    return runtime;
}

export function subscribeGlassRuntime(listener: () => void) {
    listeners.add(listener);
    return () => listeners.delete(listener);
}

export function setGlassRuntime(next: GlassRuntimeConfig) {
    if (runtime.engine === next.engine) return;
    runtime = next;
    for (const listener of listeners) listener();
}
