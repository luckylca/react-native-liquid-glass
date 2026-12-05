# Publishing to npm / 发布到 npm

## Current package status

The npm package name is `@luckylca/react-native-liquid-glass`; the GitHub repository is `luckylca/react-native-liquid-glass`. Publish it from the npm account that owns the `@luckylca` scope.

The source version is `0.3.0`, the license is `MIT`, and `publishConfig` targets `https://registry.npmjs.org/` with public access. Check the registry for existing versions before each release.

## GitHub Actions trusted publishing / GitHub 可信发布

The `Publish to npm` workflow uses GitHub's OIDC identity to publish without a stored npm token or a local CLI login. Configure the package's **Settings → Trusted Publisher → GitHub Actions** connection on npm once:

| Field | Value |
| --- | --- |
| Organization or user | `luckylca` |
| Repository | `react-native-liquid-glass` |
| Workflow filename | `publish.yml` |
| Environment | Leave empty |
| Allowed actions | `npm stage publish`; optionally allow `npm publish` for direct releases |

The account owner must save this connection and complete any verification npm requests. The workflow does not change account authentication settings.

Then open **Actions → Publish to npm → Run workflow**, select the intended release ref, enter the version from its `package.json` and keep **dry_run** enabled for a validation run. After that succeeds, run the same ref/version with **dry_run** disabled. The default **publication_mode: staged** uploads the checked archive for the owner to approve under npm **Settings → Staged Packages**, including npm's two-factor verification. The version becomes public only after approval. Choose **direct** only when the connection explicitly allows `npm publish`.

The workflow checks package identity and version, runs TypeScript and JS tests, builds an archive and submits that exact archive. It retains the archive and its integrity in the run results. It does not run on ordinary pushes or automatically publish future commits. A staged version reserves its version number, so inspect the existing stage before retrying an upload.

首次由账号所有者在 npm 包设置中添加上表的 GitHub Actions 可信发布连接，并完成 npm 要求的验证。之后由 GitHub 工作流使用 OIDC 身份上传，无需本机 CLI 登录或保存 npm token。先在 **Actions → Publish to npm** 中选择发布版本对应的 ref，填写版本号并保留 **dry_run** 完成预演；预演通过后，对同一个 ref 和版本关闭 **dry_run**。默认的 **staged** 模式先上传已检查的安装包，再由账号所有者在 npm **Settings → Staged Packages** 中完成两步验证并批准，批准后版本才会公开。只有连接已允许 `npm publish` 时，才选择 **direct** 直接发布。暂存也会占用版本号，重试前应先核对已有暂存记录。普通推送不会触发发布。

See [npm's trusted publishing guide](https://docs.npmjs.com/trusted-publishers) for provider requirements and connection permissions.

## 1. Validate and create the archive

Run these commands in this component repository, using its own dependencies:

```sh
npm ci
npm run check:release
npm pack
```

`check:release` runs TypeScript, unit tests and an archive preview. `prepack` builds CommonJS, ESM and declarations; `npm pack` then produces `luckylca-react-native-liquid-glass-0.3.0.tgz` using the final package name and version.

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
npm publish ./luckylca-react-native-liquid-glass-0.3.0.tgz --access public --registry=https://registry.npmjs.org/
npm view @luckylca/react-native-liquid-glass@0.3.0 version license dist.integrity --registry=https://registry.npmjs.org/
```

Replace the archive and package names if the npm name changes. A registry name and version identify one immutable release; subsequent releases need a new version. Commit version and lockfile changes, and publish only an archive built from the intended release commit.

## 中文操作说明

npm 包名为 `@luckylca/react-native-liquid-glass`，GitHub 仓库为 `luckylca/react-native-liquid-glass`。使用拥有 `@luckylca` scope 的 npm 账号发布，每次发布前先查询 registry 中的现有版本。

当前版本为 `0.3.0`，采用 MIT。已移除阻止发布的 `private` 配置，并指定官方 npm registry 和 public 访问方式。

1. 在组件仓库运行 `npm ci`、`npm run check:release`、`npm pack`，生成 `.tgz` 安装包。
2. 将安装包安装到示例项目，运行示例类型检查；原生改动还需构建验证。
3. 运行 `npm run publish:dry-run` 预演发布。预演不会上传版本，也不代表已获得包名权限。
4. 在自己的终端运行 `npm login --registry=https://registry.npmjs.org/`，完成账号登录和双重验证。
5. 确认最终包名与版本后，对已检查的 `.tgz` 执行上面的 `npm publish` 命令，再用 `npm view` 核对线上版本。

若更改包名，需要同步 package.json、锁文件、公开导入、示例依赖和插件名称。后续版本通过 `npm version patch/minor/major` 等方式递增，再重新检查和打包。

## Liquid Glass package contents

The archive includes the Android adapter, native engine, Expo config plugin and module registration. Install the package and its native peers, add the Expo plugin and rebuild the application. Performance and QA tools stay in the repository.

## Dependency validation / 依赖验证

The peer ranges accept React Native 0.81–0.85, Reanimated 4.1–4.3, Worklets 0.5–0.8 and Skia 2.x. These ranges must still be combined according to the animation packages' compatibility requirements; see the README table.

Release preparation checked two combinations:

| Combination | Validation |
| --- | --- |
| Expo 54 / RN 0.81.5 / Reanimated 4.1.x / Worklets 0.5.1 / Skia 2.2.12 | Library checks, packed example typecheck, Android Release build, device interaction and performance capture |
| RN 0.85.0 / React 19.2.3 / Reanimated 4.3.0 / Worklets 0.8.0 / Skia 2.14.0 | Dependency resolution and full library source typecheck against these peer types |

`StyleSheet.absoluteFill` replaces the removed `absoluteFillObject` API; spread styles use `StyleSheet.flatten` to work with both older registered-style types and newer object types. The two names refer to the same runtime object on the 0.81 baseline.

本次分别验证了旧版真机基线和新版依赖的源码兼容性。新版本组合完成了依赖解析与完整源码类型检查，尚未作为原生真机验收矩阵。应用和示例的开发依赖保持原有基线，升级 peer 范围不会自动升级现有应用。新宿主应按 Expo SDK 和动画库的对应关系选择组合。
