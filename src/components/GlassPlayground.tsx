import React, { useState } from 'react';
import { StyleSheet, View, useWindowDimensions } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import { Ionicons } from '@expo/vector-icons';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import { useAnimatedStyle, useSharedValue } from 'react-native-reanimated';
import { GlassSurface, GlassOverlay } from '../GlassSurface';
import { useLiquidGlassTheme } from '../theme';
import { Text } from '../primitives';
import { GlassButton } from './GlassButton';
import { ReferenceSlider } from './ReferenceSlider';

export type GlassPlaygroundKey = 'corner' | 'blur' | 'height' | 'amount' | 'chromatic';
export type GlassPlaygroundValues = Record<GlassPlaygroundKey, number> & { sheet: boolean };

export interface GlassPlaygroundProps {
    value?: GlassPlaygroundValues;
    onValueChange?: (value: GlassPlaygroundValues) => void;
    style?: StyleProp<ViewStyle>;
}

const DEFAULT_VALUES: GlassPlaygroundValues = { corner: 0.5, blur: 0, height: 0.2, amount: 0.2, chromatic: 0, sheet: true };

/** The same interactive optical playground used by the standalone catalog. */
export function GlassPlayground({ value: controlledValue, onValueChange, style }: GlassPlaygroundProps) {
    const [internalValue, setInternalValue] = useState(DEFAULT_VALUES);
    const value = controlledValue ?? internalValue;
    const update = (next: GlassPlaygroundValues) => {
        if (controlledValue === undefined) setInternalValue(next);
        onValueChange?.(next);
    };
    const onChange = (key: GlassPlaygroundKey, next: number) => update({ ...value, [key]: next });
    const onToggleSheet = () => update({ ...value, sheet: !value.sheet });
    const onReset = () => update({ ...DEFAULT_VALUES, sheet: value.sheet });
    const theme = useLiquidGlassTheme();
    const { width, height } = useWindowDimensions();
    const translateX = useSharedValue(0);
    const translateY = useSharedValue(0);
    const scale = useSharedValue(1);
    const rotation = useSharedValue(0);
    const startX = useSharedValue(0);
    const startY = useSharedValue(0);
    const startScale = useSharedValue(1);
    const startRotation = useSharedValue(0);
    const transformStyle = useAnimatedStyle(() => ({
        transform: [
            { translateX: translateX.value },
            { translateY: translateY.value },
            { rotate: `${rotation.value}rad` },
            { scale: scale.value },
        ],
    }));
    const pan = React.useMemo(() => (
        Gesture.Pan()
            .onBegin(() => {
                startX.value = translateX.value;
                startY.value = translateY.value;
            })
            .onUpdate((event) => {
                translateX.value = startX.value + event.translationX;
                translateY.value = startY.value + event.translationY;
            })
    ), [startX, startY, translateX, translateY]);
    const pinch = React.useMemo(() => Gesture.Pinch()
        .onBegin(() => { startScale.value = scale.value; })
        .onUpdate((event) => { scale.value = Math.max(0.25, Math.min(4, startScale.value * event.scale)); }), [scale, startScale]);
    const rotate = React.useMemo(() => Gesture.Rotation()
        .onBegin(() => { startRotation.value = rotation.value; })
        .onUpdate((event) => { rotation.value = startRotation.value + event.rotation; }), [rotation, startRotation]);
    const transformGesture = React.useMemo(() => Gesture.Simultaneous(pan, pinch, rotate), [pan, pinch, rotate]);
    const patchReset = () => {
        translateX.value = 0;
        translateY.value = 0;
        scale.value = 1;
        rotation.value = 0;
        onReset();
    };
    const baseSize = 256;
    const buttonSpace = 20 + 56 + 12;
    const sheetHeight = 24 + 5 * (16 + 12 + 24) + 4 * 16 + 24;
    const squareTop = Math.max(0, (height - buttonSpace - baseSize) / 2);
    const squareX = (width - baseSize) / 2;
    const sliderRows: { key: GlassPlaygroundKey; label: string; min: number; max: number }[] = [
        { key: 'corner', label: 'Corner radius', min: 0, max: 1 },
        { key: 'blur', label: 'Blur radius', min: 0, max: 32 },
        { key: 'height', label: 'Refraction height', min: 0, max: 1 },
        { key: 'amount', label: 'Refraction amount', min: 0, max: 1 },
        { key: 'chromatic', label: 'Chromatic aberration', min: 0, max: 1 },
    ];
    return (
        <View style={[styles.playgroundStage, style]}>
            <GestureDetector gesture={transformGesture}>
            <GlassSurface
                variant="lens"
                positioning="floating"
                sampling="backdrop"
                samplingSource="routeScene"
                animatedStyle={transformStyle}
                materialOverrides={{
                    opticsModel: 'referenceParity',
                    referenceHighlightStyle: 'default',
                    referenceDepthEffect: true,
                    radius: (baseSize / 2) * value.corner,
                    surfaceColor: { light: 'rgba(255,255,255,0)', dark: 'rgba(18,18,18,0)' },
                    opacity: 1,
                    blurRadius: value.blur,
                    refractionHeight: value.height * (baseSize / 2),
                    refractionAmount: -value.amount * baseSize,
                    saturation: 1.5,
                    chromaticAberration: value.chromatic,
                    highlightAlpha: 0.5,
                    highlightWidth: 0.5,
                    innerShadowStrength: 0,
                    shadowOpacity: 0.1,
                    shadowRadius: 24,
                    shadowOffsetY: 4,
                }}
                style={{ position: 'absolute', left: squareX, top: squareTop, width: baseSize, height: baseSize, borderRadius: baseSize / 2, backgroundColor: 'transparent' }}
            />
            </GestureDetector>
            {value.sheet ? (
                <GlassSurface
                    variant="card"
                    positioning="floating"
                    sampling="backdrop"
                    samplingSource="routeScene"
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'default',
                        radius: 32,
                        surfaceColor: { light: 'rgba(250,250,250,0.4)', dark: 'rgba(18,18,18,0.4)' },
                        opacity: 1,
                        blurRadius: 4,
                        refractionHeight: 16,
                        refractionAmount: -32,
                        saturation: 1.5,
                        chromaticAberration: 0,
                        highlightAlpha: 0.5,
                        highlightWidth: 0.5,
                        innerShadowStrength: 0,
                        shadowOpacity: 0.1,
                        shadowRadius: 24,
                        shadowOffsetY: 4,
                    }}
                    style={[styles.playgroundSheet, { left: 16, right: 16, bottom: buttonSpace, height: sheetHeight, padding: 24 }]}
                />
            ) : null}
            {value.sheet ? (
                <GlassOverlay>
                    <View pointerEvents="box-none" style={[styles.playgroundSheetContent, { left: 16, right: 16, bottom: buttonSpace, height: sheetHeight, padding: 24 }]}>
                        {sliderRows.map((row, index) => (
                            <View key={row.key} style={{ height: 52, marginBottom: index === sliderRows.length - 1 ? 0 : 16 }}>
                                <Text size={13} color={theme.dark ? '#FFFFFF' : '#000000'} style={{ height: 16, lineHeight: 16 }}>{row.label}</Text>
                                <ReferenceSlider
                                    fraction={(value[row.key] - row.min) / (row.max - row.min)}
                                    accessibilityLabel={row.label}
                                    style={{ height: 24, marginTop: 12 }}
                                    onValueChange={(fraction) => onChange(row.key, row.min + (row.max - row.min) * fraction)}
                                />
                            </View>
                        ))}
                    </View>
                </GlassOverlay>
            ) : null}
            <GlassButton
                appearance="tinted"
                tintColor="#FF8D28"
                size="large"
                height={56}
                shape="circle"
                accessibilityLabel={value.sheet ? "收起参数面板" : "展开参数面板"}
                onPress={onToggleSheet}
                style={styles.playgroundExpandButton}
            >
                <Ionicons name={value.sheet ? 'chevron-down' : 'chevron-up'} size={32} color="#FFFFFF" />
            </GlassButton>
            <GlassButton appearance="tinted" tintColor="#FF8D28" size="large" height={56} shape="circle" accessibilityLabel="重置玻璃参数与位置" onPress={patchReset} style={styles.playgroundResetButton}>
                <Ionicons name="refresh" size={32} color="#FFFFFF" />
            </GlassButton>
        </View>
    );
}

const styles = StyleSheet.create({
    playgroundStage: { flex: 1, overflow: 'hidden' },
    playgroundSheet: { position: 'absolute', overflow: 'hidden' },
    playgroundSheetContent: { position: 'absolute', zIndex: 2 },
    playgroundExpandButton: { position: 'absolute', left: 20, bottom: 20, zIndex: 10 },
    playgroundResetButton: { position: 'absolute', right: 20, bottom: 20, zIndex: 10 },
});
