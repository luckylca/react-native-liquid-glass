import assert from 'node:assert/strict';
import test from 'node:test';
import { liquidGlassPresentation } from '../src/theme/presentation';
import { liquidGlassForegroundColors } from '../src/theme/glassColors';
import {
    applyBackdropPresentation,
    liquidGlassWallpaperTokens,
    resolveBackdropSource,
} from '../src/theme/wallpaper';
import { resolveThemeVariant } from '../src/theme/selectVariant';
import { buildLiquidGlassTheme } from '../src/theme/buildTheme';
import type { ThemeFonts } from '../src/theme/types';

const testFonts: ThemeFonts = {
    regular: { fontFamily: 'sans-serif', fontWeight: '400' },
    medium: { fontFamily: 'sans-serif-medium', fontWeight: '500' },
    bold: { fontFamily: 'sans-serif', fontWeight: '700' },
    heavy: { fontFamily: 'sans-serif', fontWeight: '800' },
};
const liquidGlassLightTheme = buildLiquidGlassTheme(false, testFonts);
const liquidGlassDarkTheme = buildLiquidGlassTheme(true, testFonts);
import type { LiquidGlassTheme } from '../src/theme/types';

test('the Liquid Glass theme resolves light and dark from one table', () => {
    assert.equal(resolveThemeVariant({ light: 'L', dark: 'D' }, false), 'L');
    assert.equal(resolveThemeVariant({ light: 'L', dark: 'D' }, true), 'D');
    assert.equal(liquidGlassLightTheme.name, 'liquidGlass');
    assert.equal(liquidGlassLightTheme.dark, false);
    assert.equal(liquidGlassDarkTheme.dark, true);
});

test('presentation reserves optical surfaces for glass composition', () => {
    assert.equal(liquidGlassPresentation.page.background, 'transparent');
    assert.equal(liquidGlassPresentation.topBar.mode, 'floating');
    assert.equal(liquidGlassPresentation.topBar.material, 'glass');
    assert.equal(liquidGlassPresentation.topBar.contentUnderlay, true);
    assert.equal(liquidGlassPresentation.search.defaultMode, 'floating');
    assert.equal(liquidGlassPresentation.search.material, 'glass');
    assert.equal(liquidGlassPresentation.content.groupMaterial, 'glass');
    assert.equal(liquidGlassPresentation.content.cardMaterial, 'glass');
    assert.equal(liquidGlassPresentation.controls.buttonMaterial, 'glass');
    assert.equal(liquidGlassPresentation.controls.sliderThumb, 'glass');
    assert.equal(liquidGlassPresentation.bottomNavigation.style, 'glassTabBar');
    assert.equal(liquidGlassPresentation.bottomNavigation.floating, true);
    assert.equal(liquidGlassPresentation.controls.floatingActionForeground, 'onGlass');
    for (const material of Object.values(liquidGlassPresentation.overlays)) {
        assert.equal(material, 'glass');
    }
});

test('glass foreground semantics keep light Glass dark and dark Glass light', () => {
    assert.equal(liquidGlassForegroundColors.light.onGlass, '#162235');
    assert.notEqual(liquidGlassForegroundColors.light.onGlass, '#FFFFFF');
    assert.equal(liquidGlassForegroundColors.dark.onGlass, '#EDF3FB');
    assert.notEqual(liquidGlassForegroundColors.dark.onGlass, '#000000');
    assert.equal(liquidGlassLightTheme.colors.onGlass, liquidGlassForegroundColors.light.onGlass);
    assert.equal(liquidGlassDarkTheme.colors.onGlass, liquidGlassForegroundColors.dark.onGlass);
});

test('the theme owns its own optical material tokens', () => {
    for (const theme of [liquidGlassLightTheme, liquidGlassDarkTheme] as LiquidGlassTheme[]) {
        assert.equal(theme.glass.enabled, true);
        assert.equal(typeof theme.glass.quality, 'string');
        // Every variant role the renderer accepts must resolve to a material.
        for (const variant of ['surface', 'card', 'bar', 'search', 'menu', 'sheet', 'dialog', 'control', 'preferencePanel', 'tabBar', 'tabSelectionLens'] as const) {
            const material = theme.glass.materials[variant];
            assert.ok(material, variant);
            assert.equal(typeof material.radius, 'number', variant);
            assert.equal(typeof material.refractionHeight, 'number', variant);
        }
        // The dialog keeps its light/dark blur and brightness split.
        assert.equal(typeof theme.glass.materials.dialog.blurRadius, 'number');
    }
    assert.notEqual(
        liquidGlassLightTheme.glass.materials.dialog.blurRadius,
        liquidGlassDarkTheme.glass.materials.dialog.blurRadius,
    );
});

test('the ambient scene is the default backdrop and a wallpaper wins over it', () => {
    assert.equal(liquidGlassWallpaperTokens.defaultBackdrop, 'ambient');
    for (const dark of [false, true]) {
        const base = dark ? liquidGlassDarkTheme : liquidGlassLightTheme;
        assert.equal(resolveBackdropSource(base, false), 'ambient');
        assert.equal(resolveBackdropSource(base, true), 'userWallpaper');
        const ambient = applyBackdropPresentation(base, true);
        const palette = dark ? liquidGlassWallpaperTokens.colors.dark : liquidGlassWallpaperTokens.colors.light;
        assert.equal(ambient.colors.background, palette.background);
        assert.equal(ambient.colors.surfaceContainer, palette.surfaceContainer);
        assert.equal(ambient.glass, base.glass);
        assert.equal(ambient.presentation, base.presentation);
        assert.equal(applyBackdropPresentation(base, false), base);
    }
});

test('glass geometry widens the shared metrics', () => {
    assert.equal(liquidGlassLightTheme.components.button.radius, 20);
    assert.equal(liquidGlassLightTheme.components.searchBar.minHeight, 48);
    assert.equal(liquidGlassLightTheme.components.dialog.radius, 48);
    assert.equal(liquidGlassLightTheme.radius.component, 20);
    assert.equal(liquidGlassLightTheme.radius.dialog, 48);
});
