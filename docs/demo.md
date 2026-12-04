# Liquid Glass demo / 液态玻璃演示

The three videos use the independent Expo example in a Release build. Touch interactions play at their recorded speed. They cover controls and scrolling, with measurements collected separately before screen recording.

三段视频来自独立 Expo 示例的 Release 构建，交互保持录制时的速度。视频展示组件操作和滚动，性能数据在录屏前单独采集。

- H.264, 720 × 1920, 60 FPS, no audio / 无音轨。
- Device / 设备：Xiaomi 23117RK66C, Android 16, 120 Hz。
- Expo 54.0.38, React Native 0.81.5, Reanimated 4.1.7, Worklets 0.5.1, Skia 2.2.12。
- License / 许可：MIT。

The encoded video is 60 FPS; the measurements below describe application presentation on the 120 Hz display, not the video frame rate.

视频编码为 60 FPS；下表测量的是应用在 120 Hz 屏幕上的呈现节奏，二者不是同一个指标。

## Videos / 视频

| Part / 分段 | Video / 视频 | Duration / 时长 | Components / 组件 |
| --- | --- | --- | --- |
| 1 | [Touch and Motion](https://github.com/user-attachments/assets/10f43425-1b92-4396-a42b-f646a903f134) | 37.85s | Buttons, switches, sliders, tabs, dialog actions |
| 2 | [Everyday Controls](https://github.com/user-attachments/assets/bdba629b-ffcd-4a2e-aaa4-93202340ab76) | 105.80s | Preferences, toast actions, input, search, menus, sheets, number wheel |
| 3 | [Optics and Performance](https://github.com/user-attachments/assets/191aea13-1908-41a0-993b-d4ce5f7d5b1c) | 41.70s | Magnifier, adaptive luminance, progressive blur, playground, 24 mixed modules, 40 optical cards |

All UI shown is English. Held drags move quickly and release immediately, leaving time for the existing spring and inertia animations. Footage plays at its recorded speed.

展示界面均为英文。长按后快速移动并立即松手，保留时间展示已有的弹簧和惯性动画；画面按录制时的实际速度播放。

## Interaction acceptance / 交互验收

The input sequences are verified against real component state. The first video keeps state queries outside the interaction footage so diagnostic waits do not interrupt the walkthrough.

手势序列通过组件真实状态验收。第一段的状态查询安排在交互录制之外，避免诊断等待打断演示节奏。

| Control / 控件 | Recorded interaction / 录制交互 |
| --- | --- |
| Three-tab bar / 三标签栏 | Tap tabs 2 and 3; hold and drag 3 → 1 → 3 / 点击第 2、3 项，长按双向拖动 |
| Four-tab bar / 四标签栏 | Tap tab 4; hold and drag 4 → 1 → 4 / 点击第 4 项，长按双向拖动 |
| Switches / 开关 | Drag off and on on both wallpaper and card; verify `checked` / 两种背景下均拖动关闭、开启并核对状态 |
| Buttons and dialog actions / 按钮与弹窗选项 | Held movement, following highlights and release springs / 长按移动、光效跟随与松手回弹 |
| More controls / 更多控件 | Slider dragging, segmented selection, toast action callback, menu selection, dialog and sheet dismissal / 滑块、分段切换、提示操作回调、菜单选择、弹窗与面板关闭 |
| Inputs / 输入 | Enter project name and notes; verify the search result text / 实际输入名称、备注并检查搜索文本 |
| Number wheel and checkbox / 滚轮与复选框 | Fling both ways and verify value changes; toggle off and on / 双向惯性滚动并核对数值，复选框关闭和开启 |
| Optical controls / 光学控件 | Move lens and cursor, tune the playground, drag adaptive luminance and switch progressive blur appearance / 拖动透镜和光标、调整光学参数、拖动自适应亮度、切换渐变模糊明暗外观 |

`scripts/qa/verify-catalog-interactions.py --device DEVICE_ID --output .perf-runs/catalog-check` repeats the tab and switch acceptance with accessibility-state assertions and screenshots. It requires the independent catalog APK to be installed.

此脚本可重复验收标签栏与开关，通过无障碍状态断言和截图核对结果，运行前需安装独立示例 APK。

For GitHub README players, upload each MP4 with a GitHub Markdown attachment picker, then place its returned `https://github.com/user-attachments/assets/...` address alone in a paragraph, separated from other video addresses by a blank line. GitHub generates the player and resolves its media source. Git-owned MP4s under `docs/media/` remain the downloadable source files.

通过 GitHub Markdown 附件选择器上传 MP4，把返回的 `user-attachments` 地址单独放在一个段落中，不同视频之间空一行；GitHub 会生成播放器并解析媒体源。仓库 `docs/media/` 中的 MP4 保留为可下载源文件。

## Magnifier measurements / 放大镜测量

The component now owns position on the UI thread, avoiding per-MOVE React state, Fabric layout and capture-revision updates. Its optical backing, gesture target and optional cursor travel together. Magnification, refraction, dispersion and highlights are preserved. See [implementation notes](engineering/magnifier-ui-thread-motion.md).

组件内部在 UI 线程管理位置，避免每次 MOVE 都更新 React 状态、Fabric 布局与采样 revision。光学表面、触摸区域与可选光标一起移动，保留放大、折射、色散和高光。详见[实现说明](engineering/magnifier-ui-thread-motion.md)。

Same device and seven alternating 600ms diagonal ADB gestures per run; three repetitions per group, in A/B/A/B order. Perfetto FrameTimeline links Activity frames to actual display presentation. Screenshots and accessibility bounds confirm lens movement. All accepted runs have zero unresolved presents.

同设备、每轮七次交替方向的 600ms 对角 ADB 手势，每组三次，以 A/B/A/B 顺序测试。通过 Perfetto FrameTimeline 关联 Activity 帧的实际显示时间；截图与无障碍边界确认透镜移动。有效轮次均无无法解析的呈现时间。

| Group / 组 | Present FPS (3 runs) | P95 interval ms (3 runs) | App deadline misses |
| --- | --- | --- | --- |
| A: baseline / 原版 | 96.61 / 98.90 / 96.35 | 16.641 / 16.642 / 16.641 | 1 / 3 / 1 |
| B: optimized / 优化版 | 106.82 / 108.14 / 109.25 | 8.325 / 8.326 / 8.328 | 0 / 0 / 0 |
| A2: baseline / 原版复测 | 95.74 / 94.48 / 95.88 | 16.649 / 16.650 / 16.647 | 0 / 1 / 1 |
| B2: recording build / 录制版本 | 107.66 / 106.12 / 108.14 | 8.329 / 8.327 / 8.330 | 1 / 0 / 0 |

The aggregate FPS window includes pauses between ADB commands. P95 describes presentation intervals; it does not mean every frame met its deadline. Synthetic gestures do not measure physical finger latency. Early runs that missed the route or moved only the cursor were marked invalid and excluded.

汇总 FPS 区间包含 ADB 指令之间的停顿；P95 表示呈现间隔分布，不代表每帧都满足截止时间。合成手势不测量真实手指延迟。早期未进入目标页、仅光标移动的采集已标记无效并排除。

Final recording APK SHA-256, matched to installed base.apk / 录制 APK 与设备安装包哈希一致：

`e8be93b4a8bb61b42d2d227a45769be613dc50a8aa1194c1abb1f461b4ca4f92`

## Earlier scroll measurements / 此前的滚动测量

These scroll measurements use the baseline Release APK before the magnifier change, rather than the new recording build.

以下滚动测量来自放大镜修改前的基线 Release APK，并非新录制版本的滚动复测。

Three valid runs per scene, using the same Release APK and ADB gestures. Perfetto FrameTimeline Activity presentation was analyzed during actual movement after touch release. Mixed: 24 glass modules; cards: 40 optical cards. The runner checked scene identity, process, scrolling offsets and trace validity.

每个场景三次有效重复，使用同一 Release APK 和 ADB 手势。通过 Perfetto FrameTimeline，统计松手后仍有实际位移区间内的 Activity 呈现。mixed 为 24 个混合玻璃模块，cards 为 40 张光学卡片。采集检查了场景、进程、滚动位移与 trace 有效性。

| Run / 轮次 | Present FPS | P95 interval / ms | App deadline misses |
| --- | ---: | ---: | ---: |
| cards-1 | 119.65 | 8.327 | 1 |
| cards-2 | 119.63 | 8.326 | 1 |
| cards-3 | 119.54 | 8.328 | 1 |
| mixed-1 | 118.99 | 8.325 | 16 |
| mixed-2 | 117.88 | 8.325 | 24 |
| mixed-3 | 119.57 | 8.327 | 1 |

APK SHA-256 (also matched against installed base.apk):

`f92701cb4a5e1e9d5aed86b8b0791c02f23ecc130c2a53d4ee4a5030bf58a38e`

The captures used synthetic input. Raw traces and intermediate recordings are local artifacts, excluded from Git and npm. The three edited videos and curated posters are maintained under `docs/media/` and `docs/images/`. The npm archive excludes the video.

本次使用合成输入。原始 trace 与中间录屏不进入 Git 或 npm；三段展示成片和封面位于 `docs/media/` 与 `docs/images/`。npm 安装包不包含视频。

## Reproduce / 复现

Use `scripts/performance/run-magnifier-perf.py --help` for magnifier drags. Use `scripts/performance/run-expo-perf.py --help` to select the device, scenes, repeat count and output directory explicitly. Analyze the parent run directory with `scripts/performance/analyze-expo-perf.py`; the analyzer uses Perfetto Activity presentation rather than scroll callback frequency.

放大镜测试使用 `scripts/performance/run-magnifier-perf.py --help`。滚动测试使用 `scripts/performance/run-expo-perf.py --help` 显式指定设备、场景、重复次数和输出目录，再用 `scripts/performance/analyze-expo-perf.py` 分析采集父目录。分析器采用 Activity 呈现数据，不将滚动回调频率当作 FPS。
