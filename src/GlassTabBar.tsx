import type { ReactNode } from 'react';
import { View, useWindowDimensions } from 'react-native';
import { ReferenceTabBar } from './components/ReferenceTabBar';
import { GlassOverlay, useGlassSamplingProviderId } from './GlassSurface';
import { TAB_BAR_HEIGHT } from './tabs/tabConstants';
import { TAB_BAR_BOTTOM_GAP } from './tabs/tabConstants';
import { TAB_BAR_SCROLL_CLEARANCE } from './tabs/tabConstants';
import { TAB_BAR_SIDE_MARGIN } from './tabs/tabConstants';
import { TAB_BAR_PORTAL_Z_INDEX } from './tabs/tabConstants';
import { InlineGlassTabBar } from './tabs/InlineTabBar';

/** Extra scroll room below content: bar height + bottom gap + visual clearance. */
export const GLASS_TAB_BAR_CONTENT_INSET = TAB_BAR_HEIGHT + TAB_BAR_BOTTOM_GAP + TAB_BAR_SCROLL_CLEARANCE;

export interface GlassTabBarItem {
    label: string;
}

export interface GlassTabBarProps {
    items: GlassTabBarItem[];
    selected: number;
    bottomInset?: number;
    /** Render as a normal in-flow segmented selector instead of a screen overlay. */
    presentation?: 'floating' | 'inline';
    /** Geometry overrides used by inline selectors; omitted values keep the bottom bar defaults. */
    height?: number;
    width?: number | '100%';
    horizontalPadding?: number;
    shellRadius?: number;
    lensMaxWidth?: number;
    /** Optional per-instance optical rim width. Smaller values keep center content flatter. */
    lensRefractionHeight?: number;
    accessibilityHint?: string;
    /** Optional hue for the translucent tab shell; the scene remains visible through it. */
    shellBackgroundColor?: string;
    onSelect: (index: number) => void;
    /** Drag selection commits at finger-up without entering the tap/double-tap path. */
    onSelectFromDrag?: (index: number) => void;
    renderIcon?: (item: GlassTabBarItem, index: number, selected: boolean) => ReactNode;
    /** Custom cell content; receives base/active states for continuous lens blending. */
    renderItem?: (item: GlassTabBarItem, index: number, selected: boolean) => ReactNode;
}

/**
 * Floating navigation shares the catalog's reference renderer. Inline custom
 * selectors retain their content API and independent interaction geometry.
 */
export function GlassTabBar(props: GlassTabBarProps) {
    return props.presentation === 'inline' ? (
        <InlineGlassTabBar {...props} />
    ) : (
        <FloatingGlassTabBar {...props} />
    );
}

export function FloatingGlassTabBar({
    items,
    selected,
    onSelect,
    onSelectFromDrag,
    renderIcon,
    renderItem,
    bottomInset = 0,
    height = TAB_BAR_HEIGHT,
    width: requestedWidth,
    accessibilityHint,
}: GlassTabBarProps) {
    const { width: windowWidth } = useWindowDimensions();
    const samplingProviderId = useGlassSamplingProviderId('routeScene');
    const width = Math.min(
        typeof requestedWidth === 'number' ? requestedWidth : 320,
        Math.max(0, windowWidth - TAB_BAR_SIDE_MARGIN * 2),
    );
    return (
        <GlassOverlay zIndex={TAB_BAR_PORTAL_Z_INDEX + 1}>
            <View
                pointerEvents="box-none"
                style={{
                    position: 'absolute',
                    left: (windowWidth - width) / 2,
                    bottom: bottomInset + TAB_BAR_BOTTOM_GAP,
                    width,
                    height,
                }}
            >
                <ReferenceTabBar
                    items={items}
                    selected={selected}
                    onSelect={onSelect}
                    onReselect={onSelect}
                    onSelectFromDrag={onSelectFromDrag}
                    height={height}
                    renderIcon={
                        renderIcon ? (index, active) => renderIcon(items[index], index, active) : undefined
                    }
                    renderItem={
                        renderItem ? (index, active) => renderItem(items[index], index, active) : undefined
                    }
                    accessibilityLabel="底部导航"
                    accessibilityHint={accessibilityHint}
                    samplingProviderIdOverride={samplingProviderId}
                />
            </View>
        </GlassOverlay>
    );
}
