import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Ionicons } from '@expo/vector-icons';
import { AlphaType, ColorType, useImage } from '@shopify/react-native-skia';
import {
    AdaptiveLuminance,
    BottomSheet,
    Button,
    Card,
    Checkbox,
    Dialog,
    Divider,
    GlassButton,
    GlassFab,
    GlassMagnifier,
    GlassSlider,
    GlassRouteTransitionScope,
    GlassSwitch,
    GlassSurface,
    Input,
    ListRow,
    Menu,
    NavigationBar,
    NumberWheel,
    PageFlatList,
    PageFlashList,
    PageScaffold as LibraryPageScaffold,
    PageScrollView,
    ProgressIndicator,
    ProgressiveBlur,
    PreferenceGroup,
    RouteGlassCaptureScope,
    RouteGlassCaptureSource,
    ReferenceSlider,
    ReferenceTabBar,
    SearchBar,
    Slider,
    Snackbar,
    SurfaceGroup,
    Text,
    TopAppBar,
    FlightIcon,
    GlassOverlay,
    useGlassInsideCaptureScope,
    useLiquidGlassTheme,
} from '@newhu/react-native-liquid-glass';
import type { ThemeMode } from '@newhu/react-native-liquid-glass';
import { BackHandler, Linking, PixelRatio, Pressable, Share, StyleSheet, TextInput, View, useWindowDimensions } from 'react-native';
import type { ImageSourcePropType, LayoutChangeEvent, StyleProp, ViewStyle } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, { Easing, runOnJS, useAnimatedReaction, useAnimatedStyle, useSharedValue, withSpring, withTiming } from 'react-native-reanimated';
import type { SharedValue } from 'react-native-reanimated';
import type { ShowcaseScene } from './ShowcaseBackdrop';
import { SettingsDemoPage } from './SettingsDemoPage';
import { PerfBenchmarkPage } from './PerfBenchmarkPage';
import { averageRgbaRelativeLuminance, coverImageSampleRect } from './adaptiveLuminanceSampling';

type PageId =
    | 'home'
    | 'buttons'
    | 'toggle'
    | 'slider'
    | 'tabs'
    | 'dialog'
    | 'playground'
    | 'adaptive'
    | 'blur'
    | 'magnifier'
    | 'text-glass'
    | 'more-controls'
    | 'lock'
    | 'control'
    | 'scroll'
    | 'lazy-scroll'
    | 'perf-benchmark'
    | 'settings'
    | 'about';

type CatalogItem = {
    id: PageId | 'reference';
    title: string;
};

const CATALOG: { title: string; items: CatalogItem[] }[] = [
    {
        title: '液态玻璃组件',
        items: [
            { id: 'buttons', title: '按钮' },
            { id: 'toggle', title: '开关' },
            { id: 'slider', title: '滑块' },
            { id: 'tabs', title: '底部标签栏' },
            { id: 'dialog', title: '对话框' },
            { id: 'more-controls', title: '更多控件' },
        ],
    },
    {
        title: '系统 UI',
        items: [
            { id: 'lock', title: '锁屏（SDF 纹理）' },
            { id: 'control', title: '控制中心' },
            { id: 'magnifier', title: '放大镜' },
        ],
    },
    {
        title: '实验性功能',
        items: [
            { id: 'perf-benchmark', title: '120Hz 性能基准测试' },
            { id: 'playground', title: '玻璃游乐场' },
            { id: 'adaptive', title: '自适应亮度玻璃' },
            { id: 'blur', title: '渐进模糊' },
            { id: 'scroll', title: '滚动容器' },
            { id: 'lazy-scroll', title: '懒加载滚动容器' },
            { id: 'text-glass', title: '文字玻璃（SDF 纹理）' },
        ],
    },
    {
        title: '系统',
        items: [
            { id: 'settings', title: '设置' },
            { id: 'about', title: '关于' },
        ],
    },
];

const TITLES: Record<PageId, string> = {
    home: 'Liquid Glass',
    buttons: '按钮',
    toggle: '开关',
    slider: '滑块',
    tabs: '底部标签栏',
    dialog: '对话框',
    playground: '玻璃游乐场',
    adaptive: '自适应亮度玻璃',
    blur: '渐进模糊',
    magnifier: '放大镜',
    'text-glass': '文字玻璃',
    'more-controls': '更多控件',
    lock: '锁屏',
    control: '控制中心',
    scroll: '滚动容器',
    'lazy-scroll': '懒加载滚动容器',
    'perf-benchmark': '120Hz 性能基准测试',
    settings: '设置',
    about: '关于',
};

const LONG_LIST = Array.from({ length: 100 }, (_, index) => ({
    id: `item-${index + 1}`,
    title: `玻璃内容行 ${String(index + 1).padStart(3, '0')}`,
    summary: index % 3 === 0 ? '可回收列表保持相同的交互和材质' : 'Liquid Glass · Expo component catalog',
}));

const REGULAR_LIST = LONG_LIST.slice(0, 20);
const PAGE_TRANSITION = { duration: 200, easing: Easing.bezier(0.25, 0.1, 0.25, 1) };
const DEFAULT_ADAPTIVE_WALLPAPER = require('./android-native/app/src/main/res/drawable-nodpi/ref_wallpaper.png');

interface ShowcaseAppProps {
    mode: ThemeMode;
    backgroundImage?: ImageSourcePropType;
    onModeChange: (mode: ThemeMode) => void;
    onPickImage: () => void;
    onOpenReference: () => void;
    onBackdropModeChange: (mode: ShowcaseScene) => void;
}

