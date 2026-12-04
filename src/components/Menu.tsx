import { Icon, PressIndication, Text } from '../primitives';
import { GlassOverlay, GlassSurface } from '../GlassSurface';
import { menuAlphaIn, menuAlphaOut, menuDimIn, menuDimOut, menuFraction } from '../motion';
import { computeMenuPosition, menuAnchorWithTopInset, resolveMenuPlacement } from './menuPosition';
import { useTheme } from '../theme';
import { useGlassPressMotion } from '../useGlassPressMotion';
import { useReducedMotionPreference } from '../motion/MotionProvider';
import { glassControlMaterial } from './glassControlMaterial';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BackHandler, Modal, Platform, Pressable, ScrollView, StyleSheet, useWindowDimensions, View } from 'react-native';
import Animated, { runOnJS, useAnimatedStyle, useSharedValue, withSpring, withTiming } from 'react-native-reanimated';

/**
 * Design System Menu (Miuix ListPopup — see DropdownPreference's popup).
 *
 * Visual reference:
 *   miuix-vue/src/components/dropdown-preference/DropdownPreference.vue
 *
 * Popup: minWidth 200 / maxWidth 288, radius 16, bg surfaceContainer,
 * shadow 0 10px 40 rgba(0,0,0,0.18). Items: pad 20 horizontal, first/last 20 /
 * middle 12 vertical; title body1(16) Medium, summary body2(14); selected →
 * primary + Check 20.
 * Animation (1:1 ListPopup):
 *   fraction: spring(dampingRatio 0.82, stiffness 362.5) → scale 0.15 + 0.85·f
 *   alpha:    tween 200ms in / 150ms out (FastOutSlowIn)
 *   dim:      windowDimming, tween 300ms SinOut in / 150ms out
 *   transformOrigin = anchor spawn corner (End-aligned → right edge).
 *
 * The `anchor` is a rect in WINDOW coordinates (from measureInWindow), so the
 * popup spawns 8dp below the anchor's right edge when it fits, else above, else
 * centred on it — miuix dropdownPositionProvider's 3-branch choice.
 */

export interface AppMenuItem {
    label: string;
    summary?: string;
    disabled?: boolean;
    onPress?: () => void;
}
export interface AppMenuProps {
    visible?: boolean;
    onClose?: () => void;
    /** Anchor rect in WINDOW coordinates (measureInWindow of the trigger). */
    anchor?: { x: number; y: number; width: number; height: number };
    items?: (AppMenuItem | string)[];
    selectedIndex?: number;
}

const MARGIN = 8;
const SCALE_HIDDEN = 0.15;
// miuix ListPopup item paddings — reference values (not on the spacing scale).
const ITEM_PADDING_HORIZONTAL = 20;
const ITEM_PADDING_VERTICAL_EDGE = 20; // first / last item
const ITEM_PADDING_VERTICAL_MIDDLE = 12; // middle items

type Placement = 'below' | 'above' | 'middle';

