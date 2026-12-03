# 行内开关拖动与滚动同步验收 — 2026-12-03

## 修改及组件库边界

此次产品代码全部位于 Liquid Glass 包内，NewHu 只更新 gitlink。业务仍使用原来的
`ListRow onPress={toggle}` 和 `Switch value={value} interactive={false}`，不需要添加手势、
测量、滚动参数或特殊性能处理。Hyper UI 没有修改。

- `ControlPressContext` 在组件库内部连接行的按压反馈、操作与手势所有权。
  行内开关恢复直接点击和长按后的水平拖动；仅在目标值发生变化时调用行操作。
  UI 手势标记和 JS 提交标记共同阻止父 Pressable 再次提交，覆盖修改全局动画偏好时
  延迟抵达的 Pressability 回调。纵向拖动失败/取消时恢复受控值，不触发行操作。
- 开关旋钮原来通过 portal 绘制，轨道位于原生 ScrollView 内。快速滚动时二者的
  位置更新不同步，录屏中可见白色旋钮明显落在灰色轨道下方。
  现在旋钮使用 `inlineBackdrop`，与轨道在同一原生滚动树中移动；通过
  `themeBackdrop` 取样真实背景，reference toggle shader 继续合成放大的轨道。
  这也避免旋钮取样包含自身的 route capture，移除了旋钮的 portal 测量及位置同步工作。
- 轨道 64×28dp、旋钮 40×24dp、20dp 行程、折射/模糊/色散/高光参数和原生弹簧均保留。
  没有改 capture mode、opticalInsets、刷新率或业务数据。
- 公共浮动底栏默认最大宽度从 560dp 改为 320dp，继续受屏幕左右 16dp 边距限制。
  在本机上实测布局由接近全宽收窄为 1040px，仍使用 ReferenceTabBar 的取样及长按动画。

## 构建与来源

设备：`9ea3b4d2`，Xiaomi 23117RK66C，Android 16，120Hz，1224×2912。
只使用这一台设备。自定义壁纸保留，没有清除 App 数据。

基线：NewHu `39e820f` / Glass `ade34f5`。
修正版构建时 HEAD 与 dirty 清单、组件源码 SHA-256、source map、APK 和设备 base.apk
SHA-256 均由验收脚本记录于忽略目录 `.perf-runs/glass-switch-scroll/`。
最终打包的 90 个 Glass 源模块与当前源码逐一核对，安装 APK 哈希一致。

| APK | SHA-256 |
| --- | --- |
| A：旧版本 | `e1238743833c074f0f9353e01ed7d436e6f6277eb45f33debeb0c55887b57313` |
| B2：恢复拖动、inline 旋钮及取消路径 | `350bcccc604d4d39fcb5e197816d1b2f600503e29c97e463d9251cc2392e071e` |
| B3：同一实现，补充源码说明后重新打包 | 见 `final-perf/manifest.json` |
| B4：最终版本，补齐 JS 提交防重 | `fd8b06c69420789b2d1923e8a1981ffb1211988985a49c0c09a5d91fcca02297` |

构建使用 Java 17，arm64 Release、Hermes、minify/shrinkResources。
Windows 使用 `android/gradlew.bat assembleRelease`，参数与应用 Release 脚本一致。

## 设置页性能对照

使用 `run-glass-ui-regression.py`，每组 3 次，设备/数据/构建类型/手势相同：
从 (600,2350) 到 (600,1900)，450px / 180ms。每次冷启动目标路由，再切后台/前台后测量。
窗口仅覆盖 ADB 返回后仍有真实 nativeOffsetY 变化的区间；到边界后的停止没有计入。
通过 display_frame_token 解析 Activity 实际 present，未拿 buffer-ready 时间代替呈现。

| 组别，按运行顺序 | post-touch Activity present fps（三次） | App Deadline Missed（三次） | >12.5ms 呈现间隔（三次） |
| --- | --- | --- | --- |
| A1 | 117.30 / 118.98 / 117.88 | 4 / 3 / 5 | 4 / 2 / 4 |
| B2 | 120.14 / 120.13 / 120.16 | 0 / 0 / 0 | 0 / 0 / 0 |
| A2：回装原 APK | 117.32 / 116.73 / 117.23 | 4 / 7 / 2 | 4 / 6 / 4 |
| B3 | 120.13 / 120.13 / 120.10 | 0 / 0 / 0 | 0 / 0 / 0 |
| B4：最终 APK | 120.13 / 120.12 / 119.11 | 0 / 0 / 1 | 0 / 0 / 1 |

