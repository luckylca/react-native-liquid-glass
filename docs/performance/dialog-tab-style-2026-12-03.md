# Dialog / bottom tabs corrections, 2026-12-03

Performance was checkpointed first: Glass `1c5d030`, consumer gitlink `bc8c41d`.
This follow-up owns component appearance and motion; NewHu routes remain unchanged.

## Package consumption

`example/package.json` installs `file:vendor/newhu-react-native-liquid-glass-0.2.0.tgz`.
Resolution from `example/package.json` reaches its own real node_modules directory,
not a symlink. Metro uses `getDefaultConfig(__dirname)` and the example tsconfig
has no source aliases. Controls, page templates, theme and native optics are all
loaded through the public package. The performance fixture and its data remain
unchanged in this follow-up.

The dialog catalog previously implemented its own glass card and press animation.
It now imports `DialogContent` and `Button`. Modal `Dialog` uses the same card;
buttons inside it automatically receive the dialog action interaction. No
consumer-owned spring, native prop sink or renderer setup is required.

## Dialog

Reference: the pinned Dialog catalog behaviour listed in THIRD_PARTY_NOTICES,
cross-checked against AndroidLiquidGlass `DialogContent.kt`. Published dimensions,
colours and motion parameters were independently implemented; no upstream source
was added to the package.

- A 48dp-radius card, 24sp medium left-aligned title, 15sp body with 20dp lines,
  and reference title/body/action insets. Optional line limits clip only when the
  consumer requests them; modal summary text is not automatically truncated.
- Solid 48dp capsule actions, regular 16sp labels, neutral 20% fill and themed
  accent. The parent supplies glass; actions do not add a second backdrop sample.
- Press grows by 4dp / height, with a critically damped 1000-stiffness spring.
  Drag applies bounded tanh translation and directional stretch; release/cancel
  springs to rest. All animation runs on the UI runtime. Accessibility activation
  and disabled state are preserved, and reduced motion suppresses deformation.
- Dialog dim and card opacity animate independently, avoiding the old double
  multiplication of card alpha. Unmount waits for the content exit, and a stale
  close callback cannot unmount a reopened dialog.
- `inlineBackdrop` and `intrinsicInlineBackdrop` remain on the card, preserving
  its intrinsic layout and the previous cancellation fix.

Actual modal completion, hardware-back and backdrop dismissal were exercised;
the underlying More Controls page remained visible. Both action press/release
and drag states were captured, along with light and dark cards.

## Bottom tabs

See `glasstabbar.md` for geometry and reproduction. Corrections cover idle lens
refraction, a complete accent sampling scene separated from the visible base row,
icon/label layout, release timing and reference optical values. Native regression tests
exercise progress 0 → 0.5 → 1 → 0 to prevent idle refraction or accumulated
modulation from returning.

## Release provenance and validation

Gradle can reuse `createBundleReleaseJsAndAssets` after a tarball replacement,
even while recompiling native sources. Preliminary captures with that stale JS
are not final validation. The final build explicitly reran the JS bundle task;
its 86 mapped component modules matched the installed package sources. APK
Hermes bytes also matched the build bundle before installation.

The performance runner now rejects stale component JS or an APK paired with a
different build's source map. Three regression tests cover these cases.

Final visual build SHA-256:
`d4504823c8836bb0cfa714c51407df9787f185f63a3572cd065d2bc65180369c`.
Source maps, APK, screenshots and recordings are under ignored
`.perf-runs/glass-component-style-audit/` in the consumer workspace.

Validation includes library typecheck/build/pack and 46 JS tests, example
typecheck, 105 native tests, 9 Python analysis/provenance tests, consumer
typecheck/lint/components:check and diff checks. Device checks cover first entry,
selected tabs, drag/settle, light/dark, action hold/release and actual modal close
paths. Pixel identity across all reference animation frames is not asserted.

## Performance regression of the final APK

Same `9ea3b4d2` device, arm64 Release, original performance fixture, minimal
optics diagnostics with native offsets and linked DisplayFrame presentations.
Battery temperatures were 34.1-34.2 degrees C. APK and installed base.apk hashes
match; the provenance gate above passed before capture.

| Session | Presented FPS, three repeats | Present interval P95 (ms) |
| --- | --- | --- |
| mixed, real post-touch inertia (repeat group) | 120.11 / 118.98 / 119.52 | 8.332 / 8.331 / 8.330 |
| cards, real post-touch inertia | 119.60 / 119.62 / 120.23 | 8.323 / 8.322 / 8.320 |
| animated, continuous animation (repeat group) | 120.09 / 120.11 / 120.05 | 8.333 / 8.332 / 8.334 |

The original mixed group yielded 119.61 / 120.21 FPS plus one invalid synthetic
swipe with no native offset movement. That failed case is preserved and excluded
from FPS; the entire mixed group was repeated, rather than picking one replacement
result. All six reported scroll cases above have correct native session labels,
unchanged PID, no trace errors and no unresolved display tokens.

The original animation group yielded 120.17 / 119.83 / 120.14 FPS, with 139 / 44 /
131 App Deadline Missed classifications despite the steady display cadence. The
repeat group yielded 0 / 0 / 1 such classifications. This run variation is
preserved: app buffer/deadline diagnostics are not substituted for actual display
presentation, and zero app/system deadline misses in all use is not asserted.
Animated remains a separate animation measurement, not a scroll success;
screenshots confirm its session and changing lens positions. Native integer
scrollY updates in the inertia tail are about 111-112Hz, as before, and are not
equated with display refresh.

Raw traces and per-case manifests/summaries are in
`.perf-runs/glass-component-style-audit/perf-full-source/` and
`perf-full-source-repeat/`. Earlier `perf-final/` captures are from the preceding
clipped-accent candidate, not the final full-source build. The user accepted the
prior performance checkpoint; the final style implementation remains in the same
approximately 120Hz presentation range.
