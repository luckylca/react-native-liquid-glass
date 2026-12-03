#!/usr/bin/env python3
"""Capture the standalone Release demo; callback cadence is not presented FPS."""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import time

PACKAGE = "com.newhu.liquidglass.nativebenchmark"
ROOT = Path(__file__).resolve().parents[2]


def run(args, *, timeout=30, **kwargs):
    if kwargs.get("text"):
        kwargs.setdefault("encoding", "utf-8")
    return subprocess.run(args, check=True, timeout=timeout, **kwargs)


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def query(processor, trace, output, name, sql):
    sql_path = output / f"{name}.sql"
    sql_path.write_text(sql, encoding="utf-8")
    result = run([processor, "query", "--format", "csv", "-f", str(sql_path), str(trace)],
                 capture_output=True, text=True, timeout=90)
    (output / f"{name}.csv").write_text(result.stdout, encoding="utf-8")
    (output / f"{name}-stderr.txt").write_text(result.stderr, encoding="utf-8")
    return list(csv.DictReader(io.StringIO(result.stdout)))


def summarize(processor, trace, output):
    # The async slices define active animator windows, excluding mount and idle.
    windows = query(processor, trace, output, "windows", """
        SELECT ts,dur,name FROM slice
        WHERE name GLOB 'GlassMatrix.count=*' AND dur > 0 ORDER BY ts;
    """)
    frames = query(processor, trace, output, "activity-frames", f"""
        SELECT a.ts,a.dur,a.ts+a.dur AS surface_ready_ns,d.ts+d.dur AS present_ns,a.surface_frame_token,
               a.display_frame_token,a.present_type,a.jank_type,a.on_time_finish,a.layer_name
        FROM actual_frame_timeline_slice a LEFT JOIN actual_frame_timeline_slice d
          ON d.display_frame_token=a.display_frame_token AND d.layer_name IS NULL
        WHERE a.layer_name LIKE '%{PACKAGE}%' ORDER BY a.ts;
    """)
    offsets = query(processor, trace, output, "offsets", """
        SELECT c.ts,c.value FROM counter c JOIN counter_track t ON t.id=c.track_id
        WHERE t.name='GlassMatrix.scrollY' ORDER BY c.ts;
    """)
    raw = json.loads((output / "runs.json").read_text(encoding="utf-8"))
    manifest = json.loads((output / "manifest.json").read_text(encoding="utf-8"))
    expected = len(manifest["counts"]) * manifest["repeats"] * (2 if manifest["engine"] == "both" else 1)
    errors = query(processor, trace, output, "trace-errors", """
        SELECT name,value FROM stats WHERE severity='error' AND value>0;
    """)
    unresolved = sum(row['present_ns'] in ('', '[NULL]') and row['present_type'] != 'Dropped Frame' for row in frames)
    frames = [row for row in frames if row['present_ns'] not in ('', '[NULL]')]
    complete = len(windows) == len(raw) == expected and not errors and not unresolved
    (output / "capture-validation.json").write_text(json.dumps({
        "valid": complete, "expected_runs": expected, "trace_windows": len(windows),
        "raw_runs": len(raw), "trace_errors": errors, "unresolved_display_frames": unresolved,
    }, indent=2), encoding="utf-8")
    if not complete:
        raise RuntimeError("Incomplete/lost matrix trace; refusing to publish partial FPS results")
    summaries = []
    for index, window in enumerate(windows):
        start = int(window["ts"])
        end = start + int(window["dur"])
        # Dropped frames do not present. Deduplicate the Activity's surface
        # token, and exclude snapshot/splash/other surfaces from this metric.
        presented = {
            row["surface_frame_token"]: row for row in frames
            if start <= int(row["present_ns"]) < end
            and row["present_type"] != "Dropped Frame"
            and ".GlassMatrixActivity" in row["layer_name"]
        }
        rows = list(presented.values())
        stamps = sorted({int(row["present_ns"]) for row in rows})
        intervals = [(b - a) / 1e6 for a, b in zip(stamps, stamps[1:])]
        changed = []
        for row in offsets:
            if start <= int(row["ts"]) <= end and (not changed or row["value"] != changed[-1]["value"]):
                changed.append(row)
        report = raw[index] if index < len(raw) else {}
        sorted_intervals = sorted(intervals)
        enough_evidence = (report.get("valid", False) and len(stamps) >= 20
                           and len(changed) >= 20)
        summaries.append({
            "name": window["name"], "valid": enough_evidence,
            "input": "ValueAnimator scrollTo; not physical touch or fling",
            "requested_count": report.get("count"), "mounted": report.get("mounted"),
            "engine": report.get("engine"), "refresh_hz": report.get("refresh_hz"),
            "optics": report.get("optics"),
            "scroll_start": report.get("scroll_start"), "scroll_end": report.get("scroll_end"),
            "offset_changes": len(changed), "activity_present_frames": len(stamps),
            "present_fps": ((len(stamps) - 1) * 1e9 / (stamps[-1] - stamps[0])) if len(stamps) > 1 else None,
            "present_interval_p95_ms": sorted_intervals[round((len(sorted_intervals) - 1) * .95)] if intervals else None,
            "present_gaps_over_12_5ms": sum(v > 12.5 for v in intervals),
            "janky_present_frames": sum(row["jank_type"] not in ("None", "", "[NULL]") for row in rows),
        })
    (output / "summary.json").write_text(json.dumps(summaries, indent=2), encoding="utf-8")
    print(json.dumps(summaries, indent=2), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", default=os.environ.get("DEVICE_ID"), required=not os.environ.get("DEVICE_ID"))
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--counts", default="0,1,4,8,16")
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--engine", choices=("both", "v3", "legacy"), default="both")
    parser.add_argument("--optics", choices=("referenceParity", "heightField"), default="referenceParity")
    parser.add_argument("--trace-processor", default=os.environ.get("TRACE_PROCESSOR"))
    args = parser.parse_args()
    counts = [int(value) for value in args.counts.split(",")]
    if not counts or any(count < 0 or count > 32 for count in counts) or len(set(counts)) != len(counts):
        parser.error("counts must be unique integers from 0 through 32")
    if not 3 <= args.repeats <= 10:
        parser.error("at least three repeats are required (maximum ten)")
    apk = args.apk.resolve(strict=True)
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    adb = [args.adb, "-s", args.device]

    def shell(*command):
        return run(adb + ["shell", *command], capture_output=True, text=True).stdout.strip()

    def capture_environment(label):
        for service in ("display", "thermalservice", "battery"):
            (out / f"{service}-{label}.txt").write_text(shell("dumpsys", service), encoding="utf-8")

    if shell("getprop", "sys.boot_completed") != "1":
        raise RuntimeError("device is not booted")
    run(adb + ["install", "-r", str(apk)], timeout=120)
    installed = next(line.split(":", 1)[1] for line in shell("pm", "path", PACKAGE).splitlines()
                     if line.startswith("package:") and line.endswith("/base.apk"))
    local_hash = sha256(apk)
    installed_hash = shell("sha256sum", installed).split()[0]
    if installed_hash != local_hash:
        raise RuntimeError("installed APK does not match the supplied APK")
    git = lambda *command: run(["git", "-C", str(ROOT), *command], capture_output=True, text=True).stdout
    source_files = git("ls-files", "--cached", "--others", "--exclude-standard", "-z").split("\0")
    hashes = {rel: sha256(ROOT / rel) for rel in source_files
              if rel and Path(rel).suffix in (".kt", ".kts", ".ts", ".tsx", ".gradle", ".py", ".json")
              and (ROOT / rel).is_file()}
    (out / "manifest.json").write_text(json.dumps({
        "head": git("rev-parse", "HEAD").strip(), "dirty": git("status", "--short"),
        "device": args.device, "model": shell("getprop", "ro.product.model"),
        "apk": str(apk), "apk_sha256": local_hash, "installed_apk_sha256": installed_hash,
        "counts": counts, "engine": args.engine, "optics": args.optics, "repeats": args.repeats,
        "source_sha256": hashes,
    }, indent=2), encoding="utf-8")
    capture_environment("before")
    shell("am", "force-stop", PACKAGE)
    # Remove only this demo's stale report, never application/user content.
    remote_base = f"/sdcard/Android/data/{PACKAGE}/files/optics"
    shell("rm", "-f", f"{remote_base}/glass-matrix.txt", f"{remote_base}/glass-matrix-runs.json")
    duration = int(len(counts) * args.repeats * (2 if args.engine == "both" else 1) * 2.1 + 12)
    config = f"""buffers {{ size_kb: 131072 fill_policy: DISCARD }}
duration_ms: {duration * 1000}
data_sources {{ config {{ name: "linux.ftrace" ftrace_config {{
  atrace_categories: "gfx" atrace_categories: "view" atrace_categories: "app"
  atrace_apps: "{PACKAGE}" ftrace_events: "sched/sched_switch"
  ftrace_events: "power/cpu_frequency" buffer_size_kb: 8192
}} }} }}
data_sources {{ config {{ name: "android.surfaceflinger.frametimeline" }} }}
"""
    (out / "config.pbtxt").write_text(config, encoding="utf-8")
    remote_trace = f"/data/misc/perfetto-traces/glass-matrix-{int(time.time())}.pftrace"
    result = run(adb + ["shell", "perfetto", "--txt", "--background-wait", "-c", "-", "-o", remote_trace],
                 input=config, text=True, capture_output=True)
    (out / "perfetto-start.txt").write_text(result.stdout + result.stderr, encoding="utf-8")
    started = time.monotonic()
    shell("am", "start", "-W", "-n", f"{PACKAGE}/.GlassMatrixActivity",
          "--es", "counts", args.counts, "--ei", "repeats", str(args.repeats),
          "--es", "engine", args.engine, "--es", "optics", args.optics, "--ez", "autorun", "true")
    pid = shell("pidof", PACKAGE)
    (out / "pid.txt").write_text(pid, encoding="utf-8")
    finished = False
    while time.monotonic() - started < duration:
        if not finished:
            report = subprocess.run(adb + ["shell", "cat", f"{remote_base}/glass-matrix.txt"],
                                    capture_output=True, text=True, encoding="utf-8", timeout=15)
            if report.returncode == 0 and report.stdout:
                (out / "callbacks.txt").write_text(report.stdout, encoding="utf-8")
                finished = True
                print("matrix completed; collecting the trace tail", flush=True)
        time.sleep(2)
    run(adb + ["pull", remote_trace, str(out / "frame-timeline.pftrace")])
    capture_environment("after")
    run(adb + ["pull", f"{remote_base}/glass-matrix-runs.json", str(out / "runs.json")])
    (out / "pid-after.txt").write_text(shell("pidof", PACKAGE), encoding="utf-8")
    if not finished or shell("pidof", PACKAGE) != pid:
        raise RuntimeError("matrix incomplete or process changed; run is invalid")
    shell("screencap", "-p", "/sdcard/glass-matrix-result.png")
    run(adb + ["pull", "/sdcard/glass-matrix-result.png", str(out / "result.png")])
    if args.trace_processor:
        summarize(args.trace_processor, out / "frame-timeline.pftrace", out)
    else:
        print("No trace processor supplied: captured evidence only, no presented-FPS claim.", flush=True)


if __name__ == "__main__":
    main()
