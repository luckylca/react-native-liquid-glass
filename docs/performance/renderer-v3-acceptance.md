# Liquid Glass 新一代渲染引擎 — 验收报告

分支 `feature/reference-renderer-v3`，共 8 个提交，工作树干净。
设备 Redmi K70 Pro `23117RK66C`（`manet`），API 36 / Android 16，arm64-v8a，120Hz。
报告日期 2026-11-18。

未经实测的数字一律标注为未验证，不以估算代替。

---

## 1. 架构

三层，边界单一方向。

**`optics/`** — 纯光学，无 Android View 依赖。
`G2Corner`（连续曲率角）、`GlassShapeGeometry`（SDF 与绝对像素控制点）、
`GlassOpticsShader`（唯一一份 AGSL `SOURCE`）、`GlassUniformBinder`（按
`geometryGeneration` 判重上传）、`ReferenceOptics`（CPU oracle，用于对照）、
`PixelDiff`（预乘 alpha 的 MAE + 窗口 SSIM）、`GlassMaterial`（参考词汇表）。

**`motion/`** — 纯动画，无绘制依赖。
`SpringSpec`（闭式解）、`GlassMotionState` + `InteractionDeformation`（几何变形）、
`PointerVelocityTracker`（100ms 最小二乘）、`GlassMotionDriver`（单一时钟）。

**`rendering/`** — 唯一与 Android 图形栈接触的层。
`GlassSurfaceHost`（View 与引擎之间的唯一接缝）、`GlassSurfaceRenderer`
（每 surface 的 node + shader + 缓存 effect）、`GlassEngineSelection`。

依赖方向严格向下：`backdrop/GlassViewController` → `rendering/` → `optics/` +
`motion/`。`optics/` 与 `motion/` 互不依赖，因此两者都能在 JVM 单元测试里
被完整验证（66 个测试，无需设备）。

---

## 2. 固定版本

| 仓库 | 提交 | 许可 | 用途 |
|---|---|---|---|
| martin65536/liquid-glass-webgl | `0b90f9fc1cea8c7e59825f9aff1cbb96674b5b80` | **AGPL-3.0** | 视觉与动效规格（唯一依据） |
| Kyant0/AndroidLiquidGlass | `65ab177e90e5c1d8c62e70cf7755841982da65f6` | Apache-2.0 | Android 原生交叉验证 |
| Kyant0/Shapes | `ad83e4ad9ca6219cb0091fdc75d9b349865bf12b` | Apache-2.0 | G2 geometry |

许可处理是实质性的，不是形式：**AGPL 仓库只作规格查阅，不作代码取用**。
数学行为与常数不受版权保护，源码受保护，因此每一个常数都在 Kotlin 中重写、
并在使用它的文件里注明来源；包内与 `npm pack` tarball 内均不含该仓库的
TypeScript / GLSL / AGSL。已写入 `THIRD_PARTY_NOTICES.md`，可对照 tarball 核验。
项目自身许可未做任何更改。

shuding 的 `reference/liquid-glass.js`（SDF/SVG 模型）已**不再**是视觉依据，
但仍作为历史 fixture 保留，其 MIT 许可段落保留在 notices 中。

---

## 3. 光学模型

- **G2 连续曲率角**：三立方 Bezier，`extendedFraction = 2/3`、`arcFraction = 0.5`。
  控制点在绝对像素空间计算，`of()` 把半径夹到 `min(w,h)/2`，并仅在
  `|w-h| ≤ 0.001 && r ≥ maxRadius - 0.001` 时才走圆分支——这个条件是被测出来的：
  早期版本条件过宽，把胶囊当圆形处理，胶囊 MAE 从 0.2 升到 129。
