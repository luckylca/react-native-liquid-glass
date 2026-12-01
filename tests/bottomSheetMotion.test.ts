import assert from 'node:assert/strict';
import test from 'node:test';
import { getBottomSheetDismissThreshold } from '../src/components/bottomSheetMotion';

test('full-size bottom sheets keep the 150dp reference dismiss distance', () => {
    assert.equal(getBottomSheetDismissThreshold(320), 150);
});

test('short bottom sheets use a reachable portion of their measured drag travel', () => {
    assert.equal(getBottomSheetDismissThreshold(149), (149 - 12) * 0.65);
});

test('unmeasured and invalid sheet heights retain the reference fallback', () => {
    assert.equal(getBottomSheetDismissThreshold(0), 150);
    assert.equal(getBottomSheetDismissThreshold(Number.NaN), 150);
});
