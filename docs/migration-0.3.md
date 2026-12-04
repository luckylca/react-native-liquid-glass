# Upgrading to 0.3 / 升级至 0.3

Version 0.3 bundles its complete native renderer and registers one Expo module, `LiquidGlass`. Public components keep their existing usage.

1. Upgrade `@luckylca/react-native-liquid-glass`.
2. Remove the old `liquid-glass-patch .` command from your application's scripts.
3. Remove `liquid-glass-kit` if it was installed only for this library.
4. Keep `@luckylca/react-native-liquid-glass` in the Expo plugin list and rebuild the native application.

```sh
npm install @luckylca/react-native-liquid-glass@^0.3.0
npx expo run:android
```

The old renderer-selection switches are retired. The deprecated runtime getters report `core`; setters accept only that value. Android capabilities choose the available material tier automatically.

Native source packages now use `io.github.luckylca.liquidglass`; Expo adapter sources use `expo.modules.liquidglass`. Applications importing the public React Native API need no namespace changes.

0.3 已内置完整原生引擎，并合并为一个 Expo 模块。升级包后，从应用脚本中删除旧补丁命令；若 `liquid-glass-kit` 仅供本库使用，也可删除该依赖。保留本库 Expo 插件并重新构建原生应用。普通组件的导入和使用方式保持不变。
