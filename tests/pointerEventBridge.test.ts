import assert from 'node:assert/strict';
import test from 'node:test';
import { dispatchGlassValueEvent } from '../src/pointerEventBridge';

test('animated value targets publish through the native view prop', () => {
    const sinkCalls: string[] = [];
    const propCalls: string[] = [];
    dispatchGlassValueEvent('0,20,1,0', true, (payload) => {
        sinkCalls.push(payload);
        return true;
    }, (payload) => propCalls.push(payload));

    assert.deepEqual(sinkCalls, []);
    assert.deepEqual(propCalls, ['0,20,1,0']);
});

test('non-animated drag samples use the direct path when it accepts them', () => {
    const sinkCalls: string[] = [];
    const propCalls: string[] = [];
    dispatchGlassValueEvent('8,20,0,0', false, (payload) => {
        sinkCalls.push(payload);
        return true;
    }, (payload) => propCalls.push(payload));

    assert.deepEqual(sinkCalls, ['8,20,0,0']);
    assert.deepEqual(propCalls, []);
});

test('drag samples fall back to the native view prop when no direct sink accepts them', () => {
    const propCalls: string[] = [];
    dispatchGlassValueEvent('8,20,0,0', false, () => false, (payload) => propCalls.push(payload));
    assert.deepEqual(propCalls, ['8,20,0,0']);
});
