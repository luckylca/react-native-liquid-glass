# Liquid Glass repository guide

This repository owns the generic Android optical renderer, React Native API, Expo adapter, native demo and renderer tests. It does not own NewHu routes, feeds, data or Hyper UI theme-role presets.

- main is the current app-compatible V1 API. feature/renderer-v2 preserves paused research and the former compatibility API; do not promote it without visual and performance acceptance.
- For a renderer change create a branch here, not a copy of the consuming app. Use the standalone native demo and a small integration host if needed. The demo has its own Gradle wrapper.
- Source is authoritative. Generated lib/, build/, node_modules/ and .perf-runs/ stay ignored; npm build recreates JS exports.
- Preserve real background sampling, G2 geometry, optical insets, color/refraction/highlights and interaction fidelity. Never change live scene sampling to wallpaper, lower refresh rate or drop effects merely to improve metrics.
- Keep source and consumer coordinate spaces consistent (window, provider, recorded origin, crop, scroll offset, shape transform). Prevent recursive RenderNode sampling. Window-level scroll callbacks do not prove this provider moved. Keep explicit capture mode on resume; source paint alone must not cause unconditional full-tree re-recording.
- RenderNode/display-list reuse is not proof of GPU image reuse. Isolate UI/RenderThread/GPU costs. Verify same build, installed APK, content, device, refresh rate, actual scroll motion and thermal state. Preserve static and dynamic visual parity separately.
- Native-only build: cd example/android-native; set ANDROID_HOME and JAVA_HOME; ./gradlew :liquidglass-core:assembleDebug :app:assembleDebug. Use ADB_SERIAL explicitly for benchmarks. NewHu integration builds/tests live in the consuming app, not this core.
- JS checks: npm run build, npm run typecheck, npm test, with peers installed in an independent checkout or the NewHu host. The legacy patch script accepts the consumer root.
- Keep licenses and pinned reference commits in THIRD_PARTY_NOTICES.md. Do not copy restricted upstream implementation.
- Commit component changes here first, then the app may update its pinned gitlink. No separate local origin is needed. If a hosted remote is configured, publish the referenced commit before sharing the app pin.
