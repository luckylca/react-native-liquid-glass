import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import test from 'node:test';
import { pointerXInView } from '../src/pointerGeometry';

const sourceRoot = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'src', 'components');

test('pointerXInView maps a window point into its view', () => {
    assert.equal(pointerXInView(250, 200, 100), 50);
});

test('pointerXInView clamps points outside the view', () => {
    assert.equal(pointerXInView(150, 200, 100), 0);
    assert.equal(pointerXInView(350, 200, 100), 100);
});

test('pointerXInView returns zero for invalid geometry', () => {
    assert.equal(pointerXInView(Number.NaN, 0, 100), 0);
    assert.equal(pointerXInView(10, 0, 0), 0);
});

test('glass switches and reference tab bars use absolute pointer coordinates', () => {
    for (const name of ['GlassSwitch.tsx', 'GlassTabBar.tsx', 'ReferenceTabBar.tsx']) {
        const source = readFileSync(path.join(sourceRoot, name), 'utf8');
        assert.match(source, /event\.absoluteX/, `${name} must use the window-space pointer x`);
        assert.doesNotMatch(source, /event\.x\b/, `${name} must not use the ambiguous local x`);
    }
});