export function ShowcaseApp({ mode, backgroundImage, onModeChange, onPickImage, onOpenReference, onBackdropModeChange }: ShowcaseAppProps) {
    const theme = useLiquidGlassTheme();
    const insets = useSafeAreaInsets();
    const [page, setPage] = useState<PageId>('home');
    const [notice, setNotice] = useState('');
    const [dialogVisible, setDialogVisible] = useState(false);
    const [sheetVisible, setSheetVisible] = useState(false);
    const [masterToggle, setMasterToggle] = useState(true);
    const [quietToggle, setQuietToggle] = useState(true);
    const [checkbox, setCheckbox] = useState(true);
    const [slider, setSlider] = useState(0.5);
    const [selectedTab, setSelectedTab] = useState(0);
    const [selectedTab2, setSelectedTab2] = useState(0);
    const [luminance, setLuminance] = useState(0.5);
    const [playground, setPlayground] = useState<PlaygroundValues>({ corner: 0.5, blur: 0, height: 0.2, amount: 0.2, chromatic: 0, sheet: true });
    const [projectName, setProjectName] = useState('');
    const [noteText, setNoteText] = useState('');
    const [wheelValue, setWheelValue] = useState(20);
    const [menuVisible, setMenuVisible] = useState(false);
    const [menuIndex, setMenuIndex] = useState(0);
    const [menuAnchor, setMenuAnchor] = useState<{ x: number; y: number; width: number; height: number }>();
    const [pageTransitionsEnabled, setPageTransitionsEnabled] = useState(false);
    const pageTransitionsRef = useRef(pageTransitionsEnabled);
    pageTransitionsRef.current = pageTransitionsEnabled;
    const menuAnchorRef = useRef<View>(null);
    const pageOpacity = useSharedValue(1);
    const pageX = useSharedValue(0);
    const transitionDirection = useRef<'enter' | 'exit'>('enter');
    const firstPageRender = useRef(true);

    const sceneModeForPage = (target: PageId, isDark: boolean): ShowcaseScene => {
        if (target === 'settings' || target === 'about') {
            return isDark ? 'dark' : target === 'settings' ? 'settings-light' : 'light';
        }
        if (target === 'home') return isDark ? 'dark' : 'light';
        return 'wallpaper';
    };

    useEffect(() => {
        // The reference catalog landing page is a plain canvas. Glass showcase
        // routes sample the wallpaper; Settings and About use their own canvas.
        onBackdropModeChange(sceneModeForPage(page, theme.dark));
    }, [onBackdropModeChange, page, theme.dark]);

    const installPage = (next: PageId, direction: 'enter' | 'exit') => {
        transitionDirection.current = direction;
        pageOpacity.value = 0;
        pageX.value = direction === 'enter' ? 16 : -16;
        onBackdropModeChange(sceneModeForPage(next, theme.dark));
        setPage(next);
    };
    const goTo = (next: PageId | 'reference') => {
        if (next === 'reference') {
            onOpenReference();
            return;
        }
        if (next === page) return;
        setNotice('');
        if (!pageTransitionsEnabled) {
            pageOpacity.value = 1;
            pageX.value = 0;
            onBackdropModeChange(sceneModeForPage(next, theme.dark));
            setPage(next);
            return;
        }
        pageOpacity.value = withTiming(0, PAGE_TRANSITION);
        pageX.value = withTiming(-16, PAGE_TRANSITION, (finished) => {
            if (finished) runOnJS(installPage)(next, 'enter');
        });
    };
    const closePage = () => {
        if (page === 'home') return;
        setNotice('');
        if (!pageTransitionsEnabled) {
            pageOpacity.value = 1;
            pageX.value = 0;
            onBackdropModeChange(sceneModeForPage('home', theme.dark));
            setPage('home');
            return;
        }
        pageOpacity.value = withTiming(0, PAGE_TRANSITION);
        pageX.value = withTiming(16, PAGE_TRANSITION, (finished) => {
            if (finished) runOnJS(installPage)('home', 'exit');
        });
    };

    useEffect(() => {
        if (firstPageRender.current) {
            firstPageRender.current = false;
            return;
        }
        if (!pageTransitionsRef.current) {
            pageOpacity.value = 1;
            pageX.value = 0;
            return;
        }
        const initialOffset = transitionDirection.current === 'enter' ? 16 : -16;
        pageOpacity.value = 0;
        pageX.value = initialOffset;
        let secondFrame = 0;
        const firstFrame = requestAnimationFrame(() => {
            secondFrame = requestAnimationFrame(() => {
                pageOpacity.value = withTiming(1, PAGE_TRANSITION);
                pageX.value = withTiming(0, PAGE_TRANSITION);
            });
        });
        return () => {
            cancelAnimationFrame(firstFrame);
            if (secondFrame) cancelAnimationFrame(secondFrame);
        };
    }, [page, pageOpacity, pageX]);

    useEffect(() => {
        if (page === 'home') return;
        const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
            closePage();
            return true;
        });
        return () => subscription.remove();
    }, [page]);

    const animatedPageStyle = useAnimatedStyle(() => ({
        opacity: pageOpacity.value,
        transform: [{ translateX: pageX.value }],
    }));
    const openMenu = () => menuAnchorRef.current?.measureInWindow((x, y, width, height) => {
        setMenuAnchor({ x, y, width, height });
        setMenuVisible(true);
    });
    const headerActions = (
        <Pressable
            accessibilityRole="button"
            accessibilityLabel={`当前主题：${theme.dark ? 'dark' : mode}，点击切换`}
            onPress={() => onModeChange(theme.dark ? 'light' : 'dark')}
            hitSlop={12}
            style={{ padding: 8 }}
        >
            <Ionicons name={theme.dark ? 'moon' : 'sunny'} size={20} color={theme.colors.onGlass} />
        </Pressable>
    );

    const content = page === 'home' ? (
        <CatalogHome onSelect={goTo} />
    ) : page === 'buttons' ? (
        <ButtonsPage />
    ) : page === 'toggle' ? (
        <TogglePage checked={masterToggle} onCheckedChange={setMasterToggle} quiet={quietToggle} onQuietChange={setQuietToggle} />
    ) : page === 'slider' ? (
        <SliderPage value={slider} onChange={setSlider} />
    ) : page === 'tabs' ? (
        <TabsPage selected={selectedTab} onSelect={setSelectedTab} selectedSecond={selectedTab2} onSelectSecond={setSelectedTab2} />
    ) : page === 'dialog' ? (
        <DialogPage />
    ) : page === 'playground' ? (
        <PlaygroundPage
            value={playground}
            onChange={(key, value) => setPlayground((current) => ({ ...current, [key]: value }))}
            onToggleSheet={() => setPlayground((current) => ({ ...current, sheet: !current.sheet }))}
            onReset={() => setPlayground({ corner: 0.5, blur: 0, height: 0.2, amount: 0.2, chromatic: 0, sheet: playground.sheet })}
        />
    ) : page === 'adaptive' ? (
        <AdaptivePage luminance={luminance} backgroundImage={backgroundImage} onLuminanceChange={setLuminance} />
    ) : page === 'blur' ? (
        <ProgressiveBlurPage />
    ) : page === 'magnifier' ? (
        <MagnifierPage />
    ) : page === 'text-glass' ? (
        <TextGlassPage />
    ) : page === 'more-controls' ? (
        <MoreControlsPage
            projectName={projectName}
            onProjectNameChange={setProjectName}
            note={noteText}
            onNoteChange={setNoteText}
            wheelValue={wheelValue}
            onWheelChange={setWheelValue}
            menuAnchorRef={menuAnchorRef}
            onOpenMenu={openMenu}
            onShowDialog={() => setDialogVisible(true)}
            onShowSheet={() => setSheetVisible(true)}
            selectedMenuIndex={menuIndex}
            checked={checkbox}
            onCheckedChange={setCheckbox}
        />
    ) : page === 'lock' ? (
        <LockScreenPage />
    ) : page === 'control' ? (
        <ControlCenterPage />
    ) : page === 'scroll' ? (
        <PageFlatList
            data={REGULAR_LIST}
            keyExtractor={(item) => item.id}
            contentContainerStyle={styles.glassScrollContent}
            ItemSeparatorComponent={() => <View style={{ height: 16 }} />}
            renderItem={() => <ReferenceScrollCard />}
        />
    ) : page === 'lazy-scroll' ? (
        <PageFlashList
            data={LONG_LIST}
            keyExtractor={(item) => item.id}
            contentContainerStyle={styles.glassScrollContent}
            ItemSeparatorComponent={() => <View style={{ height: 16 }} />}
            renderItem={() => <ReferenceScrollCard />}
        />
    ) : page === 'perf-benchmark' ? (
        <PerfBenchmarkPage />
    ) : page === 'settings' ? (
        <SettingsDemoPage
            dark={theme.dark}
            onAction={setNotice}
            transitionsEnabled={pageTransitionsEnabled}
            onTransitionsEnabledChange={setPageTransitionsEnabled}
        />
    ) : (
        <AboutPage />
    );

    return (
        <View style={[styles.root, { backgroundColor: page === 'settings'
            ? (theme.dark ? '#000000' : '#F0F0F5')
            : page === 'about' || page === 'home'
                ? (theme.dark ? '#000000' : '#FFFFFF')
                : 'transparent' }]}>
            <View style={[styles.safeArea, { paddingLeft: insets.left, paddingRight: insets.right }]}>
                <GlassRouteTransitionScope translateX={pageX}>
                    <Animated.View style={[styles.screen, animatedPageStyle]}>
                        {page === 'home' || page === 'settings' || page === 'about' ? content : <View style={styles.screen}>{content}</View>}
                    </Animated.View>
                </GlassRouteTransitionScope>
                {page === 'home' ? (
                    <GlassButton
                        accessibilityLabel={theme.dark ? '切换到浅色主题' : '切换到深色主题'}
                        appearance="surface"
                        size="large"
                        height={56}
                        shape="circle"
                        highlight={false}
                        onPress={() => onModeChange(theme.dark ? 'light' : 'dark')}
                        style={styles.homeThemeButton}
                    >
                        <Ionicons name={theme.dark ? 'sunny' : 'moon'} size={32} color={theme.dark ? '#FFFFFF' : '#000000'} />
                    </GlassButton>
                ) : (
                    <GlassOverlay zIndex={120}>
                        <View pointerEvents="box-none" style={StyleSheet.absoluteFillObject}>
                            <DetailChrome
                                onBack={closePage}
                                onToggleTheme={() => onModeChange(theme.dark ? 'light' : 'dark')}
                                onPickImage={onPickImage}
                                dark={theme.dark}
                                // This long form page has interactive controls at
                                // the bottom. A fixed image-picker CTA obscures the
                                // NumberWheel there, so keep the scene picker on the
                                // other detail routes and let this page use its full
                                // viewport.
                                showPickImage={page !== 'settings' && page !== 'about' && page !== 'more-controls' && page !== 'perf-benchmark' && !menuVisible}
                            />
                        </View>
                    </GlassOverlay>
                )}
            </View>
            <Dialog
                visible={dialogVisible}
                title="Liquid Glass"
                summary="对话框在玻璃层上方呈现内容，并保留返回键和点击遮罩关闭。"
                onClose={() => setDialogVisible(false)}
            >
                <Button type="primary" onPress={() => setDialogVisible(false)}>完成</Button>
            </Dialog>
            <Menu
                visible={menuVisible}
                anchor={menuAnchor}
                selectedIndex={menuIndex}
                onClose={() => setMenuVisible(false)}
                items={[
                    { label: '按名称排序', onPress: () => setMenuIndex(0) },
                    { label: '按最近使用', summary: '更新排序方式', onPress: () => setMenuIndex(1) },
                    { label: '已禁用选项', disabled: true },
                ]}
            />
            <BottomSheet visible={sheetVisible} title="快速操作" onClose={() => setSheetVisible(false)}>
                <View style={{ gap: 12 }}>
                    <Text type="body1" color={theme.colors.onGlassSecondary}>底部面板使用同一个光学表面 API。</Text>
                    <Button type="primary" onPress={() => setSheetVisible(false)}>关闭面板</Button>
                </View>
            </BottomSheet>
            <Snackbar visible={notice !== ''} message={notice} withDismissAction onDismiss={() => setNotice('')} />
        </View>
    );
}

function DetailChrome({ onBack, onToggleTheme, onPickImage, dark, showPickImage = true }: { onBack: () => void; onToggleTheme: () => void; onPickImage: () => void; dark: boolean; showPickImage?: boolean }) {
    return (
        <>
            <GlassButton accessibilityLabel="返回" appearance="surface" size="large" height={56} shape="circle" highlight={false} onPress={onBack} style={styles.backButton}>
                <Ionicons name="arrow-back" size={32} color={dark ? '#FFFFFF' : '#000000'} />
            </GlassButton>
            <GlassButton accessibilityLabel={dark ? '切换到浅色主题' : '切换到深色主题'} appearance="surface" size="large" height={56} shape="circle" highlight={false} onPress={onToggleTheme} style={styles.detailThemeButton}>
                <Ionicons name={dark ? 'sunny' : 'moon'} size={32} color={dark ? '#FFFFFF' : '#000000'} />
            </GlassButton>
            {showPickImage ? (
                <GlassButton appearance="tinted" tintColor="#0088FF" size="large" height={56} width={116} contentPaddingHorizontal={24} labelFontSize={16} onPress={onPickImage} style={styles.pickImageButton}>
                    选择图片
                </GlassButton>
            ) : null}
        </>
    );
}

