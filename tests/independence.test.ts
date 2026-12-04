import assert from 'node:assert/strict';
import test from 'node:test';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';

const packageRoot = join(import.meta.dirname, '..');
const sourceRoot = join(packageRoot, 'src');

function sourceFiles(directory: string): string[] {
    return readdirSync(directory).flatMap((entry) => {
        const full = join(directory, entry);
        if (statSync(full).isDirectory()) return sourceFiles(full);
        return /\.(ts|tsx)$/.test(entry) ? [full] : [];
    });
}

const files = sourceFiles(sourceRoot);

test('the package source has no other UI library imports', () => {
    const banned = [/react-native-hyper-ui/, /@newhu\/react-native-hyper-ui/];
    const offenders: string[] = [];
    for (const file of files) {
        const contents = readFileSync(file, 'utf8');
        for (const pattern of banned) {
            if (pattern.test(contents)) offenders.push(`${relative(packageRoot, file)} matches ${pattern}`);
        }
    }
    assert.deepEqual(offenders, []);
});

test('the package source contains no HyperOS or ColorOS theme implementation', () => {
    const offenders: string[] = [];
    for (const file of files) {
        const contents = readFileSync(file, 'utf8');
        if (/hyperos(Presentation|WallpaperTokens|LightTheme|DarkTheme)/i.test(contents)) {
            offenders.push(`${relative(packageRoot, file)} carries HyperOS theme tokens`);
        }
        if (/coloros/i.test(contents)) {
            offenders.push(`${relative(packageRoot, file)} carries a ColorOS reference`);
        }
    }
    assert.deepEqual(offenders, []);
});

test('the package source has no consumer application imports', () => {
    const banned = [/@\/src\//, /from ['"]\.\.\/\.\.\/\.\.\//];
    const offenders: string[] = [];
    for (const file of files) {
        const contents = readFileSync(file, 'utf8');
        for (const pattern of banned) {
            if (pattern.test(contents)) offenders.push(`${relative(packageRoot, file)} matches ${pattern}`);
        }
    }
    assert.deepEqual(offenders, []);
});

test('package metadata is self-contained and every export points at a real file', () => {
    const manifest = JSON.parse(readFileSync(join(packageRoot, 'package.json'), 'utf8'));
    const all = {
        ...manifest.dependencies,
        ...manifest.peerDependencies,
        ...manifest.devDependencies,
    };
    assert.equal('react-native-hyper-ui' in all, false);
    assert.equal(manifest.name, '@luckylca/react-native-liquid-glass');

    for (const [key, target] of Object.entries(manifest.exports ?? {})) {
        assert.equal(/hyperos|coloros/i.test(key), false, `export ${key}`);
        const paths = typeof target === 'string' ? [target] : Object.values(target as Record<string, string>);
        for (const path of paths) {
            if (path === './package.json') continue;
            // The `react-native` condition points at TypeScript source, which is
            // checked in; the build outputs are verified by `npm run build`.
            const exists = statSync(join(packageRoot, path), { throwIfNoEntry: false }) != null;
            if (!exists && !path.startsWith('./lib/')) {
                assert.fail(`export ${key} -> ${path} does not exist`);
            }
        }
    }
});
