# Liquid Glass Expo catalog

A standalone Expo app that consumes `@newhu/react-native-liquid-glass` from an
npm tarball. Android native module sources arrive through the package archive,
as they do for an outside project. The app follows the reference project's
catalog navigation and demonstrates the library through its public package API.

## Pages

- **Liquid Glass components:** Buttons, Toggle, Slider, Bottom Tabs, Dialog,
  Glass Playground, Adaptive Luminance, Progressive Blur, Magnifier and More
  Controls (Input, Menu, NumberWheel and PreferenceGroup).
- **System UI:** Lock Screen, Control Center, Notifications, Scroll Container
  and Lazy Scroll Container.
- **Other:** Settings, About and a fixed-scene reference-lens page.

`GlassMagnifier`, `GlassPlayground` and `AdaptiveLuminance` are reusable library components.
The playground page imports `GlassPlayground` from the installed package, including
its transform gestures, optical parameter panel and reset action. Other hosts can
render the same component inside a `LiquidGlassProvider` with their own backdrop.
Adaptive luminance accepts a normalized sample from the host; it does not add a
second scene-sampling engine. Progressive Blur compares separate material
regions with increasing blur values.

## Run

```bash
cd example
npm install
npx expo run:android      # builds the native module; iOS uses the system glass
```

`vendor/newhu-react-native-liquid-glass-0.2.0.tgz` is produced by `npm pack` in
the package root. Regenerate it after changing the package:

```bash
cd ..
mkdir -p example/vendor
npm pack --pack-destination example/vendor
cd example && npm install ./vendor/newhu-react-native-liquid-glass-0.2.0.tgz
```

For an Android Release after replacing the tarball, explicitly rebuild the JS
bundle. Gradle excludes node_modules from its normal JS input tracking and can
otherwise ship old component JS while rebuilding native code:

```powershell
cd android
.\gradlew.bat :app:createBundleReleaseJsAndAssets --rerun-tasks '-PreactNativeArchitectures=arm64-v8a'
.\gradlew.bat assembleRelease '-PreactNativeArchitectures=arm64-v8a'
```

The component-owned `scripts/performance/run-expo-perf.py` verifies the APK bundle
against the build output and compares its source map with the installed package
before measuring. The catalog uses the public `ReferenceTabBar`, `DialogContent`
and `Button` implementations; it does not implement its own optical renderer or
dialog action motion.

## Why a tarball instead of `file:..`

A directory dependency installs as a symlink. Metro then resolves `react` and the
other peers from the package's own `node_modules`, which is a different copy from
the one the demo runs against, and bundling fails on an unresolved module. A
tarball installs as a real directory, so there is exactly one copy of each peer.

## Watchman

If Metro reports a peer as missing while the file plainly exists, the watchman
root probably points at a parent directory:

```bash
watchman watch-del "$PWD/.."
watchman watch-project "$PWD"
```

## Native module

The package carries `android/` and `android-core/` sources plus an Expo config
plugin. `app.json` references the plugin by package name:

```json
"plugins": ["@newhu/react-native-liquid-glass"]
```

A relative path would point outside this project, since the package is installed
from a tarball.