function CatalogHome({ onSelect }: { onSelect: (id: PageId | 'reference') => void }) {
    const theme = useLiquidGlassTheme();
    return (
        <PageScrollView style={{ backgroundColor: theme.dark ? '#000000' : '#FFFFFF' }} contentContainerStyle={styles.catalogContent} showsVerticalScrollIndicator={false}>
            <Text size={28} weight="medium" color={theme.dark ? '#FFFFFF' : '#000000'} style={styles.catalogTitle}>液态玻璃目录</Text>
            {CATALOG.map((section, sectionIndex) => (
                <View key={section.title} style={[styles.catalogSection, sectionIndex > 0 && { marginTop: 14 }]}>
                    <Text size={15} weight="medium" color="#0088FF" style={styles.catalogSectionTitle}>{section.title}</Text>
                    {section.items.map((item) => (
                        <Pressable key={item.id} onPress={() => onSelect(item.id)} style={styles.catalogRow}>
                            <Text size={17} color={theme.dark ? '#FFFFFF' : '#000000'}>{item.title}</Text>
                        </Pressable>
                    ))}
                </View>
            ))}
        </PageScrollView>
    );
}

function PageScaffold({ children }: { children: ReactNode }) {
    return <PageScrollView contentContainerStyle={styles.pageContent} keyboardShouldPersistTaps="handled" showsVerticalScrollIndicator={false}>{children}</PageScrollView>;
}

function Panel({ children, style }: { children: ReactNode; style?: StyleProp<ViewStyle> }) {
    return (
        <GlassSurface
            variant="preferencePanel"
            sampling="backdrop"
            samplingSource="themeBackdrop"
            inlineBackdrop
            intrinsicInlineBackdrop
            contentStyle={{ flex: 0, width: '100%' }}
            style={style}
        >
            <View style={styles.panelContent}>{children}</View>
        </GlassSurface>
    );
}

function PageTitle({ title, detail }: { title: string; detail: string }) {
    return (
        <View style={{ gap: 6, marginBottom: 8 }}>
            <Text type="headline1" weight="bold" color="#FFFFFF">{title}</Text>
            <Text type="body2" color="rgba(255,255,255,0.8)" style={{ lineHeight: 21 }}>{detail}</Text>
        </View>
    );
}

function ButtonsPage() {
    return (
        <View style={styles.centerStage}>
            <GlassButton appearance="transparent" size="large" width={208} contentPaddingHorizontal={0} labelFontSize={15} labelScaleX={0.98}>
                Transparent Liquid Button
            </GlassButton>
            <GlassButton appearance="surface" surfaceColor="rgba(255,255,255,0.3)" size="large" width={182} contentPaddingHorizontal={0} labelFontSize={15} labelScaleX={0.98}>
                Surface Liquid Button
            </GlassButton>
            <GlassButton appearance="tinted" tintColor="#0088FF" size="large" width={169} contentPaddingHorizontal={0} labelFontSize={15} labelScaleX={0.89}>
                Tinted Liquid Button
            </GlassButton>
            <GlassButton appearance="tinted" tintColor="#FF8D28" size="large" width={169} contentPaddingHorizontal={0} labelFontSize={15} labelScaleX={0.89}>
                Tinted Liquid Button
            </GlassButton>
        </View>
    );
}

function TogglePage({ checked, onCheckedChange, quiet, onQuietChange }: { checked: boolean; onCheckedChange: (value: boolean) => void; quiet: boolean; onQuietChange: (value: boolean) => void }) {
    const theme = useLiquidGlassTheme();
    return (
        <View style={styles.centerStage}>
            <View style={{ paddingHorizontal: 32 }}>
                <GlassSwitch value={checked} onValueChange={onCheckedChange} accessibilityLabel="Toggle on wallpaper" />
            </View>
            <View style={{ padding: 24 }}>
                <View style={[styles.toggleCard, { backgroundColor: theme.dark ? '#121212' : '#FFFFFF' }]}>
                    <View style={{ paddingHorizontal: 32 }}>
                        <GlassSwitch value={quiet} onValueChange={onQuietChange} accessibilityLabel="Toggle on card" />
                    </View>
                </View>
            </View>
        </View>
    );
}

function SliderPage({ value, onChange }: { value: number; onChange: (value: number) => void }) {
    const theme = useLiquidGlassTheme();
    const { width } = useWindowDimensions();
    return (
        <View style={styles.centerStage}>
            <View style={{ width: width - 64 }}>
                <GlassSlider value={value} onValueChange={onChange} accessibilityLabel="Liquid Slider" />
            </View>
            <View style={{ width, padding: 24, alignItems: 'center' }}>
                <View style={[styles.sliderCard, { width: width - 48, backgroundColor: theme.dark ? '#121212' : '#FFFFFF' }]}>
                    <View style={{ paddingHorizontal: 32, transform: [{ translateY: 8 }] }}>
                        <GlassSlider value={value} onValueChange={onChange} accessibilityLabel="Liquid Slider on card" />
                    </View>
                </View>
            </View>
        </View>
    );
}

function TabsPage({ selected, onSelect, selectedSecond, onSelectSecond }: { selected: number; onSelect: (index: number) => void; selectedSecond: number; onSelectSecond: (index: number) => void }) {
    const { width } = useWindowDimensions();
    const theme = useLiquidGlassTheme();
    const iconColor = theme.dark ? '#FFFFFF' : '#000000';
    const activeIconColor = theme.dark ? '#0091FF' : '#0088FF';
    const renderIcon = (_index: number, active: boolean) => <FlightIcon color={active ? activeIconColor : iconColor} size={24} />;
    return (
        <View style={[styles.centerStage, { gap: 32 }]}> 
            <ReferenceTabBar
                items={[{ label: 'Tab 1' }, { label: 'Tab 2' }, { label: 'Tab 3' }]}
                selected={selected}
                onSelect={onSelect}
                renderIcon={renderIcon}
                style={{ width: width - 72 }}
            />
            <ReferenceTabBar
                items={[{ label: 'Tab 1' }, { label: 'Tab 2' }, { label: 'Tab 3' }, { label: 'Tab 4' }]}
                selected={selectedSecond}
                onSelect={onSelectSecond}
                renderIcon={renderIcon}
                style={{ width: width - 72 }}
            />
        </View>
    );
}

function DialogActionPill({
    label,
    backgroundColor,
    textColor,
    onPress,
}: {
    label: string;
    backgroundColor: string;
    textColor: string;
    onPress: () => void;
}) {
    const press = useSharedValue(0);
    const tap = useMemo(() => Gesture.Tap()
        .maxDuration(60_000)
        .onBegin(() => {
            press.value = withSpring(1, { damping: 28, stiffness: 520, mass: 1 });
        })
        .onEnd((_event, success) => {
            if (success) runOnJS(onPress)();
        })
        .onFinalize(() => {
            press.value = withSpring(0, { damping: 26, stiffness: 460, mass: 1 });
        }), [onPress, press]);
    const pillStyle = useAnimatedStyle(() => ({
        transform: [{ scale: 1 - 0.05 * press.value }],
    }), [press]);
    const veilStyle = useAnimatedStyle(() => ({
        opacity: 0.16 * press.value,
    }), [press]);
    return (
        <GestureDetector gesture={tap}>
            <Animated.View
                accessible
                accessibilityRole="button"
                accessibilityLabel={label}
                collapsable={false}
                style={[styles.dialogAction, { backgroundColor, overflow: 'hidden' }, pillStyle]}
            >
                <Animated.View pointerEvents="none" style={[StyleSheet.absoluteFillObject, { backgroundColor: '#FFFFFF' }, veilStyle]} />
                <Text size={16} weight="medium" color={textColor}>{label}</Text>
            </Animated.View>
        </GestureDetector>
    );
}

function DialogPage() {
    const theme = useLiquidGlassTheme();
    return (
        <View style={[styles.dialogScrim, { backgroundColor: theme.dark ? 'rgba(18,18,18,0.56)' : 'rgba(41,41,58,0.23)' }]}>
            <GlassSurface
                variant="dialog"
                sampling="backdrop"
                samplingSource="routeScene"
                contentPlacement="aboveGlass"
                materialOverrides={{
                    opticsModel: 'referenceParity',
                    referenceHighlightStyle: 'plain',
                    radius: 48,
                    surfaceColor: { light: 'rgba(250,250,250,0.6)', dark: 'rgba(18,18,18,0.4)' },
                    opacity: 1,
                    blurRadius: theme.dark ? 8 : 16,
                    refractionHeight: 24,
                    refractionAmount: -48,
                    saturation: 1.5,
                    chromaticAberration: 0,
                    highlightAlpha: 0.38,
                    highlightWidth: 0.5,
                    innerShadowStrength: 0,
                    shadowOpacity: 0.1,
                    shadowRadius: 24,
                    shadowOffsetY: 4,
                }}
                style={[styles.dialogCard, { height: 276 }]}
            >
                <Text size={24} weight="medium" color={theme.dark ? '#FFFFFF' : '#000000'} style={{ paddingHorizontal: 28, paddingTop: 24 }}>Dialog Title</Text>
                <Text numberOfLines={5} ellipsizeMode="clip" size={14} color={theme.dark ? 'rgba(255,255,255,0.78)' : 'rgba(0,0,0,0.68)'} style={[styles.dialogBody, { paddingTop: 22, letterSpacing: -0.3 }]}>
                    {'Lorem ipsum dolor sit amet,\nconsectetur adipiscing elit, sed do\neiusmod tempor incididunt ut labore\net dolore magna aliqua. Ut enim ad\nminim veniam, quis nostrud'}
                </Text>
                <View style={styles.dialogActions}>
                    <DialogActionPill
                        label="Cancel"
                        backgroundColor={theme.dark ? 'rgba(18,18,18,0.2)' : 'rgba(250,250,250,0.2)'}
                        textColor={theme.dark ? '#FFFFFF' : '#000000'}
                        onPress={() => {}}
                    />
                    <DialogActionPill
                        label="Okay"
                        backgroundColor="#0088FF"
                        textColor="#FFFFFF"
                        onPress={() => {}}
                    />
                </View>
            </GlassSurface>
        </View>
    );
}

