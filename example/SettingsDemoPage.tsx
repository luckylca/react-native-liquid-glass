import React, { useState } from 'react';
import { PixelRatio, Pressable, Share, StyleSheet, View } from 'react-native';
import type { StyleProp, ViewStyle } from 'react-native';
import {
    Button,
    Dialog,
    GlassOverlay,
    GlassSwitch,
    Input,
    PageScrollView,
    ReferenceSlider,
    Text,
} from '@luckylca/react-native-liquid-glass';

type SettingsState = {
    dpr: number;
    highlightAa: boolean;
    perElementFbo: boolean;
    capsule: boolean;
    noContinuousSdf: boolean;
    capsuleQuality: number;
    directBackdrop: boolean;
    globalBlur: boolean;
    tapCap: number;
    dynamicDownsample: boolean;
    downsample: number;
    kawaseBlur: boolean;
    kawaseQuality: number;
    blurCache: boolean;
    hideOverlayButtons: boolean;
    transitions: boolean;
    locale: 'zh' | 'en';
    showFps: boolean;
    performanceMonitor: boolean;
};

const createDefaults = (): SettingsState => ({
    dpr: PixelRatio.get(),
    highlightAa: true,
    perElementFbo: false,
    capsule: true,
    noContinuousSdf: true,
    capsuleQuality: 0.5,
    directBackdrop: true,
    globalBlur: true,
    tapCap: 9,
    dynamicDownsample: false,
    downsample: 1,
    kawaseBlur: true,
    kawaseQuality: 1,
    blurCache: true,
    hideOverlayButtons: false,
    transitions: false,
    locale: 'en',
    showFps: false,
    performanceMonitor: false,
});

