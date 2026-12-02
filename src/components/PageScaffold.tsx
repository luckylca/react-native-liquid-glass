import React, { createContext, useContext, useMemo } from 'react';
import { FlashList } from '@shopify/flash-list';
import type { FlashListProps, FlashListRef, ListRenderItem } from '@shopify/flash-list';
import { runOnJS, useAnimatedScrollHandler, useSharedValue } from 'react-native-reanimated';
import Animated from 'react-native-reanimated';
import type { LayoutChangeEvent, NativeScrollEvent, NativeSyntheticEvent } from 'react-native';
import { GlassPortalScrollScope, RouteGlassCaptureScope, RouteGlassCaptureSource } from '../GlassSurface';
import { FlatList, ScrollView, StyleSheet, View } from 'react-native';
import type { FlatListProps, ScrollViewProps, StyleProp, ViewStyle } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTheme } from '../theme';

const ContentInsetContext = createContext(0);

/** Read the current page's theme-resolved initial content inset. */
export function usePageContentInset() {
    return useContext(ContentInsetContext);
}

export interface PageScaffoldProps {
    topBar?: React.ReactNode;
    /** Debug A/B: omit the live route source; backdrop Glass then falls back to the theme provider. */
    routeBackdropCaptureEnabled?: boolean;
    /** Full top bar height, including the safe area. Defaults to the compact bar. */
    topBarHeight?: number;
    /** Search or another theme-governed functional accessory. */
    /** Whether this page is the visible one. Inactive pages stop publishing glass. */
    active?: boolean;
    searchAccessory?: React.ReactNode;
    searchAccessoryHeight?: number;
    searchAccessoryTopSpacing?: number;
    searchAccessoryBottomSpacing?: number;
    style?: StyleProp<ViewStyle>;
    children: React.ReactNode;
}

/** Applies theme-level page composition while keeping page content shared. */
export const PageScaffold = React.memo(function PageScaffold({
    topBar,
    routeBackdropCaptureEnabled = true,
    topBarHeight,
    active = true,
    searchAccessory,
    searchAccessoryHeight,
    searchAccessoryTopSpacing,
    searchAccessoryBottomSpacing,
    style,
    children,
}: PageScaffoldProps) {
    const theme = useTheme();
    const insets = useSafeAreaInsets();
    const floatingTopBar = theme.presentation.topBar.mode === 'floating';
    const floatingSearch = theme.presentation.search.defaultMode === 'floating';
    const resolvedTopBarHeight = topBarHeight ?? insets.top + theme.components.navigationBar.topBarCollapsedHeight;
    const topBarInset = topBar && floatingTopBar && theme.presentation.topBar.contentUnderlay ? resolvedTopBarHeight : 0;
    const accessoryHeight = searchAccessoryHeight ?? theme.components.searchBar.minHeight;
    const accessoryTopSpacing = searchAccessoryTopSpacing ?? theme.spacing.sm;
    const accessoryBottomSpacing = searchAccessoryBottomSpacing ?? theme.spacing.sm;
    const searchInset = searchAccessory && floatingSearch
        ? insets.top + accessoryTopSpacing + accessoryHeight + accessoryBottomSpacing
        : 0;
    const contentInset = topBarInset + searchInset;
    const transparentPage = theme.presentation.page.background === 'transparent';

    const scaffold = (
        <View style={[{ flex: 1, backgroundColor: theme.colors.surface }, style, transparentPage ? { backgroundColor: 'transparent' } : undefined]}>
            <View
                pointerEvents="box-none"
                style={floatingTopBar ? { position: 'absolute', left: 0, right: 0, top: 0, zIndex: 20 } : undefined}
            >
                {topBar}
            </View>
            {searchAccessory ? (
                <View
                    pointerEvents={floatingSearch ? 'box-none' : 'auto'}
                    style={floatingSearch
                        ? { position: 'absolute', left: 0, right: 0, top: insets.top + accessoryTopSpacing, zIndex: 10 }
                        : { paddingTop: insets.top + accessoryTopSpacing, paddingBottom: accessoryBottomSpacing }}
                >
                    {searchAccessory}
                </View>
            ) : null}
            <ContentInsetContext.Provider value={contentInset}>
                <View style={{ flex: 1 }}>
                    {routeBackdropCaptureEnabled ? <RouteGlassCaptureSource>{children}</RouteGlassCaptureSource> : children}
                </View>
            </ContentInsetContext.Provider>
        </View>
    );

    return routeBackdropCaptureEnabled ? <RouteGlassCaptureScope active={active}>{scaffold}</RouteGlassCaptureScope> : scaffold;
});

