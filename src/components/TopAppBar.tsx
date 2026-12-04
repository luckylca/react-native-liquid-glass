import { Icon, Text } from '../primitives';
import { GlassSurface } from '../GlassSurface';
import { GlassButton } from './GlassButton';
import { topAppBarHide, topAppBarShow } from '../motion';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import { useTheme } from '../theme';
import React from 'react';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';
import Animated, { useAnimatedStyle, useDerivedValue, withSpring } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

/**
 * Design System TopAppBar.
 *
 * Independent optical bubbles: circular back action, centered title capsule,
 * and an optional action capsule. The transparent safe area and gaps do not
 * sample/dim the entire screen width. PageScaffold's inset contract is retained.
 *
 * Two forms:
 *   small (default) — the 52-tall pinned bar. title3 (20) Medium centred,
 *     optional subtitle (body2, onSurfaceVariantSummary) below it.
 *   large — the scroll-driven COLLAPSING large-title bar. The large title
 *     (title1 32, left-aligned) scrolls away under the 52-bar; as it goes the
 *     small title springs in.
 *
 * Collapse (from TopAppBarLayout):
 *   collapsedFraction = scrollY / expansion
 *   largeTitleAlpha   = 1 - (collapsedFraction * 3).coerceIn(0,1)  — fades over
 *     the first 1/3 of the collapse.
 *   smallTitleVisible = collapsedFraction * 3 >= 1 — on flip the small title
 *     springs alpha (0↔1) + translationY (20↔0):
 *     show = folmeSpring(damping 1.0, response 0.3),
 *     hide = folmeSpring(damping 1.0, response 0.15).
 */

export interface AppTopAppBarProps {
    title?: string;
    /** Large title text; defaults to title. */
    largeTitle?: string;
    subtitle?: string;
    /** Collapsing large-title form. Requires `scrollY` + `expansion`. */
    large?: boolean;
    /** Scroll offset of the driving scroll container (large form). */
    scrollY?: SharedValue<number>;
    /** Large title block height — the collapse expansion. */
    expansion?: number;
    /** Render a back action at the left. */
    back?: (() => void) | boolean;
    /** Selects the backdrop source for the optical backing; defaults to live route content. */
    samplingSource?: 'routeScene' | 'themeBackdrop';
    /** Diagnostic override for measuring the route without its optical backing. */
    opticalBackingEnabled?: boolean;
    /** Trailing actions (right). */
    actions?: ReactNode;
    /** Optional left slot (nav). */
    navigation?: ReactNode;
}

const HIDDEN_TRANSLATION_Y = 20;

export const TopAppBar = React.memo(function TopAppBar({ title = '', largeTitle, subtitle, large = false, scrollY, expansion = 88, back, samplingSource = 'routeScene', opticalBackingEnabled = true, actions, navigation }: AppTopAppBarProps) {
    const theme = useTheme();
    const insets = useSafeAreaInsets();
    const barHeight = insets.top + theme.components.navigationBar.topBarCollapsedHeight + (large ? 42 + (subtitle != null ? 20 : 0) : 0);
    // Only the individual bubbles paint glass. The full-width layout shell and
    // safe-area strip stay transparent, including the diagnostic fallback.
    const useGlassBacking = theme.glass.enabled && opticalBackingEnabled;
    const titleColor = theme.colors.onGlass;
    const subtitleColor = theme.colors.onGlassSecondary;

    const hasBack = back !== undefined && back !== false && back !== null;

    const content = large ? (
                <LargeTopAppBarContent
                    title={title}
                    largeTitle={largeTitle ?? title}
                    subtitle={subtitle}
                    scrollY={scrollY}
                    expansion={expansion}
                    navigation={navigation}
                    hasBack={hasBack}
                    back={back}
                    actions={actions}
                    titleColor={titleColor}
                    subtitleColor={subtitleColor}
                    topInset={insets.top}
                    rowHeight={theme.components.navigationBar.topBarCollapsedHeight}
                    horizontalInset={theme.spacing.lg}
                    glass={useGlassBacking}
                    samplingSource={samplingSource}
                />
            ) : (
                <SmallTopAppBarContent
                    title={title}
                    subtitle={subtitle}
                    navigation={navigation}
                    hasBack={hasBack}
                    back={back}
                    actions={actions}
                    titleColor={titleColor}
                    subtitleColor={subtitleColor}
                    topInset={insets.top}
                    rowHeight={theme.components.navigationBar.topBarCollapsedHeight}
                    horizontalInset={theme.spacing.lg}
                    glass={useGlassBacking}
                    samplingSource={samplingSource}
                />
            );

    return (
        <View pointerEvents="box-none" style={{ width: '100%', minHeight: barHeight }}>
            {content}
        </View>
    );
});
TopAppBar.displayName = 'TopAppBar';

