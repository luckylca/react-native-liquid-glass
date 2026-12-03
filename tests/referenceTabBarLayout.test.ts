import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

const source = readFileSync(join(import.meta.dirname, '../src/components/ReferenceTabBar.tsx'), 'utf8');

test('tab lens samples a complete accent scene without capturing the visible base row or itself', () => {
    const captured = source.match(/<RouteGlassCaptureSource[\s\S]*?<\/RouteGlassCaptureSource>/)?.[0];
    assert.ok(captured);
    assert.match(captured, /renderTabRow\(true\)/);
    assert.match(captured, /providerIdOverride=\{parentSceneId\}/);
    assert.doesNotMatch(captured, /renderTabRow\(false\)|variant="tabSelectionLens"/);
    const afterCapture = source.slice(source.indexOf('</RouteGlassCaptureSource>'));
    assert.match(afterCapture, /renderTabRow\(false\)/);
    assert.match(afterCapture, /variant="tabSelectionLens"/);
    assert.doesNotMatch(source, /activeMaskStyle|activeRowStyle/);
});

test('reference glass selection lens has one owner for tab travel', () => {
    const lens = source.match(/<GlassSurface\s+variant="tabSelectionLens"[\s\S]*?\/>/)?.[0];
    assert.ok(lens, 'selection lens surface should be present');
    assert.match(lens, /valueEvent=\{knob\.valueEvent\}/);
    assert.match(lens, /portalTranslateX=\{panelOffset\}/);
    assert.doesNotMatch(lens, /portalTranslateX=\{indicatorOffsetX/);
});
