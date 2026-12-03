# 普通组件入口的 Liquid Glass 覆盖与性能复核

日期：2026-12-03。主机：Windows；设备：`9ea3b4d2`，Xiaomi 23117RK66C，Android 16，120Hz，显示分辨率覆盖为 1224×2912。使用 Release APK，未清除应用数据。

## 问题与组件库修正

先前仅核对了组件导入、浮动底栏和独立参考控件，这不足以证明普通业务组件已经使用相同材质。源码核对发现以下差异：

| 公共入口 | 原有问题 | 当前实现 |
| --- | --- | --- |
| Button | 普通入口仍有旧绘制分支 | 委托 GlassButton，default 使用 surface，primary 使用 tinted；Dialog 内仍委托 DialogAction |
| Switch | 独立 JS 弹簧与旧形状 | 委托 GlassSwitch，保留受控、禁用、无障碍和 passive trailing 语义 |
| Slider | 普通入口仍是旧粗轨道 | 委托 GlassSlider，保留区间、步长、关键点与磁吸语义 |
| SegmentedControl | 旧 inline bar / overlay 平涂分支 | ReferenceTabBar 胶囊与原生选中透镜，保留受控/非受控与自定义透镜高度 |
| NavigationBar | 普通 in-flow 导航仍是旧表面 | ReferenceTabBar，保留图标、标签和安全区 |
| Card | 默认 local 模拟材质，没有真实背景折射 | 普通页面使用 backdrop/themeBackdrop，inline 绘制保持原生滚动坐标同步 |
| Input / Surface | 业务 style 的不透明背景会盖住玻璃 | 玻璃路径保留布局 style，移除其 backgroundColor，由组件材质负责填充 |
| GlassFab | 外部拖动组件需要自己管理点击 | 新增 interactive=false，关闭内部识别器，外部手势仍可管理拖动/点击 |

Card 位于玻璃弹层内部时仍使用 overlayTint，避免弹层内容嵌套第二层折射。DialogAction 继续使用对话框专用选项动效。静态 Card 不增加无意义的 Pressable/responder。

开关拖动取消会回到原值；整行内 passive Switch 不拦截触摸。滑条步长优先于关键点磁吸，外部受控值不会被位置磁吸擅自改写。减少动画时，值通过原生 value mode 3 直接定位，停止剩余弹簧，同时保留材质和几何。

## 消费端迁移

NewHu 业务继续只从 `@/src/ui` 导入，通过 adapter 消费真实 npm 包入口。没有新增页面特制缓存、列表参数、降采样或刷新率限制。

- 评论卡片：移除业务侧显式 local optical Panel，使用普通 Card。
- 问题头部与统计条：普通 Card。
- 划线选择操作条、提示条、稍后阅读选择操作条：普通 Card。
- 离线条目与底部管理操作条：普通 Card；条目改为间隔 4dp 的独立卡片，保留复选/点击语义。
- 快捷回复、AI 模型选择：普通 Button，保留 selected 无障碍状态。
- AI 分析入口与稍后阅读气泡：GlassFab。气泡仍由原有外部手势管理拖动、点击和位置保存，内部识别器关闭。
- Hyper UI 仅补 Button 的 accessibilityLabel/accessibilityState 转发，没有改其视觉或动效。

文字、图标、分隔线、进度轨道、头像/图片占位、复选框选中填充、标记颜色，以及主题选择页的 HyperOS 预览不是独立玻璃面。不能把每个平涂像素都当成漏接。

独立 Demo 的 More Controls 新增“普通组件入口”，直接从安装的 npm tarball 导入 Button/Switch/Slider/SegmentedControl，所有交互只写本地 state。它验证普通 API，而不是另外实现一套演示专用控件。

## 实际玻璃带来的性能回归与修复

全部普通 Card 开启真实玻璃后，首页最初降至约 96–100fps。诊断 trace 显示不断变化的 oneShotPassThrough revision 被当成静态场景，持续启动已经过期的整屏 HardwareRenderer 纹理复制，与真正页面帧竞争。

