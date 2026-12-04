# Renderer architecture / 渲染架构

The library ships one Android renderer. `LiquidGlassProvider` and the public controls use it automatically; applications do not select an engine.

本库只有一条正式 Android 原生渲染路径。应用使用 `LiquidGlassProvider` 和公开组件即可，不需要选择引擎。

```mermaid
flowchart TD
    Controls[Public components] --> Surface[GlassSurface]
    Surface --> Host[Surface provider and portal registry]
    Host --> Bridge[LiquidGlass Expo module]
    Bridge --> Capture[GlassCaptureView: scene recording]
    Bridge --> View[GlassSurfaceView: native surface]
    View --> Controller[GlassViewController]
    Controller --> Motion[GlassSurfaceHost: native motion]
    Controller --> Sampling[SurfaceFrameBuilder: source coordinates]
    Sampling --> Reference[GlassViewRenderer: reference-parity optics]
    Sampling --> Optics[GlassSurfaceRenderer: other optical models]
    Capture --> Sampling
    Bridge --> Local[LocalMaterialView: procedural material]
```

## Source map

| Responsibility | Entry point |
| --- | --- |
| Component API and surface placement | `src/GlassSurface.tsx` |
| Theme, route and scroll contexts | `src/surface/contexts.tsx` |
| Stable capture host and registries | `src/surface/MaterialProvider.tsx`, `registry.ts` |
| Portal grouping and native draw order | `src/surface/PortalLayers.tsx` |
| In-flow native surfaces and foreground transforms | `src/surface/InlineSurface.tsx` |
| Native view properties and direct pointer/value delivery | `src/nativeGlassViews.ts`, `src/surface/NativeSurface.tsx` |
| Floating navigation | `src/GlassTabBar.tsx`, `src/components/ReferenceTabBar.tsx` |
| Custom inline navigation and gestures | `src/tabs/InlineTabBar.tsx`, `useInlineTabGesture.ts` |
| Expo module and view registration | `android/src/main/java/expo/modules/liquidglass/LiquidGlassModule.kt` |
| Native scene/consumer registry | `android/src/main/java/expo/modules/liquidglass/GlassRegistry.kt` |
| Native lifecycle and configuration | `android-core/src/main/java/io/github/luckylca/liquidglass/backdrop/GlassViewController.kt` |
| Sampling coordinates and frame parameters | `backdrop/SurfaceFrameBuilder.kt` |
| Press, drag and release transforms | `backdrop/SurfaceInteraction.kt` |
| Cached effects and platform tiers | `backdrop/internal/GlassViewRenderer.kt` |
| Reference optical uniforms, shadows and highlights | `backdrop/internal/ReferenceParityPasses.kt` |

The native paths in the last four rows are relative to `android-core/src/main/java/io/github/luckylca/liquidglass/`.

The controller dispatches the requested optical model to the reference-parity or height-field/SDF drawing code. They share recording coordinates and native motion; they are optical models within the same renderer, not selectable production engines.

## Live optics and local materials

Live glass records the actual background scene and samples it for blur, refraction, dispersion and lighting. A surface never captures itself. Recording modes and provider coordinates remain explicit, and inactive pages retain their native view trees while drawing is suspended.

`LocalMaterialView` is a procedural material view registered by the same Expo module. It does not record or refract the page. Components use it where a local material is requested; it is not an alternate scene renderer. iOS and Web use the Skia/local material fallbacks. Android selects the available shader, blur or scrim tier from the platform capabilities.

实时玻璃采样真实背景，保留模糊、折射、色散和光照。`LocalMaterialView` 是同一个 Expo 模块提供的本地材质视图，不负责背景录制，也不是另一套场景引擎。Android 按系统能力选择光学、模糊或基础材质；iOS 和 Web 使用 Skia / 本地材质回退。

## Contributing safely

Sampling geometry and interaction transforms have one owner each. Keep the native foreground container boundaries, recording origins, travelling-lens translations and capture modes consistent when changing one of these modules. The split helpers operate on their host's existing state on the UI thread; they do not add frame callbacks or move work to JS.

Run the JS tests, native unit tests and a packed consumer build. For renderer or gesture changes, compare screenshots and real-device interaction states as well as FrameTimeline presentation. See [the example guide](../example/README.md) and [measurement notes](demo.md).

For an existing 0.2 installation, see [migration to 0.3](migration-0.3.md). A native rebuild is required after upgrading.