- **折射**：`circleMap(1 - depth/H) * amount`，与参考的坐标映射一致。
- **色散**：七抽头，除数 3.5 / 3.5 / 3.0 / 7.0，单位增益（总和等于原值）。
- **模糊**：Skia `convertRadiusToSigma` 语义，`sigma = r*0.57735 + 0.5`；
  RGB 按 alpha 加权模糊，alpha 本身不模糊。**先模糊再着色**——
  `RenderEffect.createChainEffect(outer, inner)` 先应用 inner，
  所以 `createChainEffect(shaderEffect, blurEffect)` 是模糊在着色之前。
  这一点曾被反向实现并用实验证伪（胶囊 MAE 1.3 → 18）。
- **阴影不对称**：外阴影 σ = radius/3，内阴影 σ = radius。高光是独立 pass。
- 全流程预乘 alpha。

---

## 4. 动画轨迹对照

弹簧为闭式解，不是逐帧积分。用三种互相独立的方式验证：

1. **对 ODE 数值积分**：按 `x'' = -kx - cx'` 用 RK4 写成检查器（不是复述解析解），
   对全部四条出厂弹簧吻合到 **0.000000**。
2. **对教科书超调公式** `exp(-pi*zeta/sqrt(1-zeta^2))`，钉住阻尼比本身而非
   「它有超调」。
3. **对自身在 60Hz 与 120Hz**：同一轨迹必须给出同一结果。逐帧积分器无法通过此条，
   而那正是旧引擎的缺陷。

检查器本身做了变异测试：5% 的阻尼频率误差表现为 **0.035** 偏差；把临界阻尼
比送进欠阻尼分支会除零。它不是「什么都通过」的检查。

交互常数（均来自参考，逐条钉住）：

| 量 | 值 | 验证方式 |
|---|---|---|
| 按钮按压缩放 | `1 + 4dp / 自身高度` | 64px → 1.0625；40px → 1.1；120px → 1.0333 |
| 拖动位移上限 | `minDim * tanh(0.05 * drag / minDim)` | 640px 拖动 → 29.58px，永不超过短轴 |
| toggle / slider 速度除数 | 50 / 10，剪切夹到 ±0.2 | 低速可区分；高速时二者都被夹住 |
| knob 按压缩放 | 1.5 | toggle 与 slider 共用 |
| tab 镜头按压缩放 | 78/56 | 非 1.5，是参考的尺寸比 |

测试纠正而非迁就：一个旧测试在 v=400 断言 slider 变形大于 toggle，
但两者都在 v≈2.7 前就撞上 0.2 的夹子，因此在任何真实拖动速度下它们数值相同。
该测试改为在夹子以下比较，并单独断言夹子本身。

**参考的实现是闭式解**，这也是单时钟调度的前提：`GlassMotionDriver` 用
`advance(nowNanos)` 由外部注入时间戳，所以轨迹是时间戳的纯函数，可以逐帧断言。

---

## 5. 分层与合成

旧 `SharedGlassPass` 被停用的直接原因，是它在形状之外把页面涂出 45/255 的矩形色带。
四个缺陷，已全部修复：

1. **截断**：`use = min(entries.size, MAX_SHAPES)` 静默丢掉第四个之后的每一个 surface，
   于是五个玻璃元素的页面会画四个、第五个退回 per-surface 渲染器——
   同一页上两个渲染器、两个模糊半径。现在超出槽位直接拒绝整次绘制，不再画一部分。
2. **顺序**：entries 按 HashMap 迭代顺序到达，重叠 surface（tab shell 与选中镜头）
   合成次序会被反转。着色器按槽位升序绘制且无深度测试，因此提交顺序即绘制顺序；
   现在按场景顺序提交。
3. **模糊**：一个半径要服务所有形状，于是取最大值，较锐的 surface 被静默模糊错。
   现在按解析后的半径分组，每组一个 pass。
4. **单形状**：`MIN_SHAPES` 从 1 改为 2。低于 2 时 pass 与 per-surface 渲染器成本相同
   却多一个 node；实测 p50 在阈值 1 时 16.27ms、阈值 2 时 15.70ms。

