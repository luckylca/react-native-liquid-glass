# Bundled renderer and installation cleanup — 2026-12-05

Version 0.3.0 removes the external native bridge and patch lifecycle. The package owns its Expo adapter and native renderer. This is an ownership and source-structure change; the optical equations, sampling boundaries and spring constants are retained.

## Installation and entry points

- No dependency on `liquid-glass-kit`, patch CLI, patch files or consumer postinstall mutation.
- `expo-module.config.json` registers one `LiquidGlassModule`. Capture, surface and local procedural material views are registered by that module.
- Native packages use `io.github.luckylca.liquidglass` and `expo.modules.liquidglass`.
- Public controls automatically use the bundled Android renderer. The deprecated runtime selection API accepts only `core`.
- Local procedural material and the reference/height-field/SDF optical models have separate responsibilities within the same implementation; they are not independently selectable production backends.
- [Architecture](../architecture.md) maps the source files. [Migration](../migration-0.3.md) explains the native rebuild required by existing consumers.

## Source organization

Sizes are source bytes before and after the change; extracted code remains in the repository.

| Entry | Before | After | Extracted responsibilities |
| --- | ---: | ---: | --- |
| `GlassSurface.tsx` | 86,572 | 27,930 | Contexts, provider, portal registry/layers, native binding, inline surfaces |
| `GlassTabBar.tsx` | 63,444 | 4,232 | Inline implementation, tab item, gesture hook, styles/debug helpers |
| `GlassViewController.kt` | 77,915 | 50,067 | Frame construction and interaction transforms |
| `GlassViewRenderer.kt` | 70,873 | 34,891 | Frame data and reference optical passes |

The extracted native extensions operate on the existing controller/renderer state. They introduce no frame loop. Non-collapsible foreground boundaries, live capture modes, travelling-tab coordinates and direct pointer/value delivery remain intact. The corrupted shader comments were repaired; comparison excluding comments and whitespace found no shader formula changes.

## Automated and build validation

- Library: TypeScript, build, 70 JS tests.
- Native Core: 116 unit tests and standalone native demo compilation.
- Consumer: TypeScript/lint, 160 application tests, 15 performance gates; companion library checks also pass (19 tests). One existing unrelated hooks dependency warning remains.
- Performance tooling: 9 Python tests.
- Packed npm archive installed in the Expo example, typechecked and prebuilt without a patch command or external bridge package.
- Both the packed Showcase and the existing application completed minified arm64 Release builds.
- CI now includes packed archive installation, Expo prebuild and native adapter compilation in addition to JS and Core tests.

Showcase APK SHA-256:

`6af7dba040a9a8a871e69b9f0fe9620821f5f42207b67ea2340a5921e02827a0`

The APK embedded bundle matches 106 library modules and all 5 example modules. DEX inspection found no retired native module or old package namespace. APK signing verification passes.

Consumer APK SHA-256 (matched to installed base.apk):

`13043706e894ec5fb41f8b5e24d92302dbbec6e83d669463de009e6fcd26f8e5`

## Real-device scroll regression

Xiaomi 23117RK66C, Android 16, 120 Hz, device `9ea3b4d2`. Same final consumer Release APK; three repeats per scene. Settings/Home used 450 px / 180 ms ADB swipes, theme selection used 250 px / 180 ms. Analysis uses actual post-touch scrolling with native offset changes and Activity display presents; it excludes idle/navigation. Every accepted trace had a valid PID, nonzero inertial movement, zero trace errors and zero unresolved presents.

| Scene | Present FPS, three runs | P95 present interval (ms) | App deadline misses |
| --- | --- | --- | --- |
| Settings | 120.166 / 120.170 / 120.162 | 8.324 / 8.324 / 8.325 | 0 / 0 / 0 |
| Feed | 120.145 / 119.574 / 119.568 | 8.325 / 8.325 / 8.325 | 0 / 3 / 2 |
| Theme selection | 120.155 / 120.141 / 119.457 | 8.326 / 8.325 / 8.327 | 0 / 0 / 0 |

There were still Buffer Stuffing classifications; the third theme-selection run included a SurfaceFlinger GPU deadline miss. These are regression observations, not an A/B improvement claim. ADB input does not measure physical-finger latency. Offset values can repeat near fling stop, so present FPS is not asserted to be a new content position every frame.

## Device acceptance boundaries

The public Showcase identifier is `io.github.luckylca.liquidglass.showcase`. Its installation was initially rejected by the phone with `INSTALL_FAILED_USER_RESTRICTED`. At the maintainer's request, a local acceptance APK used the previous application identifier for an in-place update. Only the ignored generated Android `applicationId` was changed and then restored; public package configuration and library namespaces retain their generic identifiers.

Local acceptance APK SHA-256:

`cee373c9c3476e941969c490eb4d171b8c8595ab1d2cac3784fdbfb0278b5dd2`

This hash matched the installed base.apk. The embedded JavaScript bundle and all 19 native shared objects are byte-identical to the public Showcase APK. The same ten catalog assertions passed: three/four-tab tap selection, bidirectional held tab dragging, and wallpaper/card switch dragging off/on. All ten settled screenshots were pixel-identical to the corresponding 0.2 Release screenshots (full-image MAE and maximum channel difference both zero).

### Magnifier regression

The previous 0.2 Release and local 0.3 acceptance Release were measured on the same device with seven alternating 600 ms diagonal ADB drags per run. Groups were collected in A/B/A2/B2 order, three valid repeats each; the first baseline group predates the later acceptance groups. Each run confirmed lens movement, more than 100 resolved Activity presents and zero unresolved presentation timestamps. Raw thermal snapshots and original source manifests were retained. This comparison checks for regression rather than claiming a speed improvement.

| Group | Activity present FPS | P95 present interval (ms) | App deadline misses |
| --- | --- | --- | --- |
| A: 0.2 | 107.277 / 106.688 / 110.341 | 8.330 / 8.327 / 8.330 | 7 / 1 / 50 |
| B: 0.3 | 107.919 / 106.518 / 107.433 | 8.330 / 8.330 / 8.333 | 0 / 0 / 0 |
| A2: 0.2 | 106.788 / 107.094 / 107.582 | 8.330 / 8.330 / 8.329 | 0 / 4 / 2 |
| B2: 0.3 | 108.663 / 107.725 / 107.181 | 8.326 / 8.331 / 8.331 | 1 / 2 / 2 |

The FPS window includes gaps between injected gestures; P95 is a presentation interval statistic, not a claim of zero missed deadlines or physical-finger latency. The device was left with the 0.3 acceptance build installed.


The installed consumer uses the same public library and unified native module. Its component stages passed three-tab and four-tab tap selection and bidirectional held dragging (six assertions), and wallpaper/card switch held on/off dragging (four assertions). The button and dialog-action pixel-mask checks passed pressed-state continuity, horizontal/vertical following, outside-held feedback and return after release.

The first cold tap attempt was not accepted after only two seconds of startup; it passed after a five-second settling period. An initial switch-stage attempt hit the developer overlay instead of the second switch; acceptance was repeated with that overlay hidden and real checked states inspected. These diagnostic attempts remain recorded locally and are not passed runs.

All three GitHub CI jobs passed for implementation commit `7937abf`: TypeScript/JS tests, Android Core tests and packed Expo integration. The storage scene contained no offline records, so a real offline-delete confirmation could not be opened safely; no data was deleted.

Raw APKs, package archives, screenshots, XML, traces and logs are retained only in the ignored local run directory.
