import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';
import { resolveSliderValue } from '../src/sliderValue';

const component = (name: string) => readFileSync(join(import.meta.dirname, `../src/components/${name}.tsx`), 'utf8');

test('ordinary consumer controls delegate to the reference renderers', () => {
    for (const [name, renderer] of [['Button', 'GlassButton'], ['Switch', 'GlassSwitch'],
        ['Slider', 'GlassSlider'], ['SegmentedControl', 'ReferenceTabBar'], ['NavigationBar', 'ReferenceTabBar']]) {
        assert.match(component(name), new RegExp(`<${renderer}\\b`), name);
        assert.doesNotMatch(component(name), /LocalGlassMaterial|Gesture\.Pan|fallbackShell/);
    }
    assert.match(component('Button'), /<DialogAction/);
    assert.match(component('GlassSwitch'), /pointerEvents=\{interactive \? 'auto' : 'none'\}/);
    assert.match(component('GlassSwitch'), /enabled\(!disabled && interactive\)/);
});

test('content cards opt into real backdrop optics in the native scroll tree', () => {
    const card = component('Card');
    assert.match(card, /sampling=\{embeddedInGlassOverlay \? 'local' : 'backdrop'\}/);
    assert.match(card, /samplingSource="themeBackdrop"/);
    assert.match(card, /inlineBackdrop=\{!embeddedInGlassOverlay\}/);
    assert.match(card, /if \(hasPressAction\) return <PressOnlyCard/);
});

test('slider mapping retains range, step, magnetic stops and degenerate bounds', () => {
    assert.equal(resolveSliderValue(-10, 10, 50), 10);
    assert.equal(resolveSliderValue(100, 10, 50), 50);
    assert.equal(resolveSliderValue(21, 10, 50, 7), 24);
    assert.equal(resolveSliderValue(49, 10, 50, 7), 50);
    assert.equal(resolveSliderValue(.505, 0, 1, 0, [.25, .5, .75]), .5);
    assert.equal(resolveSliderValue(.55, 0, 1, 0, [.25, .5, .75]), .55);
    assert.equal(resolveSliderValue(.505, 0, 1, .1, [.505]), .5, 'step takes precedence');
    assert.equal(resolveSliderValue(9, 5, 5), 5);
    assert.equal(resolveSliderValue(.505, 0, 1, 0, [Number.NaN, 4, .5]), .5);
});
