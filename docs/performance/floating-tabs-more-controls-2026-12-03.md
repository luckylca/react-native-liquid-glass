# 浮动底栏接入与更多控件验收（2026-12-03）

## 修正内容

NewHu 的适配层确实导出了本包的 `GlassTabBar`，但此前公开浮动栏与组件目录的 `ReferenceTabBar` 是两套实现。包名正确不能证明视觉接入正确。本轮公开浮动栏直接复用参考实现：64dp 容器、图标和标签、独立着色取样行、移动选中透镜，以及按压和拖动弹簧。普通 inline selector 保留自己的几何接口。

浮动栏进入 overlay 前保存调用页的 route-scene id。着色行单独录制，透镜作为录制源的兄弟 inline 绘制，避免被普通图标层盖住，也不把透镜录进自身。点击、重复点击、拖动提交、取消回原选项分别保留；取消不进入业务选择回调。

Pager 隐藏页此前仍能注册相同的 page-content alias。现在嵌套 active 状态取父子交集，隐藏源保留原生树并使用独立 frozen id；原生消费者以弱订阅跟随 alias 的源替换。隐藏作用域还会移除已发布的 surface/interaction overlay，避免“我的”分组串到首页。分组使用真实 theme-backdrop 取样，在原生滚动树内按内容尺寸绘制，避免普通 ScrollView 必须提供额外 portal 跟踪；横向 margin 不再叠加 100% 宽度造成越界。

更多控件在包内统一参考材质与原生交互模型：

- Input / SearchBar：参考 button profile、按压扩张不再被外层裁剪；Input 保留浮动标签和聚焦边框。
- Menu：遮罩与弹出层 alpha 分开；快速重开不被旧关闭回调卸载；交互项有原生玻璃反馈，disabled 项不可选择。
- NumberWheel：独立录制蓝色数字供中心透镜折射；交互与回弹期间录制，静止后退出持续录制。中心使用 tab profile，静止折射归零，避免邻行数字在边缘留下残片。
- Checkbox：真实玻璃底层、原生按压、选中色过渡和勾选绘制；保留受控/非受控、disabled 和减少动态效果语义。
- PreferenceGroup / SurfaceGroup：真实背景取样；已位于玻璃弹层内时保留 tint，嵌套分组共享面板。

NewHu 没有新增视觉或性能调参。唯一业务调用修正是把 GuestHomeFeed 已有的 `active` 参数正常转发给 `PageScaffold`；组件仍从 `src/ui` 导入。独立 Expo Demo 从 npm tarball 安装本包，未通过源码别名接入。

## 构建与证据

- 设备：`9ea3b4d2`，Xiaomi 23117RK66C，Android 16，120Hz，1224×2912。
- 两个 host 都为 arm64 Release，Hermes、minify、shrinkResources、legacy native packaging 开启，安装使用 `-r`，不清数据。
- NewHu APK：`06c3d9729ec9047acb6120038f583d053c50a8895604f245c00e75f82e3bab52`。
- Demo APK：`a030b5d281b6eb631c7da75b58e04bdcd12d242e57a460e1fa1b03362276c47a`。
- 每个 host 的 source map 均逐文件核对 87 个组件模块；APK bundle 与构建 bundle、安装 base.apk 与输入 APK 的哈希分别核对。原生与 JS 源码哈希、HEAD 和 dirty 状态随每组 manifest 保存。
- 诊断只有显式 ADB 全局 opt-in 才在 Release 启动；默认不增加探针。普通 Demo 冷进入的三次采样没有 offset 轨迹，全部标记无效。More Controls 在后台/前台往返后重测三次，单独标记 resumed，不把冷、热结果混为一组。测试脚本恢复此前诊断开关。

原始产物在 NewHu 忽略目录 `.perf-runs/more-controls-120hz/`，包括 A/B/A、无效样本、APK、截图、trace、温度与 Intent。它们不是产品源码，不进入 Git。

## 实测结果与边界

惯性窗口从 ADB 返回后开始，取仍有真实 offset 改变的区间；每组至少三次。真实呈现时间使用 Activity SurfaceFrame 的 display token 对应 DisplayFrame 结束时间，不使用 buffer-ready 时间。P95 是呈现间隔，不能冒充整帧 CPU/GPU 耗时。整数 offset 更新率另记，不与呈现 FPS 互换。

