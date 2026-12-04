# 独立顶栏气泡与 Tab 切换（2026-12-04）

公共 `TopAppBar` 改为 44dp 圆形返回按钮、居中标题胶囊和可选操作胶囊。整条顶栏和安全区只负责布局，不再绘制背景底板；气泡外侧直接露出页面。标题仍动态采样 `routeScene`，保留折射、模糊、高光、材质和大标题收起动画。返回按钮复用公开 `GlassButton` 的原生按压模型。

NewHu 的页面仍经 `src/ui` 导入公共组件。本轮没有更改业务页面、Pager、底栏调用方式或为测试 App 添加优化开关。库的打包产物也安装进独立示例项目并通过其类型检查。

## 找到的切换问题

`GlassSurface` 原来在 `scopeActive=false` 时，把行内 `InlineBackdropSurface` 换成 `LocalGlassSurface`。返回页面时再换回来，重建其内部文字、手势和原生玻璃。最初在线场景每次可见约 170 个视图创建，但推荐内容会在冷启动后改变，这批记录只作为问题线索，不作为同数据 A/B 证据。

现在行内玻璃保持相同 React / Native 子树，隐藏时通过 Android `INVISIBLE` 停止绘制，保留尺寸和控制器；`isShown` 检查跳过失效通知及预绘制采样，共享合成也排除隐藏镜片。门户玻璃仍按作用域取消发布，防止隐藏页浮层出现在当前页上。非 Core 路径隐藏原有镜片，不再替换其前景子树。

Tab 的私有蓝色文字场景始终包含所有标签，选中项只决定镜片位置，因此删除了 `sourceRevision` 中无关的 selectedIndex，避免切页时强制将相同文字场景视作新版本。保持原有 captureOnly、交互捕获模式、光学参数、拖动与重复选中语义。

## 设备与构建身份

- Xiaomi 23117RK66C，Android 16，设备 `9ea3b4d2`，120Hz，覆盖分辨率 1224×2912。
- arm64 Release，R8 / resource shrinking 开启；原始触摸、截图、录屏、温度、显示状态和 trace 写入 NewHu 的 `.perf-runs/glass-bubble-navigation/`。
- A：Glass `ef23546`，NewHu `ff8fffc`，APK SHA-256 `d808d03638a6660444765521108978e98b43008aa809e18cb79a4f64f027599a`。
- B：保留节点的中间构建，APK SHA-256 `f12a1aac9add3107327b43e69dbd7b24cc789554c194a16d951f604825137439`。
- 最终：同时包含透明布局壳与私有场景 revision 修正，APK SHA-256 `37a97276ec098e83e5189a17f0bf4b9acaa80e65fdc23113c84b7f3acb4cf191`。
- 最终 APK 与安装 base.apk 哈希相同；source map 中 91 个组件库模块逐项与源码相符。各次 manifest 保留 HEAD、dirty 状态、源文件 SHA-256。旧 APK 使用其归档 provenance，不用当前源码冒充旧包。

## 固定数据 Tab A/B/A/B

为避免在线推荐换批，暂时关闭 Wi-Fi，在相同的“暂无可离线浏览的内容”首页与相同“我的”页面间测量；移动数据原为关闭，未改动。每个 APK 冷启动后先往返预热一次，再测三次往返。A1/B1/A2/B2 均使用同一个输入脚本、坐标、500ms 分析窗口和录屏配置。测试后恢复 Wi-Fi。

使用 `capture-tab-switch.py` 和 `analyze-tab-switch.py`。从 trace 中找到 App 的 DOWN/UP 输入片段，按 UP 起 500ms 单独统计 Fabric 工作及真实 Activity present，分别保留两方向的三次重复。截图和视频核对目标页面确实显示，不能把首个 Activity present 当成目标页输入到显示的精确延迟。

