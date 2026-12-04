# Magnifier motion on the UI thread

`GlassMagnifier` previously emitted `onDrag` through `runOnJS` on every MOVE. The example then updated React coordinates and the backdrop revision. This put JS reconciliation, Fabric layout and optical-source invalidation on the drag path.

The component now owns cumulative X/Y shared values by default. Gesture worklets update these values directly. `GlassSurface` supports `portalTranslateY` alongside `portalTranslateX`, so the actual optical backing and its portaled gesture target move together. The optional blue cursor follows the same shared values. Animating only the outer layout wrapper is insufficient because the optical surface is rendered through a portal.

React callbacks and continuous capture activation run at gesture boundaries. The material and source revision stay stable while moving. The inverse magnification scale, 80dp sample offset, refraction, dispersion, highlights and shadows are unchanged.

## Consumer API

```tsx
import { GlassMagnifier } from '@luckylca/react-native-liquid-glass';

// Inside a live backdrop scene; no per-frame React state is needed.
<GlassMagnifier showCursor />;
```

For composition, pass `dragPosition={{ x, y }}` with Reanimated shared values. They contain the cumulative position; consumers can coordinate other UI-thread content without JS callbacks.

For compatibility, supplying `onDrag` without `dragPosition` preserves the legacy caller-owned positioning behavior. That callback still receives translation relative to the current gesture origin. An explicit `dragPosition` makes the component own motion even if the callback is also supplied. Avoid a per-frame JS callback unless application logic needs it.

The example imports the packed public component and supplies capture start/end callbacks. It has no custom per-MOVE positioning or cursor implementation.

## Validation

- Package typecheck, build and pack; independent example typecheck and Android Release build.
- Consumer checks and component tests; final bundle/source-map verification for 93 package modules.
- Actual lens bounds and screenshots, including lower-cursor dragging, rather than cursor movement alone.
- Same-device A/B/A/B Perfetto measurements, three repeats per group. P95 presentation interval changed from approximately 16.65ms to 8.33ms; six accepted optimized runs had one App Deadline Miss in total.

See [demo measurements](../demo.md) for results, APK hashes, scope and reproduction. This is a component-owned optimization; hosts import the public component normally.