| 场景 | 真实呈现 FPS（三次） | 呈现间隔 P95 ms（三次） | App Deadline Missed（三次） |
| --- | --- | --- | --- |
| NewHu 设置 | 119.37 / 120.12 / 119.36 | 8.331 / 8.329 / 8.329 | 0 / 0 / 0 |
| NewHu ThemeSet | 108.31 / 107.83 / 107.91 | 16.654 / 16.653 / 16.652 | 14 / 15 / 14 |
| NewHu 完整首页，包含 Pager 与底栏 | 116.39 / 117.09 / 118.58 | 8.331 / 8.331 / 8.330 | 6 / 4 / 4 |
| Demo 更多控件，resumed | 120.12 / 120.13 / 120.14 | 8.331 / 8.329 / 8.331 | 0 / 0 / 0 |
| Demo 混合控件(24)，惯性滚动 | 120.03 / 120.15 / 119.48 | 8.334 / 8.335 / 8.334 | 0 / 1 / 1 |
| Demo 光学卡(40)，惯性滚动 | 120.11 / 120.09 / 120.24 | 8.334 / 8.335 / 8.335 | 0 / 0 / 0 |
| Demo 动态透镜(8)，连续动画 | 120.13 / 120.21 / 120.15 | 8.334 / 8.334 / 8.335 | 0 / 4 / 1 |

NewHu 电池温度 33.7–34.4°C，更多控件 35.3–35.5°C。各组仍有 Buffer Stuffing，零 App Deadline Missed 不代表无所有类型的 jank。首页是实时游客数据，仅作实际页面观察，不声称同数据 A/B 性能收益。早期 `newhu://home` 只挂载独立页面，不含实际底栏，结果不能作为完整首页指标；脚本已改为根路由并验证底栏节点。

三个基准会话位于 `demo-bench-optin-run`。动态透镜的列表滚动范围不足，分析器保留滚动 `valid=false`，其连续动画窗口单列；三对截图已核对会话标签、运动开关和八枚透镜的实际位置变化。混合与光学卡均有有效 offset 与可见截图位移。`demo-bench-accepted-run` 是未显式打开全局 Release opt-in 的早期采样，缺少 offset，不用于本表；基准脚本现会自行保存、启用并恢复该开关。没有用动画的呈现 FPS 冒充滚动成绩，也没有过滤掉 App Deadline Missed 样本。

保留的同设备 A/B/A 中，旧 UI 的 ThemeSet 分别约 107–110fps 和 105–108fps；新 UI 仍约 108fps。**本轮没有证明 ThemeSet 性能提升，也没有达成 NewHu 全页面稳定 120Hz。** 本轮修正的是实际接入、材质与动效，更多控件的有效滚动窗口保持约 120fps；不能将局部结果扩大为全应用保证。ADB 合成输入不代表物理手指验证，截图和呈现计数也不能替代高速摄像下逐帧位移验收。

## 验证

组件 typecheck、52 项测试、build、npm pack；独立 Demo typecheck；105 项 Core 原生单测；9 项组件性能工具测试；NewHu `npm run check`（19 Hyper、157 App、15 Python gates）及两仓 `git diff --check` 通过。

真机交互已验证：NewHu 底栏点击、拖动切页及返回后隐藏分组不残留；Demo Input 聚焦与浮动标签、菜单禁用项保持打开、选择最近使用、Dialog 返回取消、滚轮 20→25、受控 Checkbox 切换、深浅色往返。最新静止滚轮没有旧候选的邻行折射残片。录屏仅用于展示交互，不作为 120Hz 证据；输入聚焦后的软件键盘须确实收起再点击其下方的菜单，不能把打到键盘上的 ADB 点击当成组件失效。

新通用脚本位于消费者 `scripts/performance/run-glass-ui-regression.py`，明确指定设备、APK、输出目录与 trace processor。它拒绝旧 JS、旧 APK、缺包来源和越界 source map；不接受缺 offset、PID 变化或 trace 错误的样本。带 `--resume-before-trace` 的测量明确记录前后台往返。
