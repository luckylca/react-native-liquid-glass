import React, { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import type { LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { runOnJS, useAnimatedStyle, useDerivedValue, useSharedValue, withSpring } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { useTheme } from '../theme';
import { pointerXInView } from '../pointerGeometry';

/**
 * Liquid Glass tab bar — pinned reference `LiquidBottomTabs`.
 *
 * The reference builds three layers out of the same content:
 *
 *   1. a glass capsule (64dp, 4dp padding) that samples the scene,
 *   2. an invisible copy of the tab row tinted with the accent colour, recorded as a
 *      layer so the lens can sample *content* rather than the wallpaper,
 *   3. the selection lens (56dp tall, one tab wide) which samples the combination of
 *      the scene and that recorded row, so the accent icon under it is magnified and
 *      refracted instead of being painted on top of glass.
 *
 * That third layer is what makes the icon look like it is *inside* the glass. Stacking
 * a second icon above an already-drawn one is the tempting shortcut and produces a
 * ghost: the plain icon keeps showing through at the lens's edges because the tinted
 * copy is opaque only where the lens happens to cover it.
 *
 * The lens offset is `index * tabWidth` in the reference, so the fraction the driver
 * integrates is `index / (count - 1)` and its track length is `tabWidth * (count - 1)`.
 * TAB_LENS already publishes `value * trackLength` with no half-knob offset, so the
 * geometry needs no special casing here.
 */
export interface GlassTabItem {
    label: string;
    icon?: (active: boolean, color: string) => React.ReactNode;
}

export interface GlassTabBarProps {
    items: GlassTabItem[];
    /** Controlled index. */
    index?: number;
    defaultIndex?: number;
    onSelect?: (index: number) => void;
    /** Outer capsule height, matching the reference's 64dp. */
    height?: number;
    /** Padding between the capsule and the content, the reference's 4dp. */
    inset?: number;
    style?: StyleProp<ViewStyle>;
    accentColor?: string;
    containerColor?: string;
    accessibilityLabel?: string;
}

/** Reference `LiquidBottomTabs`: 0xFF0088FF light, 0xFF0091FF dark. */
const ACCENT_LIGHT = '#0088FF';
const ACCENT_DARK = '#0091FF';
/** Reference container: 0xFFFAFAFA @ 0.4 light, 0xFF121212 @ 0.4 dark. */
const CONTAINER_LIGHT = 'rgba(250,250,250,0.4)';
const CONTAINER_DARK = 'rgba(18,18,18,0.4)';
const VALUE_SPRING = { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 };
const PRESS_SPRING = { damping: 2 * Math.sqrt(1000), stiffness: 1000, mass: 1 };

export const GlassTabBar = memo(function GlassTabBar({
    items,
    index,
    defaultIndex = 0,
    onSelect,
    height = 64,
    inset = 4,
    style,
    accentColor,
    containerColor,
    accessibilityLabel,
}: GlassTabBarProps) {
    const theme = useTheme();
    const isDark = theme.dark;
    const accent = accentColor ?? (isDark ? ACCENT_DARK : ACCENT_LIGHT);
    const container = containerColor ?? (isDark ? CONTAINER_DARK : CONTAINER_LIGHT);
    const contentColor = isDark ? 'rgba(255,255,255,0.92)' : 'rgba(0,0,0,0.88)';

    const count = Math.max(items.length, 1);
    const controlled = index !== undefined;
    const [internal, setInternal] = useState(() =>
        Math.max(0, Math.min(count - 1, defaultIndex)));
    const current = Math.max(0, Math.min(count - 1, controlled ? index : internal));
    const currentRef = useRef(current);
    currentRef.current = current;

    const [width, setWidth] = useState(0);
    const lensHeight = height - inset * 2;
    // The content row is inset by `inset` on each side, so the tabs divide that width.
    const rowWidth = Math.max(0, width - inset * 2);
    const tabWidth = count > 0 ? rowWidth / count : 0;
    // `index` runs 0..count-1; the driver integrates a 0..1 fraction. Travel is the
    // distance between the first and last lens origin.
    const travel = Math.max(0, tabWidth * (count - 1));
    // Read post-layout geometry in the JS callbacks below; gesture worklets never
    // access this React ref directly.
    const geometry = useRef({ rowWidth, tabWidth, travel });
    geometry.current = { rowWidth, tabWidth, travel };

    const knob = useGlassKnobMotion(
        count > 1 ? current / (count - 1) : 0,
        travel,
    );
    const fallbackLensStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: knob.fallbackProgress.value * travel }],
    }), [knob.fallbackProgress, travel]);
    const pendingGestureSelection = useRef<number | null>(null);
    const barW = useSharedValue(0);
    const fraction = useSharedValue(current);
    const pressProgress = useSharedValue(0);
    const panelOffset = useSharedValue(0);
    const startFraction = useSharedValue(current);
    const indicatorOffsetX = useDerivedValue(() =>
        fraction.value * Math.max(barW.value - inset * 2, 0) / count,
    );
    const containerScale = useDerivedValue(() => 1 + 16 / Math.max(barW.value, 1) * pressProgress.value);
    const containerAnimatedStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: panelOffset.value }, { scale: containerScale.value }],
    }), [containerScale, panelOffset]);
    const activeMaskStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: indicatorOffsetX.value }],
    }), [indicatorOffsetX]);
    const activeRowStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: -indicatorOffsetX.value }],
    }), [indicatorOffsetX]);
    const tabPressStyle = useAnimatedStyle(() => ({
        transform: [{ scale: 1 + 0.2 * pressProgress.value }],
    }), [pressProgress]);
    const tapPulseTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
    const clearTapPulse = useCallback(() => {
        if (tapPulseTimerRef.current) {
            clearTimeout(tapPulseTimerRef.current);
            tapPulseTimerRef.current = null;
        }
    }, []);
    useEffect(() => () => clearTapPulse(), [clearTapPulse]);

    const commit = useCallback((next: number) => {
        const clamped = Math.max(0, Math.min(count - 1, next));
        pendingGestureSelection.current = clamped;
        if (!controlled) setInternal(clamped);
        if (clamped !== currentRef.current) onSelect?.(clamped);
    }, [controlled, count, onSelect]);
    const commitRef = useRef(commit);
    commitRef.current = commit;
    const knobRef = useRef(knob);
    knobRef.current = knob;

    const barRef = useRef<View>(null);
    const barLeftRef = useRef(0);
    const barLeft = useSharedValue(0);

    const onLayout = useCallback((event: LayoutChangeEvent) => {
        const nextWidth = event.nativeEvent.layout.width;
        setWidth(nextWidth);
        barW.value = nextWidth;
        barRef.current?.measureInWindow((left) => {
            barLeftRef.current = left;
            barLeft.value = left;
        });
    }, [barLeft, barW]);

    // Re-aim the spring when the selected index or the geometry changes. Keying on
    // travel as well means the lens lands in the right place once layout runs, instead
    // of being told to travel 0 and never corrected — the failure the slider hit.
    const setKnobValue = knob.setValue;
    React.useEffect(() => {
        // A tap/drag has already sent its release/glide target to the driver
        // and animated `fraction`. Suppress duplicate controlled re-sync.
        if (pendingGestureSelection.current === current) {
            pendingGestureSelection.current = null;
            return;
        }
        pendingGestureSelection.current = null;
        fraction.value = withSpring(current, VALUE_SPRING);
        if (travel > 0) {
            setKnobValue(current / (count - 1), travel);
        }
    }, [current, count, fraction, travel, setKnobValue]);

    const lastX = useSharedValue(0);
    const gestureFinished = useSharedValue(false);
    const panActivated = useSharedValue(false);

    const beginPointer = useCallback((fractionAtDown: number) => {
        clearTapPulse();
        const { rowWidth: row, travel: currentTravel } = geometry.current;
        if (row <= 0 || currentTravel <= 0) return;
        const clamped = Math.max(0, Math.min(count - 1, fractionAtDown));
        knobRef.current.begin(count > 1 ? (clamped / (count - 1)) * currentTravel : 0, Date.now());
    }, [clearTapPulse, count]);
    const dragPointer = useCallback((nextFraction: number) => {
        const { rowWidth: row, tabWidth: tab, travel: currentTravel } = geometry.current;
        if (row <= 0 || tab <= 0) return;
        const clamped = Math.max(0, Math.min(count - 1, nextFraction));
        knobRef.current.drag(count > 1 ? (clamped / (count - 1)) * currentTravel : 0, Date.now());
        commitRef.current(indexForTabPosition(clamped * tab, tab, count));
    }, [count]);
    const releaseToIndex = useCallback((next: number) => {
        clearTapPulse();
        const { rowWidth: row, travel: currentTravel } = geometry.current;
        if (row <= 0 || currentTravel <= 0) return;
        knobRef.current.release(
            count > 1 ? (next / (count - 1)) * currentTravel : 0,
            currentTravel,
        );
    }, [clearTapPulse, count]);
    const triggerTapPulse = useCallback((next: number) => {
        clearTapPulse();
        const { travel: currentTravel } = geometry.current;
        const targetTravel = count > 1 ? (next / (count - 1)) * currentTravel : 0;
        if (currentTravel > 0) {
            knobRef.current.glidePressed(targetTravel, currentTravel);
        }
        tapPulseTimerRef.current = setTimeout(() => {
            tapPulseTimerRef.current = null;
            pressProgress.value = withSpring(0, PRESS_SPRING);
            if (geometry.current.travel > 0) {
                knobRef.current.release(targetTravel, geometry.current.travel);
            }
        }, 160);
    }, [clearTapPulse, count, pressProgress]);

    const gesture = useMemo(() => {
        const pan = Gesture.Pan()
            .activeOffsetX([-4, 4])
            .failOffsetY([-12, 12])
            .shouldCancelWhenOutside(false)
            .onBegin((event) => {
                gestureFinished.value = false;
                panActivated.value = false;
                startFraction.value = fraction.value;
                lastX.value = event.absoluteX;
                pressProgress.value = withSpring(1, PRESS_SPRING);
                runOnJS(beginPointer)(fraction.value);
            })
            .onStart(() => {
                panActivated.value = true;
                pressProgress.value = withSpring(1, PRESS_SPRING);
            })
            .onUpdate((event) => {
                lastX.value = event.absoluteX;
                const step = Math.max((barW.value - inset * 2) / count, 1);
                const next = Math.max(0, Math.min(count - 1, startFraction.value + event.translationX / step));
                const offsetFraction = Math.max(-1, Math.min(1, event.translationX / (step * count)));
                const easeOut = 1 - Math.pow(1 - Math.abs(offsetFraction), 2);
                fraction.value = next;
                panelOffset.value = 4 * Math.sign(offsetFraction) * easeOut;
                runOnJS(dragPointer)(next);
            })
            .onEnd((event, success) => {
                gestureFinished.value = true;
                lastX.value = event.absoluteX;
                const step = Math.max((barW.value - inset * 2) / count, 1);
                const projected = success
                    ? Math.max(0, Math.min(count - 1, fraction.value + (event.velocityX / step) * 0.08))
                    : fraction.value;
                const next = Math.round(projected);
                fraction.value = withSpring(next, VALUE_SPRING);
                panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                pressProgress.value = withSpring(0, PRESS_SPRING);
                runOnJS(commit)(next);
                runOnJS(releaseToIndex)(next);
            })
            .onFinalize(() => {
                if (panActivated.value && !gestureFinished.value) {
                    gestureFinished.value = true;
                    const next = Math.round(fraction.value);
                    fraction.value = withSpring(next, VALUE_SPRING);
                    panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                    pressProgress.value = withSpring(0, PRESS_SPRING);
                    runOnJS(commit)(next);
                    runOnJS(releaseToIndex)(next);
                }
            });

        const tap = Gesture.Tap()
            .maxDistance(12)
            .maxDuration(60_000)
            .onEnd((event, success) => {
                if (!success || gestureFinished.value) return;
                gestureFinished.value = true;
                const step = Math.max((barW.value - inset * 2) / count, 1);
                const localX = pointerXInView(event.absoluteX, barLeft.value, barW.value);
                const next = Math.max(0, Math.min(count - 1, Math.floor((localX - inset) / step)));
                fraction.value = withSpring(next, VALUE_SPRING);
                panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                pressProgress.value = withSpring(1, PRESS_SPRING);
                runOnJS(commit)(next);
                runOnJS(triggerTapPulse)(next);
            })
            .onFinalize((_event, success) => {
                if (!success && !panActivated.value && !gestureFinished.value) {
                    gestureFinished.value = true;
                    const next = currentRef.current;
                    fraction.value = withSpring(next, VALUE_SPRING);
                    panelOffset.value = withSpring(0, { damping: 34.64, stiffness: 300, mass: 1 });
                    pressProgress.value = withSpring(0, PRESS_SPRING);
                    runOnJS(releaseToIndex)(next);
                }
            });

        return Gesture.Race(pan, tap);
    }, [barLeft, barW, beginPointer, commit, count, dragPointer, fraction, gestureFinished, inset, lastX, panActivated, panelOffset, pressProgress, releaseToIndex, startFraction, triggerTapPulse]);

    const renderRow = (color: string, activeColor: string, exposeTabs = false) => (
        <View style={styles.row}>
            {items.map((item, i) => (
                <Animated.View
                    key={`${item.label}-${i}`}
                    accessible={exposeTabs}
                    accessibilityRole={exposeTabs ? 'tab' : undefined}
                    accessibilityLabel={exposeTabs ? item.label : undefined}
                    accessibilityState={exposeTabs ? { selected: i === current } : undefined}
                    accessibilityActions={exposeTabs ? [{ name: 'activate', label: 'Select tab' }] : undefined}
                    onAccessibilityAction={exposeTabs
                        ? (event) => {
                            if (event.nativeEvent.actionName === 'activate') {
                                commit(i);
                                triggerTapPulse(i);
                            }
                        }
                        : undefined}
                    style={[styles.tab, tabPressStyle]}
                >
                    <View style={styles.icon}>
                        {item.icon
                            ? item.icon(i === current, i === current ? activeColor : color)
                            : null}
                    </View>
                    <Text numberOfLines={1} style={[styles.label, { color: i === current ? activeColor : color }]}>
                        {item.label}
                    </Text>
                </Animated.View>
            ))}
        </View>
    );

    return (
        <GestureDetector gesture={gesture}>
            <Animated.View
                ref={barRef}
                onLayout={onLayout}
                collapsable={false}
                accessibilityRole="tablist"
                accessibilityLabel={accessibilityLabel}
                style={[{ height }, style, containerAnimatedStyle]}
            >
                {/* 1. The capsule that samples the scene. Each glass is wrapped in a
                    pass-through View: a GlassSurface's own `pointerEvents` reaches the
                    native view, but its inline wrapper still occupies the touch area and
                    would sit between this bar's detector and the finger. */}
                <View pointerEvents="none" style={StyleSheet.absoluteFill}>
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
                        surfaceColor: { light: container, dark: container },
                    }}
                    style={[StyleSheet.absoluteFill, { borderRadius: height / 2 }]}
                />
                </View>

                {/* 2. The plain content row. Visible everywhere except under the lens,
                    where the accent copy below takes over. */}
                <View
                    pointerEvents="none"
                    style={{
                        position: 'absolute',
                        left: inset,
                        right: inset,
                        top: inset,
                        bottom: inset,
                    }}
                >
                    {renderRow(contentColor, contentColor, true)}
                </View>

                {/* 3. The selection lens. Its contents are the same row, tinted with the
                    accent colour and clipped to the lens, so the icon inside the glass is
                    the tinted copy rather than a second icon painted on top. */}
                {/* The accent copy rides with the selection, exactly like the
                    reference's lens Box: the clip translates by value * tabWidth and the
                    row inside counter-translates, so the accent glyphs stay registered
                    with the plain row while only the selected one is visible — through
                    the travelling glass above it. */}
                <Animated.View
                    pointerEvents="none"
                    style={[
                        {
                            position: 'absolute',
                            left: inset,
                            top: inset,
                            width: tabWidth || 0,
                            height: lensHeight,
                            borderRadius: lensHeight / 2,
                            overflow: 'hidden',
                        },
                        activeMaskStyle,
                    ]}
                >
                    <Animated.View
                        style={[
                            {
                                position: 'absolute',
                                left: 0,
                                top: 0,
                                width: rowWidth,
                                height: lensHeight,
                            },
                            activeRowStyle,
                        ]}
                    >
                        {renderRow(accent, accent)}
                    </Animated.View>
                </Animated.View>

                {/* 4. The travelling glass itself: it refracts the scene and the accent
                    row beneath it, and the driver owns its offset. No wrapper clip here:
                    a clip at the resting tab discarded the glass's pixels the moment the
                    driver translated it — measured on device, the accent copy showed
                    through at the origin tab while the glass itself vanished. */}
                <GlassSurface
                    variant="tabSelectionLens"
                    positioning="inFlow"
                    sampling="backdrop"
                    interactive={false}
                    pointerEvents="none"
                    valueEvent={knob.valueEvent}
                    valueEventSink={knob.valueEventSink}
                    opticalProgress={pressProgress}
                    fallbackAnimatedStyle={fallbackLensStyle}
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'default',
                        referenceInteractionProfile: 'tab',
                        referenceDepthEffect: true,
                        radius: lensHeight / 2,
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
                        // Reference lens veil: black @ 0.1 in light, white @ 0.1 in dark,
                        // faded to nothing as the press builds. An opaque surface colour
                        // with a partial tint alpha painted a solid capsule instead.
                        surfaceColor: {
                            light: 'rgba(0,0,0,0.10)',
                            dark: 'rgba(255,255,255,0.10)',
                        },
                    }}
                    style={{
                        position: 'absolute',
                        // The native value driver translates this surface from the
                        // first tab to the selected tab. Applying `lensLeft` here as
                        // well doubled every non-zero selection offset.
                        left: inset,
                        top: inset,
                        width: tabWidth || 0,
                        height: lensHeight,
                        borderRadius: lensHeight / 2,
                    }}
                />

            </Animated.View>
        </GestureDetector>
    );
});
GlassTabBar.displayName = 'GlassTabBar';

function indexForTabPosition(localX: number, tabWidth: number, count: number) {
    return Math.max(0, Math.min(count - 1, Math.round(localX / tabWidth - 0.5)));
}

const styles = StyleSheet.create({
    row: {
        flexDirection: 'row',
        alignItems: 'center',
        height: '100%',
    },
    tab: {
        flex: 1,
        alignItems: 'center',
        justifyContent: 'center',
        gap: 2,
    },
    icon: {
        height: 24,
        alignItems: 'center',
        justifyContent: 'center',
    },
    label: {
        fontSize: 11,
        fontWeight: '500',
    },
});