export const Menu = React.memo(function Menu({ visible = false, onClose, anchor, items = [], selectedIndex }: AppMenuProps) {
    const theme = useTheme();
    const usesGlassMaterial = theme.glass.enabled;
    const reducedMotion = useReducedMotionPreference();
    const { width: windowW, height: windowH } = useWindowDimensions();
    const insets = useSafeAreaInsets();

    const [rendered, setRendered] = useState(visible);
    const visibleRef = useRef(visible);
    visibleRef.current = visible;
    const finishClose = useCallback(() => { if (!visibleRef.current) setRendered(false); }, []);
    const [popupHeight, setPopupHeight] = useState(0);
    const [placement, setPlacement] = useState<Placement>('below');
    const popupWidth = Math.min(240, windowW - MARGIN * 2);

    const fraction = useSharedValue(0);
    const alpha = useSharedValue(0);
    const dim = useSharedValue(0);

    const onContentSizeChange = useCallback((_width: number, height: number) => {
        setPopupHeight(height);
    }, []);

    // Positioning (miuix dropdownPositionProvider): End-aligned → popup right
    // edge = anchor right edge, coerced on-screen.
    const positionAnchor = anchor != null && usesGlassMaterial && Platform.OS === 'android'
        ? menuAnchorWithTopInset(anchor, insets.top)
        : anchor;
    const pos = positionAnchor != null
        ? computeMenuPosition({ anchor: positionAnchor, placement, popupHeight, popupWidth, windowW, windowH })
        : { top: 0, left: 0, maxHeight: 0 };

    useEffect(() => {
        if (visible) {
            setRendered(true);
            fraction.value = reducedMotion ? 1 : withSpring(1, menuFraction);
            alpha.value = withTiming(1, reducedMotion ? { duration: 100 } : menuAlphaIn);
            dim.value = withTiming(1, menuDimIn);
        } else if (rendered) {
            fraction.value = reducedMotion ? 1 : withSpring(0, menuFraction);
            dim.value = withTiming(0, menuDimOut);
            alpha.value = withTiming(0, reducedMotion ? { duration: 100 } : menuAlphaOut, (finished) => {
                if (finished) runOnJS(finishClose)();
            });
        }
    }, [visible, rendered, fraction, alpha, dim, reducedMotion, finishClose]);

    // Decide below / above / middle once the popup has been measured.
    useEffect(() => {
        if (!rendered || !anchor) return;
        const adjusted = usesGlassMaterial && Platform.OS === 'android'
            ? menuAnchorWithTopInset(anchor, insets.top) : anchor;
        setPlacement(resolveMenuPlacement(adjusted, popupHeight, windowH));
    }, [rendered, anchor, popupHeight, windowH, usesGlassMaterial, insets.top]);

    const dimStyle = useAnimatedStyle(() => ({
        opacity: dim.value,
        backgroundColor: theme.colors.windowDimming,
    }));

    const origin =
        placement === 'below' ? 'top right' : placement === 'above' ? 'bottom right' : 'right center';

    const popupStyle = useAnimatedStyle(() => ({
        transform: [{ scale: SCALE_HIDDEN + 0.85 * fraction.value }],
        opacity: alpha.value,
        transformOrigin: origin,
    }), [origin]);

    const handleClose = useCallback(() => {
        onClose?.();
    }, [onClose]);

    useEffect(() => {
        if (!usesGlassMaterial || !rendered) return;
        const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
            handleClose();
            return true;
        });
        return () => subscription.remove();
    }, [usesGlassMaterial, rendered, handleClose]);

    const popupItems = items.map((item, index) => {
        const it = typeof item === 'string' ? { label: item } : item;
        return (
            <MenuItemRow
                key={index}
                item={it}
                first={index === 0}
                last={index === items.length - 1}
                selected={index === selectedIndex}
                onSelect={() => {
                    if (it.disabled) return;
                    it.onPress?.();
                    handleClose();
                }}
            />
        );
    });
    // A viewport constrained by space below the trigger reports only its
    // clipped height. Measure scroll CONTENT instead, so near-bottom menus
    // can move above the trigger and oversized menus keep every item reachable.
    const popupContent = (
        <ScrollView style={{ flexGrow: 0, flexShrink: 1 }}
            onContentSizeChange={onContentSizeChange}
            keyboardShouldPersistTaps="handled" showsVerticalScrollIndicator={false}>
            {popupItems}
        </ScrollView>
    );
    const menuLayer = (
        <View style={{ flex: 1 }}>
            <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFill, dimStyle]} />
            <Pressable style={StyleSheet.absoluteFill} onPress={handleClose} />
            {anchor != null && (
                <Animated.View
                    style={[
                        {
                            position: 'absolute',
                            top: pos.top,
                            left: pos.left,
                            width: popupWidth,
                            maxHeight: pos.maxHeight,
                            borderRadius: theme.radius.component,
                            backgroundColor: usesGlassMaterial ? 'transparent' : theme.colors.surfaceContainer,
                            overflow: 'hidden',
                            shadowColor: '#000000',
                            shadowOpacity: usesGlassMaterial ? 0 : 0.18,
                            shadowRadius: usesGlassMaterial ? 0 : 40,
                            shadowOffset: { width: 0, height: usesGlassMaterial ? 0 : 10 },
                            elevation: usesGlassMaterial ? 0 : 8,
                        },
                        popupStyle,
                    ]}
                >
                    {usesGlassMaterial ? (
                        <GlassSurface
                            variant="menu"
                            positioning="floating"
                            sampling="backdrop"
                            inlineBackdrop
                            intrinsicInlineBackdrop
                            zIndex={101}
                            style={{ width: '100%', maxHeight: pos.maxHeight, borderRadius: theme.glass.materials.menu.radius, overflow: 'hidden' }}
                            // The popup is content-sized. GlassSurface's default
                            // backdrop measurement wrapper uses flex: 1, which has
                            // no height to fill here and collapses the menu rows
                            // to zero on Android. Restore intrinsic row sizing;
                            // the parent maxHeight still limits the popup to the
                            // available window space.
                            contentStyle={{ flex: 0, flexShrink: 1 }}
                        >
                            {popupContent}
                        </GlassSurface>
                    ) : popupContent}
                </Animated.View>
            )}
        </View>
    );

    // Menus are transient overlays and must sit above page chrome (back/theme
    // buttons) as well as the page body. The surface itself is registered at
    // zIndex 101, but GlassOverlay controls the React content layer that owns
    // the scrim and item hit targets.
    if (usesGlassMaterial) return rendered ? <GlassOverlay zIndex={200}>{menuLayer}</GlassOverlay> : null;
    return (
        <Modal transparent statusBarTranslucent animationType="none" visible={rendered} onRequestClose={handleClose}>
            {menuLayer}
        </Modal>
    );
});
Menu.displayName = 'HyperMenu';

