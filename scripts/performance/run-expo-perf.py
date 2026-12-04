#!/usr/bin/env python3
"""Measure the unchanged Expo catalog's mixed/cards/animated performance page."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

PACKAGE = "io.github.luckylca.liquidglass.showcase"
ROOT = Path(__file__).resolve().parents[2]
SCENARIOS = {"mixed": "Mixed Controls (24)", "cards": "Optical Cards (40)", "animated": "Animated Lenses (8)"}


def command(args, **kwargs):
    return subprocess.run(args, check=True, timeout=kwargs.pop("timeout", 30), **kwargs)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify_demo_bundle(apk, package, android):
    """Reject Gradle's stale node_modules JS even when native compilation ran."""
    bundle = android / "app/build/generated/assets/createBundleReleaseJsAndAssets/index.android.bundle"
    sourcemap = android / "app/build/generated/sourcemaps/react/release/index.android.bundle.map"
    with zipfile.ZipFile(apk) as archive:
        apk_bundle_hash = hashlib.sha256(archive.read("assets/index.android.bundle")).hexdigest()
    if digest(bundle) != apk_bundle_hash:
        raise RuntimeError("APK JS does not match the current build; use its original --source-manifest")
    data = json.loads(sourcemap.read_text(encoding="utf-8"))
    marker = "/node_modules/@luckylca/react-native-liquid-glass/"
    checked = 0
    for name, content in zip(data["sources"], data["sourcesContent"]):
        if marker not in name.replace("\\", "/") or content is None:
            continue
        relative = name.replace("\\", "/").split(marker, 1)[1]
        source = (package / relative).resolve()
        if not source.is_relative_to(package.resolve()):
            raise RuntimeError("Invalid source-map package path")
        current = source.read_text(encoding="utf-8").replace("\r\n", "\n")
        if current != content.replace("\r\n", "\n"):
            raise RuntimeError(f"Stale JS bundle: {relative}; force :app:createBundleReleaseJsAndAssets --rerun-tasks before assembleRelease")
        checked += 1
    if not checked:
        raise RuntimeError("No packed component sources found in the build source map")
    return {"apk_js_sha256": apk_bundle_hash, "source_map_sha256": digest(sourcemap),
            "verified_package_js_modules": checked}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True)
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--scenarios", default="mixed,cards,animated")
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--source-manifest", type=Path, help="Reuse source hashes captured for this exact APK")
    parser.add_argument("--minimal-optics-trace", action="store_true",
                        help="Keep native offsets and FrameTimeline, omit verbose per-optical-pass counters")
    args = parser.parse_args()
    scenarios = args.scenarios.split(",")
    if any(s not in SCENARIOS for s in scenarios) or args.repeats < 3:
        parser.error("use mixed,cards,animated and at least three repeats")
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    adb = [args.adb, "-s", args.device]

    def shell(*args):
        return command(adb + ["shell", *args], capture_output=True).stdout.decode("utf-8").strip()

    def screenshot(path):
        path.write_bytes(command(adb + ["exec-out", "screencap", "-p"], capture_output=True).stdout)

    def ui(path):
        shell("rm", "-f", "/sdcard/glass-expo-perf.xml")
        message = shell("uiautomator", "dump", "--compressed", "/sdcard/glass-expo-perf.xml")
        if "dumped to:" not in message:
            raise RuntimeError("UI did not become idle; refusing to reuse an old XML dump")
        data = command(adb + ["exec-out", "cat", "/sdcard/glass-expo-perf.xml"], capture_output=True).stdout
        path.write_bytes(data)
        return ET.fromstring(data)

    def tap_text(tree, text):
        candidates = [n for n in tree.iter("node") if n.get("text") == text or n.get("content-desc") == text]
        candidates.sort(key=lambda n: n.get("clickable") != "true")
        if not candidates:
            raise RuntimeError(f"required UI label not found: {text!r}")
        bounds = [int(v) for v in re.findall(r"\d+", candidates[0].get("bounds", ""))]
        if len(bounds) != 4:
            raise RuntimeError("invalid UI bounds")
        width = bounds[2] - bounds[0]
        tap_x = bounds[0] + (min(100, width // 2) if width > 500 else width // 2)
        shell("input", "tap", str(tap_x), str((bounds[1] + bounds[3]) // 2))

    command(adb + ["install", "-r", str(args.apk.resolve())], timeout=120)
    installed = next(line.split(":", 1)[1] for line in shell("pm", "path", PACKAGE).splitlines()
                     if line.startswith("package:") and line.endswith("/base.apk"))
    expected = digest(args.apk)
    actual = shell("sha256sum", installed).split()[0]
    if expected != actual:
        raise RuntimeError("APK hash mismatch")
    previous_detailed = shell("settings", "get", "global", "liquid_glass_detailed_trace")
    previous_telemetry = shell("settings", "get", "global", "liquid_glass_telemetry")
    shell("settings", "put", "global", "liquid_glass_telemetry", "1")
    shell("settings", "put", "global", "liquid_glass_detailed_trace", "0" if args.minimal_optics_trace else "1")
    # Register cleanup before navigation; failed/cancelled runs must restore the
    # diagnostic preference too. The rendering/animation settings never change.
    import atexit
    def restore_detailed():
        if previous_detailed == "null":
            shell("settings", "delete", "global", "liquid_glass_detailed_trace")
        else:
            shell("settings", "put", "global", "liquid_glass_detailed_trace", previous_detailed)
        if previous_telemetry == "null":
            shell("settings", "delete", "global", "liquid_glass_telemetry")
        else:
            shell("settings", "put", "global", "liquid_glass_telemetry", previous_telemetry)
    atexit.register(restore_detailed)
    pkg = ROOT / "example/node_modules/@luckylca/react-native-liquid-glass"
    bundle_verification = (None if args.source_manifest else
                           verify_demo_bundle(args.apk, pkg, ROOT / "example/android"))
    source_hashes = {}
    for directory in (pkg / "android-core/src", pkg / "android/src", pkg / "src"):
        for file in directory.rglob("*"):
            if file.is_file() and file.suffix in (".kt", ".ts", ".tsx"):
                source_hashes[str(file.relative_to(pkg))] = digest(file)
    if args.source_manifest:
        previous = json.loads(args.source_manifest.read_text(encoding="utf-8"))
        if previous["apk_sha256"] != expected:
            raise RuntimeError("source manifest belongs to a different APK")
        source_hashes = previous["package_source_sha256"]
        bundle_verification = previous.get("bundle_verification")
    (out / "manifest.json").write_text(json.dumps({
        "device": args.device, "apk_sha256": expected, "installed_apk_sha256": actual,
        "head": command(["git", "-C", str(ROOT), "rev-parse", "HEAD"], capture_output=True).stdout.decode().strip(),
        "dirty": command(["git", "-C", str(ROOT), "status", "--short"], capture_output=True).stdout.decode("utf-8"),
        "model": shell("getprop", "ro.product.model"), "screen_size": shell("wm", "size"),
        "package_source_sha256": source_hashes,
        "bundle_verification": bundle_verification,
        "page_sha256": digest(ROOT / "example/PerfBenchmarkPage.tsx"),
        "global_telemetry": shell("settings", "get", "global", "liquid_glass_telemetry"),
        "detailed_optics_trace": not args.minimal_optics_trace,
        "input": "ADB synthetic fling; no physical-finger claim", "scenarios": scenarios,
    }, indent=2), encoding="utf-8")

    for scenario in scenarios:
        for repeat in range(1, args.repeats + 1):
            case = out / f"{scenario}-{repeat}"
            case.mkdir()
            print(f"running {scenario} repeat {repeat}", flush=True)
            shell("am", "force-stop", PACKAGE)
            shell("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
            time.sleep(3)
            tree = ui(case / "catalog.xml")
            tap_text(tree, "120Hz Performance Benchmark")
            time.sleep(2)
            tree = ui(case / "benchmark.xml")
            tap_text(tree, SCENARIOS[scenario])
            time.sleep(2)
            if scenario != "animated":
                ready = ui(case / "scenario.xml")
                if not any(n.get("text") == f"Session: perf-{scenario}" for n in ready.iter("node")):
                    raise RuntimeError("wrong performance session")
            # Animated lenses intentionally prevent UIAutomator's idle gate.
            # Validate their session from native trace counters and before.png.
            screenshot(case / "before.png")
            pid = shell("pidof", PACKAGE)
            for service in ("battery", "display", "thermalservice"):
                (case / f"{service}-before.txt").write_text(shell("dumpsys", service), encoding="utf-8")
            config = f"""buffers {{ size_kb: 131072 fill_policy: DISCARD }}
duration_ms: 10000
data_sources {{ config {{ name: "linux.ftrace" ftrace_config {{
  atrace_categories: "gfx" atrace_categories: "view" atrace_categories: "input"
  atrace_categories: "app" atrace_apps: "{PACKAGE}" buffer_size_kb: 8192
}} }} }}
data_sources {{ config {{ name: "android.surfaceflinger.frametimeline" }} }}
"""
            (case / "config.pbtxt").write_text(config, encoding="utf-8")
            remote = f"/data/misc/perfetto-traces/expo-glass-{scenario}-{repeat}-{int(time.time())}.pftrace"
            command(adb + ["shell", "perfetto", "--txt", "--background-wait", "-c", "-", "-o", remote],
                    input=config.encode(), capture_output=True)
            trace_started = time.monotonic()
            before = float(shell("cat", "/proc/uptime").split()[0])
            # The left margin avoids dragging an interactive slider or knob.
            # A modest distance leaves room for genuine post-UP inertia.
            end_y = 2200 if scenario == "animated" else 1900
            shell("input", "swipe", "24", "2350", "24", str(end_y), "180")
            after = float(shell("cat", "/proc/uptime").split()[0])
            time.sleep(1.5)
            screenshot(case / "after-inertia.png")
            while time.monotonic() - trace_started < 10.5:
                time.sleep(.5)
            command(adb + ["pull", remote, str(case / "frame-timeline.pftrace")], capture_output=True)
            current_pid = shell("pidof", PACKAGE)
            (case / "gesture.json").write_text(json.dumps({
                "uptime_before": before, "uptime_after": after, "duration_ms": 180,
                "pid_before": pid, "pid_after": current_pid, "valid_pid": bool(pid) and pid == current_pid,
                "from": [24, 2350], "to": [24, end_y], "post_touch_window_seconds": 3,
            }, indent=2), encoding="utf-8")
            if not pid or current_pid != pid:
                raise RuntimeError("process changed during measurement")
            for service in ("battery", "thermalservice"):
                (case / f"{service}-after.txt").write_text(shell("dumpsys", service), encoding="utf-8")
    print("Captured Expo performance-page evidence; analyze active scroll/present windows before claiming FPS.", flush=True)


if __name__ == "__main__":
    main()