function MoreControlsPage({
    projectName,
    onProjectNameChange,
    note,
    onNoteChange,
    wheelValue,
    onWheelChange,
    menuAnchorRef,
    onOpenMenu,
    onShowDialog,
    onShowSheet,
    selectedMenuIndex,
    checked,
    onCheckedChange,
}: {
    projectName: string;
    onProjectNameChange: (value: string) => void;
    note: string;
    onNoteChange: (value: string) => void;
    wheelValue: number;
    onWheelChange: (value: number) => void;
    menuAnchorRef: React.RefObject<View | null>;
    onOpenMenu: () => void;
    onShowDialog: () => void;
    onShowSheet: () => void;
    selectedMenuIndex: number;
    checked: boolean;
    onCheckedChange: (value: boolean) => void;
}) {
    const theme = useLiquidGlassTheme();
    const [searchQuery, setSearchQuery] = useState('');
    return (
        <PageScaffold>
            <PageTitle title="More Controls" detail="输入、弹出菜单、数字滚轮与偏好分组也来自同一个独立组件库。" />
            <Panel>
                <Text type="body1" color={theme.colors.onGlass}>Search</Text>
                <SearchBar
                    value={searchQuery}
                    onChangeText={setSearchQuery}
                    label="搜索组件"
                    actionText="取消"
                >
                    <Text type="body2" color={theme.colors.onGlassSecondary} style={{ paddingHorizontal: 16, paddingVertical: 12 }}>
                        {searchQuery ? `搜索：${searchQuery}` : '输入内容以搜索'}
                    </Text>
                </SearchBar>
                <Text type="body1" color={theme.colors.onGlass}>Text input</Text>
                <Input
                    label="项目名称"
                    value={projectName}
                    onChangeText={onProjectNameChange}
                    placeholder="例如：Glass Gallery"
                    trailing={<Ionicons name="create-outline" size={18} color={theme.colors.onGlassSecondary} />}
                />
                <Input
                    label="备注"
                    value={note}
                    onChangeText={onNoteChange}
                    useLabelAsPlaceholder
                    inputProps={{ returnKeyType: 'done' }}
                />
                <Input label="只读备注" value="只读示例" readonly />
            </Panel>
            <Panel>
                <Text type="body1" color={theme.colors.onGlass}>Anchored menu</Text>
                <View ref={menuAnchorRef} collapsable={false} style={{ alignSelf: 'flex-start' }}>
                    <GlassButton appearance="surface" onPress={onOpenMenu}>
                        {selectedMenuIndex === 0 ? '按名称排序' : '按最近使用'}
                    </GlassButton>
                </View>
                <Text type="body2" color={theme.colors.onGlassSecondary}>菜单弹出位置依据按钮的窗口坐标计算。</Text>
                <View style={styles.buttonRow}>
                    <GlassButton appearance="surface" onPress={onShowDialog}>Dialog</GlassButton>
                    <GlassButton appearance="surface" onPress={onShowSheet}>Bottom sheet</GlassButton>
                </View>
            </Panel>
            <Panel>
                <View style={{ alignItems: 'center', width: '100%', gap: 14 }}>
                    <Text type="body1" color={theme.colors.onGlass}>Number wheel · {wheelValue}</Text>
                    <NumberWheel value={wheelValue} min={0} max={60} step={5} onChange={onWheelChange} />
                </View>
            </Panel>
            <PreferenceGroup title="偏好设置">
                <SurfaceGroup>
                    <ListRow
                        title="保留上次选择"
                        summary="PreferenceGroup + SurfaceGroup"
                        onPress={() => onCheckedChange(!checked)}
                        trailing={<Checkbox value={checked} onValueChange={onCheckedChange} />}
                    />
                    <Divider />
                    <ListRow
                        title="默认排序"
                        summary={selectedMenuIndex === 0 ? '按名称排序' : '按最近使用'}
                        onPress={onOpenMenu}
                        trailing={<Ionicons name="chevron-forward" size={18} color={theme.colors.onGlassSecondary} />}
                    />
                </SurfaceGroup>
            </PreferenceGroup>
        </PageScaffold>
    );
}

type PlaygroundKey = 'corner' | 'blur' | 'height' | 'amount' | 'chromatic';
type PlaygroundValues = Record<PlaygroundKey, number> & { sheet: boolean };

function PlaygroundPage({ value, onChange, onToggleSheet, onReset }: { value: PlaygroundValues; onChange: (key: PlaygroundKey, value: number) => void; onToggleSheet: () => void; onReset: () => void }) {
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
    const sliderRows: { key: PlaygroundKey; label: string; min: number; max: number }[] = [
        { key: 'corner', label: 'Corner radius', min: 0, max: 1 },
        { key: 'blur', label: 'Blur radius', min: 0, max: 32 },
        { key: 'height', label: 'Refraction height', min: 0, max: 1 },
        { key: 'amount', label: 'Refraction amount', min: 0, max: 1 },
        { key: 'chromatic', label: 'Chromatic aberration', min: 0, max: 1 },
    ];
    return (
        <View style={styles.playgroundStage}>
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
                onPress={onToggleSheet}
                style={styles.playgroundExpandButton}
            >
                <Ionicons name={value.sheet ? 'chevron-down' : 'chevron-up'} size={32} color="#FFFFFF" />
            </GlassButton>
            <GlassButton appearance="tinted" tintColor="#FF8D28" size="large" height={56} shape="circle" onPress={patchReset} style={styles.playgroundResetButton}>
                <Ionicons name="refresh" size={32} color="#FFFFFF" />
            </GlassButton>
        </View>
    );
}

function AdaptivePage({ luminance, backgroundImage, onLuminanceChange }: { luminance: number; backgroundImage?: ImageSourcePropType; onLuminanceChange: (value: number) => void }) {
    const { width, height } = useWindowDimensions();
    const imageSource = useMemo(() => {
        const candidate = Array.isArray(backgroundImage) ? backgroundImage[0] : backgroundImage;
        if (typeof candidate === 'number') return candidate;
        if (candidate && 'uri' in candidate && typeof candidate.uri === 'string') return candidate.uri;
        return DEFAULT_ADAPTIVE_WALLPAPER;
    }, [backgroundImage]);
    const wallpaper = useImage(imageSource);
    const stageRef = useRef<View>(null);
    const [stageFrame, setStageFrame] = useState<{ x: number; y: number; width: number; height: number } | null>(null);
    const [stageSize, setStageSize] = useState<{ width: number; height: number } | null>(null);
    const dragX = useSharedValue(0);
    const dragY = useSharedValue(0);
    const dragOrigin = useRef({ x: 0, y: 0 });
    const dragBase = useRef({ x: 0, y: 0 });
    const lastSampleAt = useRef(0);
    const lensStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: dragX.value }, { translateY: dragY.value }],
    }));
    const sampleAtOffset = useCallback((offsetX: number, offsetY: number) => {
        if (!wallpaper || !stageFrame || !stageSize) return;
        const pointX = stageFrame.x + stageSize.width / 2 + offsetX;
        const pointY = stageFrame.y + (stageSize.height - 8) / 2 + offsetY;
        const rect = coverImageSampleRect(
            wallpaper.width(),
            wallpaper.height(),
            width,
            height,
            pointX,
            pointY,
        );
        if (!rect) return;
        const pixels = wallpaper.readPixels(rect.x, rect.y, {
            alphaType: AlphaType.Unpremul,
            colorType: ColorType.RGBA_8888,
            width: rect.width,
            height: rect.height,
        });
        const next = averageRgbaRelativeLuminance(pixels);
        if (next != null) onLuminanceChange(next);
    }, [height, onLuminanceChange, stageFrame, stageSize, wallpaper, width]);
    const measureStage = useCallback(() => {
        stageRef.current?.measureInWindow((x, y, measuredWidth, measuredHeight) => {
            setStageFrame((current) => current && Math.abs(current.x - x) < 0.5 && Math.abs(current.y - y) < 0.5 && Math.abs(current.width - measuredWidth) < 0.5 && Math.abs(current.height - measuredHeight) < 0.5
                ? current
                : { x, y, width: measuredWidth, height: measuredHeight });
        });
    }, []);
    useEffect(() => {
        sampleAtOffset(0, 0);
    }, [sampleAtOffset]);

    const rawLuminance = luminance * 2 - 1;
    const shapedLuminance = Math.sign(rawLuminance) * rawLuminance * rawLuminance;
    const brightness = shapedLuminance > 0
        ? 0.1 + (0.5 - 0.1) * shapedLuminance
        : 0.1 + (-0.2 - 0.1) * -shapedLuminance;
    const contrast = shapedLuminance > 0 ? 1 - shapedLuminance : 1;
    const blurRadius = shapedLuminance > 0
        ? 8 + (16 - 8) * shapedLuminance
        : 8 + (2 - 8) * -shapedLuminance;
    return (
        <View
            ref={stageRef}
            collapsable={false}
            onLayout={(event) => {
                const { width: stageWidth, height: stageHeight } = event.nativeEvent.layout;
                setStageSize((current) => current?.width === stageWidth && current.height === stageHeight
                    ? current
                    : { width: stageWidth, height: stageHeight });
                measureStage();
            }}
            style={styles.centerStage}
        >
            <AdaptiveLuminance luminance={luminance} threshold={0.5} style={StyleSheet.absoluteFill}>
                {(foreground) => (
                    <GlassSurface
                        variant="lens"
                        positioning="floating"
                        sampling="backdrop"
                        samplingSource="routeScene"
                        interactive={false}
                        contentPlacement="aboveGlass"
                        animatedStyle={lensStyle}
                        materialOverrides={{
                            opticsModel: 'referenceParity',
                            referenceHighlightStyle: 'plain',
                            radius: 24,
                            surfaceColor: { light: 'rgba(255,255,255,0)', dark: 'rgba(18,18,18,0)' },
                            opacity: 1,
                            blurRadius,
                            refractionHeight: 24,
                            refractionAmount: -80,
                            saturation: 1.5,
                            brightness,
                            contrast,
                            chromaticAberration: 0,
                            highlightAlpha: 0.38,
                            highlightWidth: 0.5,
                            innerShadowStrength: 0,
                            shadowOpacity: 0.1,
                            shadowRadius: 24,
                            shadowOffsetY: 4,
                        }}
                        style={[
                            styles.adaptiveLens,
                            {
                                position: 'absolute',
                                left: stageSize ? (stageSize.width - 160) / 2 : 0,
                                top: stageSize ? (stageSize.height - 8 - 160) / 2 : 0,
                            },
                        ]}
                    >
                        <Pressable
                            accessibilityRole="button"
                            accessibilityLabel="拖动玻璃方块读取背后的亮度"
                            onPressIn={(event) => {
                                dragOrigin.current = { x: event.nativeEvent.pageX, y: event.nativeEvent.pageY };
                                dragBase.current = { x: dragX.value, y: dragY.value };
                                lastSampleAt.current = 0;
                            }}
                            onTouchMove={(event) => {
                                const nextX = dragBase.current.x + event.nativeEvent.pageX - dragOrigin.current.x;
                                const nextY = dragBase.current.y + event.nativeEvent.pageY - dragOrigin.current.y;
                                dragX.value = nextX;
                                dragY.value = nextY;
                                const now = Date.now();
                                if (now - lastSampleAt.current >= 64) {
                                    lastSampleAt.current = now;
                                    sampleAtOffset(nextX, nextY);
                                }
                            }}
                            onPressOut={() => sampleAtOffset(dragX.value, dragY.value)}
                            style={styles.adaptiveLensContent}
                        >
                            <Text size={16} color={foreground} style={{ textAlign: 'center', lineHeight: 23 }}>
                                luminance:{'\n'}{Math.round(luminance * 100) / 100}
                            </Text>
                        </Pressable>
                    </GlassSurface>
                )}
            </AdaptiveLuminance>
        </View>
    );
}

