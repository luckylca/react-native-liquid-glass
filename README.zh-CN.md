# React Native Liquid Glass

面向 React Native 的独立液态玻璃 UI 组件库，包含主题、控件、交互动效、页面模板，以及 Android 原生背景采样与光学渲染引擎。

包名：**`react-native-liquid-glass`** · 当前源码版本：**0.2.0**

[源代码](https://github.com/luckylca/react-native-liquid-glass) · [问题反馈](https://github.com/luckylca/react-native-liquid-glass/issues) · [Expo 示例](example/README.md) · [原生引擎示例](example/android-native/README.md) · [第三方声明](THIRD_PARTY_NOTICES.md)


[English](README.md) | **简体中文**

![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue) ![Performance optimized](https://img.shields.io/badge/performance-optimized-22c55e)

## 展示

以下图片来自独立 Expo 示例的 Android 真机界面，展示组件实际渲染效果。

| 按钮 | 标签导航 | 更多控件 |
| :---: | :---: | :---: |
| <img src="docs/images/buttons.webp" width="260" alt="液态玻璃按钮"> | <img src="docs/images/tabs.webp" width="260" alt="液态玻璃标签导航"> | <img src="docs/images/controls.webp" width="260" alt="液态玻璃更多控件"> |

## 性能优化

针对高刷新率滚动和连续手势进行了专门优化，保留完整的折射、模糊、色散、高光与弹簧动画。

- **原生渲染复用**：复用 RenderNode 和录制结果，区分内容、结构与坐标变化，减少重复的场景录制与绘制。
- **连续触摸直达原生**：按钮按住移动、开关拖动和标签透镜由原生交互与 UI 线程动画驱动，避免逐次 MOVE 触发 React 重渲染。
- **页面与采样协同**：隐藏页面停止玻璃绘制与发布，保留组件树；滚动与透镜位置使用一致的取样坐标。
- **开箱即用**：优化封装在库组件和页面模板内，消费项目直接导入组件即可使用。


## 能力与平台

- 实际背景采样、模糊、折射、色散、边缘高光、阴影与连续曲率几何。
- 按住并移动时持续跟随触点的按钮反馈；开关拖动、滑块吸附、标签选择透镜与弹簧回弹。
- 独立的浅色 / 深色 / 跟随系统主题，以及减少动态效果的偏好。
- 从文字、图标、按钮到设置页、信息流、弹窗、底部面板的完整公开组件。
- 原生采样、交互与页面布局策略由库管理。应用使用公开组件，不需要复制渲染器或为单个页面编写玻璃动效。

| 环境 | 当前支持边界 |
| --- | --- |
| Android | 本库原生 Core 的主要实现与验证平台；完整 RuntimeShader / AGSL 光学路径需要 Android 13 / API 33 及以上 |
| 较低 Android 版本 | Core 的 minSdk 为 24；材质走可用的回退路径，不承诺与 AGSL 光学完全相同 |
| iOS / Web | 不提供 Android Core 等价的实时背景光学；组件中的本地材质与回退效果须在目标平台另行验证 |
| Expo Go | 不包含本库自定义原生模块；请使用 development build 或原生构建 |

## 版本组合

当前开发与示例基于 Expo SDK 54、新架构和以下依赖组合。升级时应一起核对，避免只升级某一个动画依赖。

| 依赖 | 当前范围 / 示例版本 |
| --- | --- |
| React | `>=19 <20` / `19.1.0` |
| React Native | `>=0.81 <0.82` / `0.81.5` |
| Reanimated | `~4.1.1` |
| Worklets | `^0.5.1` / `0.5.1` |
| Gesture Handler | `^2.28.0` |
| Safe Area Context | `^5.6.0` |
| React Native Skia | `>=2.2 <2.10` / `2.2.12` |
| Expo Modules Core / Haptics | `^3.0.0` / `~15.0.8` |
| liquid-glass-kit | `1.0.0`，需要随包提供的兼容补丁 |

还使用 `@expo/config-plugins`、`@expo/vector-icons`、`@shopify/flash-list` 和 `react-native-svg`。完整范围以 [package.json](package.json) 为准。FlashList 与 SVG 在 manifest 中标记为可选 peer；下方完整示例安装它们，以覆盖根入口和所有展示控件。

Reanimated 4.2+、Worklets 0.7+ 或 Skia 2.10+ 不属于本版本已验证的组合。

## 安装源码版本

从本仓库构建 tarball，再安装到自己的项目：

```sh
git clone https://github.com/luckylca/react-native-liquid-glass.git
cd react-native-liquid-glass
npm ci
npm run typecheck
npm test
npm pack
```

`npm pack` 会先构建 CommonJS、ESM 和类型声明，输出 `react-native-liquid-glass-0.2.0.tgz`。在消费项目根目录执行：

```sh
npm install /absolute/path/react-native-liquid-glass-0.2.0.tgz
npx expo install react-native-gesture-handler react-native-safe-area-context expo-haptics expo-font @expo/vector-icons react-native-svg
npm install react-native-reanimated@~4.1.1 react-native-worklets@0.5.1 @shopify/react-native-skia@2.2.12 @shopify/flash-list@2.3.2 liquid-glass-kit@1.0.0 expo-modules-core@^3.0.0 @expo/config-plugins@^54.0.0
```

以上命令面向已有 Expo SDK 54 项目。非 Expo 项目须先接入 Expo Modules，并按对应库说明配置新架构、Gesture Handler 与 Worklets。Android 构建需要 JDK 17、Android SDK 36 和可用的原生工具链。

### Expo 与兼容补丁

在消费项目的 `app.json` 中合并插件配置：

```json
{
  "expo": {
    "newArchEnabled": true,
    "plugins": ["react-native-liquid-glass"]
  }
}
```

插件将包内 `android-core` 链接为 `:liquidglass-core`；Expo Modules 自动链接负责 React Native 原生适配层。

本包**没有自动执行的 postinstall**。在首次安装及依赖重装后，从消费项目根目录执行：

```sh
npx --no-install liquid-glass-patch .
npx expo run:android
```

建议将补丁命令合并进消费项目已有的 `postinstall`，例如 `"postinstall": "liquid-glass-patch ."`。它要求 Git 可用、`liquid-glass-kit` 版本为 `1.0.0`，会检测已应用的补丁并跳过重复执行；遇到版本漂移会报错。更改插件或原生源码后需要重新构建原生应用，仅刷新 Metro 不足以更新原生模块。

## 最小完整页面

```tsx
import React, { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import {
  GlassButton, LiquidGlassProvider, ListRow, PageScaffold,
  PageScrollView, PreferenceGroup, Switch, Text, TopAppBar,
} from 'react-native-liquid-glass';

function Backdrop() {
  return (
    <View style={[StyleSheet.absoluteFill, { backgroundColor: '#CADDEF' }]}>
      <View style={{ width: 240, height: 360, backgroundColor: '#EF9AAE', borderRadius: 100 }} />
      <View style={{ width: 320, height: 260, backgroundColor: '#82B7DE', alignSelf: 'flex-end' }} />
    </View>
  );
}

export default function App() {
  const [enabled, setEnabled] = useState(true);
  return (
    <GestureHandlerRootView style={{ flex: 1 }}>
      <SafeAreaProvider>
        <LiquidGlassProvider mode="system" backdrop={<Backdrop />} themeBackdropRevision="palette-1">
          <PageScaffold topBar={<TopAppBar title="偏好设置" />}>
            <PageScrollView contentContainerStyle={{ paddingHorizontal: 20, gap: 16 }}>
              <Text type="body1">滚动内容会从顶部的玻璃气泡下方经过。</Text>
              <PreferenceGroup title="显示">
                <ListRow title="启用通知" trailing={<Switch value={enabled} onValueChange={setEnabled} />} />
              </PreferenceGroup>
              <GlassButton appearance="tinted" onPress={() => setEnabled(value => !value)}>
                切换通知
              </GlassButton>
            </PageScrollView>
          </PageScaffold>
        </LiquidGlassProvider>
      </SafeAreaProvider>
    </GestureHandlerRootView>
  );
}
```

`GestureHandlerRootView` 与 `SafeAreaProvider` 由应用提供。`LiquidGlassProvider` 组合主题、动效偏好与玻璃材质环境；原生引擎默认使用 `core`，应在 Provider 挂载前固定引擎，不要在切换明暗主题时更换底层 Surface 树。

### 背景采样语义

| 配置 | 用途 |
| --- | --- |
| `backdrop` | 实际绘制且可供采样的背景层，例如照片、渐变或色块 |
| `themeBackdrop` | 可选的独立稳定背景，供需要该来源的控件使用 |
| `themeBackdropRevision` | 仅在背景内容本身改变时更新，例如换图或换调色板 |
| `samplingSource="routeScene"` | 在页面模板创建的捕获范围内动态采样正文；用于浮动顶栏等 |
| `samplingSource="themeBackdrop"` | 采样稳定背景，适合背景上的行内控件 |
| `reducedMotion` | 请求减少动态效果，不改变业务状态 |

不传 `backdrop` 与 `themeBackdrop` 时，Provider 仍提供主题与材质外观，但不会启动原生背景录制，也不能凭空折射页面背后的内容。需要真实光学时提供场景，并使用页面模板建立捕获范围。不要用逐帧变更 revision 驱动滚动，不要让玻璃采样自身，也不要用静态背景替代需要动态取样的正文。

## 组件目录

| 类别 | 公开组件 |
| --- | --- |
| 基础元素 | `Text`、`Icon`、`Divider`、`Surface`、`Pressable`、`PressableScale`、`PressIndication` |
| 常用输入 | `Button`、`Checkbox`、`Switch`、`Slider`、`SegmentedControl`、`Input`、`SearchBar` |
| 玻璃控件 | `GlassButton`、`GlassSwitch`、`GlassSlider`、`GlassFab`、`ReferenceSlider` |
| 导航 | `TopAppBar`、`NavigationBar`、`GlassTabBar`、`ReferenceTabBar`、`GlassReferenceTabBar` |
| 分组与内容 | `Card`、`ListRow`、`PreferenceGroup`、`SurfaceGroup`、`SettingsSection` |
| 弹层与提示 | `Dialog`、`DialogContent`、`DialogAction`、`BottomSheet`、`Menu`、`Snackbar`、`Toast` |
| 更多控件 | `NumberWheel`、`ProgressIndicator`、`GlassMagnifier`、`ProgressiveBlur`、`AdaptiveLuminance`、`GlassPlayground` |
| 页面与列表 | `PageScaffold`、`PageContent`、`PageScrollView`、`PageFlatList`、`PageFlashList`、`PageFeedList`、`PageSettingsList`、`SettingsPage`、`StaticSettingsPage`、`FeedPage` |

`GlassButton` 支持 `transparent / surface / tinted` 外观、`small / medium / large` 尺寸，以及 `capsule / rounded / circle` 形状。常用输入均采用受控值与回调，不隐式持久化业务设置。

`TopAppBar` 提供独立的圆形返回按钮、居中标题气泡及可选操作气泡。`GlassTabBar` 是浮动导航栏，`ReferenceTabBar` 是参考样式的标签组件；`GlassReferenceTabBar` 是接受自带图标 item 的包装接口。具体 props 可通过包内类型声明查看，避免混用不同标签 API。

`AdaptiveLuminance` 接收调用者提供的归一化亮度值，不自动增加一套场景采样引擎。`ProgressiveBlur` 通过多个材质区域呈现逐级模糊。`GlassPlayground` 可直接嵌入 Provider，包含变换手势、参数面板与重置行为。

## 弹窗与短提示

```tsx
import { Button, Dialog, DialogAction, Toast } from 'react-native-liquid-glass';

// visible / onClose 由应用状态控制；取消和确认的业务操作由应用提供。
<Dialog visible={dialogOpen} onClose={closeDialog} title="保存更改" summary="是否保存当前配置？">
  <DialogAction onPress={closeDialog}>取消</DialogAction>
  <Button type="primary" onPress={saveChanges}>保存</Button>
</Dialog>;

<Toast visible={toastVisible} message="已保存" tone="success" onDismiss={hideToast} withDismissAction />;
```

`Dialog` 内的普通 `Button` 会使用对话框动作实现，保留按住拖动与回弹；不需要应用另写手势。`Toast` 提供出入场、玻璃、安全区和可选操作，显示时长及队列由应用控制。示例片段中的状态与回调需由页面定义。

## 页面、主题与动效

优先用 `SettingsPage`（分组列表）、`StaticSettingsPage`（静态设置内容）或 `FeedPage`（信息流）组合页面。自定义布局使用 `PageScaffold` 配合 `PageScrollView / PageFlatList / PageFlashList`，由库处理顶栏留位、滚动上下文和背景捕获。`usePageContentInset` 可用于需要手动接入的内容视图，避免再叠加一份相同顶部 padding。

- `useLiquidGlassTheme()` 读取当前配色、字体、间距、圆角、组件与光学 tokens。
- `LiquidGlassThemeProvider` 只提供主题与动效，不创建材质录制器；完整场景优先使用 `LiquidGlassProvider`。
- 预置主题可通过 `resolveLiquidGlassTheme`、`liquidGlassLightTheme`、`liquidGlassDarkTheme` 取得。
- `buildLiquidGlassTheme` 从 `react-native-liquid-glass/theme` 导出，用于构造主题；不从根入口导出。
- `motion` 子入口公开弹簧预设、缓动与 `MotionProvider`。通用控件已经内置交互，无须手动驱动每一帧。

## 包入口

| 入口 | 内容 |
| --- | --- |
| `react-native-liquid-glass` | Provider、主题、完整 UI 与渲染 API |
| `react-native-liquid-glass/theme` | 主题构造、tokens、类型 |
| `react-native-liquid-glass/motion` | 弹簧、缓动、减少动态效果上下文 |
| `react-native-liquid-glass/renderer` | 原生表面、捕获、运行时与渲染器 API |
| `react-native-liquid-glass/app.plugin.js` | Expo config plugin |

包提供 React Native 源码条件、CommonJS、ESM 和 TypeScript 声明。请使用公开入口，不要深层导入 `src/*` 或依赖仓库在消费项目中的目录位置。

## 运行示例与开发

从仓库根目录执行：

```sh
npm ci
node -e "require('fs').mkdirSync('example/vendor',{recursive:true})"
npm pack --pack-destination example/vendor
cd example
npm install
npx --no-install liquid-glass-patch .
npm run typecheck
npx expo run:android
```

示例通过 tarball 消费公开 API，覆盖组件画廊、系统场景、设置和固定参考舞台。修改组件后重新打包，并在示例中执行 `npm install ./vendor/react-native-liquid-glass-0.2.0.tgz`。完整操作与 Release bundle 更新要求见 [示例说明](example/README.md)。

```sh
# 组件库根目录
npm run typecheck
npm test
npm run build
npm pack

# 不依赖 React Native 的 Android 原生示例
cd example/android-native
./gradlew :liquidglass-core:testDebugUnitTest :app:assembleDebug
```

Windows 使用 `gradlew.bat`。性能采集和交互验收脚本在 `scripts/performance/` 与 `scripts/qa/`；应显式指定目标设备与输出目录。Release 验证要核对实际安装 APK、真实滚动位移与呈现帧，不能用开发包 FPS 或单一回调次数代替。

## 目录与许可

- `src/`：公开 UI、主题、动效与 React Native 适配。
- `android-core/`：Android 光学、几何、背景录制和原生交互。
- `android/`：Expo Modules 原生适配层。
- `example/`：独立 Expo 消费示例与原生示例。
- `tests/`、`scripts/`、`docs/`：回归、验证工具与工程记录。

本项目采用 **GNU General Public License v3.0（GPL-3.0-only）**，完整条款见 [LICENSE](LICENSE)。第三方引用、许可证和固定参考版本见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与 `licenses/`；这些第三方材料保留各自的许可证声明。
