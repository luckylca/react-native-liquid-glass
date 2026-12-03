import { Icon, Text } from '../primitives';
import { GlassSurface } from '../GlassSurface';
import { useGlassPressMotion } from '../useGlassPressMotion';
import { searchBarReveal } from '../motion';
import { useTheme } from '../theme';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Pressable, TextInput, View } from 'react-native';
import type { TextInputProps, StyleProp, ViewStyle } from 'react-native';
import Animated, { useAnimatedStyle, useSharedValue, withSpring } from 'react-native-reanimated';

/**
 * Design System SearchBar — capsule input.
 *
 * Visual reference:
 *   miuix-vue/src/components/search-bar/SearchBar.vue (SearchBar.kt + InputField)
 *
 * Capsule: bg surfaceContainerHigh, min-height 45, leading Search icon
 * (start 16 / end 8, onSurfaceContainerHigh), input font 17 Medium, label shown
 * only when empty AND collapsed, trailing clear X when query present. Focusing
 * expands the bar: an action slides in (spring stiffness 400 damping 40 =
 * folmeSpring(1,400)) and the results content reveals. insideMargin 12×0.
 */

export interface AppSearchBarProps {
    value?: string;
    /** Initial query when `value` is uncontrolled. */
    defaultValue?: string;
    onChangeText?: (text: string) => void;
    onSearch?: (text: string) => void;
    /** Use the collapsed bar as a navigation action instead of an editable field. */
    onPress?: () => void;
    onPressIn?: () => void;
    /** Expanded = focused; drives the Cancel slide-in + results reveal. */
    expanded?: boolean;
    /** Initial expansion state when `expanded` is uncontrolled. */
    defaultExpanded?: boolean;
    onExpandedChange?: (expanded: boolean) => void;
    label?: string;
    /** Text for the trailing action. `cancelText` is kept for compatibility. */
    actionText?: string;
    onAction?: () => void;
    cancelText?: string;
    /** Horizontal inset of the capsule row. */
    horizontalPadding?: number;
    /** Width reserved for the trailing action while expanded. */
    actionWidth?: number;
    /** Horizontal padding inside the trailing action. */
    actionPaddingHorizontal?: number;
    /**
     * Sampling mode for the capsule. Pager pages that stay in-tree while
     * inactive pass `local` so they stop sampling the scene.
     */
    glassRenderMode?: 'local' | 'backdrop';
    placeholderTextColor?: string;
    inputProps?: Partial<TextInputProps>;
    /** Results area — shown only while expanded. */
    children?: ReactNode;
    style?: StyleProp<ViewStyle>;
}

