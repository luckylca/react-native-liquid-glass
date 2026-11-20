# Liquid Glass Android 视觉整改阶段记录

日期：2026-11-21
设备：Redmi K70 Pro (`23117RK66C`, ADB `9ea3b4d2`)，Android 16 / API 36，1440 × 3200，560 dpi，120 Hz
基线审计：[liquid-glass-visual-audit-2026-11-20.md](./liquid-glass-visual-audit-2026-11-20.md)

## 本阶段范围

完成基线报告中阶段 A 和阶段 B 的两项生产修复，并用独立原生 Demo 与 NewHu Release 真机确认画面。当前结果恢复了玻璃内部的背景取样、折射和厚度带；这不是最终的像素复刻验收。色散开启态、前景文字/图标、交叠玻璃、多 Provider、连续触摸动画和滚动性能尚未验收。

## 实现

### 阶段 A：共享 pass 只隐藏实际将由它绘制的 surface

`passCovers()` 现在依据本次可用的共享 pass entries 判断 surface 是否真的会进入 batch，并考虑至少两个形状的门槛。只有一个 consumer 或不满足共享条件时，view 留在单 surface 路径绘制，不再发生“surface 跳过自己、provider 又没有提交 pass”的空洞。此修复已在子仓库提交 `621ac67`。

### 阶段 B：扩展输入采样区域，保持输出几何在 consumer 原点

- `GlassSurfaceRenderer` 为 backdrop 输入节点增加覆盖 blur、最大折射位移、高光和 content offset 的局部边界；录制时将 provider source 映射到该区域，shader 的形状仍以 surface 本地几何为锚点。扩展的是 shader 可读取的输入，不把玻璃轮廓平移到 View clip 外。
- `GlassViewController` 将共享背景是否已包含 blur 传入 renderer。已模糊的 source 不再叠加一次 surface blur，并把该状态纳入光学链签名。
- 修正 legacy adapter 的 refraction 符号转换。amount 现在直接沿 shader 的外法线传递；负值沿法线反方向采样，与固定 WebGL 参考材质的 `-24dp` 一致。保留 `GlassViewRenderer.opticalInsets()` 中已有的 referenceParity 边界计算。

没有替换 G2 几何或 Motion Engine，也没有改独立库之间的依赖关系。

## 实际画面与像素证据

### NewHu Release

NewHu 使用 `npm run android:release:arm64` 全量冷构建，Metro 记录约 2,950 个模块。构建产物 `android/app/build/outputs/apk/release/app-release.apk` 的 SHA-256 为 `ff2108cfbaa4d099c6d42f42d7da20c0ae9f9667697484a2613ba17fce8fc405`；从 K70 Pro 拉取已安装 `base.apk` 后哈希相同。因而这组截图对应新安装的 Release APK，而不是旧原生包或 Metro 热缓存。

以同一个 APK 验证 `pass=0`、`pass=1` 和双 surface 路由。单 surface 在两种 pass 设置下都有可见折射；双 surface 画面中两个不同材质的 capsule 均可见，界面遥测为 `consumers=2, draws=10, requests=0, captures=1, records=1, samples=8, effects=8`。实际 Intent 已从 `dumpsys activity activities` 核对完整参数。截图位于本机忽略目录 `.perf-runs/liquid-glass-visual-audit-20261120/phase-b/newhu-pass-0.png`、`newhu-pass-1.png` 和 `newhu-pass-1-second.png`。

这两个 surface 垂直分开，因此只证明同屏多个 consumer 都能取样，不证明相互遮挡、交叠或排序正确。

### 固定六形状 WebGL 对比

原生 demo 和固定 WebGL 提交 `martin65536/liquid-glass-webgl@0b90f9fc1cea8c7e59825f9aff1cbb96674b5b80` 使用相同的 1440 × 840 fixture、六组尺寸和固定材质。Android Release 原生 demo APK SHA-256：`7c2e0f76f5ba57ead2fef6f1d0d4109dcde53c9ca8d4f910576f4d1c2598c412`。重新核对 WebGL viewport 与 Android 屏幕坐标后确认：WebGL fixture crop 从 `y=1181` 开始，Android crop 从 `y=1180` 开始，二者均为 `1440 × 840`，不缩放。先前把两张全屏截图都从 `y=1180` 裁出，导致参考整体错位 1 px；旧表数值作废。下表来自忽略目录 `.perf-runs/liquid-glass-visual-audit-20261120/phase-b/final-comparison/aligned-y1/`；contact sheet 为 `six-shape-contact-sheet.png`，中心剖面为 `line-profiles.csv`。

