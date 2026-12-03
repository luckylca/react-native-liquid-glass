# NewHu consumer integration — 2026-12-03

The completed `perf/liquid-glass-120hz` branch was fast-forwarded into `main`
through `3a7d6cc`. NewHu consumes this package through its existing
`file:project/react-native-liquid-glass` npm dependency and `src/ui` adapter.
Metro resolves the package's React Native export; Expo autolinks its Android
adapter and the Expo plugin links `android-core`. No application-side animation,
renderer tuning, source alias or replacement navigation implementation was added.

## Consumer issues found and corrected

- The production floating `GlassTabBar` is a different public component from
  the catalog's `ReferenceTabBar`. Its lens sampled the route without the tab
  icons, covering the selected icon. It now records a complete active-color
  tab row separately from the visible row and the lens. The actual capture id
  is resolved inside the overlay's scope, since a floating overlay mounts
  outside the calling page's capture context. Existing tap, double-select,
  long-press, drag and cancellation callbacks are retained.
- `SearchBar` had a zero-height intrinsic content row in the above-glass path.
  Its row now retains the control's minimum height. Its hidden measurement copy
  also mounted another auto-focusing `TextInput`, whose blur caused NewHu's
  controlled expanded search route to return immediately. An optional
  `GlassSurface.measurementContent` lets this control measure a passive view
  while mounting the real input once. Other surfaces retain their existing
  measurement behavior.

## Verification

- Package build, typecheck, 47 unit/structural tests and npm pack passed.
- NewHu `npm run check` passed, including Hyper UI's 19 tests, NewHu's 157
  tests, typecheck, lint and 10 Python performance gates.
- NewHu arm64 Release built with Hermes, minification, resource shrinking and
  legacy native-library packaging. The final APK SHA-256 is
  `297695157f58ac8b4197d0873a571164e715b9454db2f8c8cec8cad06ffeb5f5`.
- Source-map contents were compared with all 86 bundled package modules.
  The APK's embedded JS bundle and the installed APK were independently
  checked against the build outputs. Force the bundle task when changing a
  local package; a successful native build alone does not prove fresh JS.
- Xiaomi 23117RK66C (`9ea3b4d2`, Android 16, 120 Hz): inspected home/search,
  floating tab selection and long-press drag, HyperOS/Liquid Glass round trip,
  ThemeSet scrolling, Storage's empty state, and dialog open/cancel/back.
  Search retained one editable input and accepted committed IME text. No user
  content was deleted and app data was preserved during APK updates.

This is integration and interaction acceptance. The earlier standalone Expo
benchmark results remain in their own report; this session does not establish
120 Hz across every NewHu business page. Synthetic ADB input is not a physical
finger test. Raw screenshots, manifests and build logs are ignored under the
consumer's `.perf-runs/newhu-component-integration*` paths.
