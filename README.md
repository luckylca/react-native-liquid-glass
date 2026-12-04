# React Native Liquid Glass

A standalone Liquid Glass UI library for React Native: optical materials, animated controls, theme tokens and page templates, powered by a native Android backdrop renderer.

**Package:** `react-native-liquid-glass` · **Version:** 0.2.0

**English** | [简体中文](README.zh-CN.md)

![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue) ![Performance optimized](https://img.shields.io/badge/performance-optimized-22c55e)

[Repository](https://github.com/luckylca/react-native-liquid-glass) · [Issues](https://github.com/luckylca/react-native-liquid-glass/issues) · [Expo example](example/README.md) · [Native example](example/android-native/README.md)

## Showcase

Real Android device screenshots from the standalone Expo example.

| Buttons | Tab navigation | More controls |
| :---: | :---: | :---: |
| <img src="docs/images/buttons.webp" width="260" alt="Liquid Glass buttons"> | <img src="docs/images/tabs.webp" width="260" alt="Liquid Glass tab navigation"> | <img src="docs/images/controls.webp" width="260" alt="Liquid Glass controls"> |

## Performance optimized

Optimized for high-refresh-rate scrolling and continuous interaction, with refraction, blur, dispersion, highlights and spring motion preserved.

- **Native rendering reuse.** Reuses RenderNodes and recorded scenes, distinguishes paint, structure and geometry changes, and reduces redundant recording and drawing.
- **Direct touch feedback.** Held-button movement, draggable switches and tab lenses use native interaction and UI-thread animation instead of React updates on every MOVE event.
- **Coordinated page sampling.** Inactive pages stop publishing and drawing glass while retaining their component trees. Scroll position and lens placement share consistent sampling coordinates.
- **Ready-to-use components.** These optimizations live inside the library and its page templates. Consumers import and compose controls directly.

## Features and platforms

- Real backdrop sampling, blur, refraction, chromatic dispersion, edge highlights, shadows and continuous-curvature geometry.
- Touch-following button feedback, draggable switches, magnetic sliders, travelling tab lenses and spring settling.
- Light, dark and system appearance, plus an explicit reduced-motion preference.
- A complete component set, from text and icons to settings pages, feeds, dialogs, sheets and notifications.
- Public APIs for both ready-made controls and custom optical surfaces.

| Platform | Implementation |
| --- | --- |
| Android | Primary native Core implementation; full RuntimeShader / AGSL optics require Android 13 / API 33+ |
| Earlier Android | Core minSdk is 24; uses available material fallback paths |
| iOS / Web | Local materials and component fallbacks; the Android Core live-backdrop renderer is Android-specific |
| Expo | Requires a development build or native build; Expo Go does not include the custom native module |

## Version requirements

The development baseline is Expo SDK 54 and the React Native New Architecture.

| Dependency | Supported range / example version |
| --- | --- |
| React | `>=19 <20` / `19.1.0` |
| React Native | `>=0.81 <0.82` / `0.81.5` |
| Reanimated | `~4.1.1` |
| Worklets | `^0.5.1` / `0.5.1` |
| Gesture Handler | `^2.28.0` |
| Safe Area Context | `^5.6.0` |
| React Native Skia | `>=2.2 <2.10` / `2.2.12` |
| Expo Modules Core / Haptics | `^3.0.0` / `~15.0.8` |
| liquid-glass-kit | `1.0.0`, with the compatibility patches included in this package |

The library also uses Expo config plugins, Expo vector icons, FlashList and SVG. See [package.json](package.json) for exact ranges. FlashList and SVG are marked as optional peers; the full installation below includes them to cover the root entry point and all controls. Keep Reanimated 4.1, Worklets 0.5 and Skia below 2.10 together when using this version.

## Install from source

Build an archive from this repository, then install it in your project:

```sh
git clone https://github.com/luckylca/react-native-liquid-glass.git
cd react-native-liquid-glass
npm ci
npm run typecheck
npm test
npm pack
```

`npm pack` builds CommonJS, ESM and TypeScript declarations and creates `react-native-liquid-glass-0.2.0.tgz`. In an existing Expo SDK 54 project:

```sh
npm install /absolute/path/react-native-liquid-glass-0.2.0.tgz
npx expo install react-native-gesture-handler react-native-safe-area-context expo-haptics expo-font @expo/vector-icons react-native-svg
npm install react-native-reanimated@~4.1.1 react-native-worklets@0.5.1 @shopify/react-native-skia@2.2.12 @shopify/flash-list@2.3.2 liquid-glass-kit@1.0.0 expo-modules-core@^3.0.0 @expo/config-plugins@^54.0.0
```

For a non-Expo application, install Expo Modules first and configure the native peers. Android builds use JDK 17 and Android SDK 36.

### Expo plugin and compatibility patches

Merge this into the consuming project's `app.json`:

```json
{
  "expo": {
    "newArchEnabled": true,
    "plugins": ["react-native-liquid-glass"]
  }
}
```

The config plugin links the bundled `android-core` as `:liquidglass-core`; Expo Modules autolinking handles the React Native adapter.

The package does not run its own postinstall. After installation, run from the consuming project root:

```sh
npx --no-install liquid-glass-patch .
npx expo run:android
```

You can merge `"postinstall": "liquid-glass-patch ."` into the project's existing scripts. The patch runner requires Git and `liquid-glass-kit@1.0.0`, detects already-applied patches and reports version drift. Rebuild the native app after changing native code or plugin configuration.

## Quick start

```tsx
import React, { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import {
  GlassButton, LiquidGlassProvider, ListRow, PageScaffold,
  PageScrollView, PreferenceGroup, Switch, Text, TopAppBar,
} from 'react-native-liquid-glass';

function Backdrop() {
  return (
    <View style={[StyleSheet.absoluteFill, { backgroundColor: '#CADDEF' }]}>
      <View style={{ width: 240, height: 360, backgroundColor: '#EF9AAE', borderRadius: 100 }} />
      <View style={{ width: 320, height: 260, backgroundColor: '#82B7DE', alignSelf: 'flex-end' }} />
    </View>
  );
}

export default function App() {
  const [enabled, setEnabled] = useState(true);
  return (
    <GestureHandlerRootView style={{ flex: 1 }}>
      <SafeAreaProvider>
        <LiquidGlassProvider mode="system" backdrop={<Backdrop />} themeBackdropRevision="palette-1">
          <PageScaffold topBar={<TopAppBar title="Preferences" />}>
            <PageScrollView contentContainerStyle={{ paddingHorizontal: 20, gap: 16 }}>
              <Text type="body1">Content scrolls behind the floating glass title.</Text>
              <PreferenceGroup title="Appearance">
                <ListRow title="Notifications" trailing={<Switch value={enabled} onValueChange={setEnabled} />} />
              </PreferenceGroup>
              <GlassButton appearance="tinted" onPress={() => setEnabled(value => !value)}>
                Toggle notifications
              </GlassButton>
            </PageScrollView>
          </PageScaffold>
        </LiquidGlassProvider>
      </SafeAreaProvider>
    </GestureHandlerRootView>
  );
}
```

The application supplies `GestureHandlerRootView` and `SafeAreaProvider`. `LiquidGlassProvider` combines theme, motion preference and material configuration. The default native engine is `core`; keep the engine fixed before mounting providers rather than replacing the underlying Surface tree on appearance changes.

### Backdrop sampling

| Property / mode | Purpose |
| --- | --- |
| `backdrop` | A visible scene layer to sample, such as a photo, gradient or color composition |
| `themeBackdrop` | An optional separate stable source for controls that request it |
| `themeBackdropRevision` | Change only when the background content itself changes |
| `samplingSource="routeScene"` | Sample live page content inside the capture scope provided by page templates |
| `samplingSource="themeBackdrop"` | Sample the stable background, useful for inline controls |
| `reducedMotion` | Request reduced motion without changing business state |

With neither `backdrop` nor `themeBackdrop`, the provider supplies appearance without starting a native backdrop recorder. For live optics, provide a scene and use page templates to establish capture scopes. Keep sampling sources separate from their consumers; do not advance the backdrop revision on every scroll frame.

## Components

| Category | Public components |
| --- | --- |
| Primitives | `Text`, `Icon`, `Divider`, `Surface`, `Pressable`, `PressableScale`, `PressIndication` |
| Inputs | `Button`, `Checkbox`, `Switch`, `Slider`, `SegmentedControl`, `Input`, `SearchBar` |
| Glass controls | `GlassButton`, `GlassSwitch`, `GlassSlider`, `GlassFab`, `ReferenceSlider` |
| Navigation | `TopAppBar`, `NavigationBar`, `GlassTabBar`, `ReferenceTabBar`, `GlassReferenceTabBar` |
| Content | `Card`, `ListRow`, `PreferenceGroup`, `SurfaceGroup`, `SettingsSection` |
| Overlays | `Dialog`, `DialogContent`, `DialogAction`, `BottomSheet`, `Menu`, `Snackbar`, `Toast` |
| Additional controls | `NumberWheel`, `ProgressIndicator`, `GlassMagnifier`, `ProgressiveBlur`, `AdaptiveLuminance`, `GlassPlayground` |
| Pages and lists | `PageScaffold`, `PageContent`, `PageScrollView`, `PageFlatList`, `PageFlashList`, `PageFeedList`, `PageSettingsList`, `SettingsPage`, `StaticSettingsPage`, `FeedPage` |

`GlassButton` supports `transparent / surface / tinted` appearances, `small / medium / large` sizes and `capsule / rounded / circle` shapes. Input components use controlled values and callbacks; the library does not persist application settings.

`TopAppBar` provides an independent round back button, a centered title bubble and optional action bubbles. `GlassTabBar` is the floating navigation API; `ReferenceTabBar` is the reference-style selector. `GlassReferenceTabBar` accepts self-contained item icons. Refer to the exported types for each API.

`AdaptiveLuminance` takes a normalized luminance value from the caller. `ProgressiveBlur` composes regions with increasing blur. `GlassPlayground` includes transform gestures, optical parameter controls and reset behavior inside a provider.

## Dialogs and notifications

```tsx
import { Button, Dialog, DialogAction, Toast } from 'react-native-liquid-glass';

<Dialog visible={dialogOpen} onClose={closeDialog} title="Save changes" summary="Save this configuration?">
  <DialogAction onPress={closeDialog}>Cancel</DialogAction>
  <Button type="primary" onPress={saveChanges}>Save</Button>
</Dialog>;

<Toast visible={toastVisible} message="Saved" tone="success" onDismiss={hideToast} withDismissAction />;
```

Define the state and callbacks in your screen. A regular `Button` inside `Dialog` delegates to dialog action behavior, including held movement and spring settling. `Toast` handles the glass surface, transitions, safe-area placement and optional actions; the consumer owns visibility, timing and queueing.

## Pages, themes and motion

Use `SettingsPage` for section-based settings, `StaticSettingsPage` for short static content and `FeedPage` for feeds. For custom layouts, combine `PageScaffold` with `PageScrollView`, `PageFlatList` or `PageFlashList`; the library manages top-bar clearance, scrolling context and backdrop capture. `usePageContentInset` supports custom content hosts.

- `useLiquidGlassTheme()` reads palette, typography, spacing, geometry, component and optical tokens.
- `LiquidGlassThemeProvider` supplies theme and motion only. Use `LiquidGlassProvider` for a complete material scene.
- `resolveLiquidGlassTheme`, `liquidGlassLightTheme` and `liquidGlassDarkTheme` expose preset themes.
- `buildLiquidGlassTheme` is exported from `react-native-liquid-glass/theme`, rather than the root barrel.
- The `motion` entry point exposes spring presets, easing functions and `MotionProvider`. Standard components already own their interaction animations.

## Entry points

| Import | Contents |
| --- | --- |
| `react-native-liquid-glass` | Provider, themes, complete UI and rendering APIs |
| `react-native-liquid-glass/theme` | Theme builders, tokens and types |
| `react-native-liquid-glass/motion` | Springs, easing and motion context |
| `react-native-liquid-glass/renderer` | Surfaces, capture scopes and renderer runtime |
| `react-native-liquid-glass/app.plugin.js` | Expo config plugin |

Exports provide React Native source conditions, CommonJS, ESM and TypeScript declarations. Use public entry points instead of deep-importing `src/*`.

## Example and development

From the repository root:

```sh
npm ci
node -e "require('fs').mkdirSync('example/vendor',{recursive:true})"
npm pack --pack-destination example/vendor
cd example
npm install
npx --no-install liquid-glass-patch .
npm run typecheck
npx expo run:android
```

The standalone example consumes the archive through the public API. After changing the library, repack it and run `npm install ./vendor/react-native-liquid-glass-0.2.0.tgz` inside `example`. See the [example guide](example/README.md) for release bundle updates.

```sh
# Library checks
npm run typecheck
npm test
npm run build
npm pack

# Native-only Android example
cd example/android-native
./gradlew :liquidglass-core:testDebugUnitTest :app:assembleDebug
```

Use `gradlew.bat` on Windows. Performance and interaction verification scripts live in `scripts/performance/` and `scripts/qa/`; pass an explicit device and output directory.

## Repository layout

- `src/`: controls, theme, motion and React Native APIs.
- `android-core/`: optical rendering, geometry, recording and native interaction.
- `android/`: Expo Modules adapter.
- `example/`: standalone Expo and native examples.
- `tests/`, `scripts/`, `docs/`: regression tests, tooling and engineering documentation.

## License

Licensed under the **GNU General Public License v3.0 only (GPL-3.0-only)**. See [LICENSE](LICENSE). Third-party materials retain their own licenses and notices; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and `licenses/`.
