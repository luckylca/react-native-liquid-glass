# @newhu/react-native-liquid-glass

A complete Liquid Glass UI library for React Native: the controls, the theme, the
motion, **and** the Android optical renderer.

This package is standalone. It does not import, re-export or otherwise depend on
any other UI library, and it does not require one to be installed. Its theme,
its component set and its native engine are all self-contained.

## What you get

**Controls** — `Button`, `Card`, `Checkbox`, `Switch`, `Slider`, `SegmentedControl`,
`SearchBar`, `TopAppBar`, `NavigationBar`, `Dialog`, `BottomSheet`, `Menu`,
`Snackbar`, `Toast`, `Input`, `ListRow`, `NumberWheel`, `ProgressIndicator`,
`SurfaceGroup`, `PreferenceGroup`, plus the optical-only `GlassButton`,
`GlassFab`, `GlassMagnifier`, `GlassPlayground`, `ReferenceSlider`, `ReferenceTabBar` and `FlightIcon`.

`AdaptiveLuminance` chooses between caller-provided light and dark foreground
colors using WCAG relative-luminance contrast. The host supplies a normalized
backdrop sample; scene capture and optical rendering remain the native engine's
responsibility.

**Page composition** — `PageScaffold`, `PageScrollView`, `PageFlatList`,
`PageFlashList`, `PageContent`, `SettingsPage`, `StaticSettingsPage`,
`SettingsSection`, `FeedPage`.

**Primitives and motion** — `Text`, `Icon`, `Divider`, `Pressable`,
`PressableScale`, `PressIndication`, `MotionProvider` and the spring tables.

**The renderer** — `GlassSurface`, `GlassMaterialProvider`, `RouteGlassCaptureScope`,
`glassController`, `GlassTabBar`, the engine selectors and telemetry. Also
available from the `./renderer` subpath for consumers that want only the optical
API.

## Install

```sh
npm install @newhu/react-native-liquid-glass liquid-glass-kit
```

Peer dependencies: `react`, `react-native`, `react-native-reanimated`,
`react-native-worklets`, `react-native-gesture-handler`,
`react-native-safe-area-context`, `expo-modules-core`, `expo-haptics`,
`@shopify/react-native-skia`, `@expo/config-plugins`, and optionally
`@shopify/flash-list` and `react-native-svg`.

The package patches its upstream `liquid-glass-kit` dependency on install. If
your installer suppresses lifecycle scripts, run it yourself:

```sh
npx liquid-glass-patch .            # or: npx @newhu/react-native-liquid-glass/scripts/apply-legacy-patches.mjs .
```

The runner is idempotent: it probes first, applies only what is missing, and
exits cleanly when the stack is already in place.

Two peers are capped, because a caret range resolves to a release that cannot
coexist with this package's Worklets peer:

| Peer | Range | Why |
| --- | --- | --- |
| `react-native-reanimated` | `~4.1.1` | 4.2 requires Worklets 0.7+, 4.3 requires 0.8.x |
| `@shopify/react-native-skia` | `>=2.2 <2.10` | 2.10 requires Worklets 0.7+ |

Pin `expo-font` to your SDK's line (`~14.0.12` on Expo 54). It arrives as a peer
of `@expo/vector-icons` with the range `>=14.0.4`, so an unpinned install picks up
the newest major, whose autolinking block omits a `version` field and fails the
Gradle settings phase.

## Demo

`example/` is a launchable Expo catalog that consumes the packed tarball, so the
Android native module sources arrive the way an outside project receives them.
It follows the reference project's component, system UI, scrolling, settings and
about pages using the public React Native API:

```sh
cd example && npm install && npx expo run:android
```

See `example/README.md` for the config-plugin reference and tarball workflow.

### Dialogs

`Dialog` owns its glass card, dimming, enter/exit motion and dismissal. `Button`
inside it automatically uses the solid dialog capsule and its press/drag spring;
the consumer supplies ordinary state and callbacks:

```tsx
import { Button, Dialog } from '@newhu/react-native-liquid-glass';

<Dialog visible={open} onClose={() => setOpen(false)} title="Confirm" summary="Continue with this action?">
  <Button type="primary" onPress={() => setOpen(false)}>Okay</Button>
</Dialog>
```

