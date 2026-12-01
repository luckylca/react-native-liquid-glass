import assert from 'node:assert/strict';
import test from 'node:test';
import { computeMenuPosition, menuAnchorWithTopInset } from '../src/components/menuPosition';

test('Android glass menu anchors include the system-bar offset used by the route overlay', () => {
    const anchor = { x: 36, y: 590, width: 116, height: 42 };
    const adjusted = menuAnchorWithTopInset(anchor, 36);

    assert.deepEqual(adjusted, { x: 36, y: 626, width: 116, height: 42 });
    assert.equal(anchor.y, 590, 'the caller-owned window rect is left unchanged');
});

test('menu placement uses the adjusted anchor and leaves the window margin below it', () => {
    const anchor = menuAnchorWithTopInset({ x: 36, y: 590, width: 116, height: 42 }, 36);
    const position = computeMenuPosition({
        anchor,
        placement: 'below',
        popupHeight: 170,
        popupWidth: 240,
        windowW: 393,
        windowH: 896,
    });

    assert.equal(position.top, 676);
    assert.equal(position.left, 8);
    assert.equal(position.maxHeight, 212);
});
