import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';
import { glassControlMaterial } from '../src/components/glassControlMaterial';

const source = (name: string) => readFileSync(join(import.meta.dirname, `../src/components/${name}.tsx`), 'utf8');

test('additional controls share the reference optical and native press model', () => {
    assert.equal(glassControlMaterial.opticsModel, 'referenceParity');
    assert.equal(glassControlMaterial.referenceInteractionProfile, 'button');
    assert.equal(glassControlMaterial.refractionAmount, -24);
    for (const name of ['Input', 'Checkbox', 'Menu', 'NumberWheel']) {
        assert.match(source(name), /\.\.\.glassControlMaterial/);
        assert.match(source(name), /pointerEventSink=\{(?:pressMotion|motion)\.pointerEventSink\}/);
    }
});

test('wheel records moving digits without recording its own selection lens', () => {
    const wheel = source('NumberWheel');
    const recorded = wheel.match(/<RouteGlassCaptureSource[\s\S]*?<\/RouteGlassCaptureSource>/)?.[0];
    assert.ok(recorded);
    assert.match(recorded, /body\(accentItems\)/);
    assert.doesNotMatch(recorded, /WheelLensConsumer|pointerEventSink/);
    assert.match(wheel, /referenceInteractionProfile: 'tab'/);
    assert.match(wheel, /captureMode=\{recording \? 'livePassThrough' : 'oneShotPassThrough'\}/);
});

test('menu fade does not multiply the popup alpha or unmount a reopened popup', () => {
    const menu = source('Menu');
    assert.match(menu, /<Animated.View pointerEvents="none" style=\{\[StyleSheet\.absoluteFill, dimStyle\]\}/);
    assert.doesNotMatch(menu, /<Animated.View style=\{\[\{ flex: 1 \}, dimStyle\]\}/);
    assert.match(menu, /if \(!visibleRef\.current\) setRendered\(false\)/);
    assert.match(menu, /disabled=\{!interactive\}/);
});
