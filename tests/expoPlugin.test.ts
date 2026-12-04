import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import vm from 'node:vm';

const root = path.join(import.meta.dirname, '..');
const pluginSource = readFileSync(path.join(root, 'app.plugin.js'), 'utf8');

function apply(contents: string) {
    const sandbox = {
        __dirname: path.join(root, 'example/node_modules/@luckylca/react-native-liquid-glass'),
        module: { exports: {} },
        require: (name: string) => {
            if (name === 'node:path') return path;
            assert.equal(name, '@expo/config-plugins');
            return { withSettingsGradle: (config: unknown, action: (value: unknown) => unknown) => action(config) };
        },
    };
    vm.runInNewContext(pluginSource, sandbox);
    const plugin = sandbox.module.exports as (config: unknown) => { modResults: { contents: string } };
    return plugin({
        modRequest: { platformProjectRoot: path.join(root, 'example/android') },
        modResults: { contents },
    }).modResults.contents;
}

test('Expo plugin includes the installed scoped core and is idempotent', () => {
    const result = apply("include ':app'\n");
    assert.match(result, /file\('\.\.\/node_modules\/@luckylca\/react-native-liquid-glass\/android-core'\)/);
    assert.equal(apply(result), result);
    assert.equal(result.match(/include ':liquidglass-core'/g)?.length, 1);
});

test('Expo plugin replaces stale package paths without changing other modules', () => {
    const other = "project(':other').projectDir = file('../other')";
    const result = apply(`include ':liquidglass-core'\nproject(':liquidglass-core').projectDir = file('../node_modules/old-scope/glass/android-core')\n${other}\n`);
    assert.equal(result.includes('old-scope'), false);
    assert.ok(result.includes(other));
    assert.equal(result.match(/include ':liquidglass-core'/g)?.length, 1);
    assert.equal(apply(result), result);
});
