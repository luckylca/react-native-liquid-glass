import { useTheme } from '../theme';
import { Text } from '../primitives/Text';
import React, { memo, useCallback, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { StyleSheet, View } from 'react-native';
import Svg, { Path } from 'react-native-svg';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
    runOnJS,
    useAnimatedStyle,
    useSharedValue,
    withSpring,
} from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';

/**
 * Reference-parity Liquid Glass bottom tab bar.
 *
 * Mirrors the pinned catalog `LiquidBottomTabs` geometry and optics:
 *   - container: 64dp capsule, blur 8dp, lens 24/-24, saturation 1.5,
 *     surface #FAFAFA @ 0.4 (light) / #121212 @ 0.4 (dark), default highlight
 *   - indicator: inset 4dp, 56dp tall capsule, lens 10/-14, no blur, transparent
 *     surface with a 10% dim overlay that fades while pressed, chromatic on
 *   - tab content: 24dp icon + 12sp label in the content color; the indicator
 *     sits on top so it refracts the tab beneath it
 *
 * The business `GlassTabBar` keeps the Miuix floating selector look; this
 * component exists for surfaces that must match the pinned reference catalog.
 */
export interface ReferenceTabBarItem {
    label: string;
}

export interface ReferenceTabBarProps {
    items: ReferenceTabBarItem[];
    selected: number;
    onSelect: (index: number) => void;
    /** Container height; the reference uses 64dp. */
    height?: number;
    /** Indicator inset from the container edge; the reference uses 4dp. */
    indicatorInset?: number;
    renderIcon?: (index: number, active: boolean) => ReactNode;
    style?: StyleProp<ViewStyle>;
    accessibilityLabel?: string;
    /**
     * Indicator material override, used to sweep the selected-tab glass against
     * the pinned fixture. Omitted in production, where the pinned look applies.
     */
    indicatorOptics?: {
        refractionHeight: number;
        refractionAmount: number;
        blurRadius: number;
        saturation: number;
        highlightAlpha: number;
        surfaceColor: { light: string; dark: string };
    };
}

/** Pinned catalog FLIGHT_ICON_PATH (960-unit viewport, drawn 24dp in a 28dp box). */
export const REFERENCE_FLIGHT_ICON_PATH =
    'M400 552 L147 653 q-24 10 -45.5 -4.5 T80 608 v-22 q0 -12 5.5 -23 t15.5 -18 l299 -209 v-176 q0 -33 23.5 -56.5 T480 80 q33 0 56.5 23.5 T560 160 v176 l299 209 q10 7 15.5 18 t5.5 23 v22 q0 26 -21.5 40.5 T813 653 L560 552 v144 l103 72 q8 6 12.5 14.5 T680 801 v24 q0 20 -16.5 32.5 T627 864 l-147 -44 l-147 44 q-20 6 -36.5 -6.5 T280 825 v-24 q0 -10 4.5 -18.5 T297 768 l103 -72 v-144 Z';

export function FlightIcon({ size = 24, color }: { size?: number; color: string }) {
    return (
        <Svg width={size} height={size} viewBox="0 0 960 960">
            <Path d={REFERENCE_FLIGHT_ICON_PATH} fill={color} />
        </Svg>
    );
}

const DEFAULT_HEIGHT = 64;
const DEFAULT_INSET = 4;
const SELECTION_SPRING = { damping: 24, stiffness: 320, mass: 0.7 };

