/**
 * Platform-independent light/dark selection.
 *
 * Split from `registry.ts` so appearance selection can be asserted without
 * importing React Native through the theme palette module.
 */
export function resolveThemeVariant<Theme>(
    variants: Readonly<{ light: Theme; dark: Theme }>,
    dark: boolean,
): Theme {
    return variants[dark ? 'dark' : 'light'];
}
