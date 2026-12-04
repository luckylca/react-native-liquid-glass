import { useTheme } from '../theme';
import { Text } from '../primitives/Text';
import React, { memo, useCallback, useId, useMemo, useRef, useState } from 'react';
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
import {
    GlassSurface,
    RouteGlassCaptureScope,
    RouteGlassCaptureSource,
    useGlassInsideCaptureScope,
    useGlassSamplingProviderId,
} from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { pointerXInView } from '../pointerGeometry';
import type { GlassMaterialTokens } from '../types';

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
 * The public floating GlassTabBar delegates to this same renderer, so the
 * catalog and consuming applications share the material and motion model.
 */
export interface ReferenceTabBarItem {
    label: string;
}

export interface ReferenceTabBarProps {
    items: ReferenceTabBarItem[];
    selected: number;
    onSelect: (index: number) => void;
    /** Kept separate from taps so a drag cannot enter an app's double-tap path. */
    onSelectFromDrag?: (index: number) => void;
    onReselect?: (index: number) => void;
    /** Container height; the reference uses 64dp. */
    height?: number;
    /** Indicator inset from the container edge; the reference uses 4dp. */
    indicatorInset?: number;
    renderIcon?: (index: number, active: boolean) => ReactNode;
    renderItem?: (index: number, active: boolean) => ReactNode;
    style?: StyleProp<ViewStyle>;
    accessibilityLabel?: string;
    accessibilityHint?: string;
    /** Preserve a caller's route scene when this control is mounted in an overlay. */
    samplingProviderIdOverride?: string | null;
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
const VALUE_SPRING = { damping: 63.25, stiffness: 1000, mass: 1 };
const PRESS_SPRING = { damping: 63.25, stiffness: 1000, mass: 1 };

export const ReferenceTabBar = memo(function ReferenceTabBar({
    items,
    selected,
    onSelect,
    onSelectFromDrag,
    onReselect,
    height = DEFAULT_HEIGHT,
    indicatorInset = DEFAULT_INSET,
    renderIcon,
    renderItem,
    style,
    accessibilityLabel,
    accessibilityHint,
    samplingProviderIdOverride,
    indicatorOptics,
}: ReferenceTabBarProps) {
    const theme = useTheme();
    const dark = theme.dark;
    const tabScopeId = useId();
    // An inline bar is part of its enclosing route's recorded content. Its
    // private accented scene must not sample that ancestor RenderNode back
    // into itself. Floating bars live outside that source and can keep live
    // route sampling; an explicit override retains that overlay contract.
    const insideCapture = useGlassInsideCaptureScope();
    const inheritedSceneId = useGlassSamplingProviderId(insideCapture ? 'themeBackdrop' : 'routeScene');
    const parentSceneId = samplingProviderIdOverride ?? inheritedSceneId;
    const [width, setWidth] = useState(0);
    const [interacting, setInteracting] = useState(false);
    const settleTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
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
    const containerScale = useDerivedValue(() => 1 + 16 / Math.max(w.value, 1) * pressProgress.value);
    const moved = useSharedValue(0);
    const gestureFinished = useSharedValue(false);
    const panActivated = useSharedValue(false);
    const startFraction = useSharedValue(0);
    const lastIndex = useRef(selectedIndex);
    const pendingGestureSelection = useRef<number | null>(null);
    const tapPulseTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
    const setNativeSelection = knob.setValue;

    const clearTapPulse = useCallback(() => {
        if (tapPulseTimerRef.current) {
            clearTimeout(tapPulseTimerRef.current);
            tapPulseTimerRef.current = null;
        }
    }, []);

    const beginCaptureWindow = useCallback(() => {
        if (settleTimerRef.current) {
            clearTimeout(settleTimerRef.current);
            settleTimerRef.current = null;
        }
        setInteracting(true);
    }, []);

    const endCaptureWindow = useCallback((holdMs = 450) => {
        if (settleTimerRef.current) clearTimeout(settleTimerRef.current);
        settleTimerRef.current = setTimeout(() => {
            settleTimerRef.current = null;
            setInteracting(false);
        }, holdMs);
    }, []);

    React.useEffect(() => () => {
        if (settleTimerRef.current) clearTimeout(settleTimerRef.current);
        if (tapPulseTimerRef.current) clearTimeout(tapPulseTimerRef.current);
    }, []);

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
        fraction.value = withSpring(selectedIndex, VALUE_SPRING);
        if (indicatorTravel > 0) {
            setNativeSelection(count > 1 ? selectedIndex / (count - 1) : 0, indicatorTravel);
        }
    }, [count, fraction, indicatorTravel, selectedIndex, setNativeSelection]);

