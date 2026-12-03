# Expo 组件库性能优化记录（2026-12-03）

## 当前结论

组件库 Expo Demo 的正确入口是 `ShowcaseApp` → **120Hz 性能基准测试**，源码为 `example/PerfBenchmarkPage.tsx`。独立 Native Matrix 只作为引擎回归工具，不替代这三个会话的验收。

本轮明显改善了混合控件的真实呈现频率，静态截图保持视觉一致。光学卡与八枚动态透镜的呈现频率也接近 120Hz。**尚不能认定已经达到“所有会话、所有手势始终稳定 120Hz”的严格目标**：混合控件仍有零星漏呈现帧，完整惯性尾段的整数 scrollY 更新率也不能与显示刷新率等同。

NewHu 应用源码与组件调用方式没有修改。已有用户修改保留；本轮在这些修改之上工作，未提交或推送 Git。

## 组件实现

- `StableSceneTexturePolicy`：live/livePassThrough 的录制 revision 连续稳定 32ms 且无 pending source dirty 后，允许使用已有共享场景纹理。source dirty 或 revision 改变立即回到当前 RenderNode 路径；不限制动画、刷新率或源录制频率。纹理缓存仍要求 captured revision 与当前 revision 相等。
- `GlassUniformBinder`：几何上传缓存同时检查 shader 对象身份与几何代次。effect shader 切到 direct shader 时，即使尺寸相同也必须上传 G2 控制点，否则面板可能近乎透明。
- `RetainedBackdropLayer`：固定光学 viewport 与可平移 source projection 分离。滚动修改 RenderNode translation，避免反复录制包装显示列表；保持真实源 RenderNode 引用和未裁剪 projection。
- `LiquidGlassProviderLayout`：保持 ScrollView 的正常屏幕 dispatchDraw；单独录制取样源。跳过正常 child draw 曾造成 offset 继续变化而可见内容停住，已用 View/ScrollView 像素回归覆盖。
- 直接光学路径继续使用原 `opticalInsets` 绘制阴影与后置高光，不缩减这些光学 pass 的范围。场景 BitmapShader 显式线性过滤，关闭 wrapHardwareBuffer 的临时 getter handle。
- 详细光学诊断可独立关闭：`newhu_glass_detailed_trace=0`。native offset 探针与 FrameTimeline 仍启用。这是测量开销控制，不计作渲染优化收益。

仅做包装显示列表复用的早期候选没有产生可测 FPS 收益；不把这一改动单独描述为性能问题的解决方案。缺失 shader 几何的候选虽然快但视觉不合格，已拒绝，未用于下面结论。

## 设备、构建与时间戳口径

- 设备 `9ea3b4d2`，Xiaomi 23117RK66C/manet，Android 16/API36，120Hz；逻辑分辨率 1224×2912。测试期间电池温度约 31–34.5°C，各次环境原始记录随 trace 保存。
- 包名 `com.newhu.liquidglassdemo`；Expo Release、arm64-v8a、minify/shrinkResources 开启。Demo 从真正的 npm tarball 安装组件，不使用 NewHu 路径别名或组件源码链接。
- NewHu HEAD `ecffbf7`；Glass HEAD `dc9e3a8`，两者分支均为 `perf/liquid-glass-120hz`。Glass 开始时已存在 14 个 dirty 文件，初始补丁和源码 SHA-256 有独立备份。
- 每次冷启动、进入正确会话、左侧非控件区域 ADB 合成 swipe；正常列表从 `(24,2350)` 至 `(24,1900)`，180ms。动态透镜用至 `(24,2200)` 的短手势。未声称物理手指实测。
- 每次核对 APK 与设备 base.apk SHA-256、PID、原生 session/scrollY、trace error；截图确认内容实际位移。
- 滚动窗口取 ADB 返回后的真实惯性运动，排除导航、idle 与触边后的静止；这比精确 ACTION_UP 更保守。有效窗口要求至少 20 次 offset 改变、60px 位移、350ms 与 30 个显示帧。
- **真实呈现时间来自 SurfaceFrame 的 `display_frame_token` 对应的 DisplayFrame 结束时间。** App SurfaceFrame 自身结束时间只表示缓冲完成，Buffer Stuffing 时可提前多个 VSync，不能当作呈现时间。早期终端更新中的数值使用了旧口径，下表已经重新分析原 trace；分析器保留 `surface_ready_ns` 以便审计。
- 排除 Dropped Frame，按 Activity surface token 去重；不能把 Buffer Stuffing 与 App Deadline Missed 混为一谈。缺失 display token 映射会使滚动样本无效。

## 相同诊断配置的 A/B/A

以下均关闭详细光学 trace，保留 native offset 与 FrameTimeline。A 的全部 167 个初始包源码 hash 已核对，再仅加入与 B 相同的两个诊断开关文件。重建只在忽略追踪的 Demo node_modules 内进行，产品源码没有来回覆盖；完成后已恢复候选包。

