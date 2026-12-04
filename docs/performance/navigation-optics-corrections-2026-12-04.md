# 顶栏变换隔离与底栏左右采样修复（2026-12-04）

## 修复结果与归属

- 每个会同步前景变换的玻璃控件都保留独立的原生父容器。长按、拖拽返回按钮，不再使旁边的标题或其他控件一起缩放、位移。
- 移动的 Tab 镜片在实际所在的位置裁剪背景，并只应用一次位移。左右两端都能采样到蓝色图标、文字，长按时均保留放大、折射和色散。
- NewHu 登录页继续使用公共 PageScaffold / TopAppBar；WebView 页面移除重复的网页登录页头和不透明背景，正文在气泡下方留出间距。该展示适配属于 NewHu 的知乎页面，未引入组件库对业务或另一套 UI 库的依赖。

组件通用修复均在本库，NewHu 没有更换 Pager、Tab 调用方式，也未添加 App 性能特判。未修改玻璃材质参数、opticalInsets、G2 形状、动画弹簧或 pass-through 捕获策略。

## 顶栏联动根因

原生 `syncContentTransform` 将镜片的变换同步给同一原生父节点下的前景兄弟节点。React Native 会展平只用于布局的 View；门户容器被展平后，其他顶栏控件也进入了这个兄弟集合。

`GlassSurface.tsx` 在门户布局容器和行内布局容器上，针对 `syncContentTransform` 保留 `collapsable=false` 的原生边界。原生控制器仍可同步本控件的文字与图标，变换范围被限制在本控件内。

旧 APK 的实际按住截图中，标题黑色文字的边界从 `[551,193,672,250]` 变为 `[545,190,678,253]`，像素掩码改变 2458 像素；拖拽改变 1433 像素。修复并回装后，按住、拖拽两种状态的标题像素掩码差异均为 **0**。

返回按钮自身仍有反馈：同一区域箭头黑色像素从静止的 638 增至按住的 737；“我的 → 设置 → 返回”实际导航通过。一次导航辅助脚本曾用模糊文字匹配误命中推荐卡片，该次无效，改为精确 Tab 无障碍标签后重新核对，未计入像素或性能样本。

## 底栏右侧不变蓝、缺失光学效果的根因

镜片的 View 已按原生 motion driver 移动，但背景裁剪仍以原布局起点为中心。shader 又在这个只有镜片大小的裁剪中加上 travel：右端读取超出裁剪的区域，因此没有蓝色文字和完整取样。仅让 Provider 提供 full source 不能解决 renderer 随后再次裁剪的问题。

`ReferenceTabSampling.rebase` 在选择实际 source / origin 后，把 Tab 的 travel 加到裁剪起点，并清零已消费的 shader translation。只处理 profile 3；按钮、Toggle、Slider 的既有坐标契约保持原样。新增纯坐标测试覆盖四个 Tab 位置、Y 位移和幂等性；新增硬件 RenderNode 像素测试，确认左右镜片的裁剪中心分别包含所属单元格的颜色。

## 真实消费者视觉验收

设备 `9ea3b4d2`，Xiaomi 23117RK66C，Android 16，120Hz，1224×2912，arm64 Release。

- 旧 APK：`37a97276ec098e83e5189a17f0bf4b9acaa80e65fdc23113c84b7f3acb4cf191`。
- 修复 APK：`c99cced5c2134e01c76af8d0cf72e352d2ab8af4355e43fda550625dca0aae89`。
- 安装 base.apk 的 SHA-256 与修复 APK 一致。source map 中 91 个库模块，以及 NewHu 的 webview / 登录样式模块均与当前源码相符。
- 源文件 SHA-256、HEAD / dirty 状态、输入参数、原始 PNG 与测试结果保留在 NewHu `.perf-runs/glass-navigation-corrections/`，均忽略追踪。

正式脚本 `scripts/qa/verify-navigation-optics.py` 接受 device、package、页面 URI、返回按钮坐标和标题 / Tab ROI。它检查标题变换隔离，以及左右选中、按住状态的蓝色与放大。该脚本用于静态背景下的像素交互验收，不是刷新率测量。

回装旧包运行相同检查：标题隔离失败；左端选中蓝色像素 3008，右端静止与按住均为 0，右端检查失败。恢复修复包并连续三轮左右往返：标题差异均为 0，左端静止蓝色约 2982–2983、右端 2508；按住分别约 5112–5137、4188，全部通过。图标形状和文字不同，左右像素总数不要求相等。截图另行核对左右实际镜片的折射、色散、形状与位置。

首轮新 QA 脚本曾在冷启动前查询 PID，导致未执行检查就退出；这次运行无效。改为启动目标页后记录 PID，再回装旧包验证检查确实失败、恢复新包验证三轮通过，未把启动错误当作检出产品缺陷。

## 登录页展示与交互

NewHu 的展示脚本只在知乎 `/signin` 下安装有作用域的 stylesheet，隐藏 `SignFlowHeader`、清除背景、按公共页面 inset 为正文留出空间，并跟随主题设置前景颜色。表单节点、导航回调、Cookie 验证、incognito 和 UA 保持原流程。验证码挑战、法律条款和外部页面不套用登录样式。

真机检查短信与密码两种布局、唯一原生标题、返回、手机号输入框聚焦和键盘收起；`dumpsys input_method` 同步确认输入法显示。没有输入账号、密码、提交表单或发送验证码，因此不宣称完成真实账号登录 / 验证码挑战的端到端验收。冷网页尚未加载时的一次空 DOM 检查与一次 uiautomator 137 均为无效 UI 采样，等待页面就绪后重新获取新鲜 XML / PNG。

## 同一修复 Release 的滚动回归

`run-glass-ui-regression.py` 每场景三次有效重复，核对实际位移、PID、FrameTimeline Activity present 与 trace errors；Settings / Home 用 450px / 180ms，ThemeSet 用 250px / 180ms。

| 页面 | Activity 实际呈现 FPS | App Deadline Missed | >12.5ms 间隔 |
| --- | --- | --- | --- |
| Settings | 120.16 / 120.18 / 120.16 | 0 / 0 / 0 | 0 / 0 / 0 |
| Home | 120.14 / 120.16 / 120.16 | 1 / 16 / 1 | 0 / 0 / 0 |
| ThemeSet | 119.41 / 119.44 / 119.43 | 0 / 13 / 5 | 1 / 1 / 1 |

九次均有效，无 trace errors 和 unresolved present。实际呈现节奏不等于每帧都满足 8.33ms，仍存在 Buffer Stuffing / Unknown Jank 等标记；这是修复后的回归记录，没有把在线内容变化的 Home 数据用于声称 A/B 性能提升。ADB 合成输入不替代物理手指验证。

## 工程检查

- `npm run check`：库 57、Hyper UI 19、NewHu 160、Python gates 15 全部通过；类型检查通过。
- ESLint 0 error，既有 `app/question.tsx:238` useMemo dependencies warning 1 项。
- Native Core 116 tests，0 failure / error / skipped。
- 独立 build / pack 通过，示例安装最新 tarball 后 typecheck 通过。
- 两个仓库 `git diff --check` 和 QA 脚本 py_compile 通过。原始测试与构建产物不入 Git。
