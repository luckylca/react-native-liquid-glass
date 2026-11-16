# Liquid Glass demo

A standalone Expo app that exercises the glass controls and the native rendering
engine. It consumes the package from a packed tarball, so the Android native
module sources ship as they would to an outside project.

A standalone Expo app that consumes `@newhu/react-native-liquid-glass` the way an outside
project does: from a packed tarball, never from this source tree.

## Run

```bash
cd example
npm install
npx expo run:android      # builds the native module; iOS uses the system glass
```

`vendor/@newhu/react-native-liquid-glass-0.2.0.tgz` is produced by `npm pack` in the package
root. Regenerate it after changing the package:

```bash
cd ..
mkdir -p example/vendor
npm pack --pack-destination example/vendor
cd example && npm install --force
```

## Why a tarball instead of `file:..`

A directory dependency installs as a symlink. Metro then resolves `react` and the
other peers from the package's own `node_modules`, which is a different copy from
the one the demo runs against, and bundling fails on an unresolved module. A
tarball installs as a real directory, so there is exactly one copy of each peer.

## Watchman

If Metro reports a peer as missing while the file plainly exists, the watchman
root probably points at a parent directory:

```bash
watchman watch-del "$PWD/.."
watchman watch-project "$PWD"
```

## Native module

The package carries `android/` and `android-core/` sources plus an Expo config
plugin. `app.json` references the plugin by package name:

```json
"plugins": ["@newhu/react-native-liquid-glass"]
```

A relative path would point outside this project, since the package is installed
from a tarball.
