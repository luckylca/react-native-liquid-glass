import type { GlassMaterialTokens } from '../types';

/** The same optical/press model as the reference surface button. */
export const glassControlMaterial: Partial<GlassMaterialTokens> = {
    opticsModel: 'referenceParity',
    referenceHighlightStyle: 'default',
    referenceInteractionProfile: 'button',
    blurRadius: 2,
    refractionHeight: 12,
    refractionAmount: -24,
    saturation: 1.5,
    chromaticAberration: 0,
    highlightAlpha: 0.5,
    highlightWidth: 0.5,
    innerShadowStrength: 0,
    shadowOpacity: 0.1,
    shadowRadius: 24,
    shadowOffsetY: 4,
    surfaceColor: { light: 'rgba(255,255,255,0.3)', dark: 'rgba(255,255,255,0.3)' },
};
