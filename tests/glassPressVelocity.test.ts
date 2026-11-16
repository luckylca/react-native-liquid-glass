import { strict as assert } from 'node:assert';
import test from 'node:test';
import { estimateGlassPointerVelocity } from '../src/pressVelocity';

test('glass velocity tracker fits irregular samples correctly', () => {
    const stream = [
        { timeSeconds: 20, x: 4, y: 6 },
        { timeSeconds: 20.009, x: 5.8, y: 5.55 },
        { timeSeconds: 20.027, x: 9.4, y: 4.65 },
        { timeSeconds: 20.041, x: 12.2, y: 3.95 },
    ];
    const v = estimateGlassPointerVelocity(stream);
    assert.ok(Math.abs(v.x - 200) < 1e-6);
    assert.ok(Math.abs(v.y + 50) < 1e-6);
});

test('glass velocity tracker ignores stale events and restricts samples to 20', () => {
    const stream = [{ timeSeconds: 0, x: -1000, y: -1000 }];
    for (let i = 0; i < 25; i++) stream.push({ timeSeconds: 1 + i / 1000, x: 3 * i, y: -i });
    const v = estimateGlassPointerVelocity(stream);
    assert.ok(Math.abs(v.x - 3000) < 1e-6);
    assert.ok(Math.abs(v.y + 1000) < 1e-6);
});

test('glass velocity tracker handles empty and same-time events', () => {
    assert.deepEqual(estimateGlassPointerVelocity([]), { x: 0, y: 0 });
    assert.deepEqual(estimateGlassPointerVelocity([{ timeSeconds: 1, x: 2, y: 5 }]), { x: 0, y: 0 });
    assert.deepEqual(estimateGlassPointerVelocity([
        { timeSeconds: 1, x: 0, y: 5 },
        { timeSeconds: 1, x: 900, y: 6 },
    ]), { x: 0, y: 0 });
});
