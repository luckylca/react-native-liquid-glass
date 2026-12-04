import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

spec = importlib.util.spec_from_file_location("expo_runner", Path(__file__).resolve().parents[1] / "run-expo-perf.py")
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)


class BundleProvenanceTest(unittest.TestCase):
    def fixture(self, root):
        package = root / "package"
        (package / "src").mkdir(parents=True)
        (package / "src/Button.tsx").write_text("export const version = 2;\n", encoding="utf-8")
        android = root / "android"
        bundle = android / "app/build/generated/assets/createBundleReleaseJsAndAssets/index.android.bundle"
        bundle.parent.mkdir(parents=True)
        bundle.write_bytes(b"hermes-fixture")
        sourcemap = android / "app/build/generated/sourcemaps/react/release/index.android.bundle.map"
        sourcemap.parent.mkdir(parents=True)
        sourcemap.write_text(json.dumps({
            "sources": ["/node_modules/@luckylca/react-native-liquid-glass/src/Button.tsx"],
            "sourcesContent": ["export const version = 2;\n"],
        }), encoding="utf-8")
        apk = root / "fixture.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("assets/index.android.bundle", b"hermes-fixture")
        return package, android, apk

    def test_current_bundle_and_sources_are_verified(self):
        with tempfile.TemporaryDirectory() as directory:
            package, android, apk = self.fixture(Path(directory))
            result = runner.verify_demo_bundle(apk, package, android)
            self.assertEqual(1, result["verified_package_js_modules"])

    def test_updated_tarball_with_old_gradle_js_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            package, android, apk = self.fixture(Path(directory))
            (package / "src/Button.tsx").write_text("export const version = 3;\n", encoding="utf-8")
            with self.assertRaisesRegex(RuntimeError, "Stale JS bundle"):
                runner.verify_demo_bundle(apk, package, android)

    def test_a_different_apk_cannot_borrow_the_current_source_map(self):
        with tempfile.TemporaryDirectory() as directory:
            package, android, apk = self.fixture(Path(directory))
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("assets/index.android.bundle", b"old-hermes")
            with self.assertRaisesRegex(RuntimeError, "APK JS does not match"):
                runner.verify_demo_bundle(apk, package, android)
