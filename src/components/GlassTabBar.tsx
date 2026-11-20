import React, { memo, useCallback, useMemo, useRef, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import type { LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import { runOnJS, useSharedValue } from 'react-native-reanimated';
import { GlassSurface } from '../GlassSurface';
import { useGlassKnobMotion } from '../useGlassKnobMotion';
import { useTheme } from '../theme';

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

    const count = items.length;
    const controlled = index !== undefined;
    const [internal, setInternal] = useState(() =>
        Math.max(0, Math.min(count - 1, defaultIndex)));
    const current = Math.max(0, Math.min(count - 1, controlled ? index : internal));
    const currentRef = useRef(current);
    currentRef.current = current;

    const [width, setWidth] = useState(0);
    const widthRef = useRef(width);
    widthRef.current = width;

    const lensHeight = height - inset * 2;
    // The content row is inset by `inset` on each side, so the tabs divide that width.
    const rowWidth = Math.max(0, width - inset * 2);
    const tabWidth = count > 0 ? rowWidth / count : 0;
    // The gesture is created once and its callbacks close over these numbers, so they
    // must be read through refs. Captured by value they are the pre-layout zeros and
    // every release computed index 0 — which is why the first tab never changed.
    const geometry = useRef({ rowWidth, tabWidth });
    geometry.current = { rowWidth, tabWidth };
    // `index` runs 0..count-1; the driver integrates a 0..1 fraction. Travel is the
    // distance between the first and last lens origin.
    const travel = Math.max(0, tabWidth * (count - 1));

    const knob = useGlassKnobMotion(
        count > 1 ? (current / (count - 1)) * travel : 0,
        travel,
    );

    const commit = useCallback((next: number) => {
        const clamped = Math.max(0, Math.min(count - 1, next));
        if (!controlled) setInternal(clamped);
        if (clamped !== currentRef.current) onSelect?.(clamped);
    }, [controlled, count, onSelect]);

    const onLayout = useCallback((event: LayoutChangeEvent) => {
        setWidth(event.nativeEvent.layout.width);
    }, []);

    // Re-aim the spring when the selected index or the geometry changes. Keying on
    // travel as well means the lens lands in the right place once layout runs, instead
    // of being told to travel 0 and never corrected — the failure the slider hit.
    const setKnobValue = knob.setValue;
    React.useEffect(() => {
        if (travel <= 0) return;
        setKnobValue(current / (count - 1), travel);
    }, [current, count, travel, setKnobValue]);

    const barRef = useRef<View>(null);

    // A worklet cannot read a React ref, so the last pointer position lives in a shared
    // value: `onFinalize` carries no coordinates, and a press is resolved from where the
    // finger actually was.
    const lastX = useSharedValue(0);

    const beginRef = useRef<(x: number) => void>(() => {});
    beginRef.current = (x: number) => {
        knob.begin(x, Date.now());
    };

    const dragRef = useRef<(x: number) => void>(() => {});
    dragRef.current = (x: number) => {
        const { rowWidth: row, tabWidth: tab } = geometry.current;
        if (row <= 0 || tab <= 0) return;
        const local = Math.min(row, Math.max(0, x - inset));
        // Position, not an accumulated delta: a drag that reverses direction must not
        // pay for the distance it already travelled. The reference does the same with
        // `targetValue + dragAmount / tabWidth`.
        knob.drag((local / row) * travel, Date.now());
        commit(Math.round(local / tab));
    };

    const releaseRef = useRef<(x: number) => void>(() => {});
    releaseRef.current = (x: number) => {
        const { rowWidth: row, tabWidth: tab } = geometry.current;
        if (row <= 0 || tab <= 0) return;
        // A press resolves by nearest tab *centre*, which is why the reference subtracts
        // half a tab before rounding: a finger anywhere in a tab's left half still
        // selects that tab rather than the one before it.
        const local = Math.min(row, Math.max(0, x - inset));
        const next = Math.max(0, Math.min(count - 1, Math.round(local / tab - 0.5)));
        knob.release(
            count > 1 ? (next / (count - 1)) * travel : 0,
            travel,
        );
        commit(next);
    };

    const gesture = useMemo(() => {
        // A Pan that never activates fires no `onEnd` and no `onFinalize`, so a plain
        // tap would select nothing — measured on device: the begin probe ran, the
        // release probe never did. An exclusive Pan+Tap pair covers both gestures, the
        // same shape the switch and the slider use.
        const pan = Gesture.Pan()
            .minDistance(0)
            .onBegin((event) => {
                lastX.value = event.x;
                runOnJS(beginRef.current)(event.x);
            })
            .onUpdate((event) => {
                lastX.value = event.x;
                runOnJS(dragRef.current)(event.x);
            })
            .onEnd((event) => {
                lastX.value = event.x;
                runOnJS(releaseRef.current)(event.x);
            });

        const tap = Gesture.Tap()
            .maxDistance(12)
            .onBegin((event) => {
                lastX.value = event.x;
                runOnJS(beginRef.current)(event.x);
            })
            .onEnd((event) => {
                runOnJS(releaseRef.current)(event.x);
            });

        return Gesture.Exclusive(pan, tap);
    }, []);

    const lensLeft = count > 1 ? current * tabWidth : 0;

    const renderRow = (color: string, activeColor: string) => (
        <View style={styles.row}>
            {items.map((item, i) => (
                <View key={`${item.label}-${i}`} style={styles.tab}>
                    <View style={styles.icon}>
                        {item.icon
                            ? item.icon(i === current, i === current ? activeColor : color)
                            : null}
                    </View>
                    <Text numberOfLines={1} style={[styles.label, { color: i === current ? activeColor : color }]}>
                        {item.label}
                    </Text>
                </View>
            ))}
        </View>
    );

    return (
        <GestureDetector gesture={gesture}>
            <View
                ref={barRef}
                onLayout={onLayout}
                collapsable={false}
                accessibilityRole="tablist"
                accessibilityLabel={accessibilityLabel}
                style={[{ height }, style]}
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
                    {renderRow(contentColor, contentColor)}
                </View>

                {/* 3. The selection lens. Its contents are the same row, tinted with the
                    accent colour and clipped to the lens, so the icon inside the glass is
                    the tinted copy rather than a second icon painted on top. */}
                {/* The accent copy rides with the selection, exactly like the
                    reference's lens Box: the clip translates by value * tabWidth and the
                    row inside counter-translates, so the accent glyphs stay registered
                    with the plain row while only the selected one is visible — through
                    the travelling glass above it. */}
                <View
                    pointerEvents="none"
                    style={{
                        position: 'absolute',
                        left: inset + lensLeft,
                        top: inset,
                        width: tabWidth || 0,
                        height: lensHeight,
                        borderRadius: lensHeight / 2,
                        overflow: 'hidden',
                    }}
                >
                    <View
                        style={{
                            position: 'absolute',
                            left: -lensLeft,
                            top: 0,
                            width: rowWidth,
                            height: lensHeight,
                        }}
                    >
                        {renderRow(accent, accent)}
                    </View>
                </View>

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
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'default',
                        referenceInteractionProfile: 'tab',
                        radius: lensHeight / 2,
                        blurRadius: 0,
                        refractionHeight: 10,
                        refractionAmount: -14,
                        saturation: 1,
                        chromaticAberration: 1,
                        highlightAlpha: 1,
                        highlightWidth: 0.5 / 1.5,
                        innerShadowStrength: 0.15,
                        shadowOpacity: 0.05,
                        shadowRadius: 8,
                        shadowOffsetY: 4 / 6,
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
                        left: inset + lensLeft,
                        top: inset,
                        width: tabWidth || 0,
                        height: lensHeight,
                        borderRadius: lensHeight / 2,
                    }}
                />

            </View>
        </GestureDetector>
    );
});
GlassTabBar.displayName = 'GlassTabBar';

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
