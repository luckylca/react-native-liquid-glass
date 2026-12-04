import { StyleSheet } from 'react-native';

export const styles = StyleSheet.create({
    root: { flex: 1 },
    routeContent: { ...StyleSheet.flatten(StyleSheet.absoluteFill) },
    measureOnly: {},
    localSurface: { position: 'relative', overflow: 'hidden' },
    // In-flow local surfaces wrap their content by default. A default flex:1
    // makes controls inside a virtualized list header consume the viewport,
    // pushing the actual feed cells below the visible area. Callers that need
    // a filling surface opt into flex through contentStyle.
    localContent: { overflow: 'hidden' },
    portalSurface: { position: 'absolute', overflow: 'visible' },
    portalContentOverlay: { alignItems: 'center', justifyContent: 'center', overflow: 'hidden' },
    contentAboveGlass: { overflow: 'hidden' },
    contentAboveGlassMeasure: { alignSelf: 'stretch' },
    nativeSurface: { backgroundColor: 'transparent', overflow: 'hidden' },
    fallbackSurface: {
        backgroundColor: 'transparent',
        borderWidth: StyleSheet.hairlineWidth,
        overflow: 'hidden',
    },
    portalContentLayout: { flex: 1, overflow: 'hidden' },
    portalContentWrap: { flexGrow: 1, flexShrink: 1, overflow: 'hidden' },
    portalContentIntrinsic: { alignSelf: 'stretch', overflow: 'hidden' },
    captureSource: { flex: 1 },
    inlineBackdropSurface: { flex: 1 },
    inlineBackdropIntrinsicSurface: { flexGrow: 1 },
    bottomPlacement: { alignItems: 'center', justifyContent: 'flex-end' },
    centerPlacement: { alignItems: 'center', justifyContent: 'center' },
});
