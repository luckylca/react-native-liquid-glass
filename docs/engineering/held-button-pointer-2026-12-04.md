# Held button pointer ownership

The public `GlassButton` / `Button`, `GlassFab` and solid `DialogAction` now
share the same down/move/up/cancel lifecycle. Consumers retain their ordinary
`onPress` callbacks and do not install touch handlers or timer workarounds.

## Failure and ownership

The previous Tap/Pan race could finalize the Tap as failed before the Pan's
activation callback ran. That finalizer sent a pointer cancellation and reset
pressed feedback. Subsequent Pan updates still moved the body, but the held
optical state had already returned to idle. Pointer movement below the Pan
activation threshold was not forwarded at all. Dialog actions duplicated the
same race using their own springs.

`useButtonGesture` gives one manual recognizer ownership of the complete
sequence. It reports small moves while activation is pending. Within a scroll
container, a fast vertical gesture fails the button recognizer and lets the
list scroll. A stationary 180ms hold claims the gesture on the UI runtime;
subsequent vertical/horizontal motion and travel outside the hit rect keep
pressed feedback until release or cancellation. Release within the permitted
rect invokes `onPress` once; release outside cancels the action. Additional
pointers, system cancellation and disabled controls do not invoke it.

Moves use absolute displacement from the down event so a transformed button
does not distort its own input coordinates. The native glass path keeps the
existing direct pointer sink and native spring driver; it adds no React render
for an attached native MOVE sink. Solid dialog actions keep their existing
UI-runtime springs and pressed overlay, driven by the same recognizer. The
FAB explicitly selects the button interaction profile so its icon and glass
share the native button transform rather than a generic shader-only press.

Default-size rest appearances are preserved; no blur, refraction, optical
insets or spring constants change. The FAB radius follows its requested size.
Consumers import the updated components without application-side touch workarounds.

## Regression checks

`tests/buttonGesturePolicy.test.ts` covers scroll arbitration and release
semantics. `scripts/qa/verify-button-hold.py` accepts an explicit device,
consumer URI, button label and output directory. Use a light static backdrop
and dark label. It captures held movement in both axes, outside-held feedback,
release return and process survival; optional dialog title checking verifies
outside release cancellation and inside tap activation. For example:

```sh
python scripts/qa/verify-button-hold.py \
  --device DEVICE_ID --package CONSUMER_PACKAGE \
  --uri 'consumer://gallery?dark=0&background=solid' \
  --label 'Example button' --output /path/to/ignored-run
```

The metrics are label area/centroid proxies for the held transform, accompanied
by screenshots of the optical surface. They are not display-FPS measurements.
ADB input is synthetic and does not replace physical-finger acceptance.
Baseline source provenance can be supplied with `--source-manifest`; the script
rejects an installed APK whose SHA-256 differs from that manifest.

## Android Release acceptance

On device `9ea3b4d2` (Xiaomi 23117RK66C / Android 16), both old-package
baseline cases reproduced loss of the held transform after the first clear
movement. Final-package ordinary glass and dialog cases passed three repeats
each; standard Button and FAB cases also passed. All eight cases checked both
axes, small moves, outside-held feedback, cancellation and release return.

For ordinary glass and dialog buttons, the old/new idle control ROIs had an
RGB mean absolute error of 0.0. Their dark-label pixel areas illustrate the
held-state defect without conflating it with frame rate:

| Control | Idle | Old first clear MOVE | New first clear MOVE | New released |
| --- | ---: | ---: | ---: | ---: |
| GlassButton | 4052 | 4052 | 4826 | 4052 |
| DialogAction | 1471 | 1471 | 1810 | 1471 |

Eleven additional interaction checks passed: fast vertical movement starts
actual list scrolling without clicking, repeated taps invoke one callback each,
both disabled button variants stay inactive, held motion does not click early,
inside/outside release semantics hold, and the primary dialog action follows the
same rules. Existing title-isolation and left/right tab optics checks passed
three navigation repeats. The installed APK SHA matched the Release output,
and all five changed runtime modules matched the bundled sources (ignoring
line-ending normalization).

`npm run check` passed (65 Glass, 19 Hyper UI, 160 app tests, 15 performance
gates; only the pre-existing `app/question.tsx` lint warning). Independent
build/pack and the separate example typecheck against the tarball passed.
Raw screenshots, APKs, manifests and logs stay in the consumer's ignored
`.perf-runs/button-held-follow/`; no new 120Hz benchmark is claimed here.