    const commit = useCallback((index: number, fromDrag = false) => {
        const clamped = Math.max(0, Math.min(count - 1, index));
        if (clamped !== lastIndex.current) {
            pendingGestureSelection.current = clamped;
            lastIndex.current = clamped;
            (fromDrag && onSelectFromDrag ? onSelectFromDrag : onSelect)(clamped);
        } else {
            pendingGestureSelection.current = null;
            if (!fromDrag) onReselect?.(clamped);
        }
    }, [count, onSelect, onSelectFromDrag, onReselect]);

    const onLayout = (event: LayoutChangeEvent) => {
        const next = event.nativeEvent.layout.width;
        setWidth(next);
        w.value = next;
        barRef.current?.measureInWindow((left) => {
            barLeft.value = left;
        });
    };

    const beginNativeMotionAt = useCallback((normalizedFraction: number) => {
        clearTapPulse();
        if (indicatorTravel <= 0) return;
        const clamped = Math.max(0, Math.min(1, normalizedFraction));
        knobRef.current.begin(
            clamped * indicatorTravel,
            Date.now(),
        );
    }, [clearTapPulse, indicatorTravel]);
    const dragNativeMotion = useCallback((indexFraction: number) => {
        if (indicatorTravel <= 0) return;
        knobRef.current.drag(indexFraction * indicatorTravel, Date.now());
    }, [indicatorTravel]);
    const releaseNativeMotion = useCallback((index: number) => {
        clearTapPulse();
        if (indicatorTravel <= 0) return;
        knobRef.current.release(
            count > 1 ? (index / (count - 1)) * indicatorTravel : 0,
            indicatorTravel,
        );
    }, [clearTapPulse, count, indicatorTravel]);
    const triggerTapPulseMotion = useCallback((index: number) => {
        clearTapPulse();
        const targetTravel = count > 1 ? (index / (count - 1)) * indicatorTravel : 0;
        if (indicatorTravel > 0) {
            knobRef.current.glidePressed(targetTravel, indicatorTravel);
        }
        tapPulseTimerRef.current = setTimeout(() => {
            tapPulseTimerRef.current = null;
            pressProgress.value = withSpring(0, PRESS_SPRING);
            if (indicatorTravel > 0) {
                knobRef.current.release(targetTravel, indicatorTravel);
            }
            endCaptureWindow(360);
        }, 160);
    }, [clearTapPulse, count, endCaptureWindow, indicatorTravel, pressProgress]);