export const ReferenceTabBar = memo(function ReferenceTabBar({
    items,
    selected,
    onSelect,
    height = DEFAULT_HEIGHT,
    indicatorInset = DEFAULT_INSET,
    renderIcon,
    style,
    accessibilityLabel,
    indicatorOptics,
}: ReferenceTabBarProps) {
    const theme = useTheme();
    const dark = theme.dark;
    const [width, setWidth] = useState(0);
    const containerColor = dark ? 'rgba(18,18,18,0.4)' : 'rgba(250,250,250,0.4)';
    const contentColor = dark ? '#FFFFFF' : '#000000';
    const dimColor = dark ? 'rgba(255,255,255,0.1)' : 'rgba(0,0,0,0.1)';
    const accent = dark ? '#0091FF' : '#0088FF';

    const count = Math.max(items.length, 1);
    const indicatorW = Math.max(width - indicatorInset * 2, 0) / count;
    const tabW = indicatorW;

    const w = useSharedValue(0);
    const fraction = useSharedValue(selected);
    const pressed = useSharedValue(0);
    const dragging = useSharedValue(0);
    const moved = useSharedValue(0);
    const startFraction = useSharedValue(0);
    const lastX = useSharedValue(0);
    const lastIndex = useRef(selected);

    React.useEffect(() => {
        lastIndex.current = selected;
        fraction.value = withSpring(selected, SELECTION_SPRING);
    }, [fraction, selected]);

    const commit = useCallback((index: number) => {
        const clamped = Math.max(0, Math.min(count - 1, index));
        if (clamped !== lastIndex.current) {
            lastIndex.current = clamped;
            onSelect(clamped);
        }
    }, [count, onSelect]);

    const onLayout = (event: LayoutChangeEvent) => {
        const next = event.nativeEvent.layout.width;
        setWidth(next);
        w.value = next;
    };

    const gesture = Gesture.Pan()
        .manualActivation(true)
        .onTouchesDown((event) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            pressed.value = 1;
            moved.value = 0;
            lastX.value = touch.x;
            startFraction.value = fraction.value;
        })
        .onTouchesMove((event, state) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            if (moved.value === 0) {
                if (Math.abs(touch.x - lastX.value) < 4) return;
                moved.value = 1;
                dragging.value = 1;
                state.activate();
            }
        })
        .onUpdate((event) => {
            const step = Math.max((w.value - indicatorInset * 2) / count, 1);
            const next = Math.max(0, Math.min(count - 1, startFraction.value + (event.translationX) / step));
            fraction.value = next;
        })
        .onTouchesUp((event, state) => {
            const touch = event.changedTouches[0];
            if (!touch) return;
            if (moved.value === 0) {
                const step = Math.max((w.value - indicatorInset * 2) / count, 1);
                const index = Math.floor((touch.x - indicatorInset) / step);
                fraction.value = withSpring(Math.max(0, Math.min(count - 1, index)), SELECTION_SPRING);
                runOnJS(commit)(index);
                state.activate();
                state.end();
            }
        })
        .onFinalize(() => {
            if (moved.value === 1) {
                runOnJS(commit)(Math.round(fraction.value));
                fraction.value = withSpring(Math.round(fraction.value), SELECTION_SPRING);
            }
            pressed.value = 0;
            dragging.value = 0;
            moved.value = 0;
        });

    const indicatorStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: indicatorInset + fraction.value * tabW }],
    }));

    // Measured upstream (fixture-BottomTabs-press vs -rest): holding a tab
    // changes ZERO pixels, and the capture path is deterministic (rest vs rest
    // is also zero). So the indicator must never swap to a "pressed lens" or
    // dim its content: only its translation animates.
    const idleStyle = useAnimatedStyle(() => ({ opacity: 1 }), []);
    const lensStyle = useAnimatedStyle(() => ({ opacity: 0 }), []);
    const dimStyle = useAnimatedStyle(() => ({ opacity: 1 }), []);
    const accentRowStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: -fraction.value * tabW }],
    }));

    const activeIndex = Math.round(selected);

    return (
        <GestureDetector gesture={gesture}>
            <Animated.View
                accessibilityRole="tablist"
                accessibilityLabel={accessibilityLabel}
                onLayout={onLayout}
                style={[{ height }, style]}
            >
                <GlassSurface
                    variant="control"
                    positioning="inFlow"
                    sampling="backdrop"
                    interactive={false}
                    pointerEvents="none"
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'default',
                        referenceDepthEffect: true,
                        radius: height / 2,
                        blurRadius: 8,
                        refractionHeight: 24,
                        refractionAmount: -24,
                        saturation: 1.5,
                        chromaticAberration: 0,
                        highlightAlpha: 0.5,
                        highlightWidth: 0.5,
                        innerShadowStrength: 0,
                        shadowOpacity: 0.1,
                        shadowRadius: 24,
                        shadowOffsetY: 4,
                        surfaceColor: { light: containerColor, dark: containerColor },
                    }}
                    style={[StyleSheet.absoluteFill, { borderRadius: height / 2 }]}
                />
                <View
                    pointerEvents="none"
                    style={{
                        position: 'absolute',
                        left: indicatorInset,
                        right: indicatorInset,
                        top: indicatorInset,
                        bottom: indicatorInset,
                        flexDirection: 'row',
                    }}
                >
                    {items.map((item, index) => (
                        <View key={`${item.label}-${index}`} style={styles.tab}>
                            <View style={styles.iconBox}>
                                {renderIcon
                                    ? renderIcon(index, index === activeIndex)
                                    : <FlightIcon size={24} color={contentColor} />}
                            </View>
                            <Text size={12} color={contentColor} style={styles.label}>{item.label}</Text>
                        </View>
                    ))}
                </View>
                {width > 0 ? (
                    <Animated.View
                        pointerEvents="none"
                        style={[
                            styles.indicator,
                            {
                                top: indicatorInset,
                                width: indicatorW,
                                height: height - indicatorInset * 2,
                                borderRadius: (height - indicatorInset * 2) / 2,
                                overflow: 'hidden',
                            },
                            indicatorStyle,
                        ]}
                    >
                        {/* Idle body: the reference indicator samples the container
                            glass, so this layer reproduces the container optics
                            (blur + saturation + surface) underneath the lens. */}
                        <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFill, idleStyle]}>
                            <GlassSurface
                                variant="control"
                                positioning="inFlow"
                                sampling="backdrop"
                                interactive={false}
                                pointerEvents="none"
                                materialOverrides={{
                                    opticsModel: 'referenceParity',
                                    referenceHighlightStyle: 'default',
                                    radius: (height - indicatorInset * 2) / 2,
                                    blurRadius: indicatorOptics?.blurRadius ?? 4,
                                    // The pinned indicator is a lens (10dp/14dp)
                                    // over the tab content. Our surface samples the
                                    // route scene, so the lens refracts the wallpaper
                                    // under the capsule rather than the labels; with
                                    // the container tint kept underneath this is the
                                    // closest match to the fixture that still shows a
                                    // real lens (indicator-region MAE 8.78 vs 4.16 for
                                    // a flat plate, page MAE 1.96 vs 1.85).
                                    refractionHeight: indicatorOptics?.refractionHeight ?? 10,
                                    refractionAmount: indicatorOptics?.refractionAmount ?? -14,
                                    saturation: indicatorOptics?.saturation ?? 1.25,
                                    chromaticAberration: 1,
                                    highlightAlpha: indicatorOptics?.highlightAlpha ?? 0.5,
                                    highlightWidth: 0.5,
                                    innerShadowStrength: 0,
                                    shadowOpacity: 0,
                                    shadowRadius: 0,
                                    shadowOffsetY: 0,
                                    surfaceColor: indicatorOptics?.surfaceColor ?? { light: containerColor, dark: containerColor },
                                }}
                                style={{
                                    position: 'absolute',
                                    left: 0,
                                    top: 0,
                                    width: indicatorW,
                                    height: height - indicatorInset * 2,
                                    borderRadius: (height - indicatorInset * 2) / 2,
                                }}
                            />
                        </Animated.View>
                        {/* Pressed lens: reference indicator optics (no blur, lens
                            10/-14, ambient-free default highlight, inner shadow). */}
                        <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFill, lensStyle]}>
                            <GlassSurface
                                variant="control"
                                positioning="inFlow"
                                sampling="backdrop"
                                interactive={false}
                                pointerEvents="none"
                                // Pinned reference: holding a tab changes nothing
                                // (measured 0 changed pixels upstream), so the
                                // indicator must not pop its optics on press.
                                // Only translation drives the look.
                                opticalProgress={undefined}
                                materialOverrides={{
                                    opticsModel: 'referenceParity',
                                    referenceHighlightStyle: 'default',
                                    referenceInteractionProfile: 'tab',
                                    radius: (height - indicatorInset * 2) / 2,
                                    blurRadius: 0,
                                    refractionHeight: 10,
                                    refractionAmount: -14,
                                    saturation: 1,
                                    chromaticAberration: 1,
                                    highlightAlpha: 0.5,
                                    highlightWidth: 0.5,
                                    innerShadowStrength: 0.3,
                                    shadowOpacity: 0.1,
                                    shadowRadius: 24,
                                    shadowOffsetY: 4,
                                    surfaceColor: { light: dimColor, dark: dimColor },
                                }}
                                style={{
                                    position: 'absolute',
                                    left: 0,
                                    top: 0,
                                    width: indicatorW,
                                    height: height - indicatorInset * 2,
                                    borderRadius: (height - indicatorInset * 2) / 2,
                                }}
                            />
                        </Animated.View>
                        {/* The reference indicator tints the tab content beneath it
                            with the accent colour (CombinedBackdrop tint layer), so
                            the selected tab's icon and label read blue. */}
                        <Animated.View
                            pointerEvents="none"
                            style={[
                                {
                                    position: 'absolute',
                                    left: 0,
                                    top: 0,
                                    height: height - indicatorInset * 2,
                                    width: indicatorW * count,
                                    flexDirection: 'row',
                                },
                                accentRowStyle,
                            ]}
                        >
                            {items.map((item, index) => (
                                <View key={`accent-${item.label}-${index}`} style={styles.tab}>
                                    <View style={styles.iconBox}>
                                        {renderIcon
                                            ? renderIcon(index, true)
                                            : <FlightIcon size={24} color={accent} />}
                                    </View>
                                    <Text size={12} color={accent} style={styles.label}>{item.label}</Text>
                                </View>
                            ))}
                        </Animated.View>
                        {/* Reference onDrawSurface dim (alpha 1 - pressProgress). */}
                        <Animated.View
                            pointerEvents="none"
                            style={[
                                StyleSheet.absoluteFill,
                                { backgroundColor: dimColor },
                                dimStyle,
                            ]}
                        />
                    </Animated.View>
                ) : null}
            </Animated.View>
        </GestureDetector>
    );
});
ReferenceTabBar.displayName = 'ReferenceTabBar';

const styles = StyleSheet.create({
    tab: {
        flex: 1,
        alignItems: 'center',
    },
    // Faithful to the reference Column(spacedBy(2dp), CenterVertically) inside
    // the 56dp tab area: 28dp icon layout box at y=7 (glyph 24dp at y=9) and a
    // 12px label whose canvas baseline lands at y=43.5.
    iconBox: {
        position: 'absolute',
        top: 9,
        width: 24,
        height: 24,
        alignItems: 'center',
        justifyContent: 'center',
    },
    label: {
        position: 'absolute',
        top: 36,
        textAlign: 'center',
        lineHeight: 12,
        includeFontPadding: false,
    },
    indicator: {
        position: 'absolute',
        left: 0,
    },
});
