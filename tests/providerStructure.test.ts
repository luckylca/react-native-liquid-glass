import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import test from 'node:test';

/**
 * Structural invariants of `GlassMaterialProvider`.
 *
 * These are asserted against the source because the defect they guard against is
 * a *shape* defect: whether `children` sits under one stable parent element type,
 * and whether it is rendered once or twice. A rendering harness would be the
 * fuller test, but this package has none, and the two failures below are both
 * observable in the tree structure alone.
 */

const source = readFileSync(
    path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'src', 'GlassSurface.tsx'),
    'utf8',
);

function providerBody(): string {
    const start = source.indexOf('export function GlassMaterialProvider');
    assert.ok(start > 0, 'GlassMaterialProvider not found');
    const end = source.indexOf('\nfunction GlassSurfacePortalLayer', start);
    assert.ok(end > start, 'end of GlassMaterialProvider not found');
    return source.slice(start, end);
}

test('the route tree is passed to exactly one parent component', () => {
    const body = providerBody();
    // `children` may appear once as the non-separate-backdrop pass-through.
    // Rendering it in both the capture source and the overlay layer mounted the
    // page twice: a second, non-interactive copy of every route.
    const childUses = body.match(/\{children\}/g) ?? [];
    assert.equal(
        childUses.length,
        2,
        'expected `children` in exactly two mutually exclusive positions ' +
            '(capture source for the inline mode, overlay for separate-backdrop mode)',
    );
});

test('the capture source is not swapped for another element type', () => {
    const body = providerBody();
    // A conditional like `recording ? <GlassCaptureSourceView> : <View>` changes
    // the element type at the children position, and React unmounts the subtree.
    // Recording must be toggled through props instead.
    assert.ok(
        !/recording\s*\?\s*\(\s*\n\s*<GlassCaptureSourceView/.test(body),
        'capture source must not be selected by a ternary on `recording`',
    );
    assert.ok(
        body.includes("captureMode={recording ? 'live' : 'frozen'}"),
        'capture mode must be driven by `recording` through a prop',
    );
});

test('an inactive provider still mounts a capture source in frozen mode', () => {
    const body = providerBody();
    // Unmounting the native view entirely would be a type change; `frozen` stops
    // capture while keeping the tree stable.
    const modes = body.match(/captureMode=\{recording \? 'live' : 'frozen'\}/g) ?? [];
    assert.ok(modes.length >= 1, 'frozen fallback missing');
    assert.ok(
        body.includes('active = true'),
        'provider must default to active so existing callers are unchanged',
    );
});

test('separate-backdrop mode records the backdrop, not the page', () => {
    const body = providerBody();
    const separateStart = body.indexOf('hasSeparateBackdrop ? (');
    assert.ok(separateStart > 0, 'separate-backdrop branch not found');
    const fragmentEnd = body.indexOf('</>', separateStart);
    assert.ok(fragmentEnd > separateStart, 'separate-mode fragment not closed');
    // Strip block comments: the explanatory text names `children` on purpose.
    const branch = body.slice(separateStart, fragmentEnd).replace(/\{\/\*[\s\S]*?\*\/\}/g, '');

    // The capture source must wrap only the supplied scene. The page appears once,
    // in the sibling layer below, so the route tree is mounted a single time.
    const captureStart = branch.indexOf('<GlassCaptureSourceView');
    const captureEnd = branch.indexOf('</GlassCaptureSourceView>', captureStart);
    assert.ok(captureStart > 0 && captureEnd > captureStart, 'capture source not found in separate mode');
    const captureSource = branch.slice(captureStart, captureEnd);
    assert.ok(captureSource.includes('{backdrop}'), 'separate mode must capture the supplied backdrop');
    assert.ok(!captureSource.includes('{children}'), 'capture source must not contain the page');

    // ...and exactly one visible layer for the page.
    const pageLayers = branch.match(/\{children\}/g) ?? [];
    assert.equal(pageLayers.length, 1, 'page must be rendered once in separate-backdrop mode');
});

test('inline backdrop surfaces attach the direct pointer event sink to the native glass view', () => {
    const inlineUseStart = source.indexOf('if (resolvedInlineBackdrop)');
    const inlineUseEnd = source.indexOf("if (resolvedRenderMode === 'local'", inlineUseStart);
    assert.ok(inlineUseStart > 0 && inlineUseEnd > inlineUseStart, 'inline backdrop branch not found');
    const inlineUse = source.slice(inlineUseStart, inlineUseEnd);
    assert.match(inlineUse, /<InlineBackdropSurface[\s\S]*?pointerEventSink=\{pointerEventSink\}/);

    const inlineStart = source.indexOf('const InlineBackdropSurface = React.memo');
    const inlineEnd = source.indexOf('\nfunction LocalGlassSurface', inlineStart);
    assert.ok(inlineStart > 0 && inlineEnd > inlineStart, 'inline backdrop implementation not found');
    const inlineBody = source.slice(inlineStart, inlineEnd);
    assert.match(inlineBody, /pointerEventSink\?: GlassPointerEventSink/);
    assert.match(inlineBody, /<NativeBackdropSurface[\s\S]*?pointerEventSink=\{pointerEventSink\}/);
});

test('inactive inline lenses preserve the foreground subtree and disable native painting', () => {
    const start = source.indexOf('if (resolvedInlineBackdrop)');
    const end = source.indexOf("if (resolvedRenderMode === 'local'", start);
    assert.ok(start > 0 && end > start);
    assert.match(source.slice(start, end), /renderingEnabled=\{scopeActive\}/);
    assert.doesNotMatch(source.slice(start, end), /scopeActive\s*\?/);
    const inline = source.slice(source.indexOf('const InlineBackdropSurface = React.memo'));
    assert.match(inline, /<NativeBackdropSurface\s+renderingEnabled=\{renderingEnabled\}/);
    const native = readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)),
        '../android/src/main/java/expo/modules/newhuliquidglass/ExpoGlassSurfaceCoreView.kt'), 'utf8');
    assert.match(native, /if \(enabled\) View.VISIBLE else View.INVISIBLE/);
});

test('a native press can only transform the foreground in its own retained container', () => {
    const portal = source.slice(source.indexOf('const PortalGlassSurface = React.memo'), source.indexOf('const PortalFallbackSurface = React.memo'));
    assert.equal((portal.match(/collapsable=\{!entry\.syncContentTransform\}/g) ?? []).length, 2);
    const inline = source.slice(source.indexOf('const InlineBackdropSurface = React.memo'));
    assert.match(inline, /<View collapsable=\{!syncContentTransform\}/);
});
