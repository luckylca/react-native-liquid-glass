import React, { memo, useCallback, useEffect, useMemo, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import Animated, {
    Easing,
    cancelAnimation,
    useAnimatedStyle,
    useSharedValue,
    withRepeat,
    withTiming,
} from 'react-native-reanimated';
import {
    Card,
    GlassButton,
    GlassSlider,
    GlassSurface,
    GlassSwitch,
    Input,
    PageFlatList,
    PageScrollView,
    PreferenceGroup,
    SearchBar,
    SurfaceGroup,
    Text,
    beginEffectiveScrollFpsSession,
    getLiquidGlassPerformanceStats,
    setLiquidGlassPerformanceTelemetryEnabled,
    useLiquidGlassTheme,
} from '@luckylca/react-native-liquid-glass';
import type { LiquidGlassPerformanceStats } from '@luckylca/react-native-liquid-glass';

type ScenarioId = 'mixed' | 'cards' | 'animated';

interface MixedRowItem {
    id: string;
    index: number;
    title: string;
    subtitle: string;
}

interface CardRowItem {
    id: string;
    index: number;
    title: string;
    subtitle: string;
}

const MIXED_ROWS: MixedRowItem[] = Array.from({ length: 24 }, (_, index) => ({
    id: `mixed-${index + 1}`,
    index,
    title: `Mixed glass module ${String(index + 1).padStart(2, '0')}`,
    subtitle: index % 2 === 0
        ? 'Shadow panels, capsule buttons, switches and sliders'
        : 'Inputs, refractive cards, highlights and live sampling',
}));

const CARD_ROWS: CardRowItem[] = Array.from({ length: 40 }, (_, index) => ({
    id: `card-${index + 1}`,
    index,
    title: `Optical Card ${String(index + 1).padStart(2, '0')}`,
    subtitle: 'Full G2 refraction + blur + edge highlight + soft drop shadow',
}));

const STAT_DECIMALS = 1;

function formatMs(value: number | undefined): string {
    if (value == null || !Number.isFinite(value) || value <= 0) return '-';
    return `${value.toFixed(STAT_DECIMALS)}ms`;
}

function formatFps(value: number | undefined): string {
    if (value == null || !Number.isFinite(value) || value <= 0) return '-';
    return `${value.toFixed(STAT_DECIMALS)} fps`;
}

function formatPct(value: number | undefined): string {
    if (value == null || !Number.isFinite(value)) return '-';
    return `${value.toFixed(STAT_DECIMALS)}%`;
}

function formatCount(value: number | undefined): string {
    if (value == null || !Number.isFinite(value)) return '-';
    return `${Math.round(value)}`;
}

const MixedControlRow = memo(function MixedControlRow({ item }: { item: MixedRowItem }) {
    const theme = useLiquidGlassTheme();
    const [enabled, setEnabled] = useState(item.index % 2 === 0);
    const [sliderValue, setSliderValue] = useState(0.3 + (item.index % 5) * 0.14);
    const [textValue, setTextValue] = useState('');
    const titleColor = theme.dark ? '#FFFFFF' : '#111111';
    const subColor = theme.dark ? 'rgba(255,255,255,0.72)' : 'rgba(17,17,17,0.68)';

    return (
        <View style={styles.rowWrap}>
            <PreferenceGroup title={item.title}>
                <View style={styles.rowHeader}>
                    <View style={styles.rowTitleWrap}>
                        <Text size={12} color={subColor}>{item.subtitle}</Text>
                    </View>
                    <GlassSwitch
                        value={enabled}
                        onValueChange={setEnabled}
                        accessibilityLabel={`Toggle ${item.title}`}
                    />
                </View>
                <SurfaceGroup>
                    <View style={styles.buttonStrip}>
                        <GlassButton
                            appearance="surface"
                            size="small"
                            shape="capsule"
                            onPress={() => setEnabled((prev) => !prev)}
                        >
                            Surface
                        </GlassButton>
                        <GlassButton
                            appearance="tinted"
                            tintColor="#0088FF"
                            size="small"
                            shape="capsule"
                            onPress={() => setSliderValue((prev) => (prev > 0.75 ? 0.25 : +(prev + 0.15).toFixed(2)))}
                        >
                            Tinted
                        </GlassButton>
                        <GlassButton
                            appearance="tinted"
                            tintColor="#34C759"
                            size="small"
                            shape="circle"
                            width={34}
                            height={34}
                            onPress={() => {}}
                        >
                            ✓
                        </GlassButton>
                    </View>
                </SurfaceGroup>
                <View style={styles.sliderRow}>
                    <GlassSlider
                        value={sliderValue}
                        onValueChange={setSliderValue}
                        accessibilityLabel={`Slider ${item.title}`}
                    />
                </View>
                {item.index % 3 === 0 ? (
                    <Input
                        value={textValue}
                        onChangeText={setTextValue}
                        placeholder="Glass input sampling and shadow test..."
                    />
                ) : null}
            </PreferenceGroup>
        </View>
    );
});

const OpticalCardRow = memo(function OpticalCardRow({ item }: { item: CardRowItem }) {
    const theme = useLiquidGlassTheme();
    const titleColor = theme.dark ? '#FFFFFF' : '#111111';
    const subColor = theme.dark ? 'rgba(255,255,255,0.76)' : 'rgba(17,17,17,0.72)';

    return (
        <View style={styles.rowWrap}>
            <GlassSurface
                variant="card"
                sampling="backdrop"
                samplingSource="routeScene"
                contentPlacement="aboveGlass"
                materialOverrides={{
                    opticsModel: 'referenceParity',
                    referenceHighlightStyle: 'default',
                    referenceDepthEffect: true,
                    radius: 28,
                    surfaceColor: { light: 'rgba(250,252,255,0.28)', dark: 'rgba(24,26,32,0.36)' },
                    opacity: 1,
                    blurRadius: 4,
                    refractionHeight: 22,
                    refractionAmount: -44,
                    saturation: 1.5,
                    chromaticAberration: 0,
                    highlightAlpha: 0.45,
                    highlightWidth: 0.5,
                    innerShadowStrength: 0,
                    shadowOpacity: 0.12,
                    shadowRadius: 20,
                    shadowOffsetY: 4,
                }}
                style={styles.opticalCard}
                contentStyle={styles.opticalCardContent}
            >
                <View style={styles.opticalCardBody}>
                    <View style={styles.opticalCardText}>
                        <Text size={16} weight="semibold" color={titleColor}>{item.title}</Text>
                        <Text size={12} color={subColor}>{item.subtitle}</Text>
                    </View>
                    <GlassButton appearance="tinted" tintColor="#0088FF" size="small" shape="capsule">
                        120Hz
                    </GlassButton>
                </View>
            </GlassSurface>
        </View>
    );
});

const FloatingOrbLens = memo(function FloatingOrbLens({
    index,
    running,
}: {
    index: number;
    running: boolean;
}) {
    const theme = useLiquidGlassTheme();
    const titleColor = theme.dark ? '#FFFFFF' : '#111111';
    const phase = useSharedValue(0);

    useEffect(() => {
        if (!running) {
            cancelAnimation(phase);
            return;
        }
        phase.value = 0;
        phase.value = withRepeat(
            withTiming(1, {
                duration: 2400 + index * 220,
                easing: Easing.inOut(Easing.sin),
            }),
            -1,
            true,
        );
        return () => cancelAnimation(phase);
    }, [index, phase, running]);

    const animatedStyle = useAnimatedStyle(() => {
        const direction = index % 2 === 0 ? 1 : -1;
        return {
            transform: [
                { translateX: direction * (phase.value - 0.5) * 96 },
                { translateY: Math.cos(phase.value * Math.PI) * 18 },
                { scale: 0.94 + 0.12 * phase.value },
            ],
        };
    }, [index, phase]);

    const top = 16 + (index % 4) * 94;
    const left = index % 2 === 0 ? 36 : 164;

    return (
        <GlassSurface
            variant="lens"
            positioning="floating"
            sampling="backdrop"
            samplingSource="routeScene"
            inlineBackdrop
            contentPlacement="aboveGlass"
            animatedStyle={animatedStyle}
            materialOverrides={{
                opticsModel: 'referenceParity',
                referenceHighlightStyle: 'default',
                referenceDepthEffect: true,
                radius: 28,
                surfaceColor: { light: 'rgba(255,255,255,0.06)', dark: 'rgba(18,18,18,0.12)' },
                opacity: 1,
                blurRadius: 8,
                refractionHeight: 24,
                refractionAmount: -64,
                saturation: 1.5,
                chromaticAberration: index % 2,
                highlightAlpha: 0.5,
                highlightWidth: 0.5,
                innerShadowStrength: 0,
                shadowOpacity: 0.12,
                shadowRadius: 18,
                shadowOffsetY: 4,
            }}
            style={{
                position: 'absolute',
                top,
                left,
                width: 118,
                height: 56,
                borderRadius: 28,
            }}
            contentStyle={styles.orbLabel}
        >
            <Text size={13} weight="semibold" color={titleColor}>{`Lens #${index + 1}`}</Text>
        </GlassSurface>
    );
});

export function PerfBenchmarkPage() {
    const theme = useLiquidGlassTheme();
    const [scenario, setScenario] = useState<ScenarioId>('mixed');
    const [searchQuery, setSearchQuery] = useState('');
    const [orbitActive, setOrbitActive] = useState(true);
    const [stats, setStats] = useState<LiquidGlassPerformanceStats | null>(null);
    const [sessionTag, setSessionTag] = useState('Not sampled');

    const titleColor = theme.dark ? '#FFFFFF' : '#111111';
    const secondaryColor = theme.dark ? 'rgba(255,255,255,0.74)' : 'rgba(17,17,17,0.70)';

    const startSession = useCallback((targetScenario: ScenarioId) => {
        const tag = `perf-${targetScenario}`;
        setLiquidGlassPerformanceTelemetryEnabled(true);
        beginEffectiveScrollFpsSession(tag);
        setSessionTag(tag);
        setStats(null);
    }, []);

    useEffect(() => {
        startSession('mixed');
        return () => {
            setLiquidGlassPerformanceTelemetryEnabled(false);
        };
    }, [startSession]);

    const handleSelectScenario = useCallback((next: ScenarioId) => {
        setScenario(next);
        startSession(next);
    }, [startSession]);

    const handleReadStats = useCallback(async () => {
        const snapshot = await getLiquidGlassPerformanceStats();
        setStats(snapshot);
    }, []);

    const metricsSummary = useMemo(() => {
        if (!stats) return null;
        return {
            enabled: Number(stats['effectiveScrollProbe.enabled'] ?? 0) > 0,
            refreshHz: Number(stats['effectiveScrollProbe.displayRefreshHz'] ?? 0),
            winFps: Number(stats['effectiveScrollProbe.windowFrameFps'] ?? 0),
            winP50: Number(stats['effectiveScrollProbe.windowFrameIntervalP50Ms'] ?? 0),
            winP95: Number(stats['effectiveScrollProbe.windowFrameIntervalP95Ms'] ?? 0),
            chFps: Number(stats['effectiveScrollProbe.choreographerCallbackFps'] ?? 0),
            chP95: Number(stats['effectiveScrollProbe.choreographerCallbackIntervalP95Ms'] ?? 0),
            missedVsync: Number(stats['effectiveScrollProbe.missedVsyncSlots'] ?? 0),
            scrollFps: Number(stats['effectiveScrollProbe.target0.effectiveScrollFps'] ?? 0),
            scroll120Pct: Number(stats['effectiveScrollProbe.target0.contentIntervalWithinOneVsyncRatio'] ?? 0),
            scrollMaxStall: Number(stats['effectiveScrollProbe.target0.maxContentStallMs'] ?? 0),
            consumerDraws: Number(stats.consumerDrawCount ?? 0),
            effectBuilds: Number(stats.effectBuildCount ?? 0),
            captures: Number(stats.backdropCaptureCount ?? 0),
            blurHits: Number(stats.referenceBlurCacheHitCount ?? 0),
            blurBypasses: Number(stats.referenceBlurCacheBypassCount ?? 0),
            rerecords: Number(stats.sourceRerecordExecuted ?? 0),
            scrollReuse: Number(stats.scrollReuseFrame ?? 0),
        };
    }, [stats]);

    const headerPanel = (
        <View style={styles.hudWrap}>
            <Card glassVariant="preferencePanel" contentStyle={styles.hudPanel}>
                <View style={styles.hudTopRow}>
                    <View style={styles.hudTitleWrap}>
                        <Text size={15} weight="bold" color={titleColor}>120Hz Performance Benchmark</Text>
                        <Text size={11} color={secondaryColor}>{`Session: ${sessionTag}`}</Text>
                    </View>
                    <View style={styles.actionButtons}>
                        <GlassButton
                            appearance="surface"
                            size="small"
                            shape="capsule"
                            onPress={() => startSession(scenario)}
                        >
                            Reset samples
                        </GlassButton>
                        <GlassButton
                            appearance="tinted"
                            tintColor="#0088FF"
                            size="small"
                            shape="capsule"
                            onPress={() => { void handleReadStats(); }}
                        >
                            Read metrics
                        </GlassButton>
                    </View>
                </View>

                <View style={styles.scenarioRow}>
                    <GlassButton
                        appearance={scenario === 'mixed' ? 'tinted' : 'surface'}
                        tintColor="#0088FF"
                        size="small"
                        shape="capsule"
                        onPress={() => handleSelectScenario('mixed')}
                    >
                        Mixed Controls (24)
                    </GlassButton>
                    <GlassButton
                        appearance={scenario === 'cards' ? 'tinted' : 'surface'}
                        tintColor="#0088FF"
                        size="small"
                        shape="capsule"
                        onPress={() => handleSelectScenario('cards')}
                    >
                        Optical Cards (40)
                    </GlassButton>
                    <GlassButton
                        appearance={scenario === 'animated' ? 'tinted' : 'surface'}
                        tintColor="#0088FF"
                        size="small"
                        shape="capsule"
                        onPress={() => handleSelectScenario('animated')}
                    >
                        Animated Lenses (8)
                    </GlassButton>
                </View>

                {metricsSummary ? (
                    <View style={styles.statsGrid}>
                        <Text size={11} color={titleColor}>
                            {`Display: ${metricsSummary.refreshHz ? `${Math.round(metricsSummary.refreshHz)}Hz` : '-'} | Window: ${formatFps(metricsSummary.winFps)} (P50 ${formatMs(metricsSummary.winP50)} / P95 ${formatMs(metricsSummary.winP95)})`}
                        </Text>
                        <Text size={11} color={titleColor}>
                            {`Scroll: ${formatFps(metricsSummary.scrollFps)} | ≤8.3ms: ${formatPct(metricsSummary.scroll120Pct)} | Stall: ${formatMs(metricsSummary.scrollMaxStall)} | Missed: ${formatCount(metricsSummary.missedVsync)}`}
                        </Text>
                        <Text size={10} color={secondaryColor}>
                            {`Draw:${formatCount(metricsSummary.consumerDraws)} Eff:${formatCount(metricsSummary.effectBuilds)} Cap:${formatCount(metricsSummary.captures)} Rerec:${formatCount(metricsSummary.rerecords)} Reuse:${formatCount(metricsSummary.scrollReuse)} BlurHit/Skip:${formatCount(metricsSummary.blurHits)}/${formatCount(metricsSummary.blurBypasses)}`}
                        </Text>
                        {!metricsSummary.enabled ? (
                            <Text size={10} color="#FF9500">
                                Telemetry is disabled. Run adb shell settings put global liquid_glass_telemetry 1
                            </Text>
                        ) : null}
                    </View>
                ) : (
                    <Text size={11} color={secondaryColor}>
                        Scroll or observe the lenses, then tap Read metrics.
                    </Text>
                )}

                <View style={styles.searchWrap}>
                    <SearchBar
                        value={searchQuery}
                        onChangeText={setSearchQuery}
                        label="SearchBar 10dp blur cache stress test"
                    />
                </View>
            </Card>
        </View>
    );

    if (scenario === 'animated') {
        return (
            <PageScrollView
                showsVerticalScrollIndicator={false}
                contentContainerStyle={styles.listContent}
            >
                {headerPanel}
                <View style={styles.animatedHeaderRow}>
                    <Text size={14} weight="semibold" color={titleColor}>Continuous lens motion and static panels</Text>
                    <GlassButton
                        appearance="tinted"
                        tintColor={orbitActive ? '#34C759' : '#8E8E93'}
                        size="small"
                        shape="capsule"
                        onPress={() => setOrbitActive((prev) => !prev)}
                    >
                        {orbitActive ? 'Animating' : 'Paused'}
                    </GlassButton>
                </View>
                <View style={styles.animatedStage}>
                    <View style={styles.backgroundCards}>
                        {CARD_ROWS.slice(0, 6).map((row) => (
                            <Card key={row.id} style={styles.staticBackdropCard}>
                                <Text size={15} weight="semibold" color={titleColor}>{row.title}</Text>
                                <Text size={12} color={secondaryColor}>Eight moving lenses sample this live content</Text>
                            </Card>
                        ))}
                    </View>
                    {Array.from({ length: 8 }, (_, index) => (
                        <FloatingOrbLens key={`orb-${index}`} index={index} running={orbitActive} />
                    ))}
                </View>
            </PageScrollView>
        );
    }

    if (scenario === 'cards') {
        return (
            <PageFlatList
                data={CARD_ROWS}
                keyExtractor={(item) => item.id}
                ListHeaderComponent={headerPanel}
                renderItem={({ item }) => <OpticalCardRow item={item} />}
                showsVerticalScrollIndicator={false}
                contentContainerStyle={styles.listContent}
            />
        );
    }

    return (
        <PageFlatList
            data={MIXED_ROWS}
            keyExtractor={(item) => item.id}
            ListHeaderComponent={headerPanel}
            renderItem={({ item }) => <MixedControlRow item={item} />}
            showsVerticalScrollIndicator={false}
            contentContainerStyle={styles.listContent}
        />
    );
}

const styles = StyleSheet.create({
    hudWrap: {
        paddingBottom: 12,
    },
    hudTitleWrap: {
        flex: 1,
        gap: 1,
    },
    listContent: {
        paddingHorizontal: 16,
        paddingTop: 82,
        paddingBottom: 36,
    },
    hudPanel: {
        padding: 12,
        gap: 8,
    },
    hudTopRow: {
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        gap: 8,
    },
    actionButtons: {
        flexDirection: 'row',
        gap: 8,
    },
    scenarioRow: {
        flexDirection: 'row',
        flexWrap: 'wrap',
        gap: 8,
    },
    statsGrid: {
        gap: 3,
        paddingTop: 2,
    },
    searchWrap: {
        marginTop: 2,
    },
    rowWrap: {
        marginBottom: 12,
    },
    rowHeader: {
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        gap: 12,
        paddingHorizontal: 4,
        paddingTop: 4,
    },
    rowTitleWrap: {
        flex: 1,
        gap: 2,
    },
    buttonStrip: {
        flexDirection: 'row',
        alignItems: 'center',
        flexWrap: 'wrap',
        gap: 10,
        paddingVertical: 4,
    },
    sliderRow: {
        paddingHorizontal: 4,
        paddingVertical: 4,
    },
    opticalCard: {
        height: 82,
        borderRadius: 28,
    },
    opticalCardContent: {
        flex: 1,
        justifyContent: 'center',
        paddingHorizontal: 18,
    },
    opticalCardBody: {
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        gap: 12,
    },
    opticalCardText: {
        flex: 1,
        gap: 3,
    },
    animatedHeaderRow: {
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        paddingHorizontal: 4,
    },
    animatedStage: {
        position: 'relative',
        minHeight: 480,
    },
    backgroundCards: {
        gap: 10,
    },
    staticBackdropCard: {
        padding: 16,
        gap: 4,
    },
    orbLabel: {
        flex: 1,
        alignItems: 'center',
        justifyContent: 'center',
    },
});
