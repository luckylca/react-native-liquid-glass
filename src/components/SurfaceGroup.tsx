import React from 'react';
import type { ReactNode } from 'react';
import { StyleSheet, View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { useTheme } from '../theme';
import { useIsInsideGroupedSurface, useSurfaceEnvironment } from './SurfaceEnvironmentContext';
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
 * second lens inside the sheet showed its own content through twice. When
 * already nested inside PreferenceGroup, keep the children in one shared panel
 * instead of drawing double borders.
 */
export const SurfaceGroup = React.memo(function SurfaceGroup({ children, style }: SurfaceGroupProps) {
    const theme = useTheme();
    const embeddedInGlassOverlay = useSurfaceEnvironment() === 'glassOverlay';
    const nestedInGroup = useIsInsideGroupedSurface();

    if (nestedInGroup) {
        return <View style={style}>{children}</View>;
    }

    const material: SurfaceMaterialMode = embeddedInGlassOverlay ? 'overlayTint' : 'glass';

    return (
        <Surface
            material={material}
            glassVariant={embeddedInGlassOverlay ? 'card' : 'preferencePanel'}
            sampling={embeddedInGlassOverlay ? 'local' : 'backdrop'}
            samplingSource="themeBackdrop"
            inlineBackdrop={!embeddedInGlassOverlay}
            radius={embeddedInGlassOverlay
                ? theme.components.card.radius
                : theme.glass.materials.preferencePanel.radius}
            backgroundColor={embeddedInGlassOverlay
                ? theme.glass.tint[theme.dark ? 'dark' : 'light']
                : theme.colors.surfaceContainer}
            borderWidth={StyleSheet.hairlineWidth}
            borderColor={embeddedInGlassOverlay
                ? theme.colors.dividerLine
                : theme.dark ? 'rgba(255,255,255,0.18)' : 'rgba(255,255,255,0.62)'}
            style={[{ width: undefined, alignSelf: 'stretch' }, style]}
            contentStyle={embeddedInGlassOverlay ? { overflow: 'hidden' } : undefined}
        >
            {children}
        </Surface>
    );
});

SurfaceGroup.displayName = 'HyperSurfaceGroup';
