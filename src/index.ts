/**
 * Liquid Glass — a standalone React Native UI library.
 *
 * It owns the complete glass UI kit (theme, motion, primitives and controls)
 * and the Android native rendering engine that samples and refracts the scene
 * behind each surface. It does not depend on any other UI library.
 */

// ---- Provider: the entry point of an independent application --------------
export { LiquidGlassProvider } from './LiquidGlassProvider';
export type { LiquidGlassProviderProps } from './LiquidGlassProvider';
export { LiquidGlassThemeProvider, useLiquidGlassTheme, useTheme } from './theme';
export type { LiquidGlassThemeProviderProps, ThemeMode } from './theme';

// ---- Theme: appearance, palette, geometry and optical materials -----------
export { liquidGlassThemeVariants, resolveLiquidGlassTheme, resolveThemeVariant } from './theme';
export { liquidGlassLightTheme, liquidGlassDarkTheme } from './theme';
export { liquidGlassPresentation, liquidGlassForegroundColors } from './theme';
export {
    applyBackdropPresentation,
    getWallpaperBase,
    getWallpaperBlurRadius,
    getWallpaperScrim,
    liquidGlassWallpaperTokens,
    resolveBackdropSource,
    wallpaperConfig,
} from './theme';
export type {
    BackdropSource,
    WallpaperBlurLevel,
    ComponentTokens,
    FontStyle,
    LiquidGlassTheme,
    PresentationMode,
    SurfaceMaterial,
    TextStylePreset,
    ThemeColors,
    ThemeFonts,
    ThemeOpacity,
    ThemePresentation,
    ThemeRadius,
    ThemeSpacing,
    ThemeTypography,
    ThemeWallpaperTokens,
} from './theme';
export { darkColors, lightColors, componentTokens, opacity, radius, spacing, typography } from './theme';

// ---- Motion: spring presets and the reduced-motion preference -------------
export * from './motion';

// ---- Primitives ----------------------------------------------------------
export * from './primitives';
export { badgeColorSeed, getBadgeColorsByIndex, getDistinctBadgePalette } from './badgePalette';
export type { BadgeColors } from './badgePalette';
export { resolveInputPresentation } from './inputPresentation';
export type { InputPresentationState } from './inputPresentation';

// ---- Components: the standard control set --------------------------------
export { Button } from './components/Button';
export type { AppButtonProps, ButtonType } from './components/Button';
export { Card } from './components/Card';
export type { AppCardProps, CardFeedback } from './components/Card';
export { Checkbox } from './components/Checkbox';
export type { AppCheckboxProps } from './components/Checkbox';
export { Switch } from './components/Switch';
export type { AppSwitchProps } from './components/Switch';
export { Slider } from './components/Slider';
export type { AppSliderProps } from './components/Slider';
export { SegmentedControl } from './components/SegmentedControl';
export type { AppSegmentedControlProps } from './components/SegmentedControl';
export { Input } from './components/Input';
export type { AppInputProps } from './components/Input';
export { SearchBar } from './components/SearchBar';
export type { AppSearchBarProps } from './components/SearchBar';
export { TopAppBar } from './components/TopAppBar';
export type { AppTopAppBarProps } from './components/TopAppBar';
export { NavigationBar } from './components/NavigationBar';
export type { AppNavigationBarProps, NavigationBarItem } from './components/NavigationBar';
export { Dialog } from './components/Dialog';
export type { AppDialogProps } from './components/Dialog';
export { DialogContent } from './components/DialogContent';
export type { DialogContentProps } from './components/DialogContent';
export { DialogAction } from './components/DialogAction';
export type { DialogActionProps } from './components/DialogAction';
export { BottomSheet } from './components/BottomSheet';
export type { AppBottomSheetProps } from './components/BottomSheet';
export { Menu } from './components/Menu';
export type { AppMenuProps, AppMenuItem } from './components/Menu';
export { Snackbar } from './components/Snackbar';
export type { AppSnackbarProps } from './components/Snackbar';
export { ListRow } from './components/ListRow';
export type { AppListRowProps } from './components/ListRow';
export { default as NumberWheel } from './components/NumberWheel';
export type { NumberWheelProps } from './components/NumberWheel';
export { default as ProgressIndicator } from './components/ProgressIndicator';
export { PreferenceGroup } from './components/PreferenceGroup';
export type { PreferenceGroupProps } from './components/PreferenceGroup';
export { SurfaceGroup } from './components/SurfaceGroup';
export type { SurfaceGroupProps } from './components/SurfaceGroup';
export { AdaptiveLuminance, resolveAdaptiveLuminanceForeground } from './components/AdaptiveLuminance';
export type { AdaptiveLuminanceProps } from './components/AdaptiveLuminance';
export { GlassOverlayContentScope, useSurfaceEnvironment } from './components/SurfaceEnvironmentContext';
export type { SurfaceEnvironment } from './components/SurfaceEnvironmentContext';

