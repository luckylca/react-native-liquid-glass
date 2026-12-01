const { withDangerousMod } = require('@expo/config-plugins');
const fs = require('fs');
const path = require('path');

/**
 * Copy `ref_wallpaper.png` into the generated Android `drawable-nodpi/`
 * directory so `{ uri: 'ref_wallpaper' }` loads at native resolution without
 * Metro density rescaling.
 */
module.exports = function withShowcaseWallpaper(config) {
    return withDangerousMod(config, [
        'android',
        async (modConfig) => {
            const source = path.join(
                modConfig.modRequest.projectRoot,
                'android-native',
                'app',
                'src',
                'main',
                'res',
                'drawable-nodpi',
                'ref_wallpaper.png',
            );
            const targetDir = path.join(
                modConfig.modRequest.platformProjectRoot,
                'app',
                'src',
                'main',
                'res',
                'drawable-nodpi',
            );
            const target = path.join(targetDir, 'ref_wallpaper.png');
            if (fs.existsSync(source)) {
                fs.mkdirSync(targetDir, { recursive: true });
                fs.copyFileSync(source, target);
            }
            return modConfig;
        },
    ]);
};
