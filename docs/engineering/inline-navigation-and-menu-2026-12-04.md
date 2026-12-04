# Inline navigation and anchored menu composition

The consumer gallery exposed two composition defects while exercising the
public controls on Android 16 (Xiaomi 23117RK66C, arm64 Release).

## Inline tab source

`ReferenceTabBar` creates a private capture-only scene with accented labels.
When placed inside a captured page, inheriting that page as its underlay adds
the ancestor RenderNode back into its own descendant display list. Scrolling
the bar into view produced repeated `RenderNode::prepareTreeImpl` frames and a
RenderThread stack overflow / SIGSEGV.

The public component now checks capture context. Within a captured page its
default underlay is the stable theme backdrop, as already used by
`NavigationBar` and `SegmentedControl`. Outside that source it retains route
sampling. Explicit `samplingProviderIdOverride` still takes precedence, so
floating navigation can continue sampling the sibling live route. The private
accent source, two label layers, travelling selection lens, optics and springs
are retained. Consumers do not supply a provider id for ordinary inline use.

`tests/referenceTabBarLayout.test.ts` guards this dependency boundary alongside
the existing checks that the private source excludes its own selection lens.

## Menus near the lower window edge

The previous popup measurement used its already constrained outer viewport.
Near the bottom of the screen that viewport was shorter than its contents, so
the fit calculation selected `below` and permanently clipped later options.

The menu now measures the ScrollView's natural content height, chooses placement
using the same Android-adjusted anchor as its positioning calculation, and
reserves both edge margins. Content that cannot fit above or below remains
scrollable within the middle placement. Item materials, selection, touch
feedback, dimming and popup springs are unchanged. Position tests cover the
near-bottom case, the exact margin boundary and oversized contents.

## Validation scope

Run the independent package typecheck, tests, build and pack; typecheck the
separate example after installing the tarball. Consumer Release acceptance
should include full page traversal, both ends of the tab lens, menu selection
near the bottom edge, and overlay open/cancel. Screenshots and process survival
verify composition; these checks are not a 120Hz measurement. Raw device
artifacts remain outside Git in the consumer's ignored `.perf-runs/` directory.
