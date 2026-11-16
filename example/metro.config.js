// Metro config for the standalone demo.
//
// The demo consumes the packed tarball through npm, so the package is a real
// directory in this project's node_modules rather than a symlink to its source.
// A symlinked directory dependency makes Metro resolve peers (react) from the
// package's own node_modules, which is a different copy and breaks bundling.
const { getDefaultConfig } = require('expo/metro-config');

module.exports = getDefaultConfig(__dirname);