StableSceneTexturePolicy 现在同样要求 oneShotPassThrough 的 revision 稳定 32ms 后才允许共享纹理。变化期间继续使用当前 RenderNode。该修改没有改变显式 capture mode，没有延后源录制，没有改变 opticalInsets、折射、模糊、色散或高光参数。

以下为修复后的 B 构建 `newhu-texture-policy.apk`，以及保留的修复前 A 构建的测量。原始产物位于应用工作区忽略目录 `.perf-runs/glass-component-coverage/`，不进入 Git。

### 实际 NewHu

| 场景 / 协议 | 三次 Activity present fps | present interval P95 | App deadline miss |
| --- | --- | --- | --- |
| B 首页，180px / 180ms，前后台往返后 | 120.22 / 120.15 / 120.10 | 约 8.33ms | 0 / 0 / 0 |
| B ThemeSet 首组，相同协议 | 119.37 / 120.16 / 114.39 | 约 8.33ms | 3 / 2 / 6 |
| A ThemeSet 回测，相同协议 | 100.09 / 105.23 / 114.33 | 16.65 / 16.64 / 8.33ms | 13 / 15 / 10 |
| B ThemeSet 再测，相同协议 | 120.16 / 118.63 / 119.49 | 约 8.33ms | 3 / 3 / 9 |
| B Settings，450px / 180ms，独立长手势协议 | 118.43 / 113.47 / 117.25 | 约 8.33ms | 3 / 3 / 3 |

ThemeSet 的 B→A→B 使用同设备、静态设置、相同前后台往返和手势协议。A/B 的嵌入 JS bundle 完全相同，产品源码仅纹理策略不同。Settings 的短手势组有有效惯性不足的记录，已保留并标记无效；长手势组单独列出，不能与短手势 A 比较提升幅度。

静态 ThemeSet A/B 截图裁去顶部 140px 状态栏后 RGB MAE=0.0。这仅证明该静态状态的纹理策略修正一致，不代表所有按压和动态状态逐像素通过。

### 最终消费端 Release 复测

补齐 GlassFab 和问题统计条后重新构建，APK 与安装包 SHA-256 均为 `24f89e4e73b9ba20feb90ab1652ba0660977814ca9d50dfbcc6dabf88eda58ae`。此前的 B/A/B 用于定位纹理策略，不代替这个最终包的验收。最终组位于 `delivery-run`：

| 场景 | 三次 Activity present fps | App deadline miss | 有效性 |
| --- | --- | --- | --- |
| 首页，180px / 180ms | 120.14 / 120.14 / 120.14 | 0 / 18 / 0 | 三次有效滚动 |
| ThemeSet，180px / 180ms | 119.38 / 120.16 / 120.14 | 2 / 1 / 2 | 三次有效滚动 |
| Settings，180px / 180ms | 不计算 | 不计算 | 三次均没有足够持续位移，全部无效 |
| Settings，450px / 180ms，独立补测 | 118.95 / 无效 / 118.08 | 3 / 无效 / 1 | 仅两次有效，未形成三次有效重复 |

有效组 P95 约 8.33ms，但首页与 ThemeSet 的 FrameTimeline 均出现大量 Buffer Stuffing，首页第二次还存在 18 帧 deadline miss。呈现节奏均匀不代表提交延迟/帧预算均已达标，最终包也不能宣称严格稳定 120Hz。Settings 长手势补测独立记录，不替换或删除上述无效样本。

最终 Settings 长手势保存在 `delivery-settings-long`，两个有效区间各有 2 次超过 12.5ms 的 present gap。无效记录不能自动解释为页面冻结，需要触摸/offset 的进一步诊断。最终包嵌入 bundle 与 source map 匹配，核对了 88 个组件包源码模块。首页为含真实 PagerView 和底部导航的 `newhu:///`，不是独立 `/home` 页。真实推荐内容可能更新，因此不把首页跨构建的数值变化当作同数据 A/B 因果证明。

### 独立 Demo

