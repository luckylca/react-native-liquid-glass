import React from 'react';
import { Image, Platform, StyleSheet, View } from 'react-native';
import type { ImageSourcePropType } from 'react-native';

export type ShowcaseScene = 'light' | 'settings-light' | 'dark' | 'wallpaper';

/** Shared scene under catalog surfaces, matching the active reference route. */
export function ShowcaseBackdrop({ image, mode = 'wallpaper' }: { image?: ImageSourcePropType; mode?: ShowcaseScene }) {
    // Keep the Android fixture in drawable-nodpi. Metro turns a required
    // bitmap into drawable-mdpi, which Android density-scales and then crops
    // back to screen size; that double resample washes out the glass shapes.
    const source = image ?? (Platform.OS === 'android'
        ? { uri: 'ref_wallpaper' }
        : require('./android-native/app/src/main/res/drawable-nodpi/ref_wallpaper.png'));
    return (
        <View pointerEvents="none" style={[StyleSheet.absoluteFill, { backgroundColor: mode === 'light' ? '#FFFFFF' : mode === 'settings-light' ? '#F0F0F5' : mode === 'dark' ? '#000000' : '#07335F' }]}>
            <Image
                source={source}
                resizeMode="cover"
                fadeDuration={0}
                style={[StyleSheet.absoluteFill, mode !== 'wallpaper' ? { opacity: 0 } : undefined]}
            />
        </View>
    );
}
