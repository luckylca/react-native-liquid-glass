# Liquid Glass Android 视觉基线审计

日期：2026-11-20（次日继续核验）<br>
设备：Redmi K70 Pro，`23117RK66C`，ADB `9ea3b4d2`，Android 16 / API 36，1440 × 3200，560 dpi，120 Hz
目标：在继续扩展组件前，先确认固定场景中的真实像素、实际加载的构建，以及影响光学结果的首要根因。

2026-11-21 阶段 A/B 生产整改和真机复核见 [视觉整改阶段记录](./liquid-glass-visual-remediation-2026-11-21.md)。本报告中的截图和数值仍描述整改前基线，不应与后续数据混作同一轮。

## 审计结论

当前版本**不通过视觉验收**。六种尺寸和形状的玻璃表面都未呈现与固定 WebGL 参考相当的折射材质。主应用默认共享合成路径上，单个玻璃面板完全没有被绘制；临时绕开共享 pass 后，能看到的主要是细弱轮廓，图案主体仍接近未处理的背景。

审计确定了两个可复现的实现故障：

1. `ExpoGlassSurfaceCoreView.onDraw()` 在 `passCovers()` 为真时跳过单面板绘制；但 `ExpoGlassProviderCoreView.dispatchDraw()` 只在至少两个有效形状时才真正执行共享合成。因此单个 consumer 会被隐藏，却没有任何 pass 画它。
2. 单面板光学链把完整屏幕坐标系的 `RenderNode` 以 `(0,0)` 画进仅有 consumer 尺寸的节点，而 Uniform 仍按屏幕/Provider 坐标采样。诊断 stage 3 能显示位移带，stage 5 的颜色采样却完全透明。这使折射与背景颜色在绘制节点的坐标边界处丢失。

修复顺序见“整改计划”。本报告不将 CPU Oracle、计数器、禁用效果后的差异或成功构建当成视觉通过证据。

## 仓库与构建真实性

- NewHu 基线：`refactor/standalone-npm-ui`，`5d47016ac415651608ce8115496cc8f4c43e6939`。工作区有未提交的 `app/dev/glass-reference-parity.tsx` 诊断改动，未纳入 Glass 提交。
- Liquid Glass：独立分支 `codex/liquid-glass-visual-audit`，审计时基线 `768acb77237e149cf1250ffd43c15e767573bce6`。Hyper UI 未修改，gitlink 起始于 `7790f1aecb7cb6e6a4307dfebf4752fc462af95b`。
- Release APK：`android/app/build/outputs/apk/release/app-release.apk`，SHA-256 `88689f69fd139dc235a8aeb182fc1986969dcc1b6e4da71cbc287ce46535b695`。安装后从设备拉取的 `base.apk` 与本地 APK 已核对为同一哈希。
- JS bundle 为本次完整冷构建（约 2,950 个模块）；画面、原生遥测和 stage 调试结果都来自上述安装构建。没有把 Metro 热缓存的 `(1 module)` 行当作旧包证据。
- NewHu 的 `node_modules/@newhu/react-native-liquid-glass` 解析到当前本地 Glass 子仓库。此前 `npm pack` 已确认 tarball 带有 `src/`、`android/src/`、`android-core/src/`、生成的 `lib/`、Expo 插件和 notices；原生变更仍由子仓库源码构建。
- 审计前子仓库仅有 `ShapeMatrixActivity.kt` 的小型场景校准/诊断改动：修正玻璃 consumer 与背景图的窗口坐标，并增加可选 displacement/debug stage 参数。没有修改生产渲染算法。

## 固定场景与比较方法

参考为固定提交 `martin65536/liquid-glass-webgl@0b90f9fc1cea8c7e59825f9aff1cbb96674b5b80`；其实际 checkout 的 LICENSE 和 package metadata 标明 AGPL-3.0。该仓库只作黑盒参考，没有复制其源代码。Android 交叉参考固定为 `Kyant0/AndroidLiquidGlass@65ab177e90e5c1d8c62e70cf7755841982da65f6`（Apache-2.0）；G2 几何参考为 `Kyant0/Shapes@ad83e4ad9ca6219cb0091fdc75d9b349865bf12b`（Apache-2.0）。许可说明保存在 `THIRD_PARTY_NOTICES.md`。

参考项目和 Android 原生 demo 使用同一 `liquid-glass-reference-fixture.png`、K70 Pro、1440 × 3200 输出、同一居中 240 dp 背景带、相同 shape dp 尺寸/半径，以及同一静止材质：refraction height 12 dp、amount -24 dp、depth effect off、chromatic aberration off、blur 2 dp、saturation 1.5、brightness 0、contrast 1、白色默认高光 alpha 0.5、宽度 0.5 dp、角度 45°、falloff 1。NewHu 的样本使用经过核对的完整深链参数；`dumpsys activity activities` 确认实际 Intent 保留了 `&pass=0` 等参数。

