import React, { useState } from 'react';
import { Image, Pressable, ScrollView, StatusBar, StyleSheet, View, useWindowDimensions } from 'react-native';
import * as ImagePicker from 'expo-image-picker';
import type { ImageSourcePropType } from 'react-native';
import { useSharedValue, withSpring } from 'react-native-reanimated';
import {
    BottomSheet,
    Button,
    Card,
    Checkbox,
    Dialog,
    Divider,
    GlassButton,
    GlassReferenceTabBar,
    GlassSlider,
    GlassSwitch,
    GlassFab,
    GlassSurface,
    LiquidGlassProvider,
    ListRow,
    NavigationBar,
    PageScaffold,
    ProgressIndicator,
    ReferenceSlider,
    SearchBar,
    SegmentedControl,
    SettingsSection,
    Slider,
    Snackbar,
    SurfaceGroup,
    Switch,
    Text,
    TopAppBar,
    useLiquidGlassTheme,
} from '@luckylca/react-native-liquid-glass';
import type { ThemeMode } from '@luckylca/react-native-liquid-glass';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import { ShowcaseApp } from './ShowcaseApp';
import { ShowcaseBackdrop } from './ShowcaseBackdrop';
import type { ShowcaseScene } from './ShowcaseBackdrop';

/**
 * Standalone Liquid Glass demo.
 *
 * Runs against this package alone: the controls, the theme and the optical
 * surface all come from one install. No other UI library is present.
 *
 * Catalog routes sample a full-screen wallpaper. The fixed fixture is used only
 * by the reference-lens route so its interaction measurements remain stable.
 */
export default function App() {
    const [themeMode, setThemeMode] = useState<ThemeMode>('system');
    const [showReferenceDemo, setShowReferenceDemo] = useState(false);
    // The reference catalog landing page is a solid canvas. Detail examples
    // switch to the wallpaper when their route is selected.
    const [sceneMode, setSceneMode] = useState<ShowcaseScene>('light');
    const [wallpaper, setWallpaper] = useState<ImageSourcePropType>();
    const pickWallpaper = async () => {
        const result = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'] });
        if (!result.canceled && result.assets[0]) setWallpaper({ uri: result.assets[0].uri });
    };
    return (
        <GestureHandlerRootView style={{ flex: 1 }}>
            <StatusBar hidden />
            {/* SafeAreaView reads from context; without a provider above it the demo
                crashes on mount with "No safe area value available". */}
            <SafeAreaProvider>
                {/* Each catalog page samples its visible wallpaper. The optical parity
                    route swaps in the fixed fixture so its measurements stay stable. */}
                <LiquidGlassProvider mode={themeMode} backdrop={showReferenceDemo ? <SceneImage /> : <ShowcaseBackdrop image={wallpaper} mode={sceneMode} />}>
                    {showReferenceDemo ? (
                        <Demo onExit={() => setShowReferenceDemo(false)} />
                    ) : (
                        <ShowcaseApp
                            mode={themeMode}
                            backgroundImage={wallpaper}
                            onModeChange={setThemeMode}
                            onPickImage={pickWallpaper}
                            onOpenReference={() => setShowReferenceDemo(true)}
                            onBackdropModeChange={setSceneMode}
                        />
                    )}
                </LiquidGlassProvider>
            </SafeAreaProvider>
        </GestureHandlerRootView>
    );
}

const TABS = ['材质', '控件', '设置'];

const FIXTURE_HEIGHT = 240;

/** Shared WebGL/native/npm visual fixture, drawn into the same 240 dp band. */
function SceneImage() {
    const { width, height } = useWindowDimensions();
    return (
        <View pointerEvents="none" style={[StyleSheet.absoluteFill, { backgroundColor: '#152033' }]}>
            <Image
                source={require('./assets/liquid-glass-reference-fixture.png')}
                style={{ position: 'absolute', left: 0, top: (height - FIXTURE_HEIGHT) / 2, width, height: FIXTURE_HEIGHT }}
                resizeMode="stretch"
            />
        </View>
    );
}

