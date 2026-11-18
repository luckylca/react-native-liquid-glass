# Liquid Glass 生产代码盘点（2026-11-18）

本文件只记录**源码与运行结果能证明的事实**。不引用测试数量、不引用文件名含义。

盘点方法：逐文件读 `src/components/*.tsx` 与 `src/*.tsx` 的实际渲染分支，
确认每个公开组件最终落到哪一个渲染实现；再核对 `android-core` 的
`GlassViewController` 与 `rendering/GlassSurfaceRenderer` 的真实调用链。

---

## 1. 三个渲染实现，不是三个"层次"

代码里同时存在三条互不相同的渲染路径，能力差别很大：

| 路径 | 代码 | 是否采样背景 | 光学内容 | 触发条件 |
|---|---|---|---|---|
| **A. Local Skia 材质** | `src/LocalGlassMaterial.tsx`（262 行，一个 Skia `Shader`） | **否** | 程序化渐变 + 圆角 SDF + 边缘 fresnel + 侧反射 + 假色散 + 噪点 | `sampling` 解析为 `local` |
| **B. 原生 v3 引擎** | `android-core/.../optics/GlassOpticsShader.kt`（518 行 AGSL）+ `rendering/GlassSurfaceRenderer.kt` | **是**（RenderNode 录制） | G2 几何、circleMap 折射、七抽头色散、`createBlurEffect` 真实模糊、亮度/对比度/饱和度、tint、rim 高光、内阴影、预乘合成 | Android + `sampling === 'backdrop'` + provider 存在 + quality ≠ fallback |
| **C. 旧原生链路** | `android-core/.../backdrop/internal/GlassViewRenderer.kt` + `HeightFieldGlassShader` / `SdfScaleLensShader` | 是 | 历史近似（SDF scale lens / height field） | v3 关闭或 API < 33 |

`LocalGlassMaterial` 自己的源码注释写得很清楚：

> Local surfaces only warp their procedural lighting field. This is a
> low-cost shell material, not backdrop refraction

这是重要的既有事实：**路径 A 不是液态玻璃**。它没有背景采样，
所以没有折射、没有真实模糊、色散是加在边缘的常数色偏。

---

## 2. 每个公开组件实际走哪条路径

`GlassSurface.tsx` 是唯一的路由器。它的判定（第 802 行）：

```ts
const resolvedRenderMode =
  runtime?.tokens.enabled && resolvedSampling === 'backdrop'
  && Platform.OS === 'android' && host && runtime.tokens.quality !== 'fallback'
    ? 'backdrop' : 'local';
```

而 `resolvedSampling` 的默认值（第 789 行）在 `sampling` 未显式传入时，
`positioning` 不是 `floating` 就落到 `local`。

### 使用 `GlassSurface` 的组件（15 个）

`Button`、`Card`、`Switch`、`Slider`、`SearchBar`、`TopAppBar`、`Dialog`、
`BottomSheet`、`Menu`、`Snackbar`、`GlassButton`、`GlassFab`、
`ReferenceSlider`、`ReferenceTabBar`、`PageScaffold` 内的 surface。

这些组件**有能力**走 v3，前提是调用方显式传 `sampling="backdrop"`。

### 完全没有 `GlassSurface`、纯 RN View 的组件（7 个）

| 组件 | 实际实现 |
|---|---|
| `NavigationBar` | `View` + `backgroundColor: theme.colors.surface` |
| `ListRow` | `View` 布局 |
| `Input` | `Animated.View` + 纯色底 |
| `Checkbox` | `Animated.View` + `borderRadius` |
| `SegmentedControl` | `View` + `secondaryVariant` 纯色，无玻璃 |
| `NumberWheel` | `Animated.View` |
| `ProgressIndicator` | `View` + `backgroundColor: primary` |

`SegmentedControl` 甚至还有一个名为 `fallbackShell` 的样式，
但它是**唯一**的壳体——不存在非 fallback 的玻璃分支。

### 使用 `Surface` 原语的组件（走 material 判定）

`SurfaceGroup`、`PreferenceGroup`、`NumberWheel` 的容器。`Surface` 在
`material === 'glass'` 时会渲染 `GlassSurface`，否则纯色。

---

## 3. 独立 RN Demo 实际运行的是什么

`example/App.tsx`（228 行）展示 15 个组件。全部光学 surface 的写法是：

```tsx
<GlassSurface variant="card" sampling="local" ...>
<GlassSurface variant="preferencePanel" sampling="local" ...>
<GlassSurface variant="control" sampling="local" ...>
<GlassSurface variant="search" sampling="local" ...>
```

**Demo 里没有一处 `sampling="backdrop"`。**

也就是说：独立 RN Demo 目前**没有在任何组件上运行原生 v3 光学引擎**。
它展示的是路径 A——程序化 Skia 材质。用户看到的"玻璃"是渐变色块加边缘高光。

`LiquidGlassProvider mode="system" inlineBackdropByDefault` 存在，
但 `inlineBackdrop` 只影响 `backdrop` 模式下是否内联绘制，不会把 `local` 变成 `backdrop`。

