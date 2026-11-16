import type { ThemePresentation } from './types';

/** Liquid Glass reserves optical surfaces for navigation and functional controls. */
export const liquidGlassPresentation: ThemePresentation = {
    page: { background: 'transparent' },
    topBar: { mode: 'floating', material: 'glass', contentUnderlay: true },
    search: { defaultMode: 'floating', material: 'glass' },
    bottomNavigation: { style: 'glassTabBar', floating: true, selectedIconColor: 'primary' },
    content: { groupStyle: 'softGrouped', groupMaterial: 'glass', cardMaterial: 'glass', dividerStyle: 'subtle', iconStyle: 'light' },
    controls: { buttonMaterial: 'glass', switchThumb: 'glass', sliderThumb: 'glass', floatingActionForeground: 'onGlass' },
    overlays: { menu: 'glass', notification: 'glass', floatingAction: 'glass', dialog: 'glass', sheet: 'glass' },
};