function ProgressiveBlurPage() {
    const theme = useLiquidGlassTheme();
    const { width } = useWindowDimensions();
    return (
        <View style={styles.centerStage}>
            <ProgressiveBlur height={128} blurRadius={4} tintIntensity={0.8} style={{ width }}>
                <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
                    <Text size={16} color={theme.dark ? '#FFFFFF' : '#000000'}>alpha-masked progressive blur</Text>
                </View>
            </ProgressiveBlur>
        </View>
    );
}

function MagnifierPage() {
    const theme = useLiquidGlassTheme();
    const { width } = useWindowDimensions();
    const [offset, setOffset] = useState({ x: 0, y: 0 });
    const [dragging, setDragging] = useState(false);
    const [cardHeight, setCardHeight] = useState(0);
    const offsetRef = useRef(offset);
    offsetRef.current = offset;
    const cursorOrigin = useRef(offset);
    const lensOrigin = useRef(offset);
    const cardWidth = width - 48;
    const cursorX = cardWidth / 2 - 2 + offset.x;
    const cursorY = cardHeight / 2 - 12 + offset.y;
    const beginCursorDrag = useCallback(() => {
        cursorOrigin.current = offsetRef.current;
        setDragging(true);
    }, []);
    const updateCursorDrag = useCallback((dx: number, dy: number) => {
        setOffset({ x: cursorOrigin.current.x + dx, y: cursorOrigin.current.y + dy });
    }, []);
    const endDrag = useCallback(() => {
        setDragging(false);
    }, []);
    const beginLensDrag = useCallback(() => {
        lensOrigin.current = offsetRef.current;
        setDragging(true);
    }, []);
    const updateLensDrag = useCallback((delta: { x: number; y: number }) => {
        setOffset({ x: lensOrigin.current.x + delta.x, y: lensOrigin.current.y + delta.y });
    }, []);
    const cursorGesture = React.useMemo(() => Gesture.Pan()
        .minDistance(0)
        .shouldCancelWhenOutside(false)
        .onBegin(() => runOnJS(beginCursorDrag)())
        .onUpdate((event) => runOnJS(updateCursorDrag)(event.translationX, event.translationY))
        .onFinalize(() => runOnJS(endDrag)()), [beginCursorDrag, endDrag, updateCursorDrag]);
    return (
        <RouteGlassCaptureScope>
            <RouteGlassCaptureSource
                captureMode={dragging ? 'livePassThrough' : 'oneShotPassThrough'}
                sourceRevision={`${Math.round(offset.x)}:${Math.round(offset.y)}:${cardHeight}:${theme.dark ? 'd' : 'l'}`}
            >
                <View style={styles.centerStage}>
                    <View
                        onLayout={(event) => setCardHeight(event.nativeEvent.layout.height)}
                        style={[styles.magnifierCard, { width: cardWidth, backgroundColor: theme.dark ? 'rgba(18,18,18,0.9)' : 'rgba(255,255,255,0.9)' }]}
                    >
                        <Text size={14} color={theme.dark ? '#FFFFFF' : '#000000'} style={{ lineHeight: 21.2 }}>
                            {'Lorem ipsum dolor sit amet,\nconsectetur adipiscing elit, sed do\neiusmod tempor incididunt ut labore et\ndolore magna aliqua. Ut enim ad minim\nveniam, quis nostrud exercitation\nullamco laboris nisi ut aliquip ex ea\ncommodo consequat. Duis aute irure\ndolor in reprehenderit in voluptate velit\nesse cillum dolore eu fugiat nulla\npariatur. Excepteur sint occaecat\ncupidatat non proident, sunt in culpa\nqui officia deserunt mollit anim id est\nlaborum.'}
                        </Text>
                        {cardHeight > 0 ? (
                            <>
                                <GlassMagnifier
                                    width={128}
                                    height={96}
                                    magnification={1}
                                    accessibilityLabel="Drag the liquid glass magnifier"
                                    onDragStart={beginLensDrag}
                                    onDrag={updateLensDrag}
                                    onDragEnd={endDrag}
                                    style={{ position: 'absolute', left: cursorX + 2 - 64, top: cursorY + 12 - 80 - 48 }}
                                />
                                <GestureDetector gesture={cursorGesture}>
                                    <View collapsable={false} style={{ position: 'absolute', left: cursorX - 22, top: cursorY - 12, width: 48, height: 48 }}>
                                        <View pointerEvents="none" style={{ position: 'absolute', left: 22, top: 12, width: 4, height: 24, borderRadius: 2, backgroundColor: theme.dark ? '#0091FF' : '#0088FF' }} />
                                    </View>
                                </GestureDetector>
                            </>
                        ) : null}
                    </View>
                </View>
            </RouteGlassCaptureSource>
        </RouteGlassCaptureScope>
    );
}

