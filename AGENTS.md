# Liquid Glass contributor guide

This repository owns the React Native components, theme, motion, Android renderer, Expo adapter and standalone examples.

- The production Android path is the bundled native engine. `docs/architecture.md` maps its entry points and platform fallbacks. Do not add alternate production backends or external patch steps.
- Develop on a `codex/` branch. Keep generated `lib/`, `node_modules/`, APKs, recordings and `.perf-runs/` out of Git. The example consumes an npm archive through public imports.
- Preserve live background sampling, continuous-curvature geometry, optical insets, refraction, dispersion, blur, highlights and interaction motion. Do not replace a sampled scene with wallpaper or reduce refresh rate to improve measurements.
- Keep provider, recording, crop, scrolling and consumer coordinates consistent. A window scroll callback does not prove this provider moved. Preserve explicit capture modes and stable native view trees.
- Run `npm ci`, `npm run typecheck`, `npm test`, `npm run build` and `npm pack`. Install the archive in `example/` and run its typecheck. Native tests use the wrapper in `example/android-native`: `./gradlew :liquidglass-core:testDebugUnitTest :app:assembleDebug` with JDK 17 and Android SDK 36.
- For rendering or motion changes, validate on a named device with matching APK hashes, real content movement, screenshots and FrameTimeline presentation. Raw captures belong in `.perf-runs/`; summarize findings in documentation.
- Keep the MIT license, third-party notices and pinned reference sources. Do not copy restricted reference implementations.
- Commit and publish library changes before consumers update their submodule pins. Other UI libraries must not be imported or depended on.
