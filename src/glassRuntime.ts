/** Android uses one native renderer; other platforms use local material fallbacks. */
export type GlassRuntimeEngine = 'core';
export interface GlassRuntimeConfig { engine: GlassRuntimeEngine }
const runtime: GlassRuntimeConfig = Object.freeze({ engine: 'core' });
export function getGlassRuntime(): GlassRuntimeConfig { return runtime; }
/** @deprecated Renderer selection is automatic. */
export function subscribeGlassRuntime(_listener: () => void) { return () => {}; }
/** @deprecated The native renderer is fixed for the lifetime of the process. */
export function setGlassRuntime(next: GlassRuntimeConfig) {
    if (next.engine !== 'core') throw new Error('Liquid Glass uses its bundled native renderer.');
}