type TopAppBarContentProps = Pick<AppTopAppBarProps, 'title' | 'subtitle' | 'back' | 'actions' | 'navigation'> & {
    titleColor: string;
    subtitleColor: string;
    topInset: number;
    rowHeight: number;
    horizontalInset: number;
    hasBack: boolean;
    glass: boolean;
    samplingSource: 'routeScene' | 'themeBackdrop';
};

function TopAppBarRow({ title, subtitle, navigation, hasBack, back, actions, titleColor, subtitleColor, rowHeight, horizontalInset, glass, samplingSource, animatedTitle }: TopAppBarContentProps & { animatedTitle?: ReactNode }) {
    const [leftWidth, setLeftWidth] = React.useState(44);
    const [rightWidth, setRightWidth] = React.useState(44);
    const sideWidth = Math.max(leftWidth, rightWidth);
    return (
        <View pointerEvents="box-none" style={{ minHeight: rowHeight, paddingHorizontal: horizontalInset, flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 8 }}>
            <View pointerEvents="box-none" style={{ width: sideWidth, alignItems: 'flex-start' }}>
                <View onLayout={(event) => setLeftWidth(event.nativeEvent.layout.width)}>
                    {navigation ? <ChromeBubble glass={glass} samplingSource={samplingSource}>{navigation}</ChromeBubble>
                        : hasBack ? <BackAction glass={glass} samplingSource={samplingSource} color={titleColor} onPress={typeof back === 'function' ? back : undefined} /> : null}
                </View>
            </View>
            <View pointerEvents="none" style={{ flex: 1, minWidth: 0, alignItems: 'center' }}>
                {animatedTitle ?? (
                    <ChromeBubble glass={glass} samplingSource={samplingSource}>
                        <View style={{ alignItems: 'center', minWidth: 0, paddingHorizontal: 18 }}>
                            <TitleText color={titleColor}>{title}</TitleText>
                            {subtitle != null && <Text type="body2" color={subtitleColor} numberOfLines={1} ellipsizeMode="tail">{subtitle}</Text>}
                        </View>
                    </ChromeBubble>
                )}
            </View>
            <View pointerEvents="box-none" style={{ width: sideWidth, alignItems: 'flex-end' }}>
                <View onLayout={(event) => setRightWidth(event.nativeEvent.layout.width)}>
                    {actions ? <ChromeBubble glass={glass} samplingSource={samplingSource}><View style={{ flexDirection: 'row', alignItems: 'center', paddingHorizontal: 4 }}>{actions}</View></ChromeBubble> : null}
                </View>
            </View>
        </View>
    );
}

function SmallTopAppBarContent(props: TopAppBarContentProps) {
    return (
        <View style={{ backgroundColor: 'transparent', paddingTop: props.topInset }}>
            <TopAppBarRow {...props} />
        </View>
    );
}