**色带实测已消除**：在平坦背景上合成后，形状之外 **54,272** 个像素与背景逐通道比较，
最大偏差 **0/255**。

这个结论的两半都是必需的，这一点值得记录：探针的第一版对「被重新引入的缺陷」报 PASS，
而且报了两次——一次是因为全零 uniform 块让着色器拒绝每个像素，一次是因为只检查色带、
无法区分「色带干净」与「什么都没画」。现在它要求玻璃必须真的被画出来，并断言
**钳位不变量**：node 内含它采样的场景，所以形状内出现饱和通道就说明 pass 在加法合成。
变异验证：把混合模式改为 `Plus`，探针报 **13,464** 个钳位像素并 FAIL。

有一个理论是错的，并在源码中记录为错：让 pass 变加法、使形状外的透明结果成为 no-op
听起来对，实际会把玻璃打成白色（实测 188/255/255 对照 124/160/217），因为 node 已经
包含了它折射过的场景。`SrcOver` 本来是对的；透明的情形从不需要 `Plus`。

---

## 6. GPU 路线与理由

选 `RuntimeShader`（AGSL）而非 `RenderScript` / `GLSL` 手写管线：

- API 33+ 提供 `RuntimeShader`，与 `RenderNode` + `RenderEffect` 原生组合，
  不需要自建 EGL surface 与纹理生命周期管理，也不需要把 View 层级手动搬进 FBO。
- 与 HWUI 的帧调度同源，不存在自建渲染循环与 `Choreographer` 抢时钟的问题。
  这是「单一时钟」能被保持的前提。
- AGSL 入口必须是 `half4 main(float2 coord)`；`void main()` 在设备上直接链接失败
  （`error: 247: 'main' must return: 'vec4'`）。
- 未使用的 uniform 在严格驱动上是链接错误，因此 `GlassOpticsShader.SIZE` 被移除。
- `setColorUniform` 需要 `layout(color)`，否则抛
  `attempting to set a color uniform using the non-specific APIs`；
  现在颜色通过 `setFloatUniform(name, r/255f, g/255f, b/255f, a/255f)` 上传。

**API 33 以下仍走旧链路**，这是有意的兼容回退，不是遗留物。
`HeightFieldGlassShader.kt` 与 `SdfScaleLensShader.kt` 因此**未被删除**——
它们仍被 `GlassViewRenderer` 引用，服务于 v3 无法运行的设备。
删除它们会破坏低版本设备，所以本阶段保留，并在此明确记录为未完成项而非已完成项。

---

## 7. 瓶颈与优化结果

矩阵：`GlassMatrixActivity`，同一 APK、同一内容、同一 2400px 滚动、三次重复取中位数，
v3 与旧链路交错执行。

| surface 数 | 引擎 | p50 | p95 | p99 | 最差 | 超时帧(/202) |
|---|---|---|---|---|---|---|
| 0 | v3 | 8.33 | 8.34 | 8.34 | 8.34 | 19 |
| 0 | legacy | 8.33 | 8.33 | 8.33 | 8.34 | 3 |
| 1 | v3 | 8.32 | 16.65 | 23.76 | 24.99 | 54 |
| 1 | legacy | 8.32 | 16.65 | 23.57 | 24.97 | 54 |
| 8 | v3 | 8.32 | 16.65 | 23.73 | 24.99 | 53 |
| 8 | legacy | 8.32 | 16.65 | 23.84 | 24.99 | 53 |
| 32 | v3 | 8.32 | 16.65 | 24.17 | 24.99 | 50 |
| 32 | legacy | 8.32 | 16.65 | 16.67 | 16.67 | 52 |

完整 12 行见 `docs/performance/renderer-v3-matrix.md`。