/** ScrollView that reserves the initial space below a floating TopAppBar. */
export interface PageScrollViewProps extends ScrollViewProps {
    pageScrollRef?: React.Ref<ScrollView>;
}

const AnimatedFlashList = Animated.createAnimatedComponent(FlashList) as typeof FlashList;

/** Tracks animated scroll offset & layout revisions so portaled glass surfaces move in lockstep with virtualized lists. */
export function usePortalScrollTracking(
    onScroll?: (event: NativeSyntheticEvent<NativeScrollEvent>) => void,
    onContentSizeChange?: (width: number, height: number) => void,
    onLayout?: (event: LayoutChangeEvent) => void,
) {
    const scrollOffset = useSharedValue(0);
    const [layoutRevision, setLayoutRevision] = React.useState(0);
    const lastContainerRectRef = React.useRef<{ x: number; y: number; width: number; height: number } | null>(null);
    const onScrollRef = React.useRef(onScroll);
    onScrollRef.current = onScroll;
    const forwardScroll = React.useCallback((nativeEvent: NativeScrollEvent) => {
        onScrollRef.current?.({ nativeEvent } as NativeSyntheticEvent<NativeScrollEvent>);
    }, []);
    const hasOnScroll = onScroll != null;
    const scrollHandler = useAnimatedScrollHandler({
        onScroll: (event) => {
            scrollOffset.value = event.contentOffset.y;
            if (hasOnScroll) runOnJS(forwardScroll)(event);
        },
    }, [forwardScroll, hasOnScroll]);
    const handleContentSizeChange = React.useCallback((width: number, height: number) => {
        setLayoutRevision((current) => current + 1);
        onContentSizeChange?.(width, height);
    }, [onContentSizeChange]);
    const handleContainerLayout = React.useCallback((event: LayoutChangeEvent) => {
        const { x, y, width, height } = event.nativeEvent.layout;
        const prev = lastContainerRectRef.current;
        if (!prev || prev.x !== x || prev.y !== y || prev.width !== width || prev.height !== height) {
            lastContainerRectRef.current = { x, y, width, height };
            if (prev) setLayoutRevision((current) => current + 1);
        }
        onLayout?.(event);
    }, [onLayout]);
    return { scrollOffset, layoutRevision, scrollHandler, handleContentSizeChange, handleContainerLayout };
}

export function PageScrollView({ pageScrollRef, contentContainerStyle, onScroll, onContentSizeChange, onLayout, scrollEventThrottle, ...props }: PageScrollViewProps) {
    const inset = usePageContentInset();
    const adjustedStyle = useMemo(() => withTopInset(contentContainerStyle, inset), [contentContainerStyle, inset]);
    const { scrollOffset, layoutRevision, scrollHandler, handleContentSizeChange, handleContainerLayout } = usePortalScrollTracking(onScroll, onContentSizeChange, onLayout);
    return (
        <GlassPortalScrollScope scrollOffset={scrollOffset} layoutRevision={layoutRevision}>
            <Animated.ScrollView
                {...props}
                ref={pageScrollRef as unknown as React.Ref<React.ComponentRef<typeof Animated.ScrollView>>}
                style={[styles.scroll, props.style]}
                contentContainerStyle={adjustedStyle}
                onLayout={handleContainerLayout}
                onScroll={scrollHandler}
                onContentSizeChange={handleContentSizeChange}
                scrollEventThrottle={scrollEventThrottle ?? 16}
            />
        </GlassPortalScrollScope>
    );
}

/** FlatList equivalent of PageScrollView for pages built around virtualized data. */
export interface PageFlatListProps<ItemT> extends FlatListProps<ItemT> {
    listRef?: React.Ref<FlatList<ItemT>>;
}

export function PageFlatList<ItemT>({ listRef, onScroll, onContentSizeChange, onLayout, scrollEventThrottle, ...props }: PageFlatListProps<ItemT>) {
    const inset = usePageContentInset();
    const adjustedStyle = useMemo(() => withTopInset(props.contentContainerStyle, inset), [props.contentContainerStyle, inset]);
    const { scrollOffset, layoutRevision, scrollHandler, handleContentSizeChange, handleContainerLayout } = usePortalScrollTracking(onScroll, onContentSizeChange, onLayout);
    const AnimatedFlatList = Animated.FlatList as unknown as React.ComponentType<FlatListProps<ItemT> & { ref?: React.Ref<FlatList<ItemT>> }>;
    return (
        <GlassPortalScrollScope scrollOffset={scrollOffset} layoutRevision={layoutRevision}>
            <AnimatedFlatList
                {...props}
                ref={listRef}
                initialNumToRender={props.initialNumToRender ?? 5}
                maxToRenderPerBatch={props.maxToRenderPerBatch ?? 5}
                windowSize={props.windowSize ?? 5}
                updateCellsBatchingPeriod={props.updateCellsBatchingPeriod ?? 48}
                removeClippedSubviews={props.removeClippedSubviews ?? false}
                style={[styles.scroll, props.style]}
                contentContainerStyle={adjustedStyle}
                onLayout={handleContainerLayout}
                onScroll={scrollHandler as unknown as FlatListProps<ItemT>['onScroll']}
                onContentSizeChange={handleContentSizeChange}
                scrollEventThrottle={scrollEventThrottle ?? 16}
            />
        </GlassPortalScrollScope>
    );
}