Android 包含两组画面：默认 shared pass，以及 `pass=0` 的单面板渲染。WebGL 截图带有 Mi Browser 系统栏和页面标题，指标只针对相同壁纸带内六个 shape 的 ROI；完整截图供人工检查，ROI 外的浏览器控件不参与指标。PNG 按 ICC 转换至 sRGB，SSIM 使用 11 × 11 Gaussian 窗口（sigma 1.5），边缘剖面记录中心水平/垂直线的亮度及一阶梯度。**此轮 Android 采样链已经证实有坐标错误，因此这些指标用于描述故障，不是合格的最终像素验收。**

证据保存在本机忽略目录 `.perf-runs/liquid-glass-visual-audit-20261120/`，包含参考/Android 全屏截图、裁剪、contact sheet、MAE/PSNR/SSIM、六种形状的横纵剖面，以及诊断遥测。原始 APK 也位于该目录中。临时产物不进入 npm 包或 Git。

## 像素结果

以下是 `pass=0` 的 NewHu Release ROI 与 WebGL ROI 的结果；`Δ>5` 是任一颜色通道绝对差大于 5/255 的像素占比。该 Android 输出接近背景本身，不能解读为与 WebGL 接近。

| 形状 | Android 相对壁纸 MAE / SSIM | Android `Δ>5` | WebGL 相对壁纸 MAE / SSIM | WebGL `Δ>5` | WebGL 内区 MAE¹ |
|---|---:|---:|---:|---:|---:|
| small | 0.791 / 0.9684 | 3.2% | 23.548 / 0.6071 | 92.4% | 22.437 |
| long | 0.516 / 0.9795 | 1.8% | 21.936 / 0.6276 | 93.8% | 21.436 |
| circle | 1.242 / 0.9665 | 2.5% | 21.543 / 0.6196 | 89.1% | 21.618 |
| rect | 0.432 / 0.9817 | 1.5% | 22.124 / 0.6228 | 91.4% | 19.901 |
| dialog | 0.304 / 0.9898 | 0.9% | 22.474 / 0.6214 | 91.4% | 21.902 |
| capsule | 0.347 / 0.9850 | 1.2% | 21.378 / 0.6332 | 87.9% | 20.541 |

¹ 内区为从 ROI 边缘向内 inset 12 px。参考图本身与 Android WebGL 浏览器缩放也有差异；例如 small 背景控制 MAE 为 1.158，long 为 5.355，所以目前将局部像素指标用于诊断/回归，最终仍需看相同 ROI 的叠图、差异图和边缘剖面。

中心剖面显示 Android 当前只有很窄的轮廓亮度变化，玻璃内部亮度几乎保持壁纸值；WebGL 参考有连续的边缘高光、厚度带，以及图案随边缘法线移动的变化。default chromatic aberration 为关闭，因此这组数据**不评价开启色散后的正确性**。多层玻璃、玻璃前景文字/图标和交互按压态也不在这一静态场景中，不把它们记作通过。

## 分项技术审查