function TextGlassPage() {
    const theme = useLiquidGlassTheme();
    const { width, height } = useWindowDimensions();
    const [value, setValue] = useState('Glass');
    const [size, setSize] = useState(90);
    const [blur, setBlur] = useState(0);
    const [saturation, setSaturation] = useState(2);
    const [aberration, setAberration] = useState(0);
    const [lighting, setLighting] = useState(true);
    const [measuredText, setMeasuredText] = useState<{ value: string; size: number; width: number } | null>(null);
    const [sheetExpanded, setSheetExpanded] = useState(true);
    const [advanced, setAdvanced] = useState(false);
    const offsetX = useSharedValue(0);
    const offsetY = useSharedValue(0);
    const dragStartX = useSharedValue(0);
    const dragStartY = useSharedValue(0);
    const transformStyle = useAnimatedStyle(() => ({
        transform: [{ translateX: offsetX.value }, { translateY: offsetY.value }],
    }));
    const drag = React.useMemo(() => Gesture.Pan()
        .onBegin(() => {
            dragStartX.value = offsetX.value;
            dragStartY.value = offsetY.value;
        })
        .onUpdate((event) => {
            offsetX.value = dragStartX.value + event.translationX;
            offsetY.value = dragStartY.value + event.translationY;
        }), [dragStartX, dragStartY, offsetX, offsetY]);

    const bottomButtonSpace = 20 + 56 + 12;
    const closedSheetHeight = 24 + 48 + 48 + 44 + 24;
    const sheetHeight = closedSheetHeight + (advanced ? 150 : 0);
    const availableHeight = height - bottomButtonSpace - closedSheetHeight;
    const textUnits = Array.from(value || ' ').reduce((total, character) => total + (character.codePointAt(0)! > 0x2e80 ? 1 : 0.62), 0);
    const measuredBaseWidth = measuredText?.value === value && measuredText.size === size
        ? measuredText.width
        : textUnits * size * 0.82;
    const visibleSize = Math.min(size, Math.max(24, size * (width - 64) / Math.max(measuredBaseWidth, 1)));
    const textWidth = measuredBaseWidth * visibleSize / Math.max(size, 1);
    const maskWidth = Math.min(width - 32, Math.max(40, textWidth + 16));
    const maskHeight = Math.max(40, visibleSize * 1.2 + 16);
    const maskTop = Math.max(40, (availableHeight - maskHeight) / 2);
    const labels = [
        { label: 'Blur', value: blur, min: 0, max: 24, set: setBlur },
        { label: 'Saturation', value: saturation, min: 0, max: 3, set: setSaturation },
        { label: 'Chromatic aberration', value: aberration, min: 0, max: 2, set: setAberration },
    ];

    return (
        <View style={styles.textGlassStage}>
            <GestureDetector gesture={drag}>
                <GlassSurface
                    variant="lens"
                    positioning="floating"
                    sampling="backdrop"
                    samplingSource="routeScene"
                    contentPlacement="aboveGlass"
                    animatedStyle={transformStyle}
                    shapeMaskText={value || ' '}
                    shapeMaskFontSize={visibleSize}
                    shapeMaskFontWeight={700}
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'plain',
                        radius: 0,
                        surfaceColor: { light: 'rgba(255,255,255,0.25)', dark: 'rgba(255,255,255,0.25)' },
                        opacity: 1,
                        blurRadius: blur,
                        refractionHeight: 48,
                        refractionAmount: 0,
                        brightness: lighting ? 0.12 : 0.22,
                        contrast: 0.75,
                        saturation,
                        chromaticAberration: aberration,
                        highlightAlpha: lighting ? 0.38 : 0,
                        highlightWidth: 0.5,
                        highlightAngle: 45,
                        innerShadowStrength: 0,
                        shadowOpacity: 0,
                        shadowRadius: 0,
                        shadowOffsetY: 0,
                    }}
                    style={{ position: 'absolute', left: (width - maskWidth) / 2, top: maskTop, width: maskWidth, height: maskHeight, borderRadius: 0, backgroundColor: 'transparent' }}
                >
                    <Text size={visibleSize} weight="bold" color="rgba(255,255,255,0)" numberOfLines={1} style={{ width: '100%', height: maskHeight, lineHeight: maskHeight, textAlign: 'center' }}>{value || ' '}</Text>
                </GlassSurface>
            </GestureDetector>
            <Text
                size={size}
                weight="bold"
                color="rgba(255,255,255,0)"
                numberOfLines={1}
                onTextLayout={(event) => {
                    const measuredWidth = event.nativeEvent.lines[0]?.width ?? 0;
                    if (measuredWidth <= 0) return;
                    setMeasuredText((current) => current?.value === value && current.size === size && Math.abs(current.width - measuredWidth) < 0.25
                        ? current
                        : { value, size, width: measuredWidth });
                }}
                style={{ position: 'absolute', left: 0, top: -1000, opacity: 0 }}
            >
                {value || ' '}
            </Text>

            {sheetExpanded ? (
                <GlassSurface
                    variant="card"
                    positioning="floating"
                    sampling="backdrop"
                    samplingSource="routeScene"
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'plain',
                        radius: 32,
                        surfaceColor: { light: 'rgba(250,250,250,0.6)', dark: 'rgba(18,18,18,0.4)' },
                        opacity: 1,
                        blurRadius: 4,
                        refractionHeight: 16,
                        refractionAmount: -32,
                        saturation: 1.5,
                        chromaticAberration: 0,
                        highlightAlpha: 0.38,
                        highlightWidth: 0.5,
                        innerShadowStrength: 0,
                        shadowOpacity: 0,
                        shadowRadius: 0,
                        shadowOffsetY: 0,
                    }}
                    style={{ position: 'absolute', left: 16, right: 16, bottom: bottomButtonSpace, height: sheetHeight, borderRadius: 32 }}
                />
            ) : null}

            {sheetExpanded ? (
                <GlassOverlay zIndex={80}>
                    <View pointerEvents="box-none" style={{ position: 'absolute', left: 16, right: 16, bottom: bottomButtonSpace, height: sheetHeight, padding: 24 }}>
                        <View style={{ height: 48, flexDirection: 'row', alignItems: 'center', gap: 12 }}>
                            <Text size={13} weight="medium" color={theme.dark ? '#FFFFFF' : '#000000'} style={{ width: 48 }}>Text</Text>
                            <View style={{ height: 40, flex: 1, borderRadius: 20, paddingHorizontal: 14, justifyContent: 'center', backgroundColor: theme.dark ? 'rgba(255,255,255,0.1)' : 'rgba(255,255,255,0.35)' }}>
                                <TextInput
                                    value={value}
                                    onChangeText={setValue}
                                    placeholder="Type glass text"
                                    placeholderTextColor={theme.dark ? 'rgba(255,255,255,0.45)' : 'rgba(0,0,0,0.4)'}
                                    selectionColor="#0088FF"
                                    style={{ padding: 0, color: theme.dark ? '#FFFFFF' : '#000000', fontSize: 14, lineHeight: 20 }}
                                />
                            </View>
                        </View>
                        <View style={{ height: 48, flexDirection: 'row', alignItems: 'center', gap: 12 }}>
                            <Text size={13} color={theme.dark ? '#FFFFFF' : '#000000'} style={{ width: 72 }}>Size</Text>
                            <ReferenceSlider fraction={size / 200} accessibilityLabel="Text glass font size" style={{ height: 24, flex: 1 }} onValueChange={(fraction) => setSize(Math.round(fraction * 200))} />
                        </View>
                        {advanced ? (
                            <View style={{ height: 150, justifyContent: 'space-evenly' }}>
                                {labels.map((item) => (
                                    <View key={item.label} style={{ height: 40, justifyContent: 'center' }}>
                                        <View style={{ flexDirection: 'row', justifyContent: 'space-between', marginBottom: 3 }}>
                                            <Text size={11} color={theme.dark ? '#FFFFFF' : '#000000'}>{item.label}</Text>
                                            <Text size={11} color={theme.dark ? 'rgba(255,255,255,0.7)' : 'rgba(0,0,0,0.6)'}>{item.value.toFixed(1)}</Text>
                                        </View>
                                        <ReferenceSlider fraction={(item.value - item.min) / (item.max - item.min)} accessibilityLabel={item.label} style={{ height: 20 }} onValueChange={(fraction) => item.set(item.min + (item.max - item.min) * fraction)} />
                                    </View>
                                ))}
                            </View>
                        ) : null}
                        <Pressable accessibilityRole="button" onPress={() => setAdvanced((current) => !current)} style={{ height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center', backgroundColor: theme.dark ? 'rgba(255,255,255,0.12)' : 'rgba(255,255,255,0.22)' }}>
                            <Text size={14} weight="medium" color={theme.dark ? '#FFFFFF' : '#000000'}>Advanced</Text>
                        </Pressable>
                    </View>
                </GlassOverlay>
            ) : null}

            <GlassButton appearance="tinted" tintColor="#FF8D28" size="large" height={56} shape="circle" onPress={() => setSheetExpanded((current) => !current)} style={{ position: 'absolute', left: 20, bottom: 20 }}>
                <Ionicons name={sheetExpanded ? 'chevron-down' : 'chevron-up'} size={32} color="#FFFFFF" />
            </GlassButton>
        </View>
    );
}

function LockScreenPage() {
    const { width, height } = useWindowDimensions();
    const dragX = useSharedValue(0);
    const dragY = useSharedValue(0);
    const originX = useSharedValue(0);
    const originY = useSharedValue(0);
    const clockWidth = Math.min(400, width - 96);
    const clockHeight = clockWidth * (515 / 1599);
    const groupHeight = clockHeight + 32 + 40;
    const clockTop = (height - groupHeight) / 2;
    const dragStyle = useAnimatedStyle(() => ({ transform: [{ translateX: dragX.value }, { translateY: dragY.value }] }));
    const gesture = React.useMemo(() => Gesture.Pan()
        .onBegin(() => {
            originX.value = dragX.value;
            originY.value = dragY.value;
        })
        .onUpdate((event) => {
            dragX.value = originX.value + event.translationX;
            dragY.value = originY.value + event.translationY;
        }), [dragX, dragY, originX, originY]);
    return (
        <View style={styles.lockStage}>
            <View pointerEvents="none" style={[StyleSheet.absoluteFillObject, { backgroundColor: 'rgba(0,0,0,0.3)' }]} />
            <GestureDetector gesture={gesture}>
                <GlassSurface
                    variant="lens"
                    positioning="floating"
                    sampling="backdrop"
                    samplingSource="routeScene"
                    contentPlacement="aboveGlass"
                    animatedStyle={dragStyle}
                    shapeMaskText="09:41"
                    shapeMaskFontSize={Math.min(144, clockWidth * 0.36)}
                    shapeMaskFontWeight={500}
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'plain',
                        radius: 0,
                        surfaceColor: { light: 'rgba(255,255,255,0.25)', dark: 'rgba(255,255,255,0.25)' },
                        opacity: 1,
                        blurRadius: 2,
                        refractionHeight: 48,
                        refractionAmount: -48,
                        brightness: -0.1,
                        contrast: 0.75,
                        saturation: 1.5,
                        chromaticAberration: 0,
                        highlightAlpha: 0,
                        highlightWidth: 0,
                        innerShadowStrength: 0,
                        shadowOpacity: 0,
                        shadowRadius: 0,
                        shadowOffsetY: 0,
                    }}
                    style={{ position: 'absolute', left: (width - clockWidth) / 2, top: clockTop, width: clockWidth, height: clockHeight, borderRadius: 0, backgroundColor: 'transparent' }}
                >
                    <Text size={Math.min(144, clockWidth * 0.36)} weight="medium" color="rgba(255,255,255,0)" style={{ textAlign: 'center', lineHeight: clockHeight, letterSpacing: -2 }}>09:41</Text>
                </GlassSurface>
            </GestureDetector>
            <Text size={14} color="rgba(255,255,255,0.8)" style={{ position: 'absolute', top: clockTop + clockHeight + 32, left: 24, right: 24, height: 40, lineHeight: 40, textAlign: 'center' }}>
                Drag the clock — SDF texture glass
            </Text>
        </View>
    );
}

