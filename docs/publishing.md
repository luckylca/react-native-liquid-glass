# Publishing to npm / 发布到 npm

## Current package status

The npm package name is `@luckylca/react-native-liquid-glass`; the GitHub repository remains `luckylca/react-native-liquid-glass`. This scoped name returned 404 from the official registry on 2026-12-04. Publish it from the npm account that owns the `@luckylca` scope.

The source version is `0.2.0`, the license is `MIT`, and `publishConfig` targets `https://registry.npmjs.org/` with public access. Registry publication has not been performed as part of this preparation.

## 1. Validate and create the archive

Run these commands in this component repository, using its own dependencies:

```sh
npm ci
npm run check:release
npm pack
```

`check:release` runs TypeScript, unit tests and an archive preview. `prepack` builds CommonJS, ESM and declarations; `npm pack` then produces `luckylca-react-native-liquid-glass-0.2.0.tgz` using the final package name and version.

Inspect the archive before publishing: it should contain source, generated entry points, declarations, LICENSE and documentation. It must exclude node_modules, native build output, APKs and local captures. For this package, the `files` allowlist defines the published contents.

The examples consume an archive through their public package imports. Install the newly packed archive in `example/` and run its typecheck; for native changes, build the target application too.

## 2. Preview publication

```sh
npm run publish:dry-run
```

This executes the publish lifecycle, including `prepublishOnly` checks and the `prepack` build, then previews the upload without publishing a version. It does not verify registry ownership or reserve the name.

## 3. Sign in and publish the checked archive

From your terminal:

```sh
npm login --registry=https://registry.npmjs.org/
npm whoami --registry=https://registry.npmjs.org/
```

Use your own npm account and complete its browser / two-factor prompts. Do not put a password, OTP or token into the repository.

After confirming the final npm name, choose a version that has not been published under that name, rebuild the archive and publish it:

```sh
npm publish ./luckylca-react-native-liquid-glass-0.2.0.tgz --access public --registry=https://registry.npmjs.org/
npm view @luckylca/react-native-liquid-glass@0.2.0 version license dist.integrity --registry=https://registry.npmjs.org/
```

Replace the archive and package names if the npm name changes. A registry name and version identify one immutable release; subsequent releases need a new version. Commit version and lockfile changes, and publish only an archive built from the intended release commit.

## 中文操作说明

npm 包名为 `@luckylca/react-native-liquid-glass`，GitHub 仓库名称保持不变。该包名在 2026-12-04 的查询中返回 404，需要使用拥有 `@luckylca` scope 的 npm 账号发布。

当前版本为 `0.2.0`，采用 MIT。已移除阻止发布的 `private` 配置，并指定官方 npm registry 和 public 访问方式。

1. 在组件仓库运行 `npm ci`、`npm run check:release`、`npm pack`，生成 `.tgz` 安装包。
2. 将安装包安装到示例项目，运行示例类型检查；原生改动还需构建验证。
3. 运行 `npm run publish:dry-run` 预演发布。预演不会上传版本，也不代表已获得包名权限。
4. 在自己的终端运行 `npm login --registry=https://registry.npmjs.org/`，完成账号登录和双重验证。
5. 确认最终包名与版本后，对已检查的 `.tgz` 执行上面的 `npm publish` 命令，再用 `npm view` 核对线上版本。

若更改包名，需要同步 package.json、锁文件、公开导入、示例依赖和插件名称。后续版本通过 `npm version patch/minor/major` 等方式递增，再重新检查和打包。

## Liquid Glass package contents

The archive also includes `android/`, `android-core/`, the Expo config plugin, `expo-module.config.json`, compatibility patches and the `liquid-glass-patch` CLI. Consumers must apply the patches from their own project root and rebuild the native application. Performance and QA tooling stays in the repository and is not shipped in the npm archive.

## Dependency validation / 依赖验证

The peer ranges accept React Native 0.81–0.85, Reanimated 4.1–4.3, Worklets 0.5–0.8 and Skia 2.x. These ranges must still be combined according to the animation packages' compatibility requirements; see the README table. The legacy patch target remains `liquid-glass-kit@1.0.0`.

Release preparation checked two combinations:

| Combination | Validation |
| --- | --- |
| Expo 54 / RN 0.81.5 / Reanimated 4.1.x / Worklets 0.5.1 / Skia 2.2.12 | Library checks, packed example typecheck, Android Release build, device interaction and performance capture |
| RN 0.85.0 / React 19.2.3 / Reanimated 4.3.0 / Worklets 0.8.0 / Skia 2.14.0 | Dependency resolution and full library source typecheck against these peer types |

`StyleSheet.absoluteFill` replaces the removed `absoluteFillObject` API; spread styles use `StyleSheet.flatten` to work with both older registered-style types and newer object types. The two names refer to the same runtime object on the 0.81 baseline.

本次分别验证了旧版真机基线和新版依赖的源码兼容性。新版本组合完成了依赖解析与完整源码类型检查，尚未作为原生真机验收矩阵。应用和示例的开发依赖保持原有基线，升级 peer 范围不会自动升级现有应用。新宿主应按 Expo SDK 和动画库的对应关系选择组合。