| 项目 | 参考实现/计算 | 当前 Android 实现与本轮判断 | 根因与修复方向 |
|---|---|---|---|
| 1. 厚度与体积 | WebGL `src/components/liquid-glass/shaders/element.ts` 的 SDF depth 与 bevel/normal 光照，厚度由距轮廓的 signed distance 驱动。 | `GlassOpticsShader.kt` 有 SDF/距离带、位移及光学项；stage 3 已显示带状位移幅度。但主画面缺少体积感。 | 位移量能算出不代表采样颜色能读到；先修 RenderNode 坐标/裁剪，再对照带宽与剖面。此轮不改厚度公式。 |
| 2. 背景折射 | `element.ts` 先算圆映射 `circleMap`，再沿 SDF 梯度按 `d * grad` 移动 sample；height/amount 用原始像素空间。 | `GlassOpticsShader.kt` 也有 `circleMap` 与 `gradient * displacement`；stage 3 证明位移带非空，stage 5 的采样输出全透明。 | consumer 尺寸节点没有把屏幕/Provider 坐标的场景对齐到本地采样域，且没有经验证的折射扩展区域。重建带明确原点和 optical insets 的局部采样节点。之后才校验方向/符号。 |
| 3. 轮廓/法线连续性 | `element.ts` 使用参考 SDF 与解析梯度；`shapes/continuous-corners.ts` 对应 G2 三段 cubic corner。 | Android `G2RoundedRectangle.kt`、`GlassShapeGeometry.kt` 与 `GlassOpticsShader.kt` 为同一连续曲率形状族；截图中六个轮廓的宽高和落点大体对应，但光学边缘不对应。 | 当前证据不支持把 G2 轮廓判为主要根因。修好颜色采样后，用六形状轮廓叠图和边缘梯度检查是否仍有角点/法线跳变。 |
| 4. 中心透射与模糊 | 参考 fixture 参数由 `catalog/constants.ts` 给出；WebGL shader 在正确的 backdrop 上采样，再按 parity 路径使用 blur/color controls。 | Android `GlassSurfaceRenderer.ensureEffect()` 先将 blur 作为 RuntimeShader 输入，顺序意图与参考一致；但最终采样输出空白，画面中心没有正确折射/模糊。 | 当前主要故障是坐标域和裁剪，不是已证实的 blur kernel 质量。先保证源图覆盖 `surface + blur + refraction`，然后用固定图案测核宽与强度。保持 referenceParity `opticalInsets` 已验证的 extents 求和，不能改成 max。 |
| 5. 色散 | WebGL `element.ts` 对启用状态使用 7 路 ROYGBV/purple 取样和权重；固定参考参数明确关闭。 | 本轮 Android demo 同样设为 0。 | 静态默认 parity 不应出现色边。本轮未测启用色散；主体采样恢复后才使用单独色散场景按权重与方向验证。 |
| 6. 高光、内阴影和外阴影 | WebGL `element.ts` 用几何距离/法线与 lightDir 生成方向相关的 bevel 和边缘光；默认光线 45°、alpha .5、width .5 dp。外阴影默认 blur 24 dp、alpha .1、Y offset 4 dp。 | Android parity shader 有独立高光/内外阴影程序光照；旧 v3 shader 亦有对应项。stage 5 空白时，截图上的单薄边线不足以证明高光公式正确。 | 采样修复后分别比较轮廓 12 px 带内亮度、方向、宽度和衰减。确保 shadow 按 G2 path、扩展绘制区和正确 offset 输出；不要把 View elevation 当作修复。 |
| 7. 形状覆盖 | 参考连续曲率 G2 corners 支持 circle、capsule、rounded rectangle。 | 固定矩阵覆盖 small、long、circle、rect、dialog、capsule；坐标校准后轮廓落点一致，当前主要差异是光学主体。 | 保留经验证的 G2 求解和形状数据；采样修复后检查异宽高比的 SDF 梯度和边角剖面，不能换成普通 `RoundRect` 近似。 |
| 8. 文案/图标清晰度 | 参考的最终合成将前景作为上层 UI 绘制，背景折射只作用于玻璃后方。 | 本 fixture 只含壁纸上的字形/色条，没有把独立前景标签或图标压在玻璃之上。 | 目前未评价。采样核心通过后加一组带明确前景 child 的静态/交互画面，核对文字不被 backdrop 重采样或模糊。 |
| 9. 多层叠加 | 参考场景通过 compositing 处理多个 glass element；不同元素依各自几何与 source 顺序合成。 | 目前这组精确比较是一形状一 consumer。NewHu shared pass 在单 consumer 时已确认错误；还不能由该证据推断多层合成正确。 | 先让 suppress 资格与实际 shared pass 完全一致；随后测两个及更多层、重叠边界、不同 Provider/scene 和每层顺序，并与 per-surface 结果比较。 |
| 10. 动态形变/交互 | WebGL motion 会让边界距离、折射和光照同帧更新，不只是改变 View scale。 | 本次固定 `progress=0` 的静态测试；Shared/Motion driver 没有在此轮验收。 | 光学静态通过后，用真实 press/drag/release 核验 SDF、法线、采样中心和速度继承，确保单一状态写入者。 |

### 两处根因的源码证据

**共享 pass eligibility 不完整。** `ExpoGlassSurfaceCoreView.onDraw()` 在 `passProvider.passCovers(this)` 时调用 Provider invalidation 并提前 return。`ExpoGlassProviderCoreView.passCovers()` 目前只检查 `ENABLED`、consumer 注册和 `sharedPassWanted()`；后者只要求 `oneShotPassThrough`、consumer 非空及非 scroll-window 状态。实际 `dispatchDraw()` 却只在 `sharedPassEntries().size >= SharedGlassPass.MIN_SHAPES`（当前值 2）时才画 pass。因此一个 shape 的路径形成“surface 等待 pass，provider 未画 pass”的空洞。

