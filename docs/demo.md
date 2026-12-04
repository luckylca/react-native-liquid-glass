# Liquid Glass demo / 液态玻璃演示

[Watch / 观看视频](https://github.com/luckylca/react-native-liquid-glass/raw/refs/heads/main/docs/media/liquid-glass-demo.mp4)

The 1:44 video uses the independent Expo example in a Release build. Touch interactions play at their recorded speed. It covers controls and scrolling, with measurements collected separately before screen recording.

视频来自独立 Expo 示例的 Release 构建，交互保持录制时的速度。视频展示组件操作和滚动，性能数据在录屏前单独采集。

- H.264, 720 × 1920, 60 FPS, no audio / 无音轨。
- Device / 设备：Xiaomi 23117RK66C, Android 16, 120 Hz。
- Expo 54.0.38, React Native 0.81.5, Reanimated 4.1.7, Worklets 0.5.1, Skia 2.2.12。
- License / 许可：MIT。

The encoded video is 60 FPS; the measurements below describe application presentation on the 120 Hz display, not the video frame rate.

视频编码为 60 FPS；下表测量的是应用在 120 Hz 屏幕上的呈现节奏，二者不是同一个指标。

## Chapters / 章节

| Start / 起点 | Interaction / 交互 |
| --- | --- |
| 00:02 | Buttons |
| 00:13 | Switches |
| 00:20 | Sliders |
| 00:25 | Tab navigation |
| 00:36 | Dialog actions |
| 00:47 | More controls |
| 00:53 | Menus and sheets |
| 01:00 | Magnifier |
| 01:07 | Inputs and preferences |
| 01:28 | Glass playground |
| 01:33 | Scrolling performance |

## Measurements / 测量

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

The captures used synthetic input. Raw traces and intermediate recordings are local artifacts, excluded from Git and npm. The edited video and curated screenshots are maintained under `docs/media/` and `docs/images/`. The npm archive excludes the video.

本次使用合成输入。原始 trace 与中间录屏不进入 Git 或 npm；整理后的展示视频和图片位于 `docs/media/` 与 `docs/images/`。npm 安装包不包含视频。

## Reproduce / 复现

Use `scripts/performance/run-expo-perf.py --help` to select the device, scenes, repeat count and output directory explicitly. Analyze the parent run directory with `scripts/performance/analyze-expo-perf.py`; the analyzer uses Perfetto Activity presentation rather than scroll callback frequency.

使用 `scripts/performance/run-expo-perf.py --help` 显式指定设备、场景、重复次数和输出目录，再用 `scripts/performance/analyze-expo-perf.py` 分析采集父目录。分析器采用 Activity 呈现数据，不将滚动回调频率当作 FPS。