function LargeTopAppBarContent({ title, largeTitle, subtitle, scrollY, expansion, navigation, hasBack, back, actions, titleColor, subtitleColor, topInset, rowHeight, horizontalInset, glass, samplingSource }: TopAppBarContentProps & { largeTitle: string; scrollY?: SharedValue<number>; expansion: number }) {
    const reducedMotion = useReducedMotionPreference();
    const collapsedFraction = useDerivedValue(() => {
        if (!scrollY || expansion <= 0) return 0;
        return Math.max(0, Math.min(1, scrollY.value / expansion));
    });
    const largeAlphaStyle = useAnimatedStyle(() => ({ opacity: 1 - Math.max(0, Math.min(1, collapsedFraction.value * 3)) }));
    const smallVisible = useDerivedValue(() => collapsedFraction.value * 3 >= 1 ? 1 : 0);
    const smallTitleStyle = useAnimatedStyle(() => {
        const visible = smallVisible.value === 1;
        return {
            opacity: reducedMotion ? (visible ? 1 : 0) : visible ? withSpring(1, topAppBarShow) : withSpring(0, topAppBarHide),
            transform: [{ translateY: reducedMotion ? 0 : visible ? withSpring(0, topAppBarShow) : withSpring(HIDDEN_TRANSLATION_Y, topAppBarHide) }],
        };
    });

    return (
        <View style={{ backgroundColor: 'transparent', paddingTop: topInset }}>
            <TopAppBarRow
                title={title}
                subtitle={subtitle}
                navigation={navigation}
                hasBack={hasBack}
                back={back}
                actions={actions}
                titleColor={titleColor}
                subtitleColor={subtitleColor}
                topInset={topInset}
                rowHeight={rowHeight}
                horizontalInset={horizontalInset}
                glass={glass}
                samplingSource={samplingSource}
                animatedTitle={(
                    <Animated.View style={[{ alignItems: 'center', maxWidth: '100%', minWidth: 0, pointerEvents: 'none' }, smallTitleStyle]}>
                        <ChromeBubble glass={glass} samplingSource={samplingSource}>
                            <View style={{ alignItems: 'center', paddingHorizontal: 18 }}>
                                <TitleText color={titleColor}>{title}</TitleText>
                                {subtitle != null && <Text type="body2" color={subtitleColor} numberOfLines={1} ellipsizeMode="tail">{subtitle}</Text>}
                            </View>
                        </ChromeBubble>
                    </Animated.View>
                )}
            />
            <Animated.View style={[{ marginHorizontal: horizontalInset, alignSelf: 'flex-start', maxWidth: '90%' }, largeAlphaStyle]}>
                <ChromeBubble glass={glass} samplingSource={samplingSource}>
                    <View style={{ paddingHorizontal: 18, paddingBottom: 4 }}>
                        <Text type="title1" color={titleColor} numberOfLines={1} ellipsizeMode="tail">{largeTitle}</Text>
                        {subtitle != null && <Text type="body2" color={subtitleColor} numberOfLines={1} ellipsizeMode="tail">{subtitle}</Text>}
                    </View>
                </ChromeBubble>
            </Animated.View>
        </View>
    );
}

function TitleText({ children, color }: { children: ReactNode; color: string }) {
    return (
        <Text
            type="title3"
            weight="medium"
            color={color}
            numberOfLines={1}
            ellipsizeMode="tail"
            style={{ textAlign: 'center' }}
        >
            {children}
        </Text>
    );
}

function ChromeBubble({ children, glass, samplingSource }: { children: ReactNode; glass: boolean; samplingSource: 'routeScene' | 'themeBackdrop' }) {
    if (!glass) return <View style={{ minHeight: 44, justifyContent: 'center', maxWidth: '100%' }}>{children}</View>;
    return (
        <GlassSurface variant="bar" positioning="inFlow" sampling="backdrop" samplingSource={samplingSource}
            contentPlacement="aboveGlass" inlineBackdrop intrinsicInlineBackdrop
            materialOverrides={{ radius: 24 }}
            style={{ minHeight: 44, maxWidth: '100%', borderRadius: 24 }}
            contentStyle={{ minHeight: 44, justifyContent: 'center' }}>
            {children}
        </GlassSurface>
    );
}

function BackAction({ onPress, color, glass, samplingSource }: { onPress?: () => void; color: string; glass: boolean; samplingSource: 'routeScene' | 'themeBackdrop' }) {
    if (!glass) return (
        <Pressable accessibilityRole="button" accessibilityLabel="返回" onPress={onPress}
            style={{ width: 44, height: 44, alignItems: 'center', justifyContent: 'center' }}>
            <Icon name="arrow-left" size={24} color={color} />
        </Pressable>
    );
    return (
        <GlassButton
            accessibilityLabel="返回"
            onPress={onPress}
            shape="circle"
            height={44}
            samplingSource={samplingSource}
            appearance="surface"
        >
            <Icon name="arrow-left" size={24} color={color} />
        </GlassButton>
    );
}
