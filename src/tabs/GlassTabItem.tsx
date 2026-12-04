import type { ReactNode } from 'react';
import { View } from 'react-native';
import Animated, { useAnimatedStyle } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import { useGlassSamplingProviderId } from '../GlassSurface';
import type { GlassTabBarItem } from '../GlassTabBar';
import type { GlassTabBarProps } from '../GlassTabBar';
import { styles } from './tabStyles';

export // Floating overlays mount in the host's context, outside the calling page's
// capture scope. Resolve the id here so source and lens share that actual scope.
function TabLensScene({ children }: { children: (providerId: string) => ReactNode }) {
    const providerId = useGlassSamplingProviderId('routeScene');
    return <>{children(providerId ?? '')}</>;
}

export function GlassTabItem({
    item,
    index,
    selected,
    itemWidth,
    horizontalPadding,
    barHeight,
    renderVisual,
    customContent,
    sampled = false,
    lensLeft,
    lensRight,
}: {
    item: GlassTabBarItem;
    index: number;
    selected: boolean;
    itemWidth: number;
    horizontalPadding: number;
    barHeight: number;
    renderVisual: NonNullable<GlassTabBarProps['renderItem']>;
    customContent: boolean;
    sampled?: boolean;
    lensLeft: SharedValue<number>;
    lensRight: SharedValue<number>;
}) {
    const itemFocusStyle = useAnimatedStyle(() => {
        const center = (lensLeft.value + lensRight.value) / 2;
        const tabCenter = horizontalPadding + itemWidth * (index + 0.5);
        const strength = Math.max(
            0,
            Math.min(1, 1 - Math.abs(center - tabCenter) / Math.max(itemWidth * 0.92, 1)),
        );
        return {
            transform: [{ scale: 1 + strength * 0.025 }],
        };
    }, [horizontalPadding, index, itemWidth]);
    const activeIconStyle = useAnimatedStyle(() => {
        const center = (lensLeft.value + lensRight.value) / 2;
        const tabCenter = horizontalPadding + itemWidth * (index + 0.5);
        const strength = Math.max(
            0,
            Math.min(1, 1 - Math.abs(center - tabCenter) / Math.max(itemWidth * 0.92, 1)),
        );
        return { opacity: strength };
    }, [horizontalPadding, index, itemWidth]);
    const baseVisual = renderVisual(item, index, sampled);
    const activeVisual = sampled ? null : renderVisual(item, index, true);

    return (
        <View
            pointerEvents="none"
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={[styles.item, { height: barHeight }]}
        >
            <Animated.View
                style={[customContent ? styles.itemContentInline : styles.itemContent, itemFocusStyle]}
            >
                {customContent ? (
                    <View style={styles.customContent}>
                        <View style={styles.baseIcon}>{baseVisual}</View>
                        <Animated.View
                            pointerEvents="none"
                            accessible={false}
                            accessibilityElementsHidden
                            importantForAccessibility="no-hide-descendants"
                            style={[styles.customActive, activeIconStyle]}
                        >
                            {activeVisual}
                        </Animated.View>
                    </View>
                ) : (
                    <View style={styles.icon}>
                        <View style={styles.baseIcon}>{baseVisual}</View>
                        <Animated.View pointerEvents="none" style={[styles.activeIcon, activeIconStyle]}>
                            {activeVisual}
                        </Animated.View>
                    </View>
                )}
            </Animated.View>
        </View>
    );
}
