# GlassButton interaction — device evidence

Redmi K70 Pro (`23117RK66C`, `manet`), adb serial `9ea3b4d2`, 1224×2912 at
density 520. Release APK, `com.newhu.liquidglassdemo`, built from the component
repository at `5edb9e2`. Gestures injected with `input motionevent`; captured
with `screenrecord --size 612x1456` at 60 fps and decoded frame by frame.

## What was broken

The motion engine was already reference-accurate and produced no visible motion.
Five independent breaks sat between the finger and the shader, each sufficient on
its own to freeze the control:

| # | Break | Effect |
|---|---|---|
| 1 | Runtime engine defaulted to `'legacy'`; `setGlassNativeEngine` had no callers | Controls rendered through `liquid-glass-kit`'s view, which owns no motion driver |
| 2 | `LiquidGlassProvider` mounts a capture source only when given `backdrop`/`themeBackdrop` | `host` was `null`, so every surface took the local branch |
| 3 | The `local` guard was ordered before the inline branch | A provider without a recorder could not reach its own inline material either |
| 4 | `pointerEvent` absent from `NativeGlassSurfaceProps`; carried only on Reanimated's `animatedProps` | Fabric dropped it, and the animated channel does not reach an Expo Modules prop setter |
| 5 | Demo scene was an `ImageBackground` in the tree, not the provider's `backdrop` | Nothing to sample even once a host existed |

After fixing all five, `drawWithV3Engine` still overwrote the driver's state from
the controller's own springs every frame, so the driver's work was discarded
before it was drawn. That override is gone; the driver is the only writer.

## Trajectory

`motion-trajectory.csv` is the driver's own state sampled every animation frame
(120 Hz, 8.33 ms), read from the release build on the device during a 300 ms
press, a 60 px drag, and release:

```
frame  press    scaleX   scaleY   translationX
    0  0.1222   1.0116   1.0116    0.0000
    6  0.6539   1.0620   1.0620    0.0000
   12  0.8937   1.0848   1.0848    0.0000
   24  0.9925   1.0942   1.0942    0.0000
   36  1.0000   1.0949   1.0949    0.0000
   48  1.0000   1.0980   1.0949   +0.9231
   78  0.9211   1.0904   1.0874   +0.8960
   84  0.0530   1.0058   1.0050   +0.2168
   96  0.0035   1.0005   1.0003   +0.0365
  108  0.0000   1.0001   1.0000   -0.0362
  120  0.0000   1.0000   1.0000   -0.0087
  180  0.0000   1.0000   1.0000    0.0000
```

- The press ramps over ~40 frames (≈330 ms) to 1.0 rather than snapping. The
  press spring is critically damped (ratio 1.0), so it never exceeds its target.
- `scaleX` and `scaleY` diverge once the drag starts — 1.0980 vs 1.0949 — which is
  the anisotropic stretch, not a uniform zoom.
- The translation saturates well below the drag distance (tanh), so a hard drag
  cannot fling the body away.
- Release returns through a small overshoot (`-0.0362`) to exact rest at frame 180.
  The overshoot is the reference's own `spring(0.5f, 300f)` position spring, whose
  damping ratio is 0.5; a critically damped release would look dead by comparison.
- The tail from frame 150 in the CSV is a second, separate gesture (the two rapid
  taps), not the same spring.

Before the fix, the same gesture produced **zero changed pixels** in the button
region across every captured frame.

## Frames

`press-sequence.png` shows ten decoded frames spanning the press and the drag.
The left pill's right edge moves from x=297 to x=309 (half-resolution, so 24 px at
device resolution) while the body widens — the deformation is real geometry, not a
shader tint.

`button-rest.png` is the resting state; `acceptance-recording.mp4` is the raw
recording the frames were decoded from.

## Reproduce

```bash
adb shell am force-stop com.newhu.liquidglassdemo
adb shell am start -n com.newhu.liquidglassdemo/.MainActivity
adb shell "screenrecord --time-limit 12 --bit-rate 16000000 --size 612x1456 /sdcard/final.mp4" &
adb shell "input motionevent DOWN 300 1532; sleep 0.8; \
           input motionevent MOVE 380 1545; sleep 0.3; \
           input motionevent UP 380 1545"
adb pull /sdcard/final.mp4 .
ffmpeg -i final.mp4 f_%04d.png
```

Button bounds on this device: left `[52,1464][599,1601]`, right
`[625,1464][1172,1601]`.

## Caveat

MIUI's image/text recognition overlay (`com.xiaomi.aiasst.vision`) appears over the
content on any press longer than ~300 ms and cannot be disabled without root. It
obscures the button in some frames of the raw recording. Presses were kept under
that threshold where the geometry measurement mattered, and the trajectory table
above is the driver's state rather than a pixel measurement, so it is unaffected.
