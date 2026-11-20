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

原生 demo 和固定 WebGL 提交 `martin65536/liquid-glass-webgl@0b90f9fc1cea8c7e59825f9aff1cbb96674b5b80` 使用相同的 1440 × 840 fixture、六组尺寸和固定材质。Android Release 原生 demo APK SHA-256：`7c2e0f76f5ba57ead2fef6f1d0d4109dcde53c9ca8d4f910576f4d1c2598c412`。比较使用全屏截图中相同 fixture crop `(0,1180,1440,840)`，再使用下表 shape ROI；未缩放截图。局部差异图、并排 contact sheet、PSNR/SSIM 和中心线 profile CSV 都保存在忽略目录 `.perf-runs/liquid-glass-visual-audit-20261120/phase-b/final-comparison/`。

| 形状 | ROI RGB MAE ↓ | PSNR dB ↑ | SSIM ↑ | 内区 MAE ↓ |
|---|---:|---:|---:|---:|
| small | 10.42 | 21.40 | 0.735 | 7.39 |
| long | 8.44 | 24.55 | 0.787 | 6.51 |
| circle | 9.13 | 23.59 | 0.754 | 7.94 |
| rect | 6.67 | 25.49 | 0.811 | 5.50 |
| dialog | 6.98 | 25.68 | 0.791 | 6.26 |
| capsule | 6.94 | 25.22 | 0.801 | 5.97 |

真机画面中六种形状都出现连续折射和明确的下缘厚度带；对照图里 Android 的条纹位移方向和主要暗带与 WebGL 参考相符。当前剩余 6.67–10.42 的 ROI MAE 与 0.735–0.811 的 SSIM 表明高保真接近但仍有明显像素差异，尤其需要继续核对边缘剖面、背景 blur、色彩合成与光照宽度。

背景控制也暴露出参考渲染路径差异：同一 fixture 的普通区域，Android 截图相对源图 MAE 为 `0.039/255`，WebGL 浏览器截图为 `7.430/255`。这说明浏览器参考的显示/颜色处理还未与 Android 采集严格归一化；上表可用于确认本轮方向和回归，不能单独作为严格像素通过结论。

## 后续门槛

1. 对浏览器参考的颜色与 fixture 缩放差异作可复现归因，再用真正匹配的 control ROI 重算六形状指标；人工检查边缘剖面与差异图。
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
