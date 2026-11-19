# GlassSlider

Pinned reference: `AndroidLiquidGlass/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidSlider.kt`
at the commit recorded in `THIRD_PARTY_NOTICES.md`.

## What the reference does

| Reference term | Value | Where it lives here |
| --- | --- | --- |
| Rail | full width, 6dp tall capsule | `GlassSlider` — a flat `View` |
| Accent | `0xFF0088FF` light, `0xFF0091FF` dark | `ACCENT_LIGHT` / `ACCENT_DARK` |
| Rail off | `0xFF787878` @ 0.20 light, `0xFF787880` @ 0.36 dark | `RAIL_OFF_LIGHT` / `RAIL_OFF_DARK` |
| Fill width | `trackWidth * progress` | `fillWidth`, same fraction as the knob |
| Knob | 40×24 capsule, the only glass | one `GlassSurface` |
| Knob centre | `trackWidth * progress` | driver: `value * trackLength - width/2` |
| Knob clamp | `coerceIn(-size/4, trackWidth - 3*size/4)` | `InteractionDeformation` SLIDER_KNOB |
| Track sample | `lerp(2/3, 1, press)` × `lerp(0, 1, press)` | `sliderTrackSampleScale` |
| Velocity shear | `velocity / 10` | `KNOB_VELOCITY_DIVISOR` |
| Pressed scale | 1.5 | `KNOB_PRESSED_SCALE` |

The knob opens the track sample to its full length on press where the switch opens it to
three quarters. A slider's knob covers a longer stretch of rail, so it needs to show more
of it; copying the switch's factor makes the lens read as under-filled under the finger.

## One fraction, four consumers

The value is a single number in `GlassMotionDriver`. Rail fill width, knob translation,
the magnified rail inside the knob, and the accent colour all read it, so colour cannot
arrive before the thumb.

```
JS gesture  →  useGlassKnobMotion  →  valueEvent  →  ExpoGlassSurfaceCoreView
                                                         ↓ (dp → px)
                                                    GlassMotionDriver.value spring
                                                         ↓
                                            state.selectionProgress / translationX
                                                    ↓                    ↓
                                        parity shader composite     View translation
```

The fraction is quantised to 1/24 of the track for React state, so a fast drag does not
re-render the control's subtree; the native prop is written every frame, which is a
Fabric prop update on one view, not a React render.

## Native additions this stage

- `GlassMotionDriver`: `kindOf()`, a value spring (`GlassSprings.value`), and
  `animateValueTravel` / `dragValueTravel`. A drag **retargets** the spring rather than
  writing the value through, matching the reference's `DampedDragAnimation`.
- `GlassViewController.forwardValue` caches the last reported value and replays it via
  `applyPendingValue()` once a travelling-kind driver exists. A controlled slider
  publishes its value during layout, before the first draw installs the material that
  creates the driver; applying it to a `STATIC` driver dropped it silently.
- `GlassViewController`: the travelling knob's offset is written to `host.translationX`
  at draw time from the motion state.
- `GlassSurfaceRenderer`: the recorded node is no longer translated. The View moves
  instead, which is what the reference's `graphicsLayer.translationX` does. Translating
  both moved the knob twice, and inside a knob-sized clip the offset was discarded anyway.
- `ExpoGlassSurfaceCoreView.forwardValue`: converts dp to px. React Native reports layout
  in dp; the driver works in px.

## Bugs found on device, in the order they were found

1. `valueEvent` was declared in `GlassSurface`'s prop list but never passed to either
   native view. The knob never moved at all.
2. `GlassMotionDriver` for a parity slider was `STATIC` when the value arrived, because
   the driver is created by `setMaterial`, which runs during the first draw.
3. `applyInteractionTransform()` cleared `host.translationX` every frame for every
   non-button profile, erasing whatever a spring had produced.
4. `GlassSurfaceRenderer` translated the recorded node *and* the View moved, doubling the
   offset — and the node's translation was clipped away by the knob's own bounds.
5. `forwardValue` mixed dp with px: a 1016px rail was registered as 272px.
6. `valueForPx` read `railWidth` from a closure captured before layout; a guard on zero
   returned the minimum for every touch, so a tap at 78% computed 0%.
7. The knob was measured along `railWidth - knobWidth` while the fill was measured along
   `railWidth`, so the lens lagged the fill by up to a knob width.

## Device result

Redmi K70 Pro (`9ea3b4d2`), Release APK, 1224×2912 @ 520dpi.

- Rest at 35%: knob centre on the fill's end, label 35%.
- Drag to 83%: knob centre on the fill's end, label 83% — `slider-83.png`.
- Step 0.2: taps land on 0.2 and 0.6 — `slider-step.png`.
- `slider-recording.mp4`: one continuous drag plus two rail taps on the stepped slider.

## Known gap

The parity shader's knob rim is one term rather than the reference's separate
outer-highlight and inner-shadow layers. Indistinguishable at 1×, close at 3×.

## Reproduce

```bash
cd example/android
ANDROID_HOME=$ANDROID_HOME JAVA_HOME=$(/usr/libexec/java_home -v 21) \
  ./gradlew :app:assembleRelease --console=plain
adb -s $ADB_SERIAL install -r app/build/outputs/apk/release/app-release.apk
```

The JS bundle is cached by Gradle and by Metro's file map. After changing only the
package under `node_modules`, both have to be invalidated or the APK ships the previous
code:

```bash
rm -rf app/build/generated/assets app/build/intermediates/assets \
       app/build/intermediates/merged_assets
rm -rf "$TMPDIR"/metro-file-map-*
./gradlew :app:assembleRelease --rerun-tasks
```

`npm pack` packages `lib/` only. `android-core/` and `android/` sources have to be
copied into `node_modules/@newhu/react-native-liquid-glass/` for the demo build to see
native changes.
