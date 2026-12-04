import assert from 'node:assert/strict';
import test from 'node:test';
import { buttonMoveDisposition, buttonReleaseInside } from '../src/buttonGesturePolicy';

test('a quick vertical drag on a pending button yields to the surrounding scroll view', () => {
    assert.equal(buttonMoveDisposition(true, 2, 13), 'scroll');
    assert.equal(buttonMoveDisposition(true, -4, -20), 'scroll');
    assert.equal(buttonMoveDisposition(true, 20, 18), 'scroll');
});

test('small moves keep a tap pending while horizontal drags can claim a scroll-page button', () => {
    assert.equal(buttonMoveDisposition(true, 2, -3), 'wait');
    assert.equal(buttonMoveDisposition(true, 8, 12), 'wait');
    assert.equal(buttonMoveDisposition(true, 9, 4), 'activate');
    assert.equal(buttonMoveDisposition(true, -9, -4), 'activate');
});

test('buttons outside scrolling content own movement in every direction', () => {
    for (const [x, y] of [[0, 0], [0, 40], [-50, 0], [30, -50]]) {
        assert.equal(buttonMoveDisposition(false, x, y), 'activate');
    }
});

test('release location, rather than earlier travel outside the button, decides activation', () => {
    const trajectory = [[80, 24], [220, 80], [-40, -30], [100, 24]];
    assert.equal(buttonReleaseInside(...trajectory[1] as [number, number], 160, 48, 0), false);
    assert.equal(buttonReleaseInside(...trajectory[3] as [number, number], 160, 48, 0), true);
    assert.equal(buttonReleaseInside(80, 90, 160, 48, 0), false);
});

test('ordinary buttons retain their release tolerance while dialog actions use their exact rect', () => {
    assert.equal(buttonReleaseInside(-12, 24, 160, 48, 28), true);
    assert.equal(buttonReleaseInside(-12, 24, 160, 48, 0), false);
    assert.equal(buttonReleaseInside(160, 48, 160, 48, 0), true);
    assert.equal(buttonReleaseInside(189, 24, 160, 48, 28), false);
});