### NewHu 应用内

只有 `src/dev/design-system/reference-stages.tsx`（开发页）用了
`sampling="backdrop"`。业务页面经 `src/ui/adapters/liquidGlass.tsx` 时，
显式写了 `sampling="local"`（第 335 行）。

---

## 4. v3 原生引擎实际实现了什么

从 `GlassOpticsShader.kt` 的 uniform 与 body 实测：

**已实现**
- G2 连续曲率几何（`G2Corner` 三立方 Bezier，15 处引用）
- 形状 SDF、覆盖率
- 背景采样（RenderNode 录制，`CONTENT` uniform）
- `circleMap` 折射（3 处），带 `depthEffect`
- 七抽头色散（6 处 `dispersion`）
- **真实模糊**：`GlassSurfaceRenderer.kt:127` `createBlurEffect`，
  且 `createChainEffect(shaderEffect, blur)` — 先模糊后着色
- 亮度 / 对比度 / 饱和度
- tint（Hue 混合 + 75% overlay）
- rim 高光（独立 uniform，加性混合，`highlightStyle/Angle/Falloff/Width/Alpha`）
- 内阴影
- 预乘 alpha 输出（9 处）
- 交互变形（`INTERACTION_PROGRESS`、`CONTENT_SCALE/_OFFSET`、`LAYER_SCALE`）

**未实现 / 缺失**
- 外阴影不在同一个 shader 内（注释说明需在 backdrop 下方合成，需独立 quad）
- 共享 pass 已重写但 `ENABLED` 保守，滚动窗口下仍回退 per-surface
- 无 GPU 侧计数器，无法给出单 surface 成本

---

## 5. 结论：三层的真实状态

| 层 | 状态 |
|---|---|
| 独立 npm 组件库工程结构 | **完整**：可独立 `build` / `typecheck` / `test` / `pack`，两包互不依赖 |
| 完整 Liquid Glass UI 组件实现 | **不完整**：7 个公开组件完全没有玻璃；4 个只有纯色壳体；组件层面没有统一动画模型 |
| 高保真光学 / 动画 / GPU 引擎 | **引擎本体已实现大部分光学，但没有接到产品上**：Demo 与 NewHu 业务页面都不走 v3 |

第三层的真实问题不是"没写"，而是**没接**。`GlassOpticsShader` 有 518 行、
G2 几何、真实模糊、七抽头色散，但它只在 `sampling="backdrop"` 时被调用，
而产品代码里没有任何一处那么写。

这就是为什么屏幕上看不到液态玻璃效果：
**所有产品 surface 都走了程序化 Skia 材质（路径 A）。**

---

## 6. 因此的下一步

按 Ethan 的指示，先做 `GlassSurface` 端到端：
在独立 Android Demo 里用真实背景采样跑通 v3，截图对照参考，
然后让 npm 包接口默认使用它，最后才做 Button / Switch / Slider / TabBar。


## 2026-11-19 追记：还有哪些组件没走到玻璃引擎

`GlassSurface` 的 `resolvedRenderMode` 需要 `sampling === 'backdrop'` **且** 存在
`GlassHostContext` 的 host：

```ts
const resolvedRenderMode =
  runtime?.tokens.enabled && resolvedSampling === 'backdrop'
  && Platform.OS === 'android' && host && runtime.tokens.quality !== 'fallback'
    ? 'backdrop' : 'local';
```

两条都满足才走 v3 AGSL，否则静默落到 `LocalGlassMaterial`（Skia 程序化材质，不采样背景）。
所以"组件用了 GlassSurface"不等于"组件有液态玻璃"。

### 库内组件

`Surface` 的 `sampling` 默认是 `local`。库内 12 处显式写 `sampling="backdrop"`：

BottomSheet、Dialog、GlassButton、GlassFab、Menu、ReferenceSlider、ReferenceTabBar（3 处）、
Snackbar、Switch、TopAppBar。

其余经过 `Surface` 但没传 `sampling` 的走 local。`Surface.tsx` 里记着实测依据：Settings 页
present-interval 超 1.5× vsync 的比例，local 3.5%，backdrop + 内容 in flow 13.4%，backdrop +
内容 aboveGlass 22%；**大卡片应当保持 local，backdrop 只在小表面上划算**。这条不要为了"看起来
更玻璃"就推翻。

### 应用侧

- NewHu 已挂 `GlassMaterialProvider`（`src/ui/adapters/liquidGlass.tsx` 的 `MaterialScope`），
  `themeBackdrop={<ThemeBackdrop/>}`，所以 host 是存在的。之前"没挂 provider"的判断是错的。
- `PreviewPanel`（`sampling="local"`）是主题选择器里静态缩略图的**降级**分支，刻意用 local，
  不是漏改。
- 真正仍缺玻璃的 7 个组件未变：NavigationBar、ListRow、Input、Checkbox、SegmentedControl、
  NumberWheel、ProgressIndicator。它们根本没经过 `GlassSurface`。