function ControlCenterPage() {
    const { width, height } = useWindowDimensions();
    const maxDrag = Math.max(300, height * 0.6);
    const enter = useSharedValue(1);
    const dragStart = useSharedValue(1);
    const [safeProgress, setSafeProgress] = useState(1);
    const dimStyle = useAnimatedStyle(() => ({ opacity: Math.max(0, Math.min(1, enter.value)) }));
    useAnimatedReaction(
        () => Math.max(0, Math.min(1, enter.value)),
        (next, previous) => {
            if (next !== previous) runOnJS(setSafeProgress)(next);
        },
        [enter],
    );
    const gesture = React.useMemo(() => Gesture.Pan()
        .minDistance(4)
        .onBegin(() => { dragStart.value = enter.value; })
        .onUpdate((event) => { enter.value = dragStart.value + event.translationY / maxDrag; })
        .onEnd((event) => {
            const target = event.velocityY < -1 ? 0 : event.velocityY > 1 ? 1 : enter.value < 0.5 ? 0 : 1;
            enter.value = withSpring(target, {
                stiffness: 300,
                damping: target > 0.5 ? 17.32 : 34.64,
                velocity: event.velocityY / maxDrag,
                mass: 1,
            });
        }), [dragStart, enter, maxDrag]);
    const tileSize = 68;
    const gap = 16;
    const span = tileSize * 2 + gap;
    const gridWidth = span * 2 + gap;
    const gridHeight = 3 * (span + gap);
    const gridLeft = Math.max(gap, (width - gridWidth) / 2);
    const gridTop = (height - gridHeight) / 2;
    const defaultTile = { progress: enter, safeProgress };
    return (
        <GestureDetector gesture={gesture}>
            <View style={styles.controlStage}>
                <GlassSurface
                    variant="surface"
                    positioning="floating"
                    sampling="backdrop"
                    samplingSource="routeScene"
                    animatedStyle={dimStyle}
                    zIndex={0}
                    materialOverrides={{
                        opticsModel: 'referenceParity',
                        referenceHighlightStyle: 'plain',
                        radius: 0,
                        surfaceColor: { light: 'rgba(0,0,0,0.4)', dark: 'rgba(0,0,0,0.4)' },
                        opacity: 1,
                        blurRadius: 4,
                        refractionHeight: 0,
                        refractionAmount: 0,
                        saturation: 1,
                        chromaticAberration: 0,
                        highlightAlpha: 0,
                        highlightWidth: 0,
                        innerShadowStrength: 0,
                        shadowOpacity: 0,
                        shadowRadius: 0,
                        shadowOffsetY: 0,
                    }}
                    style={StyleSheet.absoluteFillObject}
                />
                <View pointerEvents="box-none" style={{ position: 'absolute', left: gridLeft, top: gridTop, width: gridWidth, height: gridHeight }}>
                    <ReferenceControlTile {...defaultTile} progress={enter} safeProgress={safeProgress} width={span} height={span} x={0} y={0} stretch={0}>
                        <View style={{ position: 'absolute', left: gap, top: gap, width: 56, height: 56, borderRadius: 28, backgroundColor: 'rgba(255,255,255,0.2)', alignItems: 'center', justifyContent: 'center' }}><FlightIcon color="#FFFFFF" size={19} /></View>
                        <View style={{ position: 'absolute', left: span - gap - 56, top: gap, width: 56, height: 56, borderRadius: 28, backgroundColor: '#0088FF', alignItems: 'center', justifyContent: 'center' }}><FlightIcon color="#FFFFFF" size={19} /></View>
                        <View style={{ position: 'absolute', left: gap, top: span - gap - 56, width: 56, height: 56, borderRadius: 28, backgroundColor: '#0088FF', alignItems: 'center', justifyContent: 'center' }}><FlightIcon color="#FFFFFF" size={19} /></View>
                    </ReferenceControlTile>
                    <ReferenceControlTile {...defaultTile} width={span} height={span} x={span + gap} y={0} stretch={0} />
                    <ReferenceControlTile {...defaultTile} width={tileSize} height={tileSize} x={0} y={span + gap} stretch={1}><FlightIcon color="#FFFFFF" size={24} /></ReferenceControlTile>
                    <ReferenceControlTile {...defaultTile} width={tileSize} height={tileSize} x={tileSize + gap} y={span + gap} stretch={1}><FlightIcon color="#FFFFFF" size={24} /></ReferenceControlTile>
                    <ReferenceControlTile {...defaultTile} width={span} height={tileSize} x={0} y={span + gap + tileSize + gap} stretch={1} />
                    <ReferenceControlTile {...defaultTile} width={tileSize} height={span} x={span + gap} y={span + gap} stretch={1} />
                    <ReferenceControlTile {...defaultTile} width={tileSize} height={span} x={span + gap + tileSize + gap} y={span + gap} stretch={1} />
                    <ReferenceControlTile {...defaultTile} width={span} height={span} x={0} y={2 * (span + gap)} stretch={2} />
                    <ReferenceControlTile {...defaultTile} width={tileSize} height={tileSize} x={span + gap} y={2 * (span + gap)} stretch={2}><FlightIcon color="#FFFFFF" size={24} /></ReferenceControlTile>
                    <ReferenceControlTile {...defaultTile} width={tileSize} height={tileSize} x={span + gap + tileSize + gap} y={2 * (span + gap)} stretch={2}><FlightIcon color="#FFFFFF" size={24} /></ReferenceControlTile>
                    <ReferenceControlTile {...defaultTile} width={tileSize} height={tileSize} x={span + gap} y={2 * (span + gap) + tileSize + gap} stretch={2}><FlightIcon color="#FFFFFF" size={24} /></ReferenceControlTile>
                </View>
            </View>
        </GestureDetector>
    );
}

function ReferenceControlTile({ progress, safeProgress, width, height, x, y, stretch, children }: {
    progress: SharedValue<number>;
    safeProgress: number;
    width: number;
    height: number;
    x: number;
    y: number;
    stretch: number;
    children?: ReactNode;
}) {
    const animatedStyle = useAnimatedStyle(() => {
        const raw = progress.value;
        const derived = raw < 0 ? (1 - Math.exp(-Math.abs(raw))) * -1 : raw <= 1 ? raw : 1 + (1 - Math.exp(-(raw - 1)));
        const overshoot = Math.max(0, derived - 1);
        const axisScale = 1 + 0.1 * overshoot;
        return {
            opacity: Math.max(0, Math.min(1, progress.value)),
            transform: [
                { translateY: -48 * (1 - derived) + stretch * overshoot * 32 },
                { scaleX: 1 / axisScale },
                { scaleY: axisScale },
            ],
        };
    }, [progress, stretch]);
    return (
        <GlassSurface
            variant="lens"
            positioning="floating"
            sampling="backdrop"
            samplingSource="routeScene"
            contentPlacement="aboveGlass"
            animatedStyle={animatedStyle}
            zIndex={1}
            materialOverrides={{
                opticsModel: 'referenceParity',
                referenceHighlightStyle: 'default',
                referenceDepthEffect: true,
                highlightFalloff: 2,
                radius: 34,
                surfaceColor: { light: 'rgba(0,0,0,0.05)', dark: 'rgba(0,0,0,0.05)' },
                opacity: 1,
                blurRadius: 0,
                refractionHeight: 24 * safeProgress,
                refractionAmount: -48 * safeProgress,
                saturation: 1.5,
                chromaticAberration: 0,
                highlightAlpha: 0.5,
                highlightWidth: 0.5,
                innerShadowStrength: 0,
                shadowOpacity: 0,
                shadowRadius: 0,
                shadowOffsetY: 0,
            }}
            contentStyle={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}
            style={{ position: 'absolute', left: x, top: y, width, height, borderRadius: 34, backgroundColor: 'transparent', alignItems: 'center', justifyContent: 'center' }}
        >
            {children}
        </GlassSurface>
    );
}

function NotificationsPage({ onAction }: { onAction: (message: string) => void }) {
    return (
        <PageScaffold>
            <PageTitle title="Notifications" detail="通知卡片包含来源、时间、摘要和可选操作。" />
            <NotificationCard title="照片" summary="回忆 · 三年前的今天，你在海边拍下了这张照片。" icon="images-outline" accent="#F19CFF" />
            <NotificationCard title="包裹更新" summary="你的包裹已送达驿站，可凭取件码领取。" icon="cube-outline" accent="#84C6FF" />
            <NotificationCard title="日历提醒" summary="设计评审将在 15 分钟后开始。" icon="calendar-outline" accent="#FFCC76" action={() => onAction('已打开日历提醒')} />
            <NotificationCard title="消息" summary="Mia：新的玻璃效果看起来很棒！" icon="chatbubble-ellipses-outline" accent="#80D9AE" action={() => onAction('已打开消息')} />
        </PageScaffold>
    );
}

