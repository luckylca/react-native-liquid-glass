# 顶栏取样连续性与玻璃游乐场 — 2026-12-03 至 12-04

## 问题和实现

快速滑动 Settings/ThemeSet 时，正文已经停下，顶栏的折射内容还会突然换位。
这不是由呈现 FPS 单独解释的故障；旧包在部分同协议测试中也有约 120fps。

两条取样路径存在问题：

1. pass-through 源保留的是包含原生子节点的 RenderNode 图。ScrollView 的节点属性已经
   随滚动更新，但 Expo provider 又从取样 origin 中减去相对录制时的 scrollY 差，
   使同一份场景获得第二次位移，并把静止 underlay 一起移动。窗口重录制会重置此偏移。
2. 父级 recordingRevision 没变，不代表子节点停止变化。原先稳定 32ms 后切到独立
   HardwareRenderer 产生的位图纹理，仍可能与正在使用的原生子图处于不同状态。
   仅在 scrollActive 时禁用纹理的候选版本，停止时仍复现突变。

最终实现：

- `recordedOriginYFor`、`contentOriginYFor` 和预模糊源使用真实录制裁剪 origin；
  scroll offset 只用于决定何时刷新录制窗口，不平移实时场景。
- `oneShotPassThrough` / `livePassThrough` 源在整个生命周期使用实时 RenderNode 路径，
  不在滚动前后切换到场景位图。独立 `live` 背景仍可在稳定后复用纹理，运动时撤销复用。
- TopAppBar 继续使用 `routeScene`；没有改材质参数、`opticalInsets`、显式 capture mode
  或设备刷新率。静态壁纸和卡片的背景纹理缓存仍保留。

新增原生像素测试：真实 ScrollView 从红色区滚到蓝色区，保留的场景节点在普通屏幕绘制后
直接读到蓝色，静止绿色 underlay 仍保持原位。另有纹理策略测试，验证稳定的父级版本号
不能把 pass-through 子节点冻结成位图，也验证 live 源的运动/稳定转换。

## 页面与公共 API

- 组件库新增导出 `GlassPlayground`、`GlassPlaygroundProps`、`GlassPlaygroundValues`。
  直接抽取独立示例 App 原有的 Playground 实现，保留拖动、双指缩放/旋转、五项光学参数、
  参数面板和位置/参数重置。支持受控或内部状态，场景由 `LiquidGlassProvider` 提供。
- 示例 App 删掉自己的 Playground 实现，从实际安装的 npm 包导入此组件。
  NewHu 的原 `dev/glass-lens` 路由也导入同一个公共组件。诊断页使用独立玻璃 provider，
  即使 App 处于 HyperOS 也能展示玻璃；预览主题和选图均为页面局部状态。
- NewHu 知乎登录页使用既有公共 `PageContent` 承接 WebView，清出浮动顶栏和状态栏所需
  空间。登录网页的标题/关闭操作完整显示在玻璃顶栏下方，Cookie 验证和返回逻辑保留。
- 高级设置入口改为“玻璃游乐场”，移除“Settings 原生运行时采样”这一用户界面入口。
  通用自动化性能工具继续保留。

这些变更没有引入库间依赖或第三个共享包。普通业务页继续通过 NewHu 的 UI adapter 消费组件；
`app/dev` 的渲染诊断使用公开 Glass API，符合现有诊断入口边界。

## 构建来源与设备

设备 `9ea3b4d2`，Xiaomi 23117RK66C，Android 16，1224×2912，120Hz。
Java 17，arm64 Release，Hermes、minify/shrinkResources。没有清除数据或覆盖用户壁纸。

| 产物 | SHA-256 |
| --- | --- |
| A：修复前，NewHu `c77a67b` / Glass `e5679af` | `fd8b06c69420789b2d1923e8a1981ffb1211988985a49c0c09a5d91fcca02297` |
| B3：最终引擎 | `1e1d4449d0f3ae1c6a683c7828c48f5a6b6559c726620088c3a7ef0dd63d63d1` |
| 最终 App 包：补齐游乐场主题/选图操作 | `d808d03638a6660444765521108978e98b43008aa809e18cb79a4f64f027599a` |

最终 App 的两份 classes.dex 与 B3 逐字节一致。最终包内 91 个组件库源模块与 source map
逐一核对，设备 base.apk 与构建 APK 哈希一致。HEAD、dirty、源码 SHA-256、温度、显示模式、
触摸时刻和原始 trace 位于忽略目录 `.perf-runs/glass-topbar-playground/`。

## 光学连续性证据

录屏包含四次 1150px / 180ms 的交替上下滑动，x=600，y=2250↔1100。
检查实际正文移动、顶栏动态折射、停止及反向；录屏约 30fps，不用于宣称 120Hz。

在半尺寸录屏上，对正文区域 MAE <0.5/255 的相邻帧检查顶栏变化，排除录屏初始阶段。
正文 ROI 为 x30–580/y200–1250，顶栏 ROI 为 x150–535/y48–145：

| 同一协议的录屏 | 正文近乎静止时最大的顶栏相邻帧变化 |
| --- | --- |
| A1 | 9.21/255 |
| A2：回装旧 APK | 16.60/255 |
| B3 Settings | 0.38/255 |
| B3 ThemeSet | 0.60/255 |
| 最终 App Settings | 0.35/255 |