function MenuItemRow({
    item,
    first,
    last,
    selected,
    onSelect,
}: {
    item: AppMenuItem;
    first: boolean;
    last: boolean;
    selected: boolean;
    onSelect: () => void;
}) {
    const theme = useTheme();
    const pressed = useSharedValue(0);
    const motion = useGlassPressMotion(0, 0, 0.5);
    const reducedMotion = useReducedMotionPreference();
    const interactive = !item.disabled;

    const titleColor = item.disabled
        ? theme.colors.disabledOnSecondaryVariant
        : selected
            ? theme.colors.primary
            : theme.colors.onGlass;
    const summaryColor = item.disabled
        ? theme.colors.disabledOnSecondaryVariant
        : selected
            ? theme.colors.primary
            : theme.colors.onGlassSecondary;

    const scaleStyle = useAnimatedStyle(() => ({
        transform: [{ scale: reducedMotion ? 1 : withSpring(pressed.value ? 0.99 : 1, { damping: 24, stiffness: 520, mass: 0.7 }) }],
    }), [pressed, reducedMotion]);
    const glassStyle = useAnimatedStyle(() => ({
        opacity: reducedMotion ? pressed.value : withTiming(pressed.value, { duration: 120 }),
    }), [pressed, reducedMotion]);

    return (
        <Pressable
            accessibilityRole="menuitem"
            accessibilityState={{ disabled: !interactive, selected }}
            disabled={!interactive}
            onPress={onSelect}
            onPressIn={interactive ? (event) => { pressed.value = 1; motion.onPressIn(event); } : undefined}
            onTouchMove={interactive ? motion.onTouchMove : undefined}
            onPressOut={interactive ? (event) => { pressed.value = 0; motion.onPressOut(event); } : undefined}
            style={{ backgroundColor: 'transparent' }}
        >
            <Animated.View
                style={[
                    {
                        flexDirection: 'row',
                        alignItems: 'center',
                        paddingHorizontal: ITEM_PADDING_HORIZONTAL,
                        paddingTop: first ? ITEM_PADDING_VERTICAL_EDGE : ITEM_PADDING_VERTICAL_MIDDLE,
                        paddingBottom: last ? ITEM_PADDING_VERTICAL_EDGE : ITEM_PADDING_VERTICAL_MIDDLE,
                        backgroundColor: selected
                            ? (theme.dark ? 'rgba(10,132,255,0.16)' : 'rgba(0,136,255,0.10)')
                            : 'transparent',
                    },
                    scaleStyle,
                ]}
            >
                {theme.glass.enabled && interactive ? (
                    <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFill, glassStyle]}>
                        <GlassSurface variant="control" positioning="inFlow" sampling="backdrop"
                            samplingSource="themeBackdrop" inlineBackdrop pointerEvents="none"
                            pointerEvent={motion.pointerEvent} pointerEventValue={motion.pointerEventValue}
                            pointerEventSink={motion.pointerEventSink} opticalProgress={motion.progress}
                            materialOverrides={{ ...glassControlMaterial, radius: 12, shadowOpacity: 0,
                                surfaceColor: { light: 'rgba(255,255,255,0.18)', dark: 'rgba(255,255,255,0.12)' } }}
                            style={StyleSheet.absoluteFill} />
                    </Animated.View>
                ) : null}
                {interactive && <PressIndication pressed={pressed} color={theme.colors.onGlass} intensity={0.12} />}
                <View style={{ flex: 1, minWidth: 0, maxWidth: 216 }}>
                    <Text type="body1" weight="medium" color={titleColor} numberOfLines={1}>
                        {item.label}
                    </Text>
                    {item.summary != null && (
                        <Text type="body2" color={summaryColor} numberOfLines={1}>
                            {item.summary}
                        </Text>
                    )}
                </View>
                <View style={{ width: 20, marginLeft: 12, alignItems: 'center', justifyContent: 'center', opacity: selected ? 1 : 0 }}>
                    <Icon name="check" size={20} color={theme.colors.primary} />
                </View>
            </Animated.View>
        </Pressable>
    );
}
