/**
 * Advanced renderer entry point.
 *
 * Import from `@luckylca/react-native-liquid-glass/renderer` when you need the
 * low-level glass surface, native engine controls or telemetry directly
 * instead of the standard control set. Everything here is also exported from
 * the package root; this subpath exists so a renderer-only consumer — a
 * native benchmark harness, for example — can depend on the optical API
 * without pulling the whole control kit into its module graph.
 */
export {
    GlassAppearanceProvider,
    GlassMaterialProvider,
    GlassOverlay,
    GlassSurface,
    RouteGlassCaptureScope,
    RouteGlassCaptureSource,
    useGlassAppearance,
    useGlassProviderId,
    useGlassReducedMotion,
} from './GlassSurface';
export type {
    GlassAppearanceProviderProps,
    GlassMaterialProviderProps,
    GlassSamplingSource,
    GlassSurfaceProps,
} from './GlassSurface';
export { useGlassPressMotion } from './useGlassPressMotion';
export type { GlassPressMotion } from './useGlassPressMotion';
export { glassController, setSharedPassEnabled, setSharedPassProbe } from './glassController';
export { getGlassNativeEngine, setGlassNativeEngine } from './glassNativeEngine';
export type { GlassNativeEngine } from './glassNativeEngine';
export { getGlassRuntime, setGlassRuntime } from './glassRuntime';
export type { GlassRuntimeConfig, GlassRuntimeEngine } from './glassRuntime';
export { GlassTabBar, GLASS_TAB_BAR_CONTENT_INSET } from './GlassTabBar';
export type { GlassTabBarItem, GlassTabBarProps } from './GlassTabBar';
export { GlassTabLens } from './GlassTabLens';
export type { GlassTabLensProps } from './GlassTabLens';
export { LiquidGlassProvider } from './LiquidGlassProvider';
export type { LiquidGlassProviderProps } from './LiquidGlassProvider';
export {
    beginEffectiveScrollFpsSession,
    getLiquidGlassPerformanceStats,
    setLiquidGlassPerformanceTelemetryEnabled,
} from './performanceTelemetry';
export type { LiquidGlassPerformanceStats } from './performanceTelemetry';
export {
    getLocalGlassNativeEngine,
    getLocalGlassTelemetry,
    setLocalGlassHardwareLayerExperimentEnabled,
    setLocalGlassNativeEngine,
    setLocalGlassTelemetryEnabled,
    setLocalGlassVisibleItemCount,
} from './localGlassTelemetry';
export type { LocalGlassNativeEngine, LocalGlassRendererKind, LocalGlassTelemetrySnapshot } from './localGlassTelemetry';
export {
    getSurfaceRendererPolicy,
    getSurfaceRendererPolicyOverride,
    setSurfaceRendererPolicyOverride,
} from './surfaceRendererPolicy';
export type { GlassSurfaceRole, LocalGlassRenderer } from './surfaceRendererPolicy';
export type {
    GlassMaterialTokens,
    GlassOpticsModel,
    GlassQuality,
    GlassReferenceHighlightStyle,
    GlassReferenceInteractionProfile,
    GlassTokens,
    GlassVariant,
} from './types';