export function SettingsDemoPage({
    dark,
    onAction,
    transitionsEnabled,
    onTransitionsEnabledChange,
}: {
    dark: boolean;
    onAction: (message: string) => void;
    transitionsEnabled: boolean;
    onTransitionsEnabledChange: (enabled: boolean) => void;
}) {
    const [settings, setSettings] = useState<SettingsState>(() => ({ ...createDefaults(), transitions: transitionsEnabled }));
    const [importVisible, setImportVisible] = useState(false);
    const [importText, setImportText] = useState('');
    const deviceDpr = PixelRatio.get();
    const locale = settings.locale;
    const t = (zh: string, en: string) => locale === 'zh' ? zh : en;
    const cardColor = dark ? '#121212' : '#FFFFFF';
    const primaryText = dark ? '#FFFFFF' : '#000000';
    const secondaryText = dark ? 'rgba(255,255,255,0.5)' : 'rgba(0,0,0,0.5)';
    const blue = dark ? '#0A84FF' : '#007AFF';
    const update = (key: keyof SettingsState, value: SettingsState[keyof SettingsState]) => {
        setSettings((current) => ({ ...current, [key]: value }));
    };
    const toggle = (key: keyof SettingsState) => {
        setSettings((current) => ({ ...current, [key]: !current[key] }));
    };
    const shareSettings = async () => {
        try {
            await Share.share({ message: JSON.stringify(settings, null, 2), title: 'Liquid Glass settings' });
        } catch {
            onAction(t('无法打开系统分享面板', 'Unable to open the share sheet'));
        }
    };
    const importSettings = () => {
        try {
            const parsed: unknown = JSON.parse(importText);
            if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('invalid');
            const next = { ...createDefaults(), ...parsed } as SettingsState;
            if (typeof next.dpr !== 'number' || typeof next.highlightAa !== 'boolean' || (next.locale !== 'zh' && next.locale !== 'en')) throw new Error('invalid');
            setSettings(next);
            onTransitionsEnabledChange(next.transitions);
            setImportVisible(false);
            setImportText('');
            onAction(locale === 'zh' ? '导入成功' : 'Imported');
        } catch {
            onAction(locale === 'zh' ? '导入失败：JSON 格式错误' : 'Import failed: invalid JSON');
        }
    };

    return (
        <View style={styles.root}>
            <PageScrollView
                showsVerticalScrollIndicator={false}
                contentContainerStyle={styles.content}
            >
                <Text size={24} weight="semibold" color={primaryText} style={styles.title}>{t('设置', 'Settings')}</Text>

                <SettingsCard title={t('渲染', 'Rendering')} dark={dark} cardColor={cardColor} textColor={primaryText}>
                    <SettingsSlider
                        value={settings.dpr}
                        min={0.5}
                        max={deviceDpr}
                        step={0.25}
                        accessibilityLabel="DPR"
                        style={styles.slider}
                        onValueChange={(value) => update('dpr', value)}
                    />
                    <SettingsValue color={secondaryText}>
                        {`DPR: ${settings.dpr.toFixed(2)}  (设备 DPR ${deviceDpr}, 范围 0.5–${deviceDpr.toFixed(2)})`}
                    </SettingsValue>
                    <SettingsToggle title={t('高光抗锯齿', 'Highlight anti-aliasing')} value={settings.highlightAa} onToggle={() => toggle('highlightAa')} textColor={primaryText} />
                    <SettingsToggle title={t('逐元素 FBO', 'Per-element FBO')} value={settings.perElementFbo} onToggle={() => toggle('perElementFbo')} textColor={primaryText} />
                    <SettingsToggle title={t('胶囊形', 'Capsule')} value={settings.capsule} onToggle={() => toggle('capsule')} textColor={primaryText} />
                    <SettingsToggle title={t('不使用平滑圆角 SDF', 'Disable smooth-corner SDF')} value={settings.noContinuousSdf} onToggle={() => toggle('noContinuousSdf')} textColor={primaryText} disabled={!settings.capsule} />
                    <SettingsSlider
                        value={settings.capsuleQuality}
                        min={0.25}
                        max={1}
                        step={0.01}
                        accessibilityLabel={t('胶囊质量', 'Capsule quality')}
                        style={styles.slider}
                        onValueChange={(value) => update('capsuleQuality', value)}
                    />
                    <SettingsValue color={secondaryText}>
                        {`${t('胶囊质量', 'Capsule quality')}: ${settings.capsuleQuality.toFixed(2)}  ${t('(左=省内存/锯齿, 右=清晰/慢)', '(left=lean/aliased, right=sharp/slow)')}`}
                    </SettingsValue>
                    <SettingsToggle title={t('直接采样背景', 'Direct backdrop sample')} value={settings.directBackdrop} onToggle={() => toggle('directBackdrop')} textColor={primaryText} />
                </SettingsCard>

                <SettingsCard title={t('模糊', 'Blur')} dark={dark} cardColor={cardColor} textColor={primaryText}>
                    <SettingsToggle title={t('可分离双通道模糊', 'Separable two-pass blur')} value={settings.globalBlur} onToggle={() => toggle('globalBlur')} textColor={primaryText} />
                    <SettingsSlider value={settings.tapCap} min={1} max={33} step={2} accessibilityLabel={t('采样上限', 'Tap cap')} style={styles.slider} onValueChange={(value) => update('tapCap', value)} />
                    <SettingsValue color={secondaryText}>{`${t('采样上限', 'Tap cap')}: ${settings.tapCap}  ${t('(1=最快, 33=最高质量)', '(1=fastest, 33=best quality)')}`}</SettingsValue>
                    <SettingsToggle title={t('动态降采样', 'Dynamic downsample')} value={settings.dynamicDownsample} onToggle={() => toggle('dynamicDownsample')} textColor={primaryText} />
                    <SettingsSlider value={8 - settings.downsample} min={0} max={7} step={0.1} accessibilityLabel={t('降采样', 'Downsample')} style={styles.slider} onValueChange={(value) => update('downsample', 8 - value)} />
                    <SettingsValue color={secondaryText}>{`${settings.dynamicDownsample ? t('降采样上限', 'Downsample cap') : t('降采样', 'Downsample')}: ${settings.downsample.toFixed(1)}×  ${settings.dynamicDownsample ? t('(小半径模糊始终全分辨率)', '(small-radius blur stays full-res)') : t('(左=提速/低画质, 右=全画质)', '(left=faster, right=full quality)')}`}</SettingsValue>
                    <SettingsToggle title={t('Kawase 模糊', 'Kawase blur')} value={settings.kawaseBlur} onToggle={() => toggle('kawaseBlur')} textColor={primaryText} />
                    <SettingsSlider value={settings.kawaseQuality} min={0} max={1} step={0.01} accessibilityLabel={t('Kawase 质量', 'Kawase quality')} style={styles.slider} onValueChange={(value) => update('kawaseQuality', value)} />
                    <SettingsValue color={secondaryText}>{`${t('Kawase 质量', 'Kawase quality')}: ${settings.kawaseQuality.toFixed(2)}×  ${t('(左=少迭代/快, 右=多迭代/平滑)', '(left=fewer iterations, right=smoother)')}`}</SettingsValue>
                    <SettingsToggle title={t('模糊缓存', 'Blur cache')} value={settings.blurCache} onToggle={() => toggle('blurCache')} textColor={primaryText} />
                </SettingsCard>

                <SettingsCard title={t('界面', 'Interface')} dark={dark} cardColor={cardColor} textColor={primaryText}>
                    <SettingsToggle title={t('隐藏悬浮按钮', 'Hide overlay buttons')} value={settings.hideOverlayButtons} onToggle={() => toggle('hideOverlayButtons')} textColor={primaryText} />
                    <SettingsToggle
                        title={t('过渡动画', 'Page transitions')}
                        value={settings.transitions}
                        onToggle={() => {
                            const next = !settings.transitions;
                            update('transitions', next);
                            onTransitionsEnabledChange(next);
                        }}
                        textColor={primaryText}
                    />
                    <Pressable accessibilityRole="button" onPress={() => update('locale', locale === 'zh' ? 'en' : 'zh')} style={styles.actionRow}>
                        <Text size={15} weight="medium" color={blue}>{`${t('语言', 'Language')}: ${locale === 'zh' ? '中文' : 'English'}`}</Text>
                    </Pressable>
                </SettingsCard>

                <SettingsCard title={t('性能', 'Performance')} dark={dark} cardColor={cardColor} textColor={primaryText}>
                    <SettingsToggle title={t('显示帧率', 'Show FPS')} value={settings.showFps} onToggle={() => toggle('showFps')} textColor={primaryText} />
                    <SettingsToggle title={t('性能监测工具', 'Performance monitor')} value={settings.performanceMonitor} onToggle={() => toggle('performanceMonitor')} textColor={primaryText} />
                    <Pressable accessibilityRole="button" onPress={() => onAction(t('重新检测性能', 'Re-detect performance'))} style={styles.actionRow}>
                        <Text size={15} weight="medium" color={blue}>{t('重新检测性能', 'Re-detect performance')}</Text>
                    </Pressable>
                </SettingsCard>

                <Pressable accessibilityRole="button" onPress={() => { setSettings(createDefaults()); onTransitionsEnabledChange(false); onAction(t('已重置设置', 'Settings reset')); }} style={styles.actionRow}>
                    <Text size={15} weight="medium" color="#FF3B30">{t('重置', 'Reset')}</Text>
                </Pressable>
            </PageScrollView>

            <GlassOverlay>
                <View style={[styles.toolbar, { backgroundColor: dark ? '#1C1C1E' : '#FFFFFF' }]}>
                    <Pressable accessibilityRole="button" onPress={shareSettings} style={[styles.toolbarButton, { backgroundColor: '#0A84FF' }]}>
                        <Text size={13} weight="medium" color="#FFFFFF">{t('导出参数', 'Export params')}</Text>
                    </Pressable>
                    <Pressable accessibilityRole="button" onPress={() => setImportVisible(true)} style={[styles.toolbarButton, { backgroundColor: dark ? '#303034' : '#F0F0F5' }]}>
                        <Text size={13} weight="medium" color={primaryText}>{t('导入参数', 'Import params')}</Text>
                    </Pressable>
                </View>
            </GlassOverlay>

            <Dialog visible={importVisible} title={t('导入参数', 'Import params')} summary={t('粘贴之前导出的 Liquid Glass JSON。', 'Paste a previously exported Liquid Glass JSON object.')} onClose={() => setImportVisible(false)}>
                <View style={{ gap: 12 }}>
                    <Input value={importText} onChangeText={setImportText} singleLine={false} placeholder="{ ... }" inputProps={{ multiline: true, textAlignVertical: 'top' }} style={{ minHeight: 132 }} />
                    <View style={{ flexDirection: 'row', justifyContent: 'flex-end', gap: 10 }}>
                        <Button onPress={() => setImportVisible(false)}>{t('取消', 'Cancel')}</Button>
                        <Button type="primary" onPress={importSettings}>{t('导入', 'Import')}</Button>
                    </View>
                </View>
            </Dialog>
        </View>
    );
}

