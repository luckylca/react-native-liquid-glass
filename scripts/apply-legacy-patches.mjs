#!/usr/bin/env node
/**
 * Apply the NewHu patches to the upstream `liquid-glass-kit` package.
 *
 * The patches are ordered: the first carries the NewHu base integration on top
 * of the published package, the next two build on it, so they only apply in
 * this order and only once.
 *
 * `patch-package` used to run here. It re-applies unconditionally, so a second
 * `npm install` on a tree that already carried the patches aborted with
 * "patch does not apply" — as did anything that ran after Gradle created
 * `android/build/`, because the old snapshot also recorded ~2000 compiled
 * files. This runner probes first: a patch whose forward check passes is the
 * next one to apply; when nothing applies forward, a marker symbol from the
 * final layer means the stack is already in place and we skip; anything else
 * stops the install with the git error that explains it.
 */
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(process.argv[2] ?? process.cwd());
const PATCH_DIR = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'patches');
const PACKAGE = path.join(ROOT, 'node_modules', 'liquid-glass-kit');
const EXPECTED_VERSION = '1.0.0';

const PATCHES = [
    'liquid-glass-kit+1.0.0.patch',
    'liquid-glass-kit-native-infra.diff',
    'liquid-glass-kit-invalidation-coalescing.diff',
];

function git(args) {
    return spawnSync('git', ['apply', ...args], { cwd: ROOT, encoding: 'utf8' });
}

function fail(message, detail) {
    console.error(`\n[apply-native-patches] ${message}`);
    if (detail) console.error(detail.trim());
    console.error('[apply-native-patches] Resolve the drift, or reinstall with a clean node_modules, then retry.');
    process.exit(1);
}

if (!fs.existsSync(PACKAGE)) {
    fail(`missing ${path.relative(ROOT, PACKAGE)}; install dependencies first.`);
}

const installedVersion = JSON.parse(
    fs.readFileSync(path.join(PACKAGE, 'package.json'), 'utf8'),
).version;
if (installedVersion !== EXPECTED_VERSION) {
    fail(
        `liquid-glass-kit ${installedVersion} is installed but the patches target ${EXPECTED_VERSION}.`,
        'Regenerate project/react-native-liquid-glass/patches against the new upstream.',
    );
}

const files = PATCHES.map((name) => {
    const file = path.join(PATCH_DIR, name);
    if (!fs.existsSync(file)) fail(`missing patch ${path.relative(ROOT, file)}`);
    return { name, file };
});

// Next patch to apply = first one whose forward check passes against the
// current tree. Checks are content-based, so this also resumes after a partial
// application instead of failing on the whole stack.
const nextIndex = files.findIndex((entry) => git(['--check', entry.file]).status === 0);

if (nextIndex === -1) {
    // Nothing applies forward. A reverse check cannot decide this on its own:
    // an already applied stack only reverse-applies last-layer-first, so probe
    // a symbol the final layer introduces instead.
    const patchedMarker = path.join(
        PACKAGE,
        'android/src/main/java/expo/modules/liquidglass/LiquidGlassPerfTelemetry.kt',
    );
    const marker = fs.existsSync(patchedMarker)
        ? fs.readFileSync(patchedMarker, 'utf8')
        : '';
    if (marker.includes('descendantInvalidationCoalesced')) {
        console.log('[apply-native-patches] liquid-glass-kit already patched, nothing to do');
        process.exit(0);
    }
    fail(
        `cannot apply ${files[0].name} and the package is not in its patched state:`,
        git(['--check', files[0].file]).stderr,
    );
}

for (const entry of files.slice(nextIndex)) {
    const applied = git([entry.file]);
    if (applied.status !== 0) fail(`${entry.name} failed to apply`, applied.stderr);
    console.log(`[apply-native-patches] applied ${entry.name}`);
}