function Demo({ onExit }: { onExit?: () => void } = {}) {
    const { width, height } = useWindowDimensions();
    const theme = useLiquidGlassTheme();
    const [tab, setTab] = useState(0);
    const [notify, setNotify] = useState(true);
    const [level, setLevel] = useState(0.35);
    const [query, setQuery] = useState('');
    const [dialog, setDialog] = useState(false);
    const [sheet, setSheet] = useState(false);
    const [controlledSwitch, setControlledSwitch] = React.useState(true);
    const [sliderValue, setSliderValue] = React.useState(0.35);
    const [snack, setSnack] = useState('');
    // Start on the single-surface verification screen so a fresh install shows
    // the real Core lens immediately. The library catalog remains reachable from
    // the screen's back control.
    const [showParity, setShowParity] = useState(true);
    const [parityTaps, setParityTaps] = useState(0);
    const interactionProgress = useSharedValue(0);
    const interactionPointX = useSharedValue(56);
    const interactionPointY = useSharedValue(26);

    if (showParity) {
        return (
            <View style={{ flex: 1, backgroundColor: '#152033' }}>
                <SceneImage />
                <Text
                    type="footnote1"
                    color="#FFFFFF"
                    style={{ position: 'absolute', top: 24, left: 16 }}
                >
                    npm tarball · GlassSurface · 252 × 88 dp · touch {parityTaps}
                </Text>
                <GlassSurface
                    variant="control"
                    positioning="floating"
                    sampling="backdrop"
                    samplingSource="routeScene"
                    contentPlacement="aboveGlass"
                    interactive
                    opticalProgress={interactionProgress}
                    opticalPointX={interactionPointX}
                    opticalPointY={interactionPointY}
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'default',
                        referenceInteractionProfile: 'button',
                        radius: 44,
                        surfaceColor: { light: 'transparent', dark: 'transparent' },
                        opacity: 1,
                        blurRadius: 2,
                        refractionHeight: 12,
                        refractionAmount: -24,
                        saturation: 1.5,
                        chromaticAberration: 0,
                        highlightAlpha: 0.5,
                        highlightWidth: 0.5,
                        innerShadowStrength: 0,
                        shadowOpacity: 0.1,
                        shadowRadius: 24,
                        shadowOffsetY: 4,
                        tintAlpha: 0,
                    }}
                    style={{
                        position: 'absolute',
                        left: (width - 252) / 2,
                        top: (height - 88) / 2,
                        width: 252,
                        height: 88,
                        borderRadius: 44,
                    }}
                >
                    <Pressable
                        onPressIn={(event) => {
                            interactionPointX.value = event.nativeEvent.locationX;
                            interactionPointY.value = event.nativeEvent.locationY;
                            interactionProgress.value = withSpring(0.72, { damping: 18, stiffness: 260 });
                        }}
                        onPressOut={() => {
                            interactionProgress.value = withSpring(0, { damping: 18, stiffness: 220 });
                            setParityTaps((count) => count + 1);
                        }}
                        style={StyleSheet.absoluteFill}
                    />
                </GlassSurface>
                <Pressable
                    onPress={() => onExit ? onExit() : setShowParity(false)}
                    style={{ position: 'absolute', left: 16, bottom: 30, padding: 12 }}
                >
                    <Text type="body1" color="#FFFFFF">返回组件目录</Text>
                </Pressable>
            </View>
        );
    }

    return (
        <View style={{ flex: 1, backgroundColor: theme.colors.background }}>
            <SceneImage />
            {/* The provider backdrop is the visible route source and the native
                RenderNode that backdrop GlassSurfaces sample. */}
            <View style={{ flex: 1 }}>
                <SafeAreaView style={{ flex: 1 }}>
                    <TopAppBar
                        title="Liquid Glass"
                        back={() => {}}
                        actions={
                            <Text type="body2" color={theme.colors.onGlass} onPress={() => setDialog(true)}>
                                关于
                            </Text>
                        }
                    />
                    <ScrollView
                        contentContainerStyle={{ padding: theme.spacing.lg, gap: theme.spacing.md }}
                        keyboardShouldPersistTaps="handled"
                    >
                        <SegmentedControl tabs={TABS} selected={tab} onSelect={setTab} />

                        {tab === 0 ? (
                            <>
                                <Button type="primary" onPress={() => setShowParity(true)}>
                                    显示固定参考场景透镜
                                </Button>
                                {/*
                                 * One material profile per role. `variant` picks the
                                 * optical parameters; `sampling` picks what it samples.
                                 */}
                                <GlassSurface variant="card" sampling="backdrop" style={{ padding: theme.spacing.lg }}>
                                    <View style={{ gap: theme.spacing.xs }}>
                                        <Text type="headline1">折射、色散与高光</Text>
                                        <Text type="body2" color={theme.colors.onGlassSecondary}>
                                            variant=&quot;card&quot; 会取主题里该角色的材质数值，交给原生渲染器。
                                        </Text>
                                    </View>
                                </GlassSurface>

                                <GlassSurface variant="preferencePanel" sampling="backdrop" style={{ padding: theme.spacing.lg }}>
                                    <Text type="body1">variant=&quot;preferencePanel&quot;</Text>
                                </GlassSurface>

                                <GlassSurface variant="control" sampling="backdrop" style={{ padding: theme.spacing.md }}>
                                    <Text type="body2" color={theme.colors.onGlassSecondary}>
                                        variant=&quot;control&quot; — 小尺寸控件用的材质
                                    </Text>
                                </GlassSurface>

                                <View style={{ flexDirection: 'row', gap: theme.spacing.sm }}>
                                    <GlassButton appearance="tinted" onPress={() => setSnack('材质按钮')} style={{ flex: 1 }}>
                                        材质按钮
                                    </GlassButton>
                                    <GlassButton appearance="surface" onPress={() => setSheet(true)} style={{ flex: 1 }}>
                                        打开面板
                                    </GlassButton>
                                </View>

                                <GlassSurface variant="preferencePanel" sampling="backdrop" style={{ padding: theme.spacing.lg, gap: theme.spacing.md }}>
                                    <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
                                        <Text type="body1">免打扰</Text>
                                        <GlassSwitch
                                            accessibilityLabel="免打扰"
                                            defaultValue={false}
                                            onValueChange={(next) => setSnack(next ? '免打扰已开启' : '免打扰已关闭')}
                                        />
                                    </View>
                                    <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
                                        <Text type="body1">受控开关</Text>
                                        <GlassSwitch
                                            accessibilityLabel="受控开关"
                                            value={controlledSwitch}
                                            onValueChange={setControlledSwitch}
                                        />
                                    </View>
                                    <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
                                        <Text type="body1">玻璃开关</Text>
                                        <GlassSwitch accessibilityLabel="开关（启用）" defaultValue />
                                    </View>
                                </GlassSurface>

                                <GlassReferenceTabBar
                                    accessibilityLabel="玻璃标签栏"
                                    items={[
                                        { label: '首页' },
                                        { label: '主题' },
                                        { label: '设置' },
                                        { label: '关于' },
                                    ]}
                                    onSelect={(next) => setSnack(`标签 ${next + 1}`)}
                                />

                                <GlassSurface variant="preferencePanel" sampling="backdrop" style={{ padding: theme.spacing.lg, gap: theme.spacing.md }}>
                                    <View style={{ flexDirection: 'row', justifyContent: 'space-between' }}>
                                        <Text type="body1">玻璃滑块</Text>
                                        <Text type="body2" color={theme.colors.onGlassSecondary}>{Math.round(sliderValue * 100)}%</Text>
                                    </View>
                                    <GlassSlider
                                        accessibilityLabel="玻璃滑块"
                                        value={sliderValue}
                                        onValueChange={setSliderValue}
                                    />
                                    <GlassSlider
                                        accessibilityLabel="步进滑块"
                                        defaultValue={0.4}
                                        step={0.2}
                                        onValueChange={(next) => setSnack(`步进 ${Math.round(next * 100)}%`)}
                                    />
                                </GlassSurface>
                            </>
                        ) : null}

                        {tab === 1 ? (
                            <>
                                <GlassSurface variant="search" sampling="backdrop">
                                    <SearchBar
                                        value={query}
                                        onChangeText={setQuery}
                                        onSearch={(text) => setSnack(`搜索：${text || '（空）'}`)}
                                        label="搜索"
                                    />
                                </GlassSurface>

                                <GlassSurface variant="preferencePanel" sampling="backdrop">
                                    <SurfaceGroup>
                                        <ListRow
                                            title="开关"
                                            trailing={<Switch value={notify} onValueChange={setNotify} />}
                                        />
                                        <ListRow
                                            title="复选框"
                                            trailing={<Checkbox value={notify} onValueChange={setNotify} />}
                                        />
                                        <ListRow
                                            title="滑杆"
                                            summary={`${Math.round(level * 100)}%`}
                                            trailing={
                                                <Slider
                                                    value={level}
                                                    onValueChange={setLevel}
                                                    style={{ width: 140 }}
                                                    accessibilityLabel="音量"
                                                />
                                            }
                                        />
                                    </SurfaceGroup>
                                </GlassSurface>

                                <GlassSurface variant="control" sampling="backdrop" style={{ padding: theme.spacing.lg }}>
                                    <View style={{ gap: theme.spacing.sm }}>
                                        <Text type="footnote1" color={theme.colors.onGlassSecondary}>
                                            参考滑杆：按比例取值，0..1
                                        </Text>
                                        <ReferenceSlider fraction={level} onValueChange={setLevel} accessibilityLabel="参考滑杆" />
                                    </View>
                                </GlassSurface>

                                <ProgressIndicator progress={level} />
                                <ProgressIndicator indeterminate />
                            </>
                        ) : null}

                        {tab === 2 ? (
                            <PageScaffold topBar={<TopAppBar title="设置" />}>
                                <View style={{ gap: theme.spacing.md }}>
                                    <SettingsSection title="外观">
                                        <ListRow
                                            title="通知"
                                            trailing={<Switch value={notify} onValueChange={setNotify} />}
                                        />
                                        <ListRow title="材质" summary="由主题的 glass.materials 决定" />
                                    </SettingsSection>
                                    <Divider />
                                    <Text type="body2" color={theme.colors.onGlassSecondary}>
                                        同一套控件在 routeScene 采样下会折射下方正文；
                                        这里的 inlineBackdrop 只用于在没有录屏器的环境展示材质。
                                    </Text>
                                </View>
                            </PageScaffold>
                        ) : null}
                    </ScrollView>

                    <NavigationBar items={TABS.map((label) => ({ label }))} selected={tab} onSelect={setTab} />
                    <GlassFab accessibilityLabel="新建" primary onPress={() => setSnack('FAB')}>
                        <Text type="headline1" color={theme.colors.onGlass}>+</Text>
                    </GlassFab>
                </SafeAreaView>
            </View>

            <Dialog
                visible={dialog}
                title="@luckylca/react-native-liquid-glass"
                summary="Liquid Glass 组件库，提供玻璃控件、主题、动效与原生渲染引擎。"
                closeOnClickModal
                onClose={() => setDialog(false)}
            >
                <Button type="primary" onPress={() => setDialog(false)}>
                    知道了
                </Button>
            </Dialog>

            <BottomSheet visible={sheet} title="面板" onClose={() => setSheet(false)}>
                <Card>
                    <Text type="body1">BottomSheet 同样建立在自己的材质上。</Text>
                </Card>
            </BottomSheet>

            <Snackbar
                visible={snack !== ''}
                message={snack}
                withDismissAction
                onDismiss={() => setSnack('')}
            />
        </View>
    );
}