| 指标 | A（两组共 12 次） | B（两组共 12 次） |
| --- | ---: | ---: |
| 每次创建的原生视图 | 74–77 | 6–9 |
| 单次挂载峰值范围 | 19.657–29.332ms | 3.076–9.798ms |
| 挂载峰值中位数 | 22.282ms | 7.846ms |
| 500ms 内累计挂载时间中位数 | 110.036ms | 104.813ms |
| 最长 Activity present 间隔 | 58.232ms | 41.594ms |
| 超过 12.5ms 的间隔总数 | 55 | 30 |
| App Deadline Missed 总数 | 58 | 35 |

主要收益是消除集中重建造成的长挂载，不是把整段动画的全部挂载工作消除。两个方向、所有有效重复均计入，没有挑最好结果。

最终 APK 另做三次相同固定数据往返：每次仍创建 6–9 个视图，挂载峰值 3.910–9.420ms；六次窗口最长呈现间隔分别为 24.966 / 16.645 / 24.965 / 16.644 / 24.969 / 8.325ms，deadline miss 为 0 / 2 / 4 / 2 / 5 / 0。这个补测包含额外 revision 修正，不能将其全部收益单独归因于该修正。

这证明重建问题得到修复、长停顿缩短；仍有超预算帧，不能声称切换全程严格逐帧 120Hz。ADB 合成输入与录屏不是物理手指手感测试，录屏帧率也不是显示刷新率。在线内容的早期观察不替代固定数据对照；固定空态也不替代重负载 Feed 验收。

## 最终 APK 滚动回归

使用 `run-glass-ui-regression.py`，每页三次独立有效重复，核对实际 nativeOffset、Activity display_frame_token 对应的 present、PID、trace errors 和安装包。Settings 用 450px / 180ms，ThemeSet 用 250px / 180ms；仅在各自同协议内比较，不把两种手势直接相互比较。

| 页面 | 三次实际呈现 FPS | App Deadline Missed | >12.5ms 间隔 |
| --- | --- | --- | --- |
| Settings | 120.16 / 119.15 / 119.03 | 0 / 0 / 2 | 0 / 1 / 1 |
| ThemeSet | 120.13 / 119.44 / 119.44 | 0 / 3 / 7 | 0 / 1 / 1 |

全部六次均有真实滚动区间、无 trace errors、无 unresolved present。存在 Buffer Stuffing / Unknown Jank 等标记，这批结果同样不代表每帧都满足 8.33ms。

快速上下滚动录屏另行核对两块镜片取样正文、文字清晰和镜片位置，保留上一轮 pass-through 实时 RenderNode 与 origin 修复，不恢复 bitmap promotion，不改变 opticalInsets 或采样源。静态截图检查设置、主题、登录；实际导航检查圆形返回按钮及按住反馈。Storage 当前没有离线条目，只能做空态与返回 smoke，无法验收有数据删除确认框。Question `19550225` 返回“公开问题摘要不可用”，只验证空态、顶栏及返回，不能作为有数据滚动验收。

视觉导航辅助脚本首次未匹配到带图标前缀的入口描述，停在设置页；改为匹配描述子串后验证主题页返回成功。登录页首次 UI dump 返回 137，该次截图验收无效，重新执行新鲜 dump 与截图后成功。失败尝试的产物仍保留在忽略目录；它们未计入 Tab 或滚动性能统计。

## 检查

- `npm run check`：Glass 56、Hyper UI 19、App 158、Python gates 15 全部通过；TypeScript 通过。
- ESLint 0 error，保留 `app/question.tsx:238` 原有 useMemo dependencies warning。
- Native Core 113 tests，0 failure / error / skipped。
- 库独立 build、typecheck、test、pack 通过；独立示例安装最新 tarball 后 typecheck 通过。
- 两个仓库 `git diff --check` 通过。APK、截图、trace、视频、JSON 与构建日志均未提交。

NewHu 的正式采样脚本位于 `scripts/performance/capture-tab-switch.py`、`scripts/performance/analyze-tab-switch.py`；从 NewHu 根运行，显式传入 `--device`、`--output` 和 `--trace-processor`。回装旧包时传 `--source-manifest`，其 SHA-256 必须与实际安装包匹配。