export const SearchBar = React.memo(function SearchBar({
    value: valueProp,
    defaultValue = '',
    onChangeText,
    onSearch,
    onPress,
    onPressIn,
    expanded,
    defaultExpanded = false,
    onExpandedChange,
    label = 'Search',
    actionText,
    onAction,
    cancelText = 'Cancel',
    horizontalPadding,
    actionWidth = 64,
    actionPaddingHorizontal,
    glassRenderMode,
    placeholderTextColor,
    inputProps,
    children,
    style,
}: AppSearchBarProps) {
    const theme = useTheme();
    const pressMotion = useGlassPressMotion();
    const controlledValue = valueProp !== undefined;
    const [internalValue, setInternalValue] = useState(defaultValue);
    const value = valueProp ?? internalValue;
    const handleChangeText = useCallback((text: string) => {
        if (!controlledValue) setInternalValue(text);
        onChangeText?.(text);
    }, [controlledValue, onChangeText]);
    const controlledExpansion = expanded !== undefined;
    const [internalExpanded, setInternalExpanded] = React.useState(defaultExpanded);
    const isExpanded = controlledExpansion ? expanded : internalExpanded;
    const expansionRef = useRef(isExpanded);
    useEffect(() => {
        expansionRef.current = isExpanded;
    }, [isExpanded]);
    const updateExpanded = useCallback((next: boolean) => {
        if (!controlledExpansion) setInternalExpanded(next);
        if (expansionRef.current === next) return;
        expansionRef.current = next;
        onExpandedChange?.(next);
    }, [controlledExpansion, onExpandedChange]);
    const c = theme.components.searchBar;
    // A bar that samples the scene is glass on screen, so its text has to use the
    // glass foreground. onSurfaceContainerHigh (#A2A2A2) over a mid-grey lens
    // measured about 1.6:1 - unreadable, which is why the roles are explicit.
    const usesGlassMaterial = theme.glass.enabled;
    const glassForeground = theme.colors.onGlass;
    const glassForegroundSecondary = theme.colors.onGlassSecondary;
    const resolvedPlaceholderTextColor = placeholderTextColor ?? inputProps?.placeholderTextColor ?? glassForegroundSecondary;
    const inputRef = useRef<TextInput>(null);
    const barPadding = horizontalPadding ?? theme.spacing.md;
    const actionPadding = actionPaddingHorizontal ?? theme.spacing.md;

    const hasText = value.length > 0;
    const showLabel = !hasText;

    const cancelShown = useSharedValue(isExpanded ? 1 : 0);
    useEffect(() => {
        cancelShown.value = withSpring(isExpanded ? 1 : 0, searchBarReveal);
    }, [isExpanded, cancelShown]);

    const cancelActionStyle = useAnimatedStyle(() => ({
        opacity: cancelShown.value,
        transform: [{ translateX: (1 - cancelShown.value) * 14 }],
    }), [cancelShown]);

    const resultsStyle = useAnimatedStyle(() => ({
        opacity: cancelShown.value,
    }), [cancelShown]);

    const handleFocus = useCallback(() => {
        updateExpanded(true);
    }, [updateExpanded]);
    const handleBlur = useCallback((event: Parameters<NonNullable<TextInputProps['onBlur']>>[0]) => {
        updateExpanded(false);
        inputProps?.onBlur?.(event);
    }, [inputProps, updateExpanded]);

    const handleCancel = useCallback(() => {
        handleChangeText('');
        updateExpanded(false);
        inputRef.current?.blur();
    }, [handleChangeText, updateExpanded]);

    const handleAction = useCallback(() => {
        if (onAction) {
            onAction();
            return;
        }
        handleCancel();
    }, [handleCancel, onAction]);

    const handleClear = useCallback(() => {
        handleChangeText('');
        inputRef.current?.focus();
    }, [handleChangeText]);

    const handleSubmit = useCallback(() => {
        onSearch?.(value);
    }, [onSearch, value]);

    return (
        <View style={[{ width: '100%' }, style]}>
            <View style={{ flexDirection: 'row', alignItems: 'center', paddingHorizontal: barPadding }}>
                <GlassSurface
                    variant={usesGlassMaterial ? 'search' : 'control'}
                    positioning={theme.presentation.search.defaultMode}
                    sampling={usesGlassMaterial ? glassRenderMode ?? 'backdrop' : 'local'}
                    contentPlacement={usesGlassMaterial && glassRenderMode !== 'local' ? 'aboveGlass' : 'inFlow'}
                    // A second auto-focusing input in the hidden measurement
                    // tree steals focus and emits blur from the visible field.
                    measurementContent={<View style={{ height: c.minHeight }} />}
                    // TextInput must remain in the measured in-flow surface on
                    // Android; the portal content path drops its editable child
                    // when this component has no route-capture scope.
                    inlineBackdrop={usesGlassMaterial}
                    interactive={false}
                    opticalProgress={pressMotion.progress}
                    pointerEvent={pressMotion.pointerEvent}
                    pointerEventValue={pressMotion.pointerEventValue}
                    pointerEventSink={pressMotion.pointerEventSink}
                    opticalPointX={pressMotion.pointX}
                    opticalPointY={pressMotion.pointY}
                    opticalVelocityX={pressMotion.velocityX}
                    opticalVelocityY={pressMotion.velocityY}
                    style={{
                        flex: 1,
                        minWidth: 0,
                        minHeight: c.minHeight,
                        borderRadius: c.radius,
                        overflow: usesGlassMaterial ? 'visible' : 'hidden',
                        backgroundColor: usesGlassMaterial ? 'transparent' : theme.colors.surfaceContainerHigh,
                        borderColor: usesGlassMaterial
                            ? (theme.dark ? 'rgba(255,255,255,0.22)' : 'rgba(255,255,255,0.72)')
                            : theme.colors.outline,
                        borderWidth: 0,
                    }}
                >
                    <View
                        style={{ flex: 1, minHeight: c.minHeight, flexDirection: 'row', alignItems: 'center' }}
                        onTouchStart={onPress ? undefined : (event) => pressMotion.onPressIn(event)}
                        onTouchMove={onPress ? undefined : pressMotion.onTouchMove}
                        onTouchEnd={onPress ? undefined : pressMotion.onPressOut}
                        onTouchCancel={onPress ? undefined : pressMotion.emitPointerCancel}
                    >
                    <View style={{ paddingLeft: theme.spacing.lg, paddingRight: theme.spacing.sm }}>
                        <Icon name="magnify" size={22} color={glassForegroundSecondary} />
                    </View>
                    <View style={{ flex: 1, minWidth: 0, justifyContent: 'center', height: '100%' }}>
                        <TextInput
                            {...inputProps}
                            ref={inputRef}
                            value={value}
                            // Keep Android's native underline opt-in. The glass
                            // capsule owns the visible outline in this control.
                            underlineColorAndroid={inputProps?.underlineColorAndroid ?? 'transparent'}
                            onChangeText={(text) => {
                                handleChangeText(text);
                                if (inputProps?.onChangeText !== onChangeText) inputProps?.onChangeText?.(text);
                            }}
                            onFocus={(event) => {
                                handleFocus();
                                inputProps?.onFocus?.(event);
                            }}
                            onBlur={handleBlur}
                            onSubmitEditing={(event) => {
                                handleSubmit();
                                inputProps?.onSubmitEditing?.(event);
                            }}
                            placeholder={showLabel ? label : undefined}
                            returnKeyType="search"
                            cursorColor={theme.colors.primary}
                            style={{
                                padding: 0,
                                margin: 0,
                                // The rounded glass capsule paints the field
                                // backdrop; keep the editable text layer clear.
                                backgroundColor: 'transparent',
                                color: usesGlassMaterial ? theme.colors.onGlass : theme.colors.onSurface,
                                fontSize: c.fontSize,
                                fontWeight: '500',
                                height: '100%',
                                paddingVertical: 0,
                                textAlignVertical: 'center',
                            }}
                            placeholderTextColor={resolvedPlaceholderTextColor}
                            autoCorrect={false}
                        />
                    </View>
                    {hasText && (
                        <Pressable
                            accessibilityRole="button"
                            accessibilityLabel="Clear"
                            onPress={handleClear}
                            hitSlop={8}
                            style={{
                                width: 40,
                                height: c.minHeight,
                                alignItems: 'center',
                                justifyContent: 'center',
                            }}
                        >
                            <View
                                style={{
                                    width: 16,
                                    height: 16,
                                    borderRadius: 8,
                                    alignItems: 'center',
                                    justifyContent: 'center',
                                }}
                            >
                                <View
                                    pointerEvents="none"
                                    style={{
                                        position: 'absolute',
                                        top: 0,
                                        right: 0,
                                        bottom: 0,
                                        left: 0,
                                        borderRadius: 8,
                                        backgroundColor: usesGlassMaterial ? theme.colors.onGlass : theme.colors.onSurfaceContainerHighest,
                                        opacity: 0.06,
                                    }}
                                />
                                <Icon name="close" size={14} color={usesGlassMaterial ? theme.colors.onGlassMuted : theme.colors.onSurfaceContainerHighest} style={{ opacity: 0.72 }} />
                            </View>
                        </Pressable>
                    )}
                    {onPress ? (
                        <Pressable
                            accessibilityRole="button"
                            accessibilityLabel={label}
                            onPress={onPress}
                            onPressIn={(event) => {
                                pressMotion.onPressIn(event);
                                onPressIn?.();
                            }}
                            onTouchMove={pressMotion.onTouchMove}
                            onPressOut={pressMotion.onPressOut}
                            style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0, borderRadius: c.radius }}
                        />
                    ) : null}
                    </View>
                </GlassSurface>

                {/* Trailing action — mounts cleanly on expand so native glass flex bounds never desync */}
                {isExpanded ? (
                    <Animated.View
                        style={[
                            {
                                minWidth: actionWidth,
                                marginLeft: 8,
                                flexDirection: 'row',
                                alignItems: 'center',
                                justifyContent: 'center',
                            },
                            cancelActionStyle,
                        ]}
                    >
                        <Pressable accessibilityRole="button" onPress={handleAction} style={{ paddingHorizontal: actionPadding }}>
                            <Text type="button" weight="bold" color={theme.colors.primary}>
                                {actionText ?? cancelText}
                            </Text>
                        </Pressable>
                    </Animated.View>
                ) : null}
            </View>

            {children != null && isExpanded ? (
                <Animated.View style={[{ overflow: 'hidden' }, resultsStyle]}>{children}</Animated.View>
            ) : null}
        </View>
    );
});
SearchBar.displayName = 'HyperSearchBar';
