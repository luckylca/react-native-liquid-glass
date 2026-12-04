import { surfaceSource } from './readSurfaceSource';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import test from 'node:test';
import { referenceSliderKnobOffset } from '../src/fallbackKnobGeometry';

const sourceRoot = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'src');

test('local slider knob keeps the reference quarter-width overhang', () => {
    assert.equal(referenceSliderKnobOffset(0, 320), -10);
    assert.equal(referenceSliderKnobOffset(0.5, 320), 140);
    assert.equal(referenceSliderKnobOffset(1, 320), 290);
});

test('slider fallback geometry clamps input and handles missing layout', () => {
    assert.equal(referenceSliderKnobOffset(-1, 320), -10);
    assert.equal(referenceSliderKnobOffset(2, 320), 290);
    assert.equal(referenceSliderKnobOffset(0.5, 0), 0);
    assert.equal(referenceSliderKnobOffset(Number.NaN, 320), 0);
});

test('local knob follows drag samples directly and springs only for animated targets', () => {
    const source = readFileSync(path.join(sourceRoot, 'useGlassKnobMotion.ts'), 'utf8');
    assert.match(
        source,
        /fallbackProgress\.value = animate\s*\?\s*withSpring\(current\.current,[\s\S]*?\)\s*:\s*current\.current/u,
        'pointer-owned drag samples should be direct; release and value targets should spring',
    );
});

test('value-driven controls wire the local renderer animation without replacing the native value stream', () => {
    const controls = ['GlassSwitch.tsx', 'GlassSlider.tsx', 'GlassTabBar.tsx', 'ReferenceTabBar.tsx'];
    for (const control of controls) {
        const source = readFileSync(path.join(sourceRoot, 'components', control), 'utf8');
        assert.match(source, /fallbackAnimatedStyle=\{/u, `${control} must move in local-renderer mode`);
        assert.match(source, /valueEvent=\{knob\.valueEvent\}/u, `${control} must retain the native motion driver`);
    }
});

test('GlassSurface applies fallback transforms on the local path only', () => {
    const source = surfaceSource;
    const localBranch = source.match(/if \(resolvedRenderMode === 'local' \|\| !host \|\| !scopeActive\) \{[\s\S]*?\n    \}/u)?.[0];
    assert.ok(localBranch, 'local GlassSurface branch should be present');
    assert.match(localBranch, /fallbackAnimatedStyle=\{fallbackAnimatedStyle\}/u);
    const nativeBranch = source.match(/const nativeSurface = \([\s\S]*?\n    \);/u)?.[0];
    assert.ok(nativeBranch, 'native surface branch should be present');
    assert.doesNotMatch(nativeBranch, /fallbackAnimatedStyle/u);
});
