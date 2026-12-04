const path = require('node:path');
const { withSettingsGradle } = require('@expo/config-plugins');

module.exports = function withLiquidGlassCore(config) {
    return withSettingsGradle(config, (config) => {
        const settingsPath = config.modRequest.platformProjectRoot;
        const corePath = path.relative(settingsPath, path.join(__dirname, 'android-core'));
        const groovyPath = corePath.replace(/\\/g, '/').replace(/'/g, "\\'");
        const include = "include ':liquidglass-core'";
        const projectDirectory = `project(':liquidglass-core').projectDir = file('${groovyPath}')`;

        let contents = config.modResults.contents;
        if (!contents.includes(include)) contents += `\n${include}\n`;

        // Package scopes and installation locations can change between prebuilds.
        // Refresh our existing project path instead of retaining a stale include.
        const directoryLine = /^[ \t]*project\(['"]:liquidglass-core['"]\)\.projectDir[ \t]*=[ \t]*file\([^\r\n]*\)[ \t]*$/m;
        contents = directoryLine.test(contents)
            ? contents.replace(directoryLine, projectDirectory)
            : `${contents}\n${projectDirectory}\n`;
        config.modResults.contents = contents;

        return config;
    });
};
