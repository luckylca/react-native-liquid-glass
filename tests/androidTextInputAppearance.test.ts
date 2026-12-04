import { surfaceSource as allSurfaceSource } from './readSurfaceSource';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

const inputSource = readFileSync(join(import.meta.dirname, '../src/components/Input.tsx'), 'utf8');
const searchSource = readFileSync(join(import.meta.dirname, '../src/components/SearchBar.tsx'), 'utf8');
const surfaceSource = allSurfaceSource;

test('glass text fields keep Android-native decorations opt-in and honor explicit underline overrides', () => {
    assert.match(inputSource, /underlineColorAndroid=\{restInputProps\.underlineColorAndroid \?\? 'transparent'\}/);
    assert.match(searchSource, /underlineColorAndroid=\{inputProps\?\.underlineColorAndroid \?\? 'transparent'\}/);
    assert.match(inputSource, /backgroundColor: 'transparent',[\s\S]*?paddingLeft:/);
    assert.match(searchSource, /backgroundColor: 'transparent',[\s\S]*?color: usesGlassMaterial/);

    // The spread must precede the default, so the component default wins only
    // when callers did not provide an underline color themselves.
    assert.ok(inputSource.indexOf('{...restInputProps}') < inputSource.indexOf('underlineColorAndroid='));
    assert.ok(searchSource.indexOf('{...inputProps}') < searchSource.indexOf('underlineColorAndroid='));
});

test('backdrop SearchBar keeps its editable TextInput in the measured in-flow surface', () => {
    assert.match(searchSource, /contentPlacement=\{usesGlassMaterial && glassRenderMode !== 'local' \? 'aboveGlass' : 'inFlow'\}/);
    assert.match(searchSource, /inlineBackdrop=\{usesGlassMaterial\}/);
    // Above-glass content is intrinsically measured before portal placement.
    // A flex-only row with a percentage-height input otherwise measures to zero.
    assert.match(searchSource, /minHeight: c\.minHeight, flexDirection: 'row', alignItems: 'center'/);
    // Hidden measurement must not mount another auto-focusing input: its blur
    // would close a controlled expanded search page immediately after opening.
    assert.match(searchSource, /measurementContent=\{<View style=\{\{ height: c\.minHeight \}\} \/>\}/);
    assert.match(surfaceSource, /\{measurementContent \?\? children\}/);
});