/** FlashList equivalent of PageFlatList, preserving the same floating-bar inset. */
export interface PageFlashListProps<ItemT> extends FlashListProps<ItemT> {
    listRef?: React.Ref<FlashListRef<ItemT>>;
}

export function PageFlashList<ItemT>({ listRef, contentContainerStyle, onScroll, onContentSizeChange, onLayout, scrollEventThrottle, ...props }: PageFlashListProps<ItemT>) {
    const inset = usePageContentInset();
    const adjustedStyle = useMemo(() => withTopInset(contentContainerStyle, inset), [contentContainerStyle, inset]);
    const { scrollOffset, layoutRevision, scrollHandler, handleContentSizeChange, handleContainerLayout } = usePortalScrollTracking(onScroll, onContentSizeChange, onLayout);
    return (
        <GlassPortalScrollScope scrollOffset={scrollOffset} layoutRevision={layoutRevision}>
            <AnimatedFlashList
                {...props}
                ref={listRef}
                style={[styles.scroll, props.style]}
                contentContainerStyle={adjustedStyle}
                onLayout={handleContainerLayout}
                onScroll={scrollHandler as unknown as FlashListProps<ItemT>['onScroll']}
                onContentSizeChange={handleContentSizeChange}
                scrollEventThrottle={scrollEventThrottle ?? 16}
            />
        </GlassPortalScrollScope>
    );
}

export interface PageSettingsSection {
    key: string;
    node: React.ReactNode;
}

const renderPageSettingsSection: ListRenderItem<PageSettingsSection> = ({ item }) => <>{item.node}</>;

export interface PageSettingsListProps extends Omit<FlashListProps<PageSettingsSection>, 'data' | 'renderItem' | 'keyExtractor'> {
    sections: readonly PageSettingsSection[];
    listRef?: React.Ref<FlashListRef<PageSettingsSection>>;
}

/** Virtualizes settings by complete visual group so grouped surfaces stay intact. */
export function PageSettingsList({ sections, listRef, contentContainerStyle, onScroll, onContentSizeChange, onLayout, scrollEventThrottle, ...props }: PageSettingsListProps) {
    const inset = usePageContentInset();
    const adjustedStyle = useMemo(() => withTopInset(contentContainerStyle, inset), [contentContainerStyle, inset]);
    const { scrollOffset, layoutRevision, scrollHandler, handleContentSizeChange, handleContainerLayout } = usePortalScrollTracking(onScroll, onContentSizeChange, onLayout);
    return (
        <GlassPortalScrollScope scrollOffset={scrollOffset} layoutRevision={layoutRevision}>
            <AnimatedFlashList
                {...props}
                ref={listRef}
                data={sections}
                keyExtractor={(section) => section.key}
                renderItem={renderPageSettingsSection}
                style={[styles.scroll, props.style]}
                contentContainerStyle={adjustedStyle}
                onLayout={handleContainerLayout}
                onScroll={scrollHandler as unknown as FlashListProps<PageSettingsSection>['onScroll']}
                onContentSizeChange={handleContentSizeChange}
                scrollEventThrottle={scrollEventThrottle ?? 16}
            />
        </GlassPortalScrollScope>
    );
}

/** Non-scrolling page content that also clears a floating TopAppBar. */
export function PageContent({ style, children }: { style?: StyleProp<ViewStyle>; children: React.ReactNode }) {
    const inset = usePageContentInset();
    const adjustedStyle = useMemo(() => withTopInset(style, inset), [style, inset]);
    return <View style={adjustedStyle}>{children}</View>;
}

export function withTopInset(style: ScrollViewProps['contentContainerStyle'] | FlatListProps<unknown>['contentContainerStyle'], inset: number) {
    if (inset <= 0) return style;
    const flattened = (StyleSheet.flatten(style) || {}) as ViewStyle;
    const currentTop = typeof flattened.paddingTop === 'number' ? flattened.paddingTop : 0;
    return [style, { paddingTop: currentTop + inset }];
}

const styles = StyleSheet.create({
    scroll: { flex: 1 },
});