| 组别 / 混合控件 | 真实呈现 FPS（三次） | 呈现间隔 P95 ms（三次） | >12.5ms 呈现间隔数 |
| --- | --- | --- | --- |
| A1 初始渲染 | 102.56 / 104.23 / 102.88 | 16.65 / 16.65 / 16.65 | 36 / 32 / 35 |
| B 优化版 E | 120.10 / 120.07 / 118.93 | 8.329 / 8.334 / 8.334 | 0 / 0 / 2 |
| A2 再装初始渲染 | 96.29 / 100.35 / 93.55 | 16.67 / 16.66 / 16.63 | 50 / 41 / 58 |

A2 比 A1 慢，不能把温度/系统状态变化忽略，也不能从其中选一条最慢基线计算夸大的收益。两组基线均持续低于中间候选。

候选 E 的首次独立三次混合控件测量为 **117.98 / 120.22 / 119.08 fps**，P95 **8.318 / 8.321 / 8.320ms**，>12.5ms 间隔 **4 / 0 / 2**；这些较差样本也保留，不以第二组替换。

| 优化版 E 其他会话 | 真实呈现 FPS（三次） | 呈现间隔 P95 ms（三次） | App Deadline Missed |
| --- | --- | --- | --- |
| 光学卡(40)，惯性滚动 | 120.24 / 119.66 / 119.65 | 8.319 / 8.319 / 8.320 | 0 / 2 / 1 |
| 动态透镜(8)，连续动画 | 120.17 / 120.15 / 120.14 | 8.324 / 8.325 / 8.326 | 0 / 0 / 0 |

动态透镜在此 viewport 下没有足够滚动范围；它的结果是连续动画呈现频率，**不冒充滚动满帧**。三组 before/after 截图已人工核对 `perf-animated`、运动状态、八枚透镜的位置变化与光学外观。分析器仍明确返回滚动 `valid=false`，动画指标单列，要求截图人工复核。

候选完整惯性段的 native integer offset 改变频率约 111–112Hz，基线约 87–98Hz。尾段接近停止时整数 scrollY 可以跨帧不变，不能据此判为锁帧；同样，120Hz 显示呈现也不能单独证明每帧内容发生新位移。后续严格验收仍需高速度段的逐帧位移、触摸时间与可见像素联合证据。

## 视觉与回归

初始版与 E 同一静态页面截图（RGB 绝对差均值，0–255）：混合控件 **0.0871**，光学卡 **0.0356**。已检查面板存在、折射/模糊、高光边界与内容布局，无肉眼明显变化。此静态比较不能代替动态背景或按下态的像素验收。

已通过：组件库 `npm run typecheck`、46 项 JS 测试、`npm run build`、`npm pack`；Expo example typecheck；104 项 Core 原生单测；Python 分析器 6 项回归；NewHu typecheck、lint、157 项测试及 components:check；根仓库及子仓库 `git diff --check`；独立 Expo arm64 Release 构建。完成基线复测后重新打包、安装组件并重建 Release，APK SHA-256 与已测 E 完全一致。

原生回归覆盖包装节点复用、源替换/viewport 改变、整数/小数坐标、动态源 paint、blur 边缘、真实 View/ScrollView 像素位移、shader 切换后的几何上传，以及 live source 稳定/变化/失效策略。Windows Robolectric CPU SkSL 不支持本项目 child shader `.eval`；shader 身份测试只隔离实际 uniform 上传，取样 shader 视觉由真机截图核对，不能声称该单测证明了完整 AGSL 像素相等。

Native Matrix 的长探索 trace 曾发生 buffer 截断，不作为完整矩阵达标证据。脚本现会验证预期窗口数、原始 run 数、trace errors 与 display token 解析，拒绝发布残缺矩阵结果。

## 可复现产物

一次性 APK、trace、原始 CSV、源码 manifest 与截图均在消费者工作区忽略目录 `.perf-runs/glass-120hz-audit/`，不进入 Git。关键目录：`expo-baseline-minimal-A1`、`expo-candidate-E-minimal-B`、`expo-baseline-minimal-A2`、`expo-candidate-E-minimal`、`expo-candidate-E-animated`。

- 原初始 A APK：`98e60d9ef010619a8c5a23271797b6d0a6db6557b0497adbc639c75d6fa371bc`
- A 加同配置诊断开关 APK：`5229ca0eaf6f97ba9e5823bd5e0c7747b5a46fc1db49738e6fe581db81ff80fc`
- E APK：`799eac1d4fbe24047fb84f042c51dd656da143a2fa4ef959214fbb360af0dd0d`

运行示例（显式设备与输出目录；同组至少三次）：

```text
python scripts/performance/run-expo-perf.py --device DEVICE_ID --apk APK --scenarios mixed,cards,animated --minimal-optics-trace --output OUTPUT
python scripts/performance/analyze-expo-perf.py OUTPUT --trace-processor TRACE_PROCESSOR
python -m unittest discover -s scripts/performance/tests -v
```

未完成的验收包括物理手指、高速度段逐帧内容位移、持续变化的真实 backdrop、全部交互状态、更多设备，以及后续 NewHu 应用集成回归。当前结果支持保留这些组件库优化，不能写成全项目所有场景已无条件稳定 120Hz。