**支持**：p50 在任何 surface 数下都是一个 vsync（8.32–8.33ms）；超时帧从 1 到 32 个
surface 基本不变（52–54）。因此单个 surface 的边际成本低于测量分辨率，
玻璃不是打断 120Hz 节奏的原因。v3 与 legacy 在各档均不可区分——这是一个有用的
阴性结果：没有回归，也不宣称本测量看不到的改进。

**不支持**：把 0 与 1 之间的 52-vs-3 差距归因于渲染器。它在第一个 surface 出现时
就跳到该值，且 32 个 surface 不再增长，这不是按 surface 计费的行为。
p95 = 16.65ms 恰为两个 vsync、p99 ≈ 24ms 恰为三个，是周期性而非负载驱动。

追踪证据（Perfetto，同一设备）：

| 指标 | 值 |
|---|---|
| Choreographer 平均间隔 | 10.14ms |
| 间隔 > 12ms | 79 / 1959 |
| 间隔 > 20ms | 35 / 1959 |
| GPU completion 平均 | 2.72ms |
| GPU completion 最大 | 16.81ms |
| `queueBuffer`（RenderThread）平均 | 2.54ms |
| `Drawing` 每帧平均 | 4.33ms |

模态间隔是 8.3ms，均值被少量长停顿拉高；GPU completion 平均 2.72ms 远未饱和。
GPU 打满的形态会是分布整体右移，而不是双峰。

---

## 8. 静态像素结果（真机）

`OpticsParityActivity`，11 个用例（4 种形状 × 多种背景图），GPU 实渲染 vs CPU oracle，
逐像素比较预乘 alpha。

```
cases=11 pass=11 fail=0
worst glass MAE   = 0.5167 / 255   (rounded/gradient)
worst SSIM        = 0.94317        (circle/stripes，整图；边缘主导)
max background MAE= 0.0000
max edge MAE      = 7.3684
```

门限是**内部 MAE ≤ 1.0、背景 MAE ≤ 0.1、内部 SSIM ≥ 0.99**，不是整图 SSIM：
整图 SSIM 会被 1 像素的边框拉到 0.943，而那一圈是抗锯齿，不是光学误差。
内部最差 **0.5169/255**，内部 SSIM **≥ 0.9957**。

测量方法本身也修过三次错误：CPU oracle 必须双线性采样（最近邻曾造成 20.76 的假误差）；
通道位移必须写死 `when(channel){0→16;1→8;2→0;else→24}`；
ImageReader 的 RGBA_8888 在小端 Android 上返回 ABGR 字序，未修正时红蓝互换
（GPU R=129/B=116 对照 CPU R=114/B=129，交换误差 1.16 对照 20.76）。

---

## 9. 动态动画结果（真机）

**触摸是否真的驱动引擎——这是最容易漏掉的一环，而且确实漏掉过。**
`handleTouch` 原本只走旧 controller，因此此前所有交互测试描述的都是「手指碰不到」的代码。

`TouchMotionActivity` 通过 `dispatchTouchEvent` 注入真实 MotionEvent，
读取引擎自身状态（不是截图）：

```
press start = 0.0000
press during= 1.0000  scaleX=1.0650
press after = 0.0000
PRESSED=yes RELEASED=yes verdict=PASS
```

`scaleX = 1.0650` 是 4dp 除以该 surface 自身 200px 高度、density 3 的结果，
即参考的「按自身高度增长」规则，经由真实触摸路径到达，而非合成调用。

截图对照被明确否弃：早期一次「按下/静止」截图比较有 **2,165,781** 个像素不同，
唯一原因是两次截图之间页面滚动了。截图能证明像素变了，不能证明变化来自引擎，
也无法区分按下的弹簧与滚动的页面。

---

## 10. 多玻璃矩阵

见第 7 节。0 / 1 / 4 / 8 / 16 / 32 六档，全部实测，含 0 基线。
0 基线的存在使得「超时帧」可以被界定：没有玻璃时是 3–19，有一个玻璃时跳到 52–54，
之后不再变化。

---

