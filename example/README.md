# Liquid Glass Expo 示例

独立 Expo SDK 54 消费项目，通过 npm tarball 安装 `@luckylca/react-native-liquid-glass`，只使用公开包入口。

## 安装 Showcase

在 [GitHub Releases](https://github.com/luckylca/react-native-liquid-glass/releases/latest) 下载 Showcase APK，即可体验演示视频中的组件、交互与光学效果，无需 Metro 或开发环境。APK 面向 arm64 Android 设备，最低 Android 7.0；完整实时玻璃光学效果需要 Android 13 及以上。

## 首次运行

先在组件仓库根目录生成示例依赖的 archive，再进入示例安装。以下步骤适用于 PowerShell 和 POSIX shell：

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

需要配置 JDK 17 和 Android SDK。示例固定 React 19.1 / React Native 0.81.5、Reanimated 4.1 与 Worklets 0.5；不要单独升级到不兼容的动画版本。

## 更新组件

修改库源码后，在组件根目录重新打包：

```sh
npm pack --pack-destination example/vendor
cd example
npm install ./vendor/luckylca-react-native-liquid-glass-0.2.0.tgz
npx --no-install liquid-glass-patch .
npm run typecheck
```

tarball 安装能按真实消费者的方式验证包内容，避免目录 symlink 引入多份 React 或 native peer。生成的 tarball 与 node_modules 不提交。

## 展示内容与原生配置

画廊覆盖按钮、开关、滑块、底部标签、对话框、更多控件、玻璃游乐场、放大镜、逐级模糊与亮度适配；另有系统场景、设置、固定光学参考与性能入口。`GlassPlayground` 等均由安装的组件包导入，不在示例复制引擎。

`app.json` 的 `plugins` 使用 `"@luckylca/react-native-liquid-glass"`。包提供 Android Expo module 与 `android-core`，Expo Go 无法加载这些自定义原生模块。兼容补丁须从示例根目录执行，原生改动后重新构建。

Android 是完整实时背景光学的主要平台；iOS / Web 不具备 Android Core 等价效果，见组件根 README 的平台说明。

## Release 更新

替换 tarball 后，显式重建 Release JS bundle，防止 Gradle 对 node_modules 的输入追踪复用旧 bundle：

```powershell
cd android
.\gradlew.bat :app:createBundleReleaseJsAndAssets --rerun-tasks '-PreactNativeArchitectures=arm64-v8a'
.\gradlew.bat assembleRelease '-PreactNativeArchitectures=arm64-v8a'
```

POSIX 使用 `./gradlew`。组件仓库的 `scripts/performance/run-expo-perf.py` 可核对 APK bundle 与 source map；采样时显式指定设备，不把 Debug 或静止帧统计当作滚动性能。

## Metro 排查

修改安装包后重启 Metro，必要时使用 `npx expo start --clear`。若使用 Watchman 且监视根已失效，应先修复当前 checkout 的监视目录，再判断是否加载了新代码。