| 形状 | ROI RGB MAE ↓ | PSNR dB ↑ | SSIM ↑ | 内区 MAE ↓ |
|---|---:|---:|---:|---:|
| small | 9.292 | 22.249 | 0.7493 | 6.559 |
| long | 7.525 | 25.482 | 0.7927 | 5.761 |
| circle | 8.079 | 24.667 | 0.7716 | 7.117 |
| rect | 5.916 | 26.491 | 0.8191 | 4.856 |
| dialog | 6.230 | 26.525 | 0.7977 | 5.556 |
| capsule | 6.160 | 26.220 | 0.8109 | 5.282 |

六形状均值为 ROI MAE `7.201`、SSIM `0.7902`、内区 MAE `5.855`。接触图和中心剖面显示条纹位移方向及主要下缘暗带大体相符，但这些差值仍明显，不能判作高保真通过。

背景控制 ROI 的 Android 对源 fixture MAE 为 `0.0387/255`；WebGL 对源 fixture 约为 `2.17/255`，WebGL 对 Android 约为 `2.14/255`。原先记录的 WebGL 控制 `7.430/255` 同样受 1 px 错位影响，现已更正。剩余约 `2.14/255` 是跨浏览器与原生截图的控制差异，目前未归因；它构成比较的误差底噪之一，不能把 shape MAE 全归给玻璃，也不能据此宣称二者已完全色彩归一化。

## 后续门槛

1. 继续定位约 `2.14/255` 的背景控制差异，并结合已对齐的六形状指标、contact sheet、边缘剖面判断玻璃自身残差；需要以截图和轮廓证据共同验收。
2. 用统一 APK 补测独立前景文字/图标、两层重叠与多 Provider，核对 source 顺序、遮挡和采样坐标。
3. 为默认色散关闭和开启分别建立参考；分开复核色散通道、深度效果、阴影和高光。
4. 在同设备真实手势下检查 press/drag/release 的 G2 形变和光学状态；滚动与动画帧率依赖 FrameTimeline/真实触摸验收，当前没有性能结论。
5. 完成包独立构建/打包、NewHu 组件检查与 Release 回归后再推进组件级验收。

## 验证

- Glass 独立包：`npm run typecheck`、`npm test`（20/20）、`npm run build`、`npm pack` 均通过。Tarball 共 566 个文件，583.2 kB；包含更新后的 `android-core/src`、Expo Android 模块、JS source 和 `lib`。本机归档位于 `.perf-runs/liquid-glass-visual-audit-20261120/phase-b/package/newhu-react-native-liquid-glass-0.2.0.tgz`，SHA-256 `3ac3718d26204fc9425602499e9f683f46889f6c158d4111166db57d96ecb101`。
- 原生 Core：`./gradlew :liquidglass-core:testDebugUnitTest` 通过，88 项测试、0 failures。
- NewHu：`npm run components:check` 和完整 `npm run check` 均通过；后者包含 157 项应用测试、10 项性能 gate，以及 TypeScript 和 lint。
- Release：`npm run android:release:arm64` 已成功。Release APK 与 K70 Pro 上安装的 `base.apk` SHA-256 均为 `ff2108cfbaa4d099c6d42f42d7da20c0ae9f9667697484a2613ba17fce8fc405`。
- 子仓库 `git diff --check` 通过。没有执行 `git push`。

设备设置已恢复为审计前的 `1224x2912`、`520 dpi`、Xiaomi Eye Comfort 开启；ADB reverse `tcp:3000` 已移除，本机 WebGL server 已退出，设备回到 Home。截图阶段曾关闭 Eye Comfort 以中和颜色采样，恢复值为 `screen_paper_mode_enabled=1`。
