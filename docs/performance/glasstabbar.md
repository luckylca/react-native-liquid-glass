# GlassTabBar (reference-parity)

Pinned reference: `AndroidLiquidGlass/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidBottomTabs.kt`
at the commit recorded in `THIRD_PARTY_NOTICES.md`.

Exported as `GlassReferenceTabBar` because `GlassTabBar` already names the
Reanimated-driven bar; this one runs on the shared motion driver, which is the single
writer of the selection fraction.

## The three layers

The reference builds three layers out of the same content, and the whole look depends on
getting their roles right:

1. **Capsule** (64dp, 4dp padding) — glass, samples the scene. `blur 8dp`,
   `lens 24/24`, `vibrancy`, scale `lerp(1, 1+16dp/width, press)`.
2. **Plain row** — the tab icons and labels in the content colour, no glass.
3. **Accent copy + lens** — the same row tinted with the accent colour, clipped to a
   one-tab-wide capsule that translates with the selection, and the travelling glass
   above it (`lens 10/14`, chromatic aberration, no blur at rest).

The accent copy is what makes the selected icon look like it is *inside* the glass.
Painting a second icon on top of the glass is the tempting shortcut and produces a ghost:
the plain icon keeps showing at the lens edges. Here the copy is clipped to a capsule
that translates with `current * tabWidth` and the row inside counter-translates, so the
selected glyph stays registered with the plain row while only it shows through the glass.

## State ownership

- **Selection index**: React state (`internal` / controlled `index`). Selection is
  discrete; the lens's resting position is layout (`left: inset + index * tabWidth`).
- **Selection fraction**: `GlassMotionDriver`'s value spring, fed by `useGlassKnobMotion`.
  It drives press magnification, velocity shear and any continuous readout. A drag
  retargets the spring; a release keeps the finger's velocity; the spring is re-aimed
  whenever the index or the geometry changes.
- Gesture: Pan + Tap exclusive pair, the same shape the switch and slider use. A Pan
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

## Known gaps

- The travelling glass's view-level translation is unreliable across Fabric commits: the
  resting position is carried by layout instead, so a *drag* shows the accent copy and
  the refraction following the finger but the glass silhouette itself only lands when
  the selection commits. Making the silhouette itself follow the drag continuously needs
  the LAYER_TRANSLATION uniform path (the one the switch uses) fed with the tab fraction,
  which is the next step.
- The glass at rest is deliberately near-invisible (reference veil `black@0.1` fading
  with press); the visible selection cue is the accent copy through the glass, matching
  the fixture.

## Reproduce

```bash
cd example/android
# after any node_modules change, both caches must be invalidated or the APK ships the
# previous code — this bit twice during this stage
rm -rf app/build/generated/assets app/build/intermediates/assets \
       app/build/intermediates/merged_assets
rm -rf "$TMPDIR"/metro-file-map-*
ANDROID_HOME=$ANDROID_HOME JAVA_HOME=$(/usr/libexec/java_home -v 21) \
  ./gradlew :app:createBundleReleaseJsAndAssets --rerun-tasks :app:assembleRelease
adb -s $ADB_SERIAL install -r app/build/outputs/apk/release/app-release.apk
```

`npm pack` packages `lib/` only; `android-core/` and `android/` sources must be copied
into `node_modules/@newhu/react-native-liquid-glass/` for the demo build to see native
changes.
