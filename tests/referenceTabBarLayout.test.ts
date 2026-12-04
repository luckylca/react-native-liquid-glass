import { surfaceSource } from './readSurfaceSource';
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

test('an in-flow tab source cannot capture the enclosing route that contains it', () => {
    // A -> tab-private-source -> A produces a cyclic RenderNode display list,
    // which overflows Android's RenderThread stack once the section is drawn.
    // Overlays may explicitly sample a sibling route; ordinary inline callers
    // must be safe without knowing provider identities.
    assert.match(source, /const insideCapture = useGlassInsideCaptureScope\(\)/);
    assert.match(source, /useGlassSamplingProviderId\(insideCapture \? 'themeBackdrop' : 'routeScene'\)/);
    assert.match(source, /const parentSceneId = samplingProviderIdOverride \?\? inheritedSceneId/);
});

test('inline selector records its icon row without recursively recording itself', () => {
    const floating = readFileSync(join(import.meta.dirname, '../src/tabs/InlineTabBar.tsx'), 'utf8');
    const captured = floating.match(/<RouteGlassCaptureSource[\s\S]*?<\/RouteGlassCaptureSource>/)?.[0];
    assert.ok(captured);
    assert.match(captured, /renderTabItems\(true\)/);
    assert.match(captured, /providerIdOverride=\{samplingProviderId\}/);
    assert.doesNotMatch(captured, /NativeGlassSurface|variant="tabSelectionLens"/);
    const lens = floating.match(/<NativeGlassSurface[\s\S]*?\/>/)?.[0];
    assert.ok(lens);
    assert.match(lens, /providerId=\{tabSceneProviderId\}/);
});

test('public floating navigation uses the same reference renderer as the catalog', () => {
    const floating = readFileSync(join(import.meta.dirname, '../src/GlassTabBar.tsx'), 'utf8');
    const wrapper = floating.slice(floating.indexOf('function FloatingGlassTabBar'), floating.indexOf('function InlineGlassTabBar'));
    assert.match(wrapper, /<ReferenceTabBar/);
    assert.match(wrapper, /onReselect=\{onSelect\}/);
    assert.match(wrapper, /onSelectFromDrag=\{onSelectFromDrag\}/);
    assert.match(wrapper, /samplingProviderIdOverride=\{samplingProviderId\}/);
    assert.match(source, /fromDrag && onSelectFromDrag \? onSelectFromDrag : onSelect/);
    assert.match(source, /if \(success\) runOnJS\(commit\)\(next, true\)/);
    assert.match(source, /providerIdOverride=\{providerId\}\s+inlineBackdrop/);
});

test('inactive pager scopes cannot replace the active route scene', () => {
    const surface = surfaceSource;
    assert.match(surface, /value=\{active && parentActive\}/);
    assert.match(surface, /\$\{scopedProviderId\}:inactive:\$\{inactiveId\}/);
    assert.match(surface, /const resolvedCaptureMode =\s*!scopeActive\s*\?\s*'frozen'/);
    assert.match(surface, /if\s*\(\s*measureOnly\s*\|\|\s*!scopeActive\s*\|\|\s*!runtime\?\.tokens\.enabled/);
});
