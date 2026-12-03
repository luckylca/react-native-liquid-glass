import React, { memo } from 'react';
import type { ReactNode } from 'react';
import { View, StyleSheet } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { GlassSurface } from '../GlassSurface';
import { Text } from '../primitives';
import { useTheme } from '../theme';
import { GlassDialogContentScope } from './SurfaceEnvironmentContext';

export interface DialogContentProps {
    title?: string;
    summary?: string;
    summaryNumberOfLines?: number;
    style?: StyleProp<ViewStyle>;
    children?: ReactNode;
}

/** The same dialog card is used by modal Dialog and inline catalog previews. */
export const DialogContent = memo(function DialogContent({ title, summary, summaryNumberOfLines, style, children }: DialogContentProps) {
    const theme = useTheme();
    const color = theme.dark ? '#FFFFFF' : '#000000';
    return (
        <GlassSurface
            variant="dialog"
            positioning="floating"
            sampling="backdrop"
            samplingSource="routeScene"
            inlineBackdrop
            intrinsicInlineBackdrop
            contentPlacement="aboveGlass"
            materialOverrides={{ innerShadowStrength: 0 }}
            style={[styles.card, { backgroundColor: theme.glass.enabled ? 'transparent' : theme.colors.surfaceContainer }, style]}
            contentStyle={{ width: '100%' }}
            placeholderChildren={null}
        >
            {title != null ? <Text size={24} weight="medium" color={color} style={styles.title}>{title}</Text> : null}
            {summary != null ? (
                <Text size={15} weight="normal" color={theme.dark ? 'rgba(255,255,255,0.78)' : 'rgba(0,0,0,0.68)'}
                    numberOfLines={summaryNumberOfLines} ellipsizeMode={summaryNumberOfLines ? 'clip' : undefined}
                    style={styles.summary}>{summary}</Text>
            ) : null}
            {children != null ? <GlassDialogContentScope><View style={styles.actions}>{children}</View></GlassDialogContentScope> : null}
        </GlassSurface>
    );
});

const styles = StyleSheet.create({
    card: { width: '100%', borderRadius: 48, overflow: 'hidden' },
    title: { paddingHorizontal: 28, paddingTop: 24, paddingBottom: 12, lineHeight: 32 },
    summary: { paddingHorizontal: 24, paddingVertical: 12, lineHeight: 20 },
    actions: { paddingHorizontal: 24, paddingTop: 12, paddingBottom: 24 },
});
