import test from 'node:test';
import assert from 'node:assert/strict';
import { resolveAdaptiveLuminanceForeground } from '../src/adaptiveLuminance';
import { averageRgbaRelativeLuminance, coverImageSampleRect } from '../example/adaptiveLuminanceSampling';

test('adaptive luminance picks the higher contrast foreground', () => {
    assert.equal(resolveAdaptiveLuminanceForeground(0), '#FFFFFF');
    assert.equal(resolveAdaptiveLuminanceForeground(1), '#000000');
    assert.equal(resolveAdaptiveLuminanceForeground(0.1, 'ink', 'snow'), 'snow');
    assert.equal(resolveAdaptiveLuminanceForeground(0.7, 'ink', 'snow'), 'ink');
    assert.equal(resolveAdaptiveLuminanceForeground(0.42, 'ink', 'snow', 0.5), 'snow');
    assert.equal(resolveAdaptiveLuminanceForeground(0.75, 'ink', 'snow', 0.5), 'ink');
});

test('adaptive luminance clamps invalid and out-of-range samples', () => {
    assert.equal(resolveAdaptiveLuminanceForeground(-1), '#FFFFFF');
    assert.equal(resolveAdaptiveLuminanceForeground(2), '#000000');
    assert.equal(resolveAdaptiveLuminanceForeground(Number.NaN), '#FFFFFF');
});

test('adaptive sample follows a cover-fitted image and stays in bounds', () => {
    assert.deepEqual(
        coverImageSampleRect(200, 100, 100, 100, 0, 50, 5),
        { x: 48, y: 48, width: 5, height: 5 },
    );
    assert.deepEqual(
        coverImageSampleRect(200, 100, 100, 100, 100, 50, 5),
        { x: 148, y: 48, width: 5, height: 5 },
    );
    assert.equal(coverImageSampleRect(0, 100, 100, 100, 50, 50), null);
});

test('adaptive sampler averages linear relative luminance from RGBA pixels', () => {
    assert.equal(averageRgbaRelativeLuminance(new Uint8Array([0, 0, 0, 255])), 0);
    assert.equal(averageRgbaRelativeLuminance(new Uint8Array([255, 255, 255, 255])), 1);
    assert.equal(averageRgbaRelativeLuminance(new Uint8Array([255, 0, 0, 255, 0, 255, 0, 255])), (0.2126 + 0.7152) / 2);
    assert.equal(averageRgbaRelativeLuminance(new Uint8Array([0, 0, 0, 0])), null);
});
