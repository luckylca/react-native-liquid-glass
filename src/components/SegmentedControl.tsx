import React, { useCallback, useState } from 'react';
import { ReferenceTabBar } from './ReferenceTabBar';
import { useGlassSamplingProviderId } from '../GlassSurface';
import { Text } from '../primitives';
import { useTheme } from '../theme';

export interface AppSegmentedControlProps {
    tabs: string[];
    selected?: number;
    defaultSelected?: number;
    onSelect?: (index: number) => void;
    lensRefractionHeight?: number;
}

/** Text navigation shares the reference capsule and native selection lens. */
export const SegmentedControl = React.memo(function SegmentedControl({ tabs, selected, defaultSelected = 0, onSelect, lensRefractionHeight }: AppSegmentedControlProps) {
    const theme = useTheme();
    const backdropId = useGlassSamplingProviderId('themeBackdrop');
    const controlled = selected !== undefined;
    const [internalSelected, setInternalSelected] = useState(defaultSelected);
    const selectedIndex = Math.max(0, Math.min(Math.max(tabs.length - 1, 0), selected ?? internalSelected));
    const select = useCallback((index: number) => {
        if (!controlled) setInternalSelected(index);
        onSelect?.(index);
    }, [controlled, onSelect]);
    return <ReferenceTabBar
        items={tabs.map((label) => ({ label }))}
        selected={selectedIndex}
        onSelect={select}
        onSelectFromDrag={select}
        height={56}
        style={{ width: '100%' }}
        samplingProviderIdOverride={backdropId}
        indicatorOptics={lensRefractionHeight == null ? undefined : {
            refractionHeight: lensRefractionHeight, refractionAmount: -14, blurRadius: 0,
            saturation: 1, highlightAlpha: .5,
            surfaceColor: { light: 'rgba(0,0,0,0.1)', dark: 'rgba(255,255,255,0.1)' },
        }}
        renderItem={(index, active) => <Text type="body1" weight={active ? 'bold' : 'medium'}
            color={active ? theme.colors.primary : theme.colors.onGlass} numberOfLines={1}>
            {tabs[index]}
        </Text>}
    />;
});
SegmentedControl.displayName = 'LiquidGlassSegmentedControl';
