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
    useDerivedValue,
    useAnimatedStyle,
    useSharedValue,
    withDelay,
    withSpring,
} from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { pointerXInView } from '../pointerGeometry';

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
const PRESS_SPRING = { damping: 63.25, stiffness: 1000, mass: 1 };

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
    const barRef = useRef<View>(null);
    const barLeft = useSharedValue(0);
    const containerColor = dark ? 'rgba(18,18,18,0.4)' : 'rgba(250,250,250,0.4)';
    const contentColor = dark ? '#FFFFFF' : '#000000';
    const accent = dark ? '#0091FF' : '#0088FF';

    const count = Math.max(items.length, 1);
    const selectedIndex = Math.max(0, Math.min(count - 1, selected));
    const indicatorW = Math.max(width - indicatorInset * 2, 0) / count;
    const indicatorTravel = indicatorW * Math.max(count - 1, 0);
    const knob = useGlassKnobMotion(
        count > 1 ? selectedIndex / (count - 1) : 0,
        indicatorTravel,
    );
    const fallbackIndicatorStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: knob.fallbackProgress.value * indicatorTravel }],
    }), [indicatorTravel, knob.fallbackProgress]);
    const knobRef = useRef(knob);
    knobRef.current = knob;

    const w = useSharedValue(0);
    const fraction = useSharedValue(selectedIndex);
    const pressProgress = useSharedValue(0);
    const panelOffset = useSharedValue(0);
    const indicatorOffsetX = useDerivedValue(() =>
        fraction.value * Math.max(w.value - indicatorInset * 2, 0) / count,
    );
    // The native TAB_LENS motion driver owns the lens's actual View translation.
    // Keep the React accent mask on `fraction` and let the native TAB_LENS motion
    // driver own selection travel. The portal only receives the separate 4dp
    // whole-panel deformation used while the user drags the bar.
    const containerScale = useDerivedValue(() => 1 + 16 / Math.max(w.value, 1) * pressProgress.value);
    const moved = useSharedValue(0);
    // Gesture.Race cancels Tap as soon as Pan activates. Keep this flag set
    // through finalization so Tap's cancellation callback cannot send a stale
    // release target after the Pan has taken ownership of the same native lens.
    const panActivated = useSharedValue(false);
    const startFraction = useSharedValue(0);
    const lastIndex = useRef(selectedIndex);
    const pendingGestureSelection = useRef<number | null>(null);
    const setNativeSelection = knob.setValue;

    React.useEffect(() => {
        lastIndex.current = selectedIndex;
        // The gesture already released this exact destination with its sampled
        // finger velocity. Re-sending it as a controlled-prop sync would replace
        // that native release spring with a zero-velocity spring.
        if (pendingGestureSelection.current === selectedIndex) {
            pendingGestureSelection.current = null;
            return;
        }
        pendingGestureSelection.current = null;
        fraction.value = withSpring(selectedIndex, SELECTION_SPRING);
        if (indicatorTravel > 0) {
            setNativeSelection(selectedIndex / (count - 1), indicatorTravel);
        }
    }, [count, fraction, indicatorTravel, selectedIndex, setNativeSelection]);

    const commit = useCallback((index: number) => {
        const clamped = Math.max(0, Math.min(count - 1, index));
        pendingGestureSelection.current = clamped;
        if (clamped !== lastIndex.current) {
            lastIndex.current = clamped;
            onSelect(clamped);
        }
    }, [count, onSelect]);

    const onLayout = (event: LayoutChangeEvent) => {
        const next = event.nativeEvent.layout.width;
        setWidth(next);
        w.value = next;
        barRef.current?.measureInWindow((left) => {
            barLeft.value = left;
        });
    };

    const beginNativeMotion = useCallback(() => {
        if (indicatorTravel <= 0) return;
        knobRef.current.begin(
            count > 1 ? (lastIndex.current / (count - 1)) * indicatorTravel : 0,
            Date.now(),
        );
    }, [count, indicatorTravel]);
    const dragNativeMotion = useCallback((indexFraction: number) => {
        if (indicatorTravel <= 0) return;
        knobRef.current.drag(indexFraction * indicatorTravel, Date.now());
    }, [indicatorTravel]);
    const releaseNativeMotion = useCallback((index: number) => {
        if (indicatorTravel <= 0) return;
        knobRef.current.release(
            count > 1 ? (index / (count - 1)) * indicatorTravel : 0,
            indicatorTravel,
        );
    }, [count, indicatorTravel]);

    const gesture = Gesture.Pan()
        .activeOffsetX([-4, 4])
        .failOffsetY([-12, 12])
        .shouldCancelWhenOutside(false)
        .onBegin((event) => {
            panActivated.value = false;
            moved.value = 0;
            startFraction.value = fraction.value;
            runOnJS(beginNativeMotion)();
        })
        .onStart(() => {
            panActivated.value = true;
            pressProgress.value = withSpring(1, PRESS_SPRING);
        })
        .onUpdate((event) => {
            moved.value = 1;
            const step = Math.max((w.value - indicatorInset * 2) / count, 1);
            const next = Math.max(0, Math.min(count - 1, startFraction.value + (event.translationX) / step));
            const offsetFraction = Math.max(-1, Math.min(1, event.translationX / (step * count)));
            const easeOut = 1 - Math.pow(1 - Math.abs(offsetFraction), 2);
            fraction.value = next;
            panelOffset.value = 4 * Math.sign(offsetFraction) * easeOut;
            runOnJS(dragNativeMotion)(count > 1 ? next / (count - 1) : 0);
        })
        .onFinalize(() => {
            if (moved.value === 1) {
                const next = Math.round(fraction.value);
                runOnJS(commit)(next);
                runOnJS(releaseNativeMotion)(next);
                fraction.value = withSpring(next, SELECTION_SPRING);
                panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
            }
            // Also release on a failed vertical/OS-cancelled gesture.
            pressProgress.value = withDelay(180, withSpring(0, PRESS_SPRING));
            moved.value = 0;
        });

    const tapGesture = Gesture.Tap()
        .maxDuration(300)
        .maxDistance(12)
        .onBegin(() => {
            pressProgress.value = withSpring(1, PRESS_SPRING);
        })
        .onEnd((event, success) => {
            if (!success) return;
            const step = Math.max((w.value - indicatorInset * 2) / count, 1);
            const localX = pointerXInView(event.absoluteX, barLeft.value, w.value);
            const index = Math.max(0, Math.min(count - 1, Math.floor((localX - indicatorInset) / step)));
            fraction.value = withSpring(index, SELECTION_SPRING);
            runOnJS(releaseNativeMotion)(index);
            runOnJS(commit)(index);
        })
        .onFinalize((_event, success) => {
            if (!success) {
                if (panActivated.value) {
                    // Pan's finalize owns releasing the press spring when the
                    // finger lifts; do not trigger a release while the drag runs.
                    return;
                }
                // A page scroll may cancel the tap before Pan becomes active. The
                // Pan finalizer normally owns this release, but keep the tap path
                // self-contained when the recognizer tree cancels it first.
                pressProgress.value = withDelay(180, withSpring(0, PRESS_SPRING));
                runOnJS(releaseNativeMotion)(lastIndex.current);
                return;
            }
            pressProgress.value = withDelay(180, withSpring(0, PRESS_SPRING));
        });

    const interactionGesture = Gesture.Race(gesture, tapGesture);

    const sourceContentMotionStyle = useAnimatedStyle(() => ({
        transform: [
            { translateX: panelOffset.value },
            { scaleX: containerScale.value },
            { scaleY: containerScale.value },
        ],
    }), [containerScale, panelOffset]);
    const activeMaskStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: indicatorOffsetX.value }],
    }), [indicatorOffsetX]);
    // The clipped accent row must keep the full tab-bar width while its mask
    // follows the selected cell. Without this counter-translation the row is
    // laid out at the mask's one-tab width: the selected cell is clipped away
    // and the glass indicator covers the black label with no blue copy beneath.
    const activeRowStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: -indicatorOffsetX.value }],
    }), [indicatorOffsetX]);
    const tabPressStyle = useAnimatedStyle(() => ({
        transform: [{ scale: 1 + 0.2 * pressProgress.value }],
    }), [pressProgress]);

    const selectTab = useCallback((index: number) => {
        fraction.value = withSpring(index, SELECTION_SPRING);
        releaseNativeMotion(index);
        commit(index);
    }, [commit, fraction, releaseNativeMotion]);
    const activeAccentCopy = width > 0 ? (
        <Animated.View
            pointerEvents="none"
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={StyleSheet.absoluteFillObject}
        >
            <Animated.View
                pointerEvents="none"
                style={[
                    {
                        position: 'absolute',
                        left: indicatorInset,
                        top: indicatorInset,
                        width: indicatorW,
                        height: height - indicatorInset * 2,
                        borderRadius: (height - indicatorInset * 2) / 2,
                        overflow: 'hidden',
                    },
                    activeMaskStyle,
                ]}
            >
                <Animated.View
                    style={[
                        {
                            width: Math.max(width - indicatorInset * 2, 0),
                            height: '100%',
                            flexDirection: 'row',
                        },
                        activeRowStyle,
                    ]}
                >
                    {items.map((item, index) => (
                        <Animated.View key={`accent-overlay-${item.label}-${index}`} style={[styles.tab, tabPressStyle]}>
                            <View style={styles.iconBox}>
                                {renderIcon
                                    ? renderIcon(index, true)
                                    : <FlightIcon size={24} color={accent} />}
                            </View>
                            <Text size={12} color={accent} style={styles.label}>{item.label}</Text>
                        </Animated.View>
                    ))}
                </Animated.View>
            </Animated.View>
        </Animated.View>
    ) : null;

    const tabPortalVisualContent = (
        <View
            pointerEvents="none"
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={StyleSheet.absoluteFillObject}
        >
            <View style={[StyleSheet.absoluteFillObject, { padding: indicatorInset, flexDirection: 'row' }]}>
                {items.map((item, index) => (
                    <Animated.View key={`base-${item.label}-${index}`} style={[styles.tab, tabPressStyle]}>
                        <View style={styles.iconBox}>
                            {renderIcon
                                ? renderIcon(index, false)
                                : <FlightIcon size={24} color={contentColor} />}
                        </View>
                        <Text size={12} color={contentColor} style={styles.label}>{item.label}</Text>
                    </Animated.View>
                ))}
            </View>
            {activeAccentCopy}
        </View>
    );
    const tabSourceVisualContent = (
        <Animated.View
            pointerEvents="none"
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={[StyleSheet.absoluteFillObject, sourceContentMotionStyle]}
        >
            {tabPortalVisualContent}
        </Animated.View>
    );
    const tabInteractionContent = (
        <View
            pointerEvents="box-none"
            accessible={false}
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={StyleSheet.absoluteFillObject}
        >
            {activeAccentCopy}
            <GestureDetector gesture={interactionGesture}>
                <View
                    pointerEvents="box-only"
                    style={StyleSheet.absoluteFillObject}
                />
            </GestureDetector>
        </View>
    );

    return (
        <Animated.View
            collapsable={false}
            accessibilityRole="tablist"
            accessibilityLabel={accessibilityLabel}
            ref={barRef}
            onLayout={onLayout}
            style={[{ height }, style]}
        >
                <GlassSurface
                    variant="control"
                    positioning="inFlow"
                    sampling="backdrop"
                    interactive={false}
                    pointerEvents="none"
                    portalContent={tabPortalVisualContent}
                    portalInteractionContent={tabInteractionContent}
                    portalTranslateX={panelOffset}
                    portalScaleX={containerScale}
                    portalScaleY={containerScale}
                    zIndex={1}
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
                >
                    {tabSourceVisualContent}
                </GlassSurface>
                {width > 0 ? (
                    <GlassSurface
                        variant="tabSelectionLens"
                        positioning="inFlow"
                        sampling="backdrop"
                        interactive={false}
                        pointerEvents="none"
                        portalTranslateX={panelOffset}
                        portalScaleX={containerScale}
                        portalScaleY={containerScale}
                        valueEvent={knob.valueEvent}
                        valueEventSink={knob.valueEventSink}
                        opticalProgress={pressProgress}
                        fallbackAnimatedStyle={fallbackIndicatorStyle}
                        zIndex={2}
                        materialOverrides={{
                            opticsModel: 'referenceParity',
                            referenceHighlightStyle: 'default',
                            referenceInteractionProfile: 'tab',
                            referenceDepthEffect: true,
                            radius: (height - indicatorInset * 2) / 2,
                            blurRadius: indicatorOptics?.blurRadius ?? 0,
                            refractionHeight: indicatorOptics?.refractionHeight ?? 10,
                            refractionAmount: indicatorOptics?.refractionAmount ?? -14,
                            saturation: indicatorOptics?.saturation ?? 1,
                            chromaticAberration: 1,
                            // Indicator edge, refraction, and shadows all settle to
                            // zero at rest, then grow on the reference press spring.
                            highlightAlpha: indicatorOptics?.highlightAlpha ?? 0.5,
                            highlightWidth: 0.5,
                            innerShadowStrength: 0.3,
                            shadowOpacity: 0.1,
                            shadowRadius: 24,
                            shadowOffsetY: 4,
                            surfaceColor: indicatorOptics?.surfaceColor ?? { light: 'rgba(0,0,0,0.1)', dark: 'rgba(255,255,255,0.1)' },
                        }}
                        style={{
                            position: 'absolute',
                            left: indicatorInset,
                            top: indicatorInset,
                            width: indicatorW,
                            height: height - indicatorInset * 2,
                            borderRadius: (height - indicatorInset * 2) / 2,
                        }}
                    />
                ) : null}
                <View
                    accessible={false}
                    pointerEvents="box-none"
                    style={styles.accessibilityTabs}
                >
                    {items.map((item, index) => (
                        <View
                            key={`accessibility-${item.label}-${index}`}
                            accessible
                            accessibilityRole="tab"
                            accessibilityLabel={item.label}
                            accessibilityState={{ selected: index === selectedIndex }}
                            accessibilityActions={[{ name: 'activate', label: 'Select tab' }]}
                            onAccessibilityAction={(event) => {
                                if (event.nativeEvent.actionName === 'activate') selectTab(index);
                            }}
                            pointerEvents="box-none"
                            style={styles.accessibilityTab}
                        />
                    ))}
                </View>
        </Animated.View>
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
    accessibilityTabs: {
        ...StyleSheet.absoluteFillObject,
        flexDirection: 'row',
        opacity: 0.01,
    },
    accessibilityTab: {
        flex: 1,
    },
});
