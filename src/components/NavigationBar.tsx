import React from 'react';
import type { ReactNode } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { ReferenceTabBar } from './ReferenceTabBar';
import { useGlassSamplingProviderId } from '../GlassSurface';

export interface NavigationBarItem { label: string; }
export interface AppNavigationBarProps {
    items?: NavigationBarItem[];
    selected?: number;
    onSelect?: (index: number) => void;
    renderIcon?: (item: NavigationBarItem, index: number, selected: boolean) => ReactNode;
    showDivider?: boolean;
}

/** In-flow navigation retains the public API and uses the reference glass bar. */
export const NavigationBar = React.memo(function NavigationBar({ items = [], selected = 0, onSelect, renderIcon }: AppNavigationBarProps) {
    const insets = useSafeAreaInsets();
    const backdropId = useGlassSamplingProviderId('themeBackdrop');
    return <View style={{ width: '100%', paddingHorizontal: 16, paddingBottom: insets.bottom + 8 }}>
        <ReferenceTabBar items={items} selected={selected} onSelect={index => onSelect?.(index)}
            samplingProviderIdOverride={backdropId}
            renderIcon={renderIcon ? (index, active) => renderIcon(items[index], index, active) : undefined} />
    </View>;
});
NavigationBar.displayName = 'LiquidGlassNavigationBar';
