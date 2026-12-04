import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

const root = join(import.meta.dirname, '..');
const read = (file: string) => readFileSync(join(root, file), 'utf8');

test('the public archive owns its renderer without external patch prerequisites', () => {
    const manifest = JSON.parse(read('package.json'));
    for (const dependencies of [manifest.dependencies, manifest.peerDependencies, manifest.devDependencies]) {
        assert.equal(dependencies?.['liquid-glass-kit'], undefined);
    }
    assert.equal(manifest.bin?.['liquid-glass-patch'], undefined);
    assert.ok(!manifest.files.includes('patches'));
    for (const file of ['README.md', 'README.zh-CN.md']) {
        assert.doesNotMatch(read(file), /liquid-glass-patch|liquid-glass-kit/);
    }
});

test('all Android view bridges resolve the single registered native module', () => {
    const config = JSON.parse(read('expo-module.config.json'));
    assert.deepEqual(config.android.modules, ['expo.modules.liquidglass.LiquidGlassModule']);
    const module = read('android/src/main/java/expo/modules/liquidglass/LiquidGlassModule.kt');
    assert.match(module, /Name\("LiquidGlass"\)/);
    assert.match(module, /localMaterialDefinition\(appContext\)/);
    assert.match(module, /View\(GlassCaptureView::class\)/);
    assert.match(module, /View\(GlassSurfaceView::class\)/);
    for (const prop of ['captureOnly', 'renderingEnabled', 'pointerEvent', 'syncContentTransform']) {
        assert.ok(module.includes(`Prop("${prop}")`), prop);
    }
    for (const file of ['src/nativeGlassViews.ts', 'src/LocalGlassMaterial.tsx', 'src/glassController.ts']) {
        assert.match(read(file), /'LiquidGlass'/);
        assert.doesNotMatch(read(file), /LegacyGlass|NewHuLiquidGlass|ExpoLocalGlass/);
    }
});

test('native sources are valid UTF-8 and use the owned package namespace', () => {
    const decoder = new TextDecoder('utf-8', { fatal: true });
    const visit = (directory: string) => {
        for (const entry of readdirSync(directory, { withFileTypes: true })) {
            const file = join(directory, entry.name);
            if (entry.isDirectory()) visit(file);
            else if (entry.name.endsWith('.kt')) {
                const source = decoder.decode(readFileSync(file));
                assert.doesNotMatch(source, /com\.newhu|expo\.modules\.newhuliquidglass|\uFFFD/);
            }
        }
    };
    visit(join(root, 'android-core/src'));
    visit(join(root, 'android/src'));
});