    const interactionGesture = useMemo(() => {
        // `pan` owns touch-down (`onBegin`), while `tap` owns non-drag release
        // and fallback cancellation (`!panActivated`). Keeping `pan.onFinalize`
        // gated on `panActivated` avoids RNGH racing `pan` failure before
        // `tap.onEnd` and silently dropping clicks.
        const pan = Gesture.Pan()
            .activeOffsetX([-4, 4])
            .failOffsetY([-12, 12])
            .shouldCancelWhenOutside(false)
            .onBegin(() => {
                gestureFinished.value = false;
                panActivated.value = false;
                moved.value = 0;
                startFraction.value = fraction.value;
                pressProgress.value = withSpring(1, PRESS_SPRING);
                runOnJS(beginCaptureWindow)();
                runOnJS(beginNativeMotionAt)(count > 1 ? fraction.value / (count - 1) : 0);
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
            .onEnd((event, success) => {
                gestureFinished.value = true;
                const step = Math.max((w.value - indicatorInset * 2) / count, 1);
                const next = success
                    ? Math.round(Math.max(0, Math.min(count - 1, fraction.value + (event.velocityX / step) * 0.08)))
                    : selectedIndex;
                fraction.value = withSpring(next, VALUE_SPRING);
                panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                pressProgress.value = withSpring(0, PRESS_SPRING);
                moved.value = 0;
                if (success) runOnJS(commit)(next, true);
                runOnJS(releaseNativeMotion)(next);
                runOnJS(endCaptureWindow)(450);
            })
            .onFinalize(() => {
                if (panActivated.value && !gestureFinished.value) {
                    gestureFinished.value = true;
                    const next = selectedIndex;
                    fraction.value = withSpring(next, VALUE_SPRING);
                    panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                    pressProgress.value = withSpring(0, PRESS_SPRING);
                    moved.value = 0;
                    runOnJS(releaseNativeMotion)(next);
                    runOnJS(endCaptureWindow)(450);
                }
            });

        const tap = Gesture.Tap()
            .maxDuration(60_000)
            .maxDistance(12)
            .onEnd((event, success) => {
                if (!success || gestureFinished.value) return;
                gestureFinished.value = true;
                const step = Math.max((w.value - indicatorInset * 2) / count, 1);
                const localX = pointerXInView(event.absoluteX, barLeft.value, w.value);
                const index = Math.max(0, Math.min(count - 1, Math.floor((localX - indicatorInset) / step)));
                fraction.value = withSpring(index, VALUE_SPRING);
                panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                pressProgress.value = withSpring(0, PRESS_SPRING);
                runOnJS(commit)(index);
                runOnJS(releaseNativeMotion)(index);
                runOnJS(endCaptureWindow)(450);
            })
            .onFinalize((_event, success) => {
                if (!success && !panActivated.value && !gestureFinished.value) {
                    gestureFinished.value = true;
                    const next = Math.round(fraction.value);
                    fraction.value = withSpring(next, VALUE_SPRING);
                    panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                    pressProgress.value = withSpring(0, PRESS_SPRING);
                    moved.value = 0;
                    runOnJS(releaseNativeMotion)(next);
                    runOnJS(endCaptureWindow)(360);
                }
            });

        return Gesture.Race(pan, tap);
    }, [barLeft, beginCaptureWindow, beginNativeMotionAt, commit, count, dragNativeMotion, endCaptureWindow, fraction, gestureFinished, indicatorInset, moved, panActivated, panelOffset, pressProgress, releaseNativeMotion, selectedIndex, startFraction, triggerTapPulseMotion, w]);

    const selectTab = useCallback((index: number) => {
        beginCaptureWindow();
        pressProgress.value = withSpring(1, PRESS_SPRING);
        fraction.value = withSpring(index, VALUE_SPRING);
        commit(index);
        triggerTapPulseMotion(index);
    }, [beginCaptureWindow, commit, fraction, pressProgress, triggerTapPulseMotion]);

    // Every cell in the private scene is always accented; selection only moves
    // its consumer lens. A selection is not a source revision and must not
    // force a fresh full recording on the same frame as the page switch.
    const sceneRevision = `${width}:${height}:${dark ? 'd' : 'l'}:${items.map((item) => item.label).join('|')}`;
    const tabPressStyle = useAnimatedStyle(() => ({
        transform: [{ scale: 1 + 0.2 * pressProgress.value }],
    }), [pressProgress]);
    const containerMaterial = useMemo<Partial<GlassMaterialTokens>>(() => ({
        opticsModel: 'referenceParity', referenceHighlightStyle: 'default', referenceDepthEffect: true,
        radius: height / 2, blurRadius: 8, refractionHeight: 24, refractionAmount: -24,
        saturation: 1.5, chromaticAberration: 0, highlightAlpha: 0.5, highlightWidth: 0.5,
        innerShadowStrength: 0, shadowOpacity: 0.1, shadowRadius: 24, shadowOffsetY: 4,
        surfaceColor: { light: containerColor, dark: containerColor },
    }), [containerColor, height]);
    const renderTabRow = (tinted: boolean) => (
        <View pointerEvents="none" accessible={false} accessibilityElementsHidden importantForAccessibility="no-hide-descendants"
            style={[StyleSheet.absoluteFill, { padding: indicatorInset, flexDirection: 'row' }]}>
            {items.map((item, index) => (
                <Animated.View key={`${item.label}-${index}`} style={[styles.tab, tinted ? tabPressStyle : undefined]}>
                    {renderItem ? renderItem(index, tinted) : <>
                    <View style={styles.iconBox}>
                        {renderIcon ? renderIcon(index, tinted) : <FlightIcon size={24} color={tinted ? accent : contentColor} />}
                    </View>
                    <Text size={12} color={tinted ? accent : contentColor} style={styles.label}>{item.label}</Text>
                    </>}
                </Animated.View>
            ))}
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
            <RouteGlassCaptureScope scopeId={tabScopeId}>
                <RouteGlassCaptureSource
                    captureMode={interacting ? 'livePassThrough' : 'oneShotPassThrough'}
                    captureOnly
                    underlayProviderId={parentSceneId}
                    sourceRevision={sceneRevision}
                    style={{ borderRadius: height / 2 }}
                >
                    {/* This complete tinted row belongs only to the sampled scene.
                        The visible opaque backdrop body below covers it on screen;
                        the travelling lens alone reads it through this provider. */}
                    <GlassSurface
                        variant="control"
                        positioning="inFlow"
                        sampling="backdrop"
                        providerIdOverride={parentSceneId}
                        inlineBackdrop
                        pointerEvents="none"
                        portalTranslateX={panelOffset}
                        portalScaleX={containerScale}
                        portalScaleY={containerScale}
                        materialOverrides={containerMaterial}
                        style={[StyleSheet.absoluteFill, { borderRadius: height / 2 }]}
                    >
                        {renderTabRow(true)}
                    </GlassSurface>
                </RouteGlassCaptureSource>
                <GlassSurface
                    variant="control"
                    positioning="inFlow"
                    sampling="backdrop"
                    providerIdOverride={parentSceneId}
                    inlineBackdrop
                    pointerEvents="none"
                    portalTranslateX={panelOffset}
                    portalScaleX={containerScale}
                    portalScaleY={containerScale}
                    materialOverrides={containerMaterial}
                    style={[StyleSheet.absoluteFill, { borderRadius: height / 2 }]}
                >
                    {renderTabRow(false)}
                </GlassSurface>
                    {width > 0 ? (
                        <CapturedTabConsumer>{(providerId) => (
                        <GlassSurface
                            variant="tabSelectionLens"
                            positioning="inFlow"
                            sampling="backdrop"
                            providerIdOverride={providerId}
                            inlineBackdrop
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
                        )}</CapturedTabConsumer>
                    ) : null}
            </RouteGlassCaptureScope>
            <GestureDetector gesture={interactionGesture}>
                <View
                    pointerEvents="box-only"
                    collapsable={false}
                    style={StyleSheet.absoluteFill}
                />
            </GestureDetector>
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
                        accessibilityHint={accessibilityHint}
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

// The indicator is a sibling of the capture source, so it can safely sample
// that source inline. Give the consumer its own context identity to keep the
// generic self-sampling guard active without portaling the lens behind a
// floating bar's opaque body.
function CapturedTabConsumer({ children }: { children: (providerId: string) => ReactNode }) {
    const providerId = useGlassSamplingProviderId('routeScene');
    return <RouteGlassCaptureScope scopeId="selection-consumer">{children(providerId ?? '')}</RouteGlassCaptureScope>;
}

const styles = StyleSheet.create({
    tab: {
        flex: 1,
        alignItems: 'center',
        justifyContent: 'center',
    },
    // 28dp icon layout box with a centred 24dp glyph, then a 2dp gap and
    // a 14dp line box for the 12sp label; the group is centred in 56dp.
    iconBox: {
        position: 'absolute',
        top: 6,
        width: 28,
        height: 28,
        alignItems: 'center',
        justifyContent: 'center',
    },
    label: {
        position: 'absolute',
        top: 36,
        textAlign: 'center',
        lineHeight: 14,
        includeFontPadding: false,
    },
    accessibilityTabs: {
        ...StyleSheet.flatten(StyleSheet.absoluteFill),
        flexDirection: 'row',
        opacity: 0.01,
    },
    accessibilityTab: {
        flex: 1,
    },
});
