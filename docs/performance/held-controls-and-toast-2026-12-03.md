# Tab 长按、设置开关与 Toast

日期：2026-12-03。基线：组件库 `d6c0887` / NewHu `7f0ad32`。该基线在本轮开始前已提交，本轮没有改写历史或推送远端。

## 最终实现

### Tab 的选中色连续性

静止时共享纹理包含完整蓝色文字行；运动时切回 RenderNode 路径，Tab 透镜此前使用局部 consumer region。放大/移动时该区域与完整文字源的坐标不等价，会短暂失去选中颜色。现在 `ReferenceSourceWindowPolicy` 要求 Tab 始终使用其完整、独立的文字源；普通未变换表面与 Slider 继续使用原有区域策略。没有扩大页面采样、修改 opticalInsets 或修改折射参数。

Tab 的蓝色文字行另设 `captureOnly`：只录制到它自己的 provider，不绘制到屏幕或祖先场景，消除放大时未选中项的蓝色重影。该选项只用于这里显式的 pass-through 私有源，默认关闭；普通页面与 ScrollView 仍按原有原生屏幕路径绘制，既有 capture mode 不变，inactive frozen 私有源也不绘制。

录屏观察（屏幕录制约 30fps，不能当作 120Hz 测量）：

- 基线对照录屏 137 个采样帧中有 16 帧的底栏强调色像素少于 20，最小为 0。
- 完整源 + 私有录制候选录屏 195 帧，最少 842 个强调色像素，没有丢失强调色的帧。
- 最终 APK 录屏 151 帧，最少 1004 个强调色像素，没有丢失强调色的帧。
- 色彩检查使用相同底栏区域和阈值（B−R>45、G−R>15、B>160）；它是视觉回归信号，不替代完整像素复刻或物理手指验收。起始选中项不同，不据此比较放大倍率或帧率。

### 被动开关保留长按反馈

设置页通过 `ListRow` 点击整行，尾部 `Switch interactive={false}` 不抢 responder。此前该开关也失去了所有按住输入，因此没有液态形变。

`ListRow` 现在在库内提供共享的按住状态；被动 `GlassSwitch` 仅在状态边沿向原生旋钮发送按住/松手事件，不提交值，不逐帧重渲染，也不改变应用消费方式。行的原有 onPress 仍是唯一提交者。禁用开关不参与联动。

减少动画的原生 snap 值现在同时取得值/按住通道的所有权，避免初次挂载时被 JS opticalProgress 的弹簧覆盖。保持材质，停止形变动画。

真机核对了超过长按阈值的持续形变、松手只切换一次、再点击恢复，以及移出整行后松手不提交。抽屉动画 / 减少动画设置最终恢复为原值 `true / false`。

### 独立 Toast 公共组件

新公开 `Toast`，包含真正的背景取样、柔焦玻璃胶囊、状态图标、长文换行、可选操作和关闭、屏幕宽度/安全区布局，以及一次性进出场动画。退出期间保留原文和按钮，避免 store 清空后出现空胶囊。旧 `Snackbar` 委托同一实现，继续兼容旧 API。

```tsx
import { Toast } from '@newhu/react-native-liquid-glass';

<Toast visible={visible} message="壁纸已应用" tone="success" />
```

调用者管理通知状态和时长，组件负责材质、布局、overlay 和动效。NewHu 通过 `src/ui` 的 Toast 契约与 adapter 使用它；`GlobalNotificationHost` 保留现有通知状态/计时职责，删除应用侧的屏幕高度定位计算。普通短提示没有固定的关闭按钮；有操作的通知仍可显式关闭。

主题图片应用、恢复默认和导入失败分别传入 success / error 语义。HyperOS adapter 使用其独立库的现有 Snackbar，没有新增两个组件库之间的依赖。

独立 Demo 通过 npm tarball 导入新组件，局部 state 验证了浅色短提示、2200ms 自动退出、长文与操作、执行操作后的文案更新、关闭及深色短提示。设备现有自定义壁纸未被替换，实际图片导入流程没有用测试图覆盖用户壁纸；App 接入与 Demo 外观验证应区分。

## 检查与性能范围

- `npm run check` 通过：Glass 55、Hyper 19、应用 158、Python gates 15；typecheck 通过，lint 无错误，保留之前问题页已有的 1 个 useMemo 依赖警告。
- 原生核心 111 项测试通过，新增完整 Tab 源窗口策略，以及初始 reduced-motion 输入所有权回归。
- 组件 build / pack、独立 Demo tarball 安装 / typecheck / Release、NewHu Release 构建通过。
- 三仓 `git diff --check` 通过。未修改 Hyper UI 源码。

最终 NewHu APK SHA-256：`e1238743833c074f0f9353e01ed7d436e6f6277eb45f33debeb0c55887b57313`。
安装包哈希相同，bundle 与 source map 匹配，核对了 90 个组件源码模块。
最终 Demo APK SHA-256：`304cc2ae9a3c90b26ba9ed631597104d2166405ec1275e3b21f761551f7255f1`。

NewHu 首页三次有效回归使用同一最终 Release、同设备 `9ea3b4d2`、180px / 180ms ADB 合成手势、前后台往返协议，入口为包含真实底栏的 `newhu:///`：

| 重复 | Activity present fps | interval P95 | App deadline miss |
| --- | ---: | ---: | ---: |
| 1 | 120.150 | 约 8.33ms | 0 |
| 2 | 120.139 | 8.326ms | 0 |
| 3 | 120.124 | 8.327ms | 0 |

仍有 Buffer Stuffing，不能把均匀的呈现间隔等同于全部提交延迟达标。这是本轮首页回归，没有重新执行全 App A/B/A，也不宣称所有页面严格稳定 120Hz。实际推荐数据可能更新，不用跨版本首页数值作同数据因果证明。

原始 APK、录屏、截图、trace、源码/安装包哈希与设备温度状态位于应用忽略目录 `.perf-runs/glass-hold-notifications/`，没有加入 Git。

本轮新增通用视觉 QA 脚本，可在打开目标控件后复现长按，不绑定 NewHu 页面：

```powershell
python scripts/qa/capture-control-hold.py --device <serial> --package <application-id> --output <new-directory> --x <screen-x> --y <screen-y> --hold 1.2
```

脚本保存 rest / held / released 截图、录屏、APK 哈希、Git HEAD+dirty 与手势时刻，始终释放按住事件；它不清数据，不自动选择业务操作，也不输出显示 FPS。