function NotificationCard({ title, summary, icon, accent, action }: { title: string; summary: string; icon: React.ComponentProps<typeof Ionicons>['name']; accent: string; action?: () => void }) {
    const theme = useLiquidGlassTheme();
    return (
        <Card onPress={action} style={{ padding: 18 }} contentStyle={{ gap: 12 }}>
            <View style={styles.labelLine}>
                <View style={{ flexDirection: 'row', alignItems: 'center', gap: 9, flex: 1 }}>
                    <Ionicons name={icon} size={19} color={accent} />
                    <Text type="headline1" weight="semibold" color={theme.colors.onGlass}>{title}</Text>
                </View>
                <Text type="footnote1" color={theme.colors.onGlassSecondary}>现在</Text>
            </View>
            <Text type="body2" color={theme.colors.onGlassSecondary} style={{ lineHeight: 21 }}>{summary}</Text>
        </Card>
    );
}

function QuickTile({ icon, label, active = false, onPress }: { icon: React.ComponentProps<typeof Ionicons>['name']; label: string; active?: boolean; onPress: () => void }) {
    const theme = useLiquidGlassTheme();
    return (
        <Card onPress={onPress} style={{ flex: 1, minHeight: 94, padding: 14, backgroundColor: active ? 'rgba(69,145,255,0.5)' : undefined }} contentStyle={{ alignItems: 'flex-start', justifyContent: 'space-between', gap: 8 }}>
            <Ionicons name={icon} size={22} color={active ? '#FFFFFF' : theme.colors.onGlass} />
            <Text type="body2" weight="medium" color={theme.colors.onGlass}>{label}</Text>
        </Card>
    );
}

function GlassListRow({ title, summary }: { title: string; summary: string }) {
    const theme = useLiquidGlassTheme();
    return (
        <GlassSurface variant="preferencePanel" sampling="backdrop" style={{ paddingHorizontal: 16, paddingVertical: 8 }}>
            <ListRow title={title} summary={summary} trailing={<Ionicons name="chevron-forward" size={17} color={theme.colors.onGlassSecondary} />} />
        </GlassSurface>
    );
}

function ReferenceScrollCard() {
    const insideCaptureScope = useGlassInsideCaptureScope();
    return (
        <GlassSurface
            variant="card"
            sampling="backdrop"
            samplingSource="routeScene"
            inlineBackdrop={!insideCaptureScope}
            materialOverrides={{
                opticsModel: 'referenceParity',
                referenceHighlightStyle: 'default',
                referenceDepthEffect: true,
                radius: 32,
                surfaceColor: { light: 'rgba(255,255,255,0)', dark: 'rgba(18,18,18,0)' },
                opacity: 1,
                blurRadius: 0,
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
            style={{ height: 160, marginHorizontal: 16, borderRadius: 32, backgroundColor: 'transparent' }}
        />
    );
}

function AboutPage() {
    const theme = useLiquidGlassTheme();
    const textColor = theme.dark ? '#FFFFFF' : '#000000';
    return (
        <PageScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.aboutContent}>
            <Text size={24} weight="semibold" color={textColor} style={{ height: 40, lineHeight: 40 }}>关于</Text>
            <Text size={16} weight="medium" color={textColor} style={{ height: 20, lineHeight: 20 }}>由 Z.ai Agent 移植</Text>
            <Text size={16} weight="semibold" color={textColor} style={{ height: 20, lineHeight: 20, marginTop: 24 }}>项目</Text>
            <View style={{ gap: 4 }}>
                <Text size={13} color={textColor}>原版（Android，Kotlin）：</Text>
                <Pressable onPress={() => void Linking.openURL('https://github.com/Kyant0/AndroidLiquidGlass')}>
                    <Text size={13} color="#0088FF">github.com/Kyant0/AndroidLiquidGlass</Text>
                </Pressable>
            </View>
            <View style={{ gap: 4, marginTop: 12 }}>
                <Text size={13} color={textColor}>Web 移植版（Next.js + WebGL）：</Text>
                <Pressable onPress={() => void Linking.openURL('https://github.com/martin65536/liquid-glass-webgl')}>
                    <Text size={13} color="#0088FF">github.com/martin65536/liquid-glass-webgl</Text>
                </Pressable>
            </View>
            <Text size={14} color={textColor} style={{ lineHeight: 19, marginTop: 8 }}>
                Kyant 的 Android 液态玻璃目录的 WebGL 移植版，展示组件演示、实时着色器和光学折射效果。
            </Text>
            <Text size={18} weight="bold" color="#CC3333" style={{ marginTop: 8 }}>⚠️ 耻辱柱</Text>
            <Pressable onPress={() => void Linking.openURL('https://github.com/Minecraftgoose/GooseHyperGlass')}>
                <Text size={14} weight="semibold" color="#0088FF">GooseHyperGlass</Text>
            </Pressable>
            <Text size={13} color={theme.dark ? '#FF9999' : '#CC6666'} style={{ lineHeight: 18 }}>
                原项目页面记录了关于代码来源、署名和实现质量的争议，并列出相关链接供读者自行查看。
            </Text>
            <Text size={13} weight="medium" color="#0088FF" style={{ marginTop: 8 }}>详细证据 → GitHub Issues</Text>
        </PageScrollView>
    );
}

const styles = StyleSheet.create({
    root: { flex: 1 },
    safeArea: { flex: 1 },
    screen: { flex: 1 },
    homeThemeButton: { position: 'absolute', top: 16, right: 16, zIndex: 20 },
    backButton: { position: 'absolute', top: 16, left: 16, zIndex: 20 },
    detailThemeButton: { position: 'absolute', top: 16, right: 16, zIndex: 20 },
    pickImageButton: { position: 'absolute', bottom: 24, alignSelf: 'center', zIndex: 20 },
    catalogContent: { paddingTop: 40, paddingBottom: 40 },
    catalogTitle: { height: 44, marginHorizontal: 16, marginBottom: 8, lineHeight: 36 },
    catalogSection: {},
    catalogSectionTitle: { height: 24, marginTop: 24, marginBottom: 4, marginHorizontal: 16, lineHeight: 22 },
    catalogRow: { height: 48, justifyContent: 'center', paddingHorizontal: 16 },
    centerStage: { flex: 1, justifyContent: 'center', alignItems: 'center', gap: 16, paddingBottom: 8 },
    playgroundStage: { flex: 1, overflow: 'hidden' },
    playgroundSheet: { position: 'absolute', overflow: 'hidden' },
    playgroundSheetContent: { position: 'absolute', zIndex: 2 },
    playgroundExpandButton: { position: 'absolute', left: 20, bottom: 20, zIndex: 10 },
    playgroundResetButton: { position: 'absolute', right: 20, bottom: 20, zIndex: 10 },
    lockStage: { flex: 1, overflow: 'hidden' },
    controlStage: { flex: 1, overflow: 'hidden' },
    toggleCard: { padding: 24, borderRadius: 32 },
    sliderCard: { padding: 24, borderRadius: 32 },
    dialogScrim: { flex: 1, justifyContent: 'center', paddingHorizontal: 40, paddingBottom: 8 },
    dialogCard: { width: '100%', borderRadius: 48, overflow: 'hidden' },
    dialogBody: { paddingHorizontal: 24, paddingTop: 12, paddingBottom: 12, lineHeight: 20 },
    dialogActions: { flexDirection: 'row', gap: 16, paddingHorizontal: 24, paddingTop: 12, paddingBottom: 24 },
    dialogAction: { flex: 1, height: 48, borderRadius: 24, alignItems: 'center', justifyContent: 'center' },
    adaptiveLens: { width: 160, height: 160, borderRadius: 24, alignItems: 'center', justifyContent: 'center', backgroundColor: 'transparent' },
    adaptiveLensContent: { width: 160, height: 160, borderRadius: 24, alignItems: 'center', justifyContent: 'center' },
    magnifierCard: { position: 'relative', padding: 24, borderRadius: 32, overflow: 'visible', transform: [{ translateY: -2 }] },
    aboutContent: { paddingHorizontal: 32, paddingTop: 72, paddingBottom: 24, gap: 8 },
    textGlassStage: { flex: 1, justifyContent: 'center', paddingBottom: 100 },
    textGlassControls: { position: 'absolute', left: 24, right: 24, bottom: 24, flexDirection: 'row', alignItems: 'center', gap: 20 },
    // Detail chrome is fixed at the top (16 + 56dp); keep scroll content clear
    // of it and leave enough scroll range to expose controls behind the fixed
    // 56dp image-picker button at the bottom.
    pageContent: { paddingHorizontal: 18, paddingTop: 88, paddingBottom: 112, gap: 14 },
    listContent: { paddingHorizontal: 18, paddingTop: 80, paddingBottom: 112 },
    glassScrollContent: { paddingTop: 80, paddingBottom: 112 },
    panelContent: { padding: 18, gap: 14 },
    buttonRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 12 },
    labelLine: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 },
    luminanceSample: { minHeight: 150, padding: 22, borderRadius: 22, justifyContent: 'center', gap: 8 },
    tileGrid: { flexDirection: 'row', gap: 10 },
    aboutMark: { width: 78, height: 78, alignItems: 'center', justifyContent: 'center', borderRadius: 26, backgroundColor: 'rgba(76,151,255,0.64)', borderColor: 'rgba(255,255,255,0.55)', borderWidth: 1 },
});
