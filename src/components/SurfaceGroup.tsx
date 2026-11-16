import React from 'react';
import type { ReactNode } from 'react';
import { StyleSheet } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { useTheme } from '../theme';
import { useSurfaceEnvironment } from './SurfaceEnvironmentContext';
import { Surface } from '../primitives/Surface';
import type { SurfaceMaterialMode } from '../primitives/Surface';

export interface SurfaceGroupProps {
    children: ReactNode;
    style?: StyleProp<ViewStyle>;
}

/**
 * Local glass material for grouped list rows.
 *
 * A group on a page samples the live scene as a preference panel; a group
 * already inside a glass overlay paints a flat tint instead, because nesting a
 * second lens inside the sheet showed its own content through twice.
 */
export const SurfaceGroup = React.memo(function SurfaceGroup({ children, style }: SurfaceGroupProps) {
    const theme = useTheme();
    const embeddedInGlassOverlay = useSurfaceEnvironment() === 'glassOverlay';
    const material: SurfaceMaterialMode = embeddedInGlassOverlay ? 'overlayTint' : 'glass';

    return (
        <Surface
            material={material}
            glassVariant={embeddedInGlassOverlay ? 'card' : 'preferencePanel'}
            radius={embeddedInGlassOverlay
                ? theme.components.card.radius
                : theme.glass.materials.preferencePanel.radius}
            backgroundColor={embeddedInGlassOverlay
                ? theme.glass.tint[theme.dark ? 'dark' : 'light']
                : theme.colors.surfaceContainer}
            borderWidth={StyleSheet.hairlineWidth}
            borderColor={embeddedInGlassOverlay
                ? theme.colors.dividerLine
                : theme.dark ? 'rgba(190,214,247,0.34)' : 'rgba(101,139,191,0.30)'}
            style={style}
            contentStyle={embeddedInGlassOverlay ? { overflow: 'hidden' } : undefined}
        >
            {children}
        </Surface>
    );
});

SurfaceGroup.displayName = 'HyperSurfaceGroup';