function SettingsSlider({
    value,
    min,
    max,
    step,
    accessibilityLabel,
    style,
    onValueChange,
}: {
    value: number;
    min: number;
    max: number;
    step: number;
    accessibilityLabel: string;
    style?: StyleProp<ViewStyle>;
    onValueChange: (value: number) => void;
}) {
    const range = Math.max(max - min, 0.0001);
    const fraction = Math.max(0, Math.min(1, (value - min) / range));
    return (
        <ReferenceSlider
            fraction={fraction}
            accessibilityLabel={accessibilityLabel}
            style={style}
            onValueChange={(nextFraction) => {
                const raw = min + Math.max(0, Math.min(1, nextFraction)) * range;
                const snapped = min + Math.round((raw - min) / step) * step;
                onValueChange(Math.max(min, Math.min(max, Number(snapped.toFixed(6)))));
            }}
        />
    );
}

function SettingsCard({ title, cardColor, textColor, children }: { title: string; dark: boolean; cardColor: string; textColor: string; children: React.ReactNode }) {
    return (
        <View style={[styles.card, { backgroundColor: cardColor }]}>
            <Text size={14} weight="semibold" color={textColor} style={styles.cardTitle}>{title}</Text>
            <View style={{ gap: 12 }}>{children}</View>
        </View>
    );
}