真机在完整 URI `newhu://dev/glass-reference-parity?preset=small&highlight=default&progress=0.0&telemetry=1&pass=1` 下记录到 consumer=1、draw=0、sample=0，屏幕只有背景。相同安装包设置 `pass=0` 后 draw/sample 计数变为非零且能看到轮廓。它证明 pass eligibility 的因果关系，不证明单面板采样正确。

**单面板采样坐标域不一致。** `GlassSurfaceRenderer.draw()` 将 `glassNode` 设为 consumer 的 `width × height`，再在没有 translate/crop 的情况下执行 `recording.drawRenderNode(scene)`。与此同时 `GlassUniformBinder.bind()` 收到 consumer 的屏幕/Provider 原点，`GlassOpticsShader` 在这个采样坐标计算后调用 `$CONTENT.eval(sampleCoord)`。本轮遥测示例：consumer 392 × 182，relative `(524,1509)`，source origin `(0,0)`，source 1440 × 3200；stage 3 的位移带可见，stage 5 只呈透明背景。这是“公式有值但颜色采样落到错误的节点坐标”的直接迹象。

预计修复是先明确统一坐标契约：以 consumer 为中心取得覆盖 blur、refraction 和高光计算所需范围的局部 backdrop region；录制时按 `consumerOrigin - sourceOrigin` 平移，并让 shader 使用该局部 region 的原点。不可只平移一个 consumer 尺寸的裁剪框，否则 ±24 dp 的位移会读出边界外透明像素。之后用 stage 5 确认 sampled color 回来，再检查偏移方向、G2 gradient 与 material amount。已有 `GlassViewRenderer.opticalInsets()` 的 referenceParity extents 已有固定设备证据，不能为“节省裁剪面积”改成各分量的 `max()`。

## 整改计划与验收门槛

### 阶段 A：让每个 surface 确实绘制

- 改 `passCovers()`，以本次 pass 实际采用的 eligible entries 判定该 `view` 是否会被当前 batch 覆盖，并同步校验 `MIN_SHAPES`、同 Provider scene、正尺寸和窗口裁剪范围；单面板或无法进同一 pass 的 surface 必须落回 per-surface draw。
- 复用现有 instrumentation，不另建长期框架。设备至少覆盖 1、2、3 个 shape，以及 mixed-provider 的路径；记录 draw/sample 数和截图。计数恢复仍不是视觉通过条件。

### 阶段 B：恢复局部 scene 采样

- 在 Glass renderer 的单面板路径建立有定义原点的扩展采样节点，保留 backdrop source 原点、consumer 窗口位置、scroll compensation 与 optical insets 的联系。
- 按 blur、最大实际折射距离、dispersion 采样范围和边缘项算出足够的扩展区，并在 Android 硬件 RenderNode 上确认 source 到 crop 的坐标关系。不要从 NewHu 业务页另录壁纸纹理，也不要用透明 surface 遮挡错误。
- 顺序看 stage 3、4、5、最终帧：G2 coverage → 位移带 → 背景颜色采样 → 色彩/材质/高光/阴影。stage 5 必须能看到纹理而非透明层。
- 用壁纸中横竖色条和文字方向核验 inward/outward 折射及 amount 符号，不能只根据变量正负或禁用后的像素变化下结论。

### 阶段 C：重新做像素和材质验收

- 在同设备、同 APK 哈希、同几何和参考参数下重拍六种静态图；输出 reference / Android 并排、差异图、MAE、PSNR、SSIM、内区指标以及横纵亮度/梯度曲线。
- 分开验收 refraction height/amount、blur、色散开关、色彩 controls、角度高光、内/外阴影和几何变形；不得用 CPU oracle 替代屏幕 GPU 输出。
- 静态图过后增加前景文字/图标、双层及多 Provider、按压/滑动/释放用例；组件分类与生产组件回归在核心过关后开展。

**通过条件：** 纹理采样方向正确、中心按参考参数处理、折射主体与连续边缘均能从截图/差异图/边缘剖面复核；所有单层及多层路径无空白/拉伸/错误 Provider 取样；组件和动态画面保留完整效果。性能只在真实设备 FrameTimeline、相同输入和重复测量中独立验收。

## 本轮交付范围

该阶段只提交本报告与 native demo 的场景/诊断校准，未改生产光学算法、未更改 NewHu 或 Hyper UI、未推送远端。设备当时临时切为物理 1440 × 3200 / 560 dpi 且关闭护眼模式；完整审计结束后应恢复用户原先的 1224 × 2912 / 520 dpi、护眼模式开启。WebGL local server/ADB reverse 也须在审计收尾时关闭。