每组 3 次，同 APK / 设备 / 手势。使用安装的组件 npm tarball。

| 场景 | Activity present fps | App deadline miss | 有效性 |
| --- | --- | --- | --- |
| mixed，24 个混合控件 | 120.12 / 120.13 / 119.51 | 0 / 0 / 1 | 三次有效滚动 |
| cards，40 张光学卡 | 120.11 / 120.10 / 120.13 | 0 / 0 / 0 | 三次有效滚动 |
| animated，8 个持续运动透镜 | 120.10 / 120.13 / 120.14 | 0 / 275 / 96 | 无持续滚动范围，仅动画呈现观察 |

animated 截图显示 perf-animated 会话和运动中状态，但其 deadline miss 较多；不能用均匀的呈现间隔代替帧预算验收，更不能算作滚动满帧通过。所有结果是 ADB 合成手势，不是物理手指测试。

结论：公共入口已统一，真实材质引入的首页明显回归已修正。**现有证据不支持“全 App 所有页面、所有手势均稳定 120Hz”**；Settings 和 ThemeSet 仍有零星 miss，持续动画也有未解决的预算问题。

## 验证与边界

- `npm run check`：Glass 55 项、Hyper 19 项、NewHu 158 项、Python gates 15 项；typecheck / lint 通过。
- 原生核心 107 项测试通过，包括 reduced-motion snap 停止弹簧、pass-through revision 稳定期测试。
- 两个组件包各自 typecheck / test / build / pack 通过；Demo 从 tarball 安装并通过 typecheck / Release 构建。
- Windows 的 npm android:release:arm64 脚本因 `./gradlew` 被 cmd 解析失败，使用 `gradlew.bat` 与相同 Gradle 参数构建，未更改构建选项。
- Demo 普通入口：按钮切换开关 true、直接点开关回 false；滑条 35→75→重置35；选项二 selected=true。
- 实际 NewHu：动画设置整行/开关位置各点击一次，核对 checked，恢复原值；减少动画开关开启后恢复；HyperOS→Liquid Glass 往返核对选中状态。
- Storage 当前 0 篇离线内容，仅检查空状态；非空列表、删除确认取消没有真机覆盖，不制造或删除用户数据。
- 问题、评论等网络内容的逐页数据状态和非空稍后阅读拖动仍需更广泛真机覆盖；源码迁移和自动检查不能替代这些状态的验收。
- 从首页回答详情进入问题信息时，游客公开摘要不可用；记录为数据状态限制，不能当作问题正文卡片的视觉验收。
- 最终包已留在设备，回到真实首页；最终首页/我的/动画设置截图合成于忽略目录中的 `newhu-delivery-preview.jpg`。

主要复现实验命令（设备与输出目录均可显式指定）：

```powershell
python scripts/performance/run-glass-ui-regression.py --device 9ea3b4d2 --apk <NewHu-Release.apk> --output <new-output> --trace-processor <trace_processor_shell.exe> --routes home,settings,themeSet --repeats 3 --resume-before-trace

# 在组件包根目录
python scripts/performance/run-expo-perf.py --device 9ea3b4d2 --apk example/android/app/build/outputs/apk/release/app-release.apk --output <new-output> --scenarios mixed,cards,animated --repeats 3 --minimal-optics-trace
python scripts/performance/analyze-expo-perf.py <new-output> --trace-processor <trace_processor_shell.exe>
```

每轮 manifest 保留 HEAD、dirty、源码 SHA-256、APK 与安装 APK SHA-256、设备模式与温度；无真实 offset / 会话错误 / PID 错误均不能作为有效滚动结果。

本轮 B 构建 SHA-256：`c92a56d509150915513479e8054f21083f7f64ab1e53f4167dd56f5f321250cf`。
Demo 基准 APK SHA-256：`2660ce3fc8e484587c611a27def5362e6b014fca2d72a15d26739310ce23e98d`。
A/B 相同 JS bundle SHA-256：`cd105d655a165e6e46d295ffc17c6668de5ec3575b37ecebac831e9a911f6166`。
