import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

const source = readFileSync(join(import.meta.dirname, '../src/components/ReferenceTabBar.tsx'), 'utf8');

test('reference tab accent copy keeps full row width, counter-translates, and stays inside the lens capture source', () => {
    assert.match(source, /width:\s*Math\.max\(width\s*-\s*indicatorInset\s*\*\s*2,\s*0\)/);
    assert.match(source, /translateX:\s*-indicatorOffsetX\.value/);
    assert.match(source, /overflow:\s*'hidden'/);
    assert.equal((source.match(/\{activeAccentCopy\}/g) ?? []).length, 1);
    assert.match(source, /RouteGlassCaptureSource[\s\S]*?tabPortalVisualContent[\s\S]*?variant="tabSelectionLens"/);
    assert.match(source, /pointerEvents="none"[\s\S]*?activeAccentCopy/);
});

test('reference glass selection lens has one owner for tab travel', () => {
    const lens = source.match(/<GlassSurface\s+variant="tabSelectionLens"[\s\S]*?\/>/)?.[0];
    assert.ok(lens, 'selection lens surface should be present');
    assert.match(lens, /valueEvent=\{knob\.valueEvent\}/);
    assert.match(lens, /portalTranslateX=\{panelOffset\}/);
    assert.doesNotMatch(lens, /portalTranslateX=\{indicatorOffsetX/);
});