旧包的异常帧中，顶栏后方文字在“边看边存”和“去除重复推荐”等不同内容之间突然换位，
正文位置几乎不变。修正版未再观察到同类跳变，并持续折射滚过的正文。
此指标是压缩视频的局部连续性检查，不是静态 reference parity 分数，也不是全部像素的证明。

## Settings 性能对照

相同设备、数据、Release、手势：450px / 180ms，x600、y2350→1900，每组 3 次，
冷启动路由后做后台/前台循环。仅统计 ADB 返回后仍有实际 nativeOffsetY 变化的区间；
Activity 实际 present 通过 display_frame_token 关联，不使用 buffer-ready FPS 代替。

| 组别 | 三次实际 present fps | 三次 App Deadline Missed | 三次 >12.5ms 间隔 |
| --- | --- | --- | --- |
| A1 | 120.14 / 120.17 / 120.16 | 0 / 0 / 0 | 0 / 0 / 0 |
| B3 首组 | 120.15 / 119.17 / 120.11 | 0 / 9 / 0 | 0 / 1 / 0 |
| A2：回装旧版 | 120.17 / 120.16 / 120.18 | 0 / 0 / 0 | 0 / 0 / 0 |
| B3 重复 | 120.11 / 120.11 / 120.11 | 0 / 0 / 0 | 0 / 0 / 0 |
| 最终 App | 120.11 / 120.12 / 120.18 | 0 / 0 / 0 | 0 / 0 / 0 |

最终三次均有效：真实位移 865 / 855 / 886px，运动窗口 912 / 1047 / 989ms，
PID 未变化，trace 无解析错误、未解析的呈现帧。没有把静止页面的提交当作滚动。

其余同引擎回归保留全部结果：

- Home 450px/180ms：120.13 / 120.14 / 119.54 fps，miss 0 / 0 / 25，长呈现间隔 0 / 0 / 1。
- ThemeSet 首组 450px 手势松手后很快触底，三次只有 241–275ms 运动，全部标记无效。
- ThemeSet 改为 250px/180ms 后三次有效：120.10 / 120.18 / 120.14 fps，
  miss 41 / 0 / 0；无 >12.5ms 呈现间隔。该组是单独协议，未与 450px 直接作 A/B 比较。

仍存在 Buffer Stuffing、Unknown Jank 和少数 deadline 尖峰。平均 present 接近 120 与
deadline miss 可同时发生，不能据此宣称全 App、所有会话严格无丢帧。本次验收结论是
取样突变得到修复，最终 Settings 的有效样本维持 120Hz 附近。

## 功能检查

- 登录页实际加载匿名知乎登录表单，标题/关闭按钮不再被顶栏遮住，顶栏返回能回到高级设置。
  没有输入凭据、验证码或执行登录。
- 游乐场参数面板展开/收起、拖动镜片、调节圆角及重置已检查；页面局部浅/深色切换通过。
  选择图片能打开 Android Photo Picker，取消后返回游乐场，原全局主题和壁纸保留。
- 双指缩放/旋转沿用同一组件内的 simultaneous gesture 实现，本轮没有自动注入多指手势。
- 首批游乐场交互捕获曾落入登录路由，标记为无效；重新确认目标路由后的交互捕获通过，
  未把错误页面截图当作游乐场验证。
- ThemeSet 已验证 HyperOS → Liquid Glass，UI 树确认两次 selected 状态；在 HyperOS
  下也能打开独立玻璃游乐场，返回后恢复原 Liquid Glass 和自定义壁纸。
  首次在回弹尚未结束时的主题点击没有切换，作为无效操作保留，重试后才计入验证。
- 已在 Android 最近任务中定位 NewHu 卡片、向上划掉并确认卡片消失，再重新进入 ThemeSet
  和滑动；另有冷启动、热重入及上下边界反向录屏。
- 最终同包 Storage 显示 0 篇离线内容，空态与统计区域正常；没有创建或删除用户内容，
  无删除确认入口，所以本轮没有覆盖删除弹窗取消。真实回答导航至 Question 后返回
  “公开问题摘要不可用”空态；不把它算作有数据 Question 列表的滚动验收。

## 自动检查与复现

- `npm run check`：Glass 55、Hyper UI 19、App 158、Python gates 15 全部通过。
- 最终 App 追加 typecheck/lint 通过；lint 保留既有 `app/question.tsx:238` 的一个 warning。
- Android Core 113 tests，0 failures / 0 errors；包括新的 retained View 像素测试。
- 组件库 build/pack 通过，包约 723KB；独立示例安装真实 tarball 后 typecheck 通过。
  示例安装包中的 GlassPlayground 和纹理策略源码与库源码 SHA-256 一致。
- 最终 Release 构建、两仓库 `git diff --check` 通过。

新增的通用视觉捕获脚本不依赖 NewHu 页面实现，可指定设备、包、URI、坐标和产物目录：

```powershell
python project/react-native-liquid-glass/scripts/qa/capture-scroll-continuity.py `
  --device 9ea3b4d2 --package com.anonymous.NewHu --uri newhu://settings `
  --output .perf-runs/new-topbar-review --x 600 --start-y 2250 --end-y 1100
```

设备触摸全部为 ADB 合成输入，物理手指手感未作为已完成证据。