上述设置页样本全部通过 PID、trace error、未解析呈现帧和真实惯性窗口检查。
最终三次 post-touch 位移为 871 / 845 / 884px，窗口 932 / 897 / 972ms，
native offset 持续改变，并非静止页面只提交了帧。B 更早到达页面下边界，故完整运动窗口
比 A 短；补充以共同 offset 600–1250px 对齐的检查，A1/A2 为 113.40–117.45 fps，
B2/B3/B4 为 120.11–120.17 fps，B4 的同一个 deadline miss 仍然保留。

最终第三次 miss 附近可见 GPU completion 等待约 8.6–9.8ms，主线程对应 doFrame 约
6.95ms。这只说明该窗口存在 GPU/排队压力，不能据此确定唯一根因。
多数窗口仍标记 Buffer Stuffing。**本轮不能宣称严格逐帧、所有场景均无丢帧的 120Hz。**
已验证的是设置页的确定性错位得到修复，原版本可重复出现的快滑掉帧明显减少。

## 交互和画面

新增可复用脚本 `scripts/qa/verify-row-switch-drag.py`，从 UI 树定位行内 Switch：

1. 按住 0.8s 后拖到另一端，验证目标状态。
2. 向已选中的一端继续拖动，不再次切换。
3. 拖出再反向回到原端，不切换。
4. 纵向移动取消，不误切换。
5. 直接点开关和点行标题，分别验证一次切换。
6. finally 校验并恢复测试前的值。

最终 APK 在“子评论抽屉动画”“减少界面动画”和 ThemeSet 的“黑夜模式”上全部通过。
“减少界面动画”本身在测试中启用/关闭，覆盖 MotionProvider 更新时的事件所有权。
测试结束恢复抽屉动画开启、减少动画关闭、浅色模式及原 Liquid Glass 主题。

A/B 上下快滑录屏对照可见：A 的白色旋钮脱离灰轨道，B 在同一内容位置中保持居中。
录屏约 30fps，仅用于位置、材质及动画检查，不是 120Hz 呈现证明。
保留按住时的透明透镜、放大的轨道与高光；静态图没有用于给按下状态打分。
最终包另有上下反向滚动和底栏长按截图/视频。

## 同包回归及未完成的全局验收

- Home 使用真实 `newhu:///` Pager + 底栏，三次惯性窗口：120.09 / 120.14 / 119.52 fps；
  deadline miss 为 0 / 0 / 14，>12.5ms 间隔为 0 / 0 / 1。
  第三次较多 miss 与接近 120 的平均呈现并存，不能拿平均值宣称无卡顿。
- ThemeSet 三次：第 1、3 次为有效样本，120.12 / 117.79 fps，miss 1 / 0；
  第 2 次实际运动仅 250ms，未达到 350ms 下限，标记无效，未补算成通过。
  已检查 HyperOS → Liquid Glass 切换、回到顶部与上下滚动，原自定义壁纸仍保留，
  TopAppBar 的 routeScene 动态取样路径没有修改。
- StorageManagement 正常打开/重入，当前设备显示 0 篇离线内容、未下载运行资源，
  无删除确认入口；未为测试创建或删除内容，删除弹窗取消路径未在本轮覆盖。
- 从 Home 回答进入 Question，当前游客数据返回“公开问题摘要不可用”的空状态；
  该状态正常呈现，不能视作有数据 Question 列表的滚动验收。
- 没有物理手指操作证据。冷进入/切换期间的帧仍留在 trace 中，但没有混进惯性 FPS。
  完整的 ThemeSet 多会话、真实手指以及有数据的 Question/Storage 严格 120Hz 验收仍未通过。

## 自动检查

- `npm run check`：Glass 55、Hyper UI 19、App 158、Python gates 15 全部通过。
- lint 0 error；保留既有 `app/question.tsx:238` useMemo dependencies warning。
- Android Core 111 tests，0 failures / 0 errors。
- Glass 独立 typecheck/test/build/pack 通过，包约 712KB；未提交 lib、APK、trace 或录屏。
- 两仓库 `git diff --check` 通过。

复现示例（从应用根目录运行，输出目录必须尚不存在）：

```powershell
python project/react-native-liquid-glass/scripts/qa/verify-row-switch-drag.py `
  --device 9ea3b4d2 --package com.anonymous.NewHu `
  --row-title 子评论抽屉动画 --output .perf-runs/new-switch-check

python scripts/performance/run-glass-ui-regression.py `
  --device 9ea3b4d2 --apk <release.apk> --output .perf-runs/new-settings-perf `
  --trace-processor <trace_processor_shell.exe> --routes settings `
  --repeats 3 --distance 450 --gesture-ms 180 --start-x 600 --resume-before-trace
```
