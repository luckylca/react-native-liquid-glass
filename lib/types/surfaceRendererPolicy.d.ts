export type GlassSurfaceRole = 'staticGroup' | 'recycledCard' | 'backdropOptical';
export type LocalGlassRenderer = 'native' | 'skia';
type LocalRole = Exclude<GlassSurfaceRole, 'backdropOptical'>;
/**
 * Resolve the local material backend from the surface's reusable semantic role.
 * The matched Settings device A/B found no effective-cadence gain from Skia,
 * so local roles currently retain the native renderer. Backdrop optics never
 * pass through this local renderer policy.
 */
export declare function getSurfaceRendererPolicy(role: GlassSurfaceRole): LocalGlassRenderer;
export declare function getSurfaceRendererPolicyOverride(role: LocalRole): LocalGlassRenderer | null;
/** Diagnostic A/B control. Production calls are ignored. */
export declare function setSurfaceRendererPolicyOverride(role: LocalRole, renderer: LocalGlassRenderer | null): void;
export {};