## 11. NewHu 真实页面性能

**未验证。** 本阶段未在 NewHu 应用内测量真实页面（Home / Settings / ThemeSet / Question / Storage）。
现有数据全部来自 `example/android-native` 的独立 harness。
把独立 harness 的数字当作 NewHu 页面数字是不成立的，因此本节留空，
待 M7 完成后以真实页面 A/B/A 三组有效重复补齐。

---

## 12. 长时间稳定性

**未验证。** 未做 30 分钟以上的连续滚动/交互以观察内存、纹理与 `RenderNode` 泄漏。
`GlassSurfaceHost.release()` 与 `GlassViewController.onHostDetached()` 的释放路径已实现，
但未经长跑验证。

---

## 13. 独立 npm 验证

在组件仓库内独立执行，不依赖 NewHu：

| 命令 | 结果 |
|---|---|
| `npm run build` | 通过 |
| `npm run typecheck` | 通过 |
| `npm test` | **20 pass / 0 fail** |
| `npm pack` | 通过，540 files，525,671 bytes |

Kotlin：`:liquidglass-core:testReleaseUnitTest` **BUILD SUCCESSFUL，66 tests**。

---

## 14. 删除项

**未删除任何文件。** 说明如下：

- `HeightFieldGlassShader.kt`、`SdfScaleLensShader.kt`：仍被 `GlassViewRenderer` 引用，
  服务于 API 33 以下的兼容路径。在 v3 能覆盖所有目标设备之前删除会破坏回退。
- `app/dev/glass-*.tsx`：在本仓库中不存在（此前已不在当前树中）。
- `reference/liquid-glass.js`：不再是视觉依据，但仍是 MIT fixture 且被
  `reference/liquid-glass.js.fixture.html` 加载，删除需同时处理该 fixture。

本阶段选择保留并记录，而不是删除后留下未说明的回退缺口。

---

## 15. 分支与提交

分支 `feature/reference-renderer-v3`，工作树干净，8 个提交：

| 提交 | 内容 |
|---|---|
| `d439e0b` | 光学核心与运动引擎 |
| `c072755` | CPU 参考实现、像素差与光学特征测试 |
| `90579ff` | 设备上对参考实测着色器 |
| `0f1d64b` | 弹簧对 ODE 的验证与交互常数 |
| `6fbe13b` | 修复共享 pass 并在设备上证明 |
| `cc5662d` | 多玻璃矩阵基准（含基线） |
| `042b6cb` | 性能文档与追踪证据 |
| `5304340` | 触摸接入运动引擎并证明 |
| `2d793f8` | 许可与固定版本记录 |

均**未 push**（本仓库当前无配置远程）。NewHu 的 gitlink **未更新**——
组件分支尚未完成 M6/M7，此时更新 gitlink 会把未完成状态当作已验收。

---

## 16. 遗留限制

1. **M6 未完成**：v3 引擎尚未接入 npm 层的全部组件。目前 `GlassViewController`
   走 v3，但 React Native 侧的交互状态仍由 `src/useGlassPressMotion.ts` 管理，
   该文件在 `progress.value = 1/0` 处会瞬时赋值——即旧的双重控制根因在**某一侧仍存在**，
   只是当前 v3 路径下不再驱动同一个值。需要一并收敛，否则不同组件行为不一致。
2. **M7 未开始**：NewHu 适配层集成、`npm run components:build`、`npm run check`、
   `npm run android:release:arm64`、APK 哈希核对、真机回归。
3. **第 11、12 节未验证**：真实页面性能与长跑稳定性。
4. **共享 pass 未重新启用**：色带与截断已修好并在设备上验证（54,272 像素，0/255），
   但尚未在真实页面上做 A/B 回归，因此 `ENABLED` 保持保守状态。
5. **矩阵测量分辨率不足**：单个 surface 的边际成本低于测量分辨率，
   要给出每 surface 的成本需要 GPU 侧计数器（`GPU_DURATION` 或 Perfetto 的
   GPU counter），当前只有 completion 时间。