// ---- Page composition ----------------------------------------------------
export {
    PageContent,
    PageFlashList,
    PageFlatList,
    PageScaffold,
    PageScrollView,
    PageSettingsList,
    usePageContentInset,
} from './components/PageScaffold';
export type {
    PageFlashListProps,
    PageFlatListProps,
    PageScaffoldProps,
    PageScrollViewProps,
    PageSettingsListProps,
    PageSettingsSection,
} from './components/PageScaffold';
export { PageFeedList } from './components/PageFeedList';
export type { PageFeedListProps } from './components/PageFeedList';
export { FeedPage } from './components/pages/FeedPage';
export type { FeedPageProps } from './components/pages/FeedPage';
export { SettingsPage } from './components/pages/SettingsPage';
export type { SettingsPageProps, SettingsPageSection } from './components/pages/SettingsPage';
export { StaticSettingsPage } from './components/pages/StaticSettingsPage';
export type { StaticSettingsPageProps } from './components/pages/StaticSettingsPage';
export { SettingsSection } from './components/pages/SettingsSection';
export type { SettingsSectionProps } from './components/pages/SettingsSection';

// ---- Glass-only components -----------------------------------------------
export { GlassButton } from './components/GlassButton';
export type { GlassButtonAppearance, GlassButtonProps, GlassButtonShape, GlassButtonSize } from './components/GlassButton';
export { GlassSwitch } from './components/GlassSwitch';
export type { GlassSwitchProps } from './components/GlassSwitch';
export { GlassSlider } from './components/GlassSlider';
// Item-icon API for callers that supply a self-contained tab item. The app's
// floating GlassTabBar and catalog ReferenceTabBar share the reference renderer.
export { GlassTabBar as GlassReferenceTabBar } from './components/GlassTabBar';
export type {
    GlassTabBarProps as GlassReferenceTabBarProps,
    GlassTabItem as GlassReferenceTabItem,
} from './components/GlassTabBar';
export type { GlassSliderProps } from './components/GlassSlider';
export { useGlassKnobMotion } from './useGlassKnobMotion';
export type { GlassKnobMotion } from './useGlassKnobMotion';
export { GlassFab } from './components/GlassFab';
export { Toast } from './components/Toast';
export type { ToastProps } from './components/Toast';
export type { GlassFabProps } from './components/GlassFab';
export { GlassMagnifier } from './components/GlassMagnifier';
export type { GlassMagnifierProps } from './components/GlassMagnifier';
export { GlassPlayground } from './components/GlassPlayground';
export type { GlassPlaygroundProps, GlassPlaygroundValues, GlassPlaygroundKey } from './components/GlassPlayground';
export { ProgressiveBlur } from './components/ProgressiveBlur';
export type { ProgressiveBlurProps } from './components/ProgressiveBlur';
export { ReferenceSlider } from './components/ReferenceSlider';
export type { ReferenceSliderProps } from './components/ReferenceSlider';
export { FlightIcon, ReferenceTabBar } from './components/ReferenceTabBar';
export type { ReferenceTabBarProps, ReferenceTabBarItem } from './components/ReferenceTabBar';

// ---- Renderer API: surfaces, providers, overlays and telemetry -----------
export {
    GlassAppearanceProvider,
    GlassMaterialProvider,
    GlassOverlay,
    GlassRouteTransitionScope,
    GlassSurface,
    RouteGlassCaptureScope,
    RouteGlassCaptureSource,
    useGlassAppearance,
    useGlassInsideCaptureScope,
    useGlassInsideScroll,
    useGlassProviderId,
    useGlassReducedMotion,
    useGlassSamplingProviderId,
} from './GlassSurface';
export type { GlassAppearanceProviderProps, GlassMaterialProviderProps, GlassSamplingSource, GlassSurfaceProps } from './GlassSurface';
export { useGlassButtonGesture, useGlassPressMotion } from './useGlassPressMotion';
export type { GlassButtonGestureOptions, GlassPressMotion } from './useGlassPressMotion';
export { glassController, setSharedPassEnabled, setSharedPassProbe } from './glassController';
export { getGlassNativeEngine, setGlassNativeEngine } from './glassNativeEngine';
export type { GlassNativeEngine } from './glassNativeEngine';
export { getGlassRuntime, setGlassRuntime } from './glassRuntime';
export type { GlassRuntimeConfig, GlassRuntimeEngine } from './glassRuntime';
export { GlassTabLens } from './GlassTabLens';
export type { GlassTabLensProps } from './GlassTabLens';
export { GlassTabBar, GLASS_TAB_BAR_CONTENT_INSET } from './GlassTabBar';
export type { GlassTabBarItem, GlassTabBarProps } from './GlassTabBar';
export { beginEffectiveScrollFpsSession, getLiquidGlassPerformanceStats, setLiquidGlassPerformanceTelemetryEnabled } from './performanceTelemetry';
export type { LiquidGlassPerformanceStats } from './performanceTelemetry';
export { getLocalGlassNativeEngine, getLocalGlassTelemetry, setLocalGlassHardwareLayerExperimentEnabled, setLocalGlassNativeEngine, setLocalGlassTelemetryEnabled, setLocalGlassVisibleItemCount } from './localGlassTelemetry';
export type { LocalGlassNativeEngine, LocalGlassRendererKind, LocalGlassTelemetrySnapshot } from './localGlassTelemetry';
export type { GlassMaterialTokens, GlassOpticsModel, GlassQuality, GlassReferenceHighlightStyle, GlassReferenceInteractionProfile, GlassTokens, GlassVariant } from './types';
export { getSurfaceRendererPolicy, getSurfaceRendererPolicyOverride, setSurfaceRendererPolicyOverride } from './surfaceRendererPolicy';
export type { GlassSurfaceRole, LocalGlassRenderer } from './surfaceRendererPolicy';
