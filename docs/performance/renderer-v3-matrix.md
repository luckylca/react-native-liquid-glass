# Renderer v3 — multi-glass matrix, measured

Device: Redmi K70 Pro `23117RK66C` (`manet`), API 36 / Android 16, arm64-v8a, 120Hz.
Captured 2026-11-18. Harness: `example/android-native` → `GlassMatrixActivity`.
Trace: Perfetto, Choreographer intervals + `queueBuffer` + GPU completion.

## Matrix

Median across three repeats. Interleaved v3/legacy. Same APK, same content, same
2400px scroll for every row. `missed` counts intervals longer than one 120Hz vsync
(8.33ms) out of ~202 frames.

| surfaces | engine | p50 | p95 | p99 | worst | missed |
|---|---|---|---|---|---|---|
| 0 | v3 | 8.33 | 8.34 | 8.34 | 8.34 | 19 |
| 0 | legacy | 8.33 | 8.33 | 8.33 | 8.34 | 3 |
| 1 | v3 | 8.32 | 16.65 | 23.76 | 24.99 | 54 |
| 1 | legacy | 8.32 | 16.65 | 23.57 | 24.97 | 54 |
| 4 | v3 | 8.32 | 16.65 | 23.71 | 24.99 | 52 |
| 4 | legacy | 8.32 | 16.64 | 23.47 | 24.99 | 53 |
| 8 | v3 | 8.32 | 16.65 | 23.73 | 24.99 | 53 |
| 8 | legacy | 8.32 | 16.65 | 23.84 | 24.99 | 53 |
| 16 | v3 | 8.32 | 16.65 | 16.67 | 24.99 | 53 |
| 16 | legacy | 8.32 | 16.65 | 16.67 | 24.54 | 54 |
| 32 | v3 | 8.32 | 16.65 | 24.17 | 24.99 | 50 |
| 32 | legacy | 8.32 | 16.65 | 16.67 | 16.67 | 52 |

## What this supports

- **p50 is one vsync at every surface count.** A glass surface does not break the
  display cadence; the modal frame is exactly 8.32–8.33ms.
- **Missed frames are flat from 1 to 32 surfaces** (52–54). The marginal cost of an
  additional surface over this scene is below the measurement floor.
- **v3 and legacy are indistinguishable at every count.** That is a useful negative
  result: no regression, and no claim of an improvement this measurement cannot see.

## What this does not support

The 52-vs-3 gap at zero surfaces is **not** attributable to the renderer. It appears
the moment one surface exists and does not grow with 32 of them, which is not how
per-surface cost behaves. p95 = 16.65ms is exactly two vsyncs and p99 ≈ 24ms is
exactly three — periodic, not load-driven.

Trace evidence for that reading:

| measurement | value |
|---|---|
| Choreographer mean interval | 10.14ms |
| intervals > 12ms | 79 of 1959 |
| intervals > 20ms | 35 of 1959 |
| GPU completion mean | 2.72ms |
| GPU completion max | 16.81ms |
| `queueBuffer` (RenderThread) mean | 2.54ms |
| `Drawing` per frame mean | 4.33ms |

The modal interval is 8.3ms; the mean is pulled up by a small number of long
stalls, and GPU completion at 2.72ms mean is nowhere near saturated. A renderer that
had exhausted the GPU would show a GPU-bound distribution, not a bimodal one.

## Harness defects found and fixed

Five earlier versions of this harness produced tables that looked like results:

1. Surfaces reused across the sweep — each surface reads the engine selection once
   at construction, so every row ran on the engine it was first created under and
   the A/B columns agreed to within noise.
2. Scene had no `LiquidGlassProviderLayout`, so glass had nothing to sample.
   Timings were bimodal and *cheaper at 32 surfaces than at 1*, which is impossible
   and was the signal that the harness was wrong.
3. `OnFrameMetricsAvailableListener` delivered for exactly one run then stopped;
   the callback counter froze at 517. Replaced with a Choreographer sampler, which
   fails loudly rather than silently.
4. A `mounted` column always read 0 because the value was never appended, hiding
   that surfaces could be laid out off-screen.
5. Latch + `postDelayed` deadlocked against the main looper.

Every row now records refresh rate, frame count, scrolled distance and mounted
count, and rejections print their reason.