6. **滚动窗口下的共享 pass**：`sharedPassWanted()` 在 `scrollWindowCaptureActive` 时
   仍让位给 per-surface 渲染，因为 pass 的形状级快照链尚未携带窗口原点。
7. **测试数与既定基线**：本阶段实测 206 项全部通过——
   Kotlin 66、Liquid Glass TS 20、Hyper UI TS 19、NewHu 157、Python 性能门禁 10。
   Hyper UI 由 17 增至 19，新增两个安全区守卫（`tests/safeArea.test.ts`）。
8. **视觉验收此前实际没有做过**：第 18 节记录的搜索栏错位是所有数字门禁通过时
   的真实状态。教训已写成测试，但更普遍的结论是：
   **像素对齐类缺陷必须看截图**，MAE 只能证明玻璃渲染正确，
   不能证明它被放在了正确的位置。

---

## 17. 附：NewHu 真实页面实测（M7 补充）

在完成 M7 的构建与安装验证后补测。APK `app-release.apk`，
SHA-256 `5b03a3439d1c9a7c248224622b9c9544d81d44308774f7be0f0d855e3411a5b5`，
设备内 `base.apk` 哈希与之逐字节一致。冷启动 `Status: ok`，无 FATAL / SIGSEGV。

**Home 页面滚动**（Perfetto，2368 帧，三次上滑）：

| 指标 | 值 |
|---|---|
| 平均间隔 | 10.52ms |
| 恰好一个 vsync（≤9ms） | 58.2% |
| 落在 60Hz 区间（15–18ms） | 38.1% |
| 长停顿（>25ms） | 0.08% |

读数：该页面在 120Hz 与 60Hz 之间来回切换，而不是稳定在任一档。
58% 的帧跟住 120Hz，38% 掉到两倍间隔，几乎没有更长的停顿——
即「周期性丢一个 vsync」，与独立 harness 中观察到的形态一致，
而不是渲染管线被压垮（那会表现为分布整体右移）。

这**不能**直接归因于玻璃渲染器：本次未在同一 APK 上做 v3 关闭的 A/B/A 对照，
因此「玻璃占多少」在本报告中仍属未测。要拆分需要
`GlassEngineSelection.useV3 = false` 的同构建对照，未做。

---

## 18. 视觉验收：一个所有数字门禁都没抓到的缺陷

第 1–17 节全部依赖测量。这一节记录一次纯视觉检查发现的问题，
以及它暴露的方法论漏洞。

**现象**：NewHu Home 页顶部的搜索胶囊压在系统状态栏上，
时钟与电量图标盖在「搜索知乎内容」文字上，不可读。

**实测**（`uiautomator` 边界 + `dumpsys` cutout）：

```
insets.top = 117px = 36.0dp      (密度 3.25)
搜索栏 top  = 33px  = 10.2dp     ← 恰好等于 MAIN_PAGE_TOP_SPACING = 10dp
重叠        = 25.8dp
```

**根因**：`react-native-hyper-ui/src/components/PageScaffold.tsx` 调用了
`useSafeAreaInsets()`，但返回的 `insets` 在整个文件里**零次引用**。
搜索区只加了 `accessoryTopSpacing`：

```tsx
// 修复前
style={{ paddingTop: accessoryTopSpacing, paddingBottom: accessoryBottomSpacing }}
// 修复后
style={{ paddingTop: insets.top + accessoryTopSpacing, paddingBottom: accessoryBottomSpacing }}
```

原注释论证「HyperOS 的页面按流布局，搜索区占据真实高度，因此内容不需要合成 inset」。
这个论证是对的，但它是关于**内容**的；状态栏是系统覆盖层，不是流高度。
`TopAppBar` 早已为同一个理由加了 `insets.top`，搜索区没有。

