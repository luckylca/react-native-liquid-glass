import React, { useMemo } from 'react';
import { FlashList } from '@shopify/flash-list';
import { StyleSheet } from 'react-native';
import type { FlashListProps } from '@shopify/flash-list';
import Animated from 'react-native-reanimated';
import { GlassPortalScrollScope } from '../GlassSurface';
import { usePageContentInset, usePortalScrollTracking, withTopInset } from './PageScaffold';

const AnimatedFlashList = Animated.createAnimatedComponent(FlashList) as typeof FlashList;

/** Shared virtualized runtime for recycled feed cards. */
export interface PageFeedListProps<ItemT> extends FlashListProps<ItemT> {}

/** Feed list with the same page inset and route capture as other page content. */
export function PageFeedList<ItemT>({ testID, contentContainerStyle, style, onScroll, onContentSizeChange, scrollEventThrottle, ...props }: PageFeedListProps<ItemT>) {
    const inset = usePageContentInset();
    const adjustedStyle = useMemo(() => withTopInset(contentContainerStyle, inset), [contentContainerStyle, inset]);
    const { scrollOffset, layoutRevision, scrollHandler, handleContentSizeChange } = usePortalScrollTracking(onScroll, onContentSizeChange);

    return (
        <GlassPortalScrollScope scrollOffset={scrollOffset} layoutRevision={layoutRevision}>
            <AnimatedFlashList
                {...props}
                testID={testID ? testID.concat('-scroll') : undefined}
                style={[styles.scroll, style]}
                contentContainerStyle={adjustedStyle}
                onScroll={scrollHandler as unknown as FlashListProps<ItemT>['onScroll']}
                onContentSizeChange={handleContentSizeChange}
                scrollEventThrottle={scrollEventThrottle ?? 16}
            />
        </GlassPortalScrollScope>
    );
}

const styles = StyleSheet.create({
    scroll: { flex: 1 },
});
