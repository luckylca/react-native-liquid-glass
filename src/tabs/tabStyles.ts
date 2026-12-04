import { TAB_BAR_HORIZONTAL_PADDING } from './tabConstants';
import { StyleSheet } from 'react-native';

export const styles = StyleSheet.create({
    host: {
        position: 'absolute',
        zIndex: 1,
    },
    inlineHost: {
        position: 'relative',
        alignSelf: 'stretch',
        zIndex: 1,
    },
    interactionLayer: {
        ...StyleSheet.flatten(StyleSheet.absoluteFill),
        flexDirection: 'row',
        zIndex: 100,
        elevation: 100,
        backgroundColor: 'transparent',
    },
    interactionTarget: {
        flex: 1,
        minWidth: 44,
        minHeight: 44,
        backgroundColor: 'transparent',
    },
    nativeLens: {
        position: 'absolute',
        zIndex: 2,
        elevation: 8,
        backgroundColor: 'transparent',
        overflow: 'hidden',
    },
    gestureDebugOverlay: {
        position: 'absolute',
        left: 0,
        top: -46,
        zIndex: 99,
        elevation: 99,
        alignSelf: 'flex-start',
        paddingHorizontal: 8,
        paddingVertical: 5,
        borderRadius: 6,
        backgroundColor: 'rgba(12, 18, 28, 0.86)',
    },
    gestureDebugText: {
        color: '#FFFFFF',
        fontSize: 10,
        lineHeight: 13,
        fontVariant: ['tabular-nums'],
    },
    shell: {
        overflow: 'hidden',
        borderWidth: StyleSheet.hairlineWidth,
    },
    row: {
        ...StyleSheet.flatten(StyleSheet.absoluteFill),
        flexDirection: 'row',
        alignItems: 'center',
        paddingHorizontal: TAB_BAR_HORIZONTAL_PADDING,
        position: 'relative',
        zIndex: 1,
        elevation: 1,
    },
    item: {
        flex: 1,
        minWidth: 44,
        minHeight: 44,
        alignItems: 'center',
        justifyContent: 'center',
    },
    itemContent: {
        alignItems: 'center',
        justifyContent: 'center',
        gap: 3,
    },
    icon: {
        height: 25,
        minWidth: 26,
        alignItems: 'center',
        justifyContent: 'center',
    },
    baseIcon: { alignItems: 'center', justifyContent: 'center' },
    activeIcon: {
        ...StyleSheet.flatten(StyleSheet.absoluteFill),
        alignItems: 'center',
        justifyContent: 'center',
    },
    itemContentInline: {
        flex: 1,
        width: '100%',
        alignItems: 'center',
        justifyContent: 'center',
    },
    customContent: {
        alignItems: 'center',
        justifyContent: 'center',
    },
    customActive: {
        ...StyleSheet.flatten(StyleSheet.absoluteFill),
        alignItems: 'center',
        justifyContent: 'center',
    },
});