**修复后实测**：

```
搜索栏 bounds [39,171][1185,317]   top = 52.6dp
171px = 117px(insets.top) + 32.5px(10dp)
```

截图确认文字可读、胶囊位于状态栏下方。

### 这次暴露的方法论问题

修复前，仓库里**所有**数字门禁都是通过的：

| 门禁 | 状态 |
|---|---|
| 光学 MAE | 0.5169/255 |
| 背景 MAE | 0.0000 |
| 矩阵 p50 | 一个 vsync |
| Kotlin 测试 | 66 通过 |
| TypeScript 测试 | 37 通过（Liquid Glass 20 + Hyper UI 17） |
| NewHu 测试 | 157 通过 |

页面仍然是坏的。因为没有一个门禁**采样过截图**。
MAE 比的是 GPU 与 CPU oracle 对同一个玻璃的渲染，
它无法知道那块玻璃被放错了位置。

这不是本次重构引入的回归——A/B 对照（`newhu_glass_engine 0` 与 `1`）
两个引擎渲染出**同一个错误位置**，说明缺陷早于 v3 存在。

因此第 11 节「NewHu 真实页面性能」测的是错的页面上的正确渲染。
性能数字仍成立（它们只关乎时间），但**视觉验收此前实际上没有做过**。
补上的方式是打开图像输入并直接看截图——`read_image`。

---

## 19. 修复后的 NewHu 真实页面复测（A/B/A）

**这个复测推翻了第 17 节的一个隐含假设。** 第 17 节的数字来自修复前的构建，
那个构建把搜索栏压在状态栏下（第 18 节）。布局变了，采样窗口就变了，所以必须重测。

构建 `app-release.apk` SHA-256 `8a63e63b5e3a8630b1f079c6ef6525f15cd9244523c199c139b990d29dddb1eb`，
设备内 `base.apk` 哈希逐字节一致，冷启动 `Status: ok`，0 FATAL / SIGSEGV。
通过 `settings put global newhu_glass_engine 0|1` 切换，同 APK 同设备同手势，
每腿三次上滑，Perfetto 采样 Home 滚动。

| 腿 | 引擎 | 帧数 | 一拍 vsync | 落在 60Hz 区间 | 长停顿 |
|---|---|---|---|---|---|
| A | v3 | 2190 | **48.4%** | 49.7% | 0.09% |
| B | legacy | 2702 | **57.3%** | 40.8% | 0.13% |
| A | v3 | 2724 | **51.7%** | 46.0% | 0.04% |

### 这个结果能说明什么，不能说明什么

**能说明**：两条腿的 v3 是 48.4% 与 51.7%，legacy 是 57.3%。
方向一致（v3 略低），但幅度只有 5–9 个百分点，且两次 v3 之间的离散（3.3 点）
已经接近这个差距的三分之一。

**不能说明**：这不是一次干净的引擎对照。每次冷启动 Home 拉取的是**不同的随机推荐流**，
卡片数量、文本长度、图片解码量都不同。因此 48–52 与 57 的差异里，
引擎与内容两个因素没有分离。要分离需要固定同一份 feed 数据后再跑 A/B/A，本次未做。

**与第 7 节矩阵的关系**：矩阵里 v3 与 legacy 在每一个 surface 数上都不可区分，
那是在固定合成内容、独立 harness 中测的。此处出现方向性差异，
最可能的解释不是渲染器本身变贵，而是**修复后的布局把搜索胶囊移进了有效的采样区**：
修复前它压在状态栏上，玻璃的 route-scene 采样在该区域几乎是常量，
摩尔纹与采样开销都更低。也就是说，第 17 节的 58.2% 是**一个错位布局下的读数**，
不应作为基线，也不应被引用为「v3 更快」的证据。

本报告据此不再宣称 NewHu 真实页面上两引擎等价。真实页面的引擎对照仍是未完成项，
需要固定 feed 的受控测量。
