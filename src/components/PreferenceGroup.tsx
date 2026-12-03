import { Text } from '../primitives';
import { useTheme } from '../theme';
import { GroupedSurfaceScope, useSurfaceEnvironment } from './SurfaceEnvironmentContext';
import { Surface } from '../primitives/Surface';
import type { SurfaceMaterialMode } from '../primitives/Surface';
import React from 'react';
import type { ReactNode } from 'react';
import { StyleSheet, View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';

export interface PreferenceGroupProps {
    title: string;
    children: ReactNode;
    style?: StyleProp<ViewStyle>;
    /** Diagnostic override for comparing local Glass surfaces with solid cards. */
    materialOverride?: 'theme' | 'solid';
}

/** Theme-aware grouped settings surface; row content stays the same. */
export const PreferenceGroup = React.memo(function PreferenceGroup({ title, children, style, materialOverride = 'theme' }: PreferenceGroupProps) {
    const theme = useTheme();
    const embeddedInGlassOverlay = useSurfaceEnvironment() === 'glassOverlay';
    const soft = theme.presentation.content.groupStyle === 'softGrouped';
    const groupGlass = materialOverride === 'theme' && !embeddedInGlassOverlay;
    const material: SurfaceMaterialMode = groupGlass ? 'glass' : 'overlayTint';
    const groupBackground = soft ? theme.colors.surfaceContainerHigh : theme.colors.surfaceContainer;
    const content = (
        <>
            <View style={{ paddingHorizontal: theme.spacing.lg, paddingTop: theme.spacing.md, paddingBottom: theme.spacing.xs }}>
                <Text type="footnote1" weight="bold" color={theme.colors.primary}>{title}</Text>
            </View>
            <GroupedSurfaceScope>{children}</GroupedSurfaceScope>
        </>
    );
    const groupBorder = theme.dark ? 'rgba(255,255,255,0.18)' : 'rgba(255,255,255,0.62)';

    return (
        <View style={[{ marginTop: theme.spacing.lg }, style]}>
            <Surface
                material={material}
                surfaceRole="staticGroup"
                glassVariant={groupGlass ? 'preferencePanel' : 'card'}
                sampling={groupGlass ? 'backdrop' : 'local'}
                samplingSource="themeBackdrop"
                inlineBackdrop={groupGlass}
                radius={groupGlass
                    ? theme.glass.materials.preferencePanel.radius
                    : theme.components.card.radius}
                backgroundColor={embeddedInGlassOverlay
                    ? theme.glass.tint[theme.dark ? 'dark' : 'light']
                    : groupBackground}
                borderWidth={StyleSheet.hairlineWidth}
                borderColor={groupGlass ? groupBorder : theme.colors.dividerLine}
                contentStyle={groupGlass ? undefined : {
                    overflow: 'hidden',
                    backgroundColor: groupBackground,
                }}
            >
                {content}
            </Surface>
        </View>
    );
});

PreferenceGroup.displayName = 'LiquidGlassPreferenceGroup';