function SettingsToggle({ title, value, onToggle, textColor, disabled = false }: { title: string; value: boolean; onToggle: () => void; textColor: string; disabled?: boolean }) {
    return (
        <View style={styles.toggleRow}>
            <Pressable accessibilityRole="button" onPress={onToggle} disabled={disabled} style={{ flex: 1 }}>
                <Text size={15} color={textColor} style={{ opacity: disabled ? 0.45 : 1 }}>{title}</Text>
            </Pressable>
            <GlassSwitch value={value} onValueChange={onToggle} disabled={disabled} accessibilityLabel={title} />
        </View>
    );
}

function SettingsValue({ children, color }: { children: React.ReactNode; color: string }) {
    return <Text size={13} color={color} style={styles.value}>{children}</Text>;
}

const styles = StyleSheet.create({
    root: { flex: 1 },
    content: { paddingHorizontal: 32, paddingTop: 72, paddingBottom: 88, gap: 16 },
    title: { height: 40, lineHeight: 40 },
    card: { borderRadius: 24, padding: 16 },
    cardTitle: { height: 20, lineHeight: 20, marginBottom: 8 },
    slider: { width: '100%', height: 24 },
    toggleRow: { minHeight: 48, flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 12 },
    value: { lineHeight: 18, paddingHorizontal: 16, marginTop: -4 },
    actionRow: { minHeight: 36, justifyContent: 'center', paddingHorizontal: 16 },
    toolbar: { position: 'absolute', left: 16, right: 16, bottom: 16, flexDirection: 'row', gap: 8, borderRadius: 12, padding: 8, elevation: 8 },
    toolbarButton: { flex: 1, height: 36, alignItems: 'center', justifyContent: 'center', borderRadius: 8 },
});