`DialogContent` exposes the same card without mounting an overlay, useful for
an inline preview. `DialogAction` exposes the solid capsule on its own. Neither
requires consumer animation worklets or native renderer configuration.

### Transient feedback

`Toast` provides a compact glass capsule with an optional status tone, action and
dismiss button. It owns its overlay, safe-area clearance, material and motion;
the consumer owns the notification state and timeout. `Snackbar` remains a
compatible entry into the same renderer.

```tsx
import { Toast } from '@newhu/react-native-liquid-glass';

<Toast visible={notice !== ''} message={notice} tone="success"
  onDismiss={() => setNotice('')} />
```

Use `actionLabel` / `onAction` for an actionable notice, and
`withDismissAction` for an explicit close control. Outgoing content stays visible
until the exit finishes. A `ListRow` also supplies its press state to a passive
trailing `Switch interactive={false}`, so the switch retains its held lens
feedback while the row remains the sole owner of the action.

Add the config plugin to `app.json`:

```json
{ "plugins": ["@newhu/react-native-liquid-glass/app.plugin.js"] }
```

## Use

```tsx
import { LiquidGlassProvider, GlassSurface, Button, Text } from '@newhu/react-native-liquid-glass';

export default function App() {
    return (
        <LiquidGlassProvider mode="system">
            <GlassSurface variant="card" positioning="inFlow" sampling="backdrop">
                <Text type="headline1">Liquid Glass</Text>
                <Button type="primary" onPress={() => {}}>继续</Button>
            </GlassSurface>
        </LiquidGlassProvider>
    );
}
```

`LiquidGlassProvider` owns the theme, the reduced-motion flag and — when you pass
a `backdrop` — the native scene recorder. Without a backdrop it falls back to
`GlassAppearanceProvider`, which renders optics against a static scene and mounts
no recorder. That is the right choice for a preview, a gallery or a test.

### Theme

`liquidGlassLightTheme` / `liquidGlassDarkTheme` are the complete token set:
palette, typography, spacing, radius, component metrics, presentation semantics
and the `glass` optical materials. `LiquidGlassThemeProvider` (or the provider
above) publishes them; `useLiquidGlassTheme()` reads them.

`buildLiquidGlassTheme(dark, fonts)` builds a theme from the same tables with a
caller-supplied font stack — useful for tests and for non-RN renderers.

### Surfaces

`GlassSurface` is the material primitive every control is built from:

- `variant` selects a material profile (`surface`, `card`, `preferencePanel`,
  `bar`, `search`, `menu`, `sheet`, `dialog`, `control`, `tabBar`, `lens`).
- `sampling="backdrop"` samples the live scene; `sampling="local"` renders the
  material against a local backdrop.
- `samplingSource` picks `routeScene` or `themeBackdrop`.
- `inlineBackdrop` renders a surface in place, for a fixed-scene preview.
- `surfaceRole="recycledCard"` tunes invalidation for a reused list row.

The optical parameters (refraction, dispersion, highlights, blur, saturation,
Fresnel, inner shadow) come from the theme's `glass.materials` and are consumed
by the native renderer directly. Tuning them changes what the device paints.

### Native engine

The Android renderer lives in `android-core/` (Kotlin `RenderNode` backdrop
recorder, shaders, shared pass) and `android/` (Expo module views). The engine is
fixed when a provider mounts — switching appearance must not swap the native
surface tree.

## Tests

```sh
npm ci
npm run build
npm run typecheck
npm test          # theme semantics, optical token completeness, provider structure, independence
npm pack
```

`npm run typecheck` covers library source only. The demo is a separate project
with its own install and its own `tsconfig.json` — check it from `example/` with
`npm run typecheck` after `npm install` there.

The independence test scans the package source and manifest. It asserts that this
package imports no other UI library and no application code, and that it carries
no HyperOS theme implementation — the two libraries are peers, not layers. ColorOS
has been removed from the application entirely; a future visual language would be
a third independent package, not a branch inside this one.

## License

UNLICENSED. `licenses/Apache-2.0-Kyant0-Shapes.txt` covers the contributed shape
geometry; `THIRD_PARTY_NOTICES.md` lists upstream components.
