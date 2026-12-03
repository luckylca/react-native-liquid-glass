# GlassTabBar (reference-parity)

Pinned reference: `AndroidLiquidGlass/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidBottomTabs.kt`
at the commit recorded in `THIRD_PARTY_NOTICES.md`.

The catalog uses the public `ReferenceTabBar`; the index-based API is exported
as `GlassReferenceTabBar`. `GlassTabBar` is the application's floating bar API.
The native motion driver owns the travelling lens. The complete accent scene
stays registered with the bar; only the native lens travels across it.

## The three layers

The reference builds three layers out of the same content, and the whole look depends on
getting their roles right:

1. **Capsule** (64dp, 4dp padding) — glass, samples the scene. `blur 8dp`,
   `lens 24/24`, `vibrancy`, scale `lerp(1, 1+16dp/width, press)`.
2. **Plain row** — the tab icons and labels in the content colour, no glass.
3. **Accent scene + lens** — a complete accent-coloured row is captured over
   the glass backdrop. A separate visible body paints the plain row. The
   travelling lens reads the accent scene, so even a refracted sample outside
   the selected cell sees the correct coloured glyph.

The capture and visible layers are siblings. Their backdrop bodies sample the
parent scene; the lens samples the dedicated accent provider. This avoids a
RenderNode sampling cycle and prevents black glyphs being mixed into the
magnified selection at the edge of a moving clip. Only the native lens owns
selection travel; a second moving accent mask is not needed.

## State ownership

- **Selection index**: controlled `selected` (or `index` in the index-based API).
  The lens starts at the first cell's inset; native translation supplies all
  travel, including the resting selection, without a second layout offset.
- **Selection fraction**: `GlassMotionDriver`'s value spring, fed by `useGlassKnobMotion`.
  It drives press magnification, velocity shear and any continuous readout. A drag
  retargets the spring; a release keeps the finger's velocity; the spring is re-aimed
  whenever the index or the geometry changes.
- Gesture: Pan + Tap race, the same shape the switch and slider use. A Pan
  that never activates fires no `onEnd`, so a plain tap would select nothing — measured
  on device. Tap resolves by nearest tab *centre* (`round(x/tab - 0.5)`), a drag by
  where the finger is.

Geometry is read through refs inside the gesture callbacks: captured by value they are
the pre-layout zeros and every release computed index 0.

## Native fix

`applyInteractionTransform` and the draw-time translation writer both enumerated the
travelling kinds as SLIDER_KNOB / TOGGLE_KNOB and zeroed everything else. TAB_LENS had
its translation erased on the frame a tap produced, so the lens stayed parked at the
origin tab even though the driver's state read the right value. TAB_LENS is now in the
shared list in both places.

## Device result

Redmi K70 Pro (`9ea3b4d2`), Release APK, 1224×2912 @ 520dpi.

- Tap tab 4: accent copy and lens move to the fourth tab — `tabs-select-4.png`.
- Tap tab 1: back to the first — `tabs-select-1.png`.
- Drag across tabs: follows the finger, commits the nearest tab on release.
- `tabs-recording.mp4`: tap → tap → drag → tap-back in one sequence.

## 2026-12-03 corrections

- Tab refraction height and amount both multiply press progress, as in both
  pinned references. At rest they are zero. Previously the full lens pulled a
  duplicate fragment of the selected glyph into the capsule's top edge.
- The lens reads a full accent scene, rather than a one-cell clipped copy.
  The source and visible rows are separated; there is no independently animated
  clip to lag behind the lens or to capture initially at zero width.
- A 28dp icon layout box centres the 24dp glyph; a 2dp gap precedes the 12sp
  label's 14dp line box. Pointer release no longer starts an extra 160ms press
  pulse. Accessibility activation retains its explicit pulse.
- The index-based bar uses the same 1000-stiffness value spring and reference
  optical highlight/shadow values.

Light/dark, first entry, tab 3/4 selection, drag and settled states were inspected
on `9ea3b4d2`. Raw evidence is ignored under the consumer workspace's
`.perf-runs/glass-component-style-audit/`; this does not claim full pixel equality
with every reference interaction frame.

## Reproduce

```powershell
npm pack --pack-destination example/vendor
cd example
npm install --offline --ignore-scripts --no-audit --no-fund ./vendor/newhu-react-native-liquid-glass-0.2.0.tgz
cd android
# Replacing a tarball does not invalidate Gradle's JS task automatically.
.\gradlew.bat :app:createBundleReleaseJsAndAssets --rerun-tasks '-PreactNativeArchitectures=arm64-v8a'
.\gradlew.bat assembleRelease '-PreactNativeArchitectures=arm64-v8a' '-Pexpo.useLegacyPackaging=true' '-Pandroid.enableMinifyInReleaseBuilds=true' '-Pandroid.enableShrinkResourcesInReleaseBuilds=true'
```

`npm pack` contains the JS entries, `src`, `android-core` and `android` native
sources. Install the tarball normally; do not copy native sources into
node_modules separately. `run-expo-perf.py` checks that APK Hermes bytes match the
build's bundle and that its source map matches the installed component sources.
