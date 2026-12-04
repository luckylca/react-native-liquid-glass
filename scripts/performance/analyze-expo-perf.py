#!/usr/bin/env python3
"""Correlate Expo performance-page scroll offsets with Activity presentations."""
from __future__ import annotations

import argparse
from collections import Counter
import csv
import io
import json
from pathlib import Path
import subprocess

FRAME_PRESENTATIONS_SQL = """
    SELECT a.ts,a.dur,a.ts+a.dur AS surface_ready_ns,
           d.ts+d.dur AS present_ns,a.surface_frame_token,a.display_frame_token,
           a.present_type,a.jank_type,a.layer_name
    FROM actual_frame_timeline_slice a
    LEFT JOIN actual_frame_timeline_slice d
      ON d.display_frame_token=a.display_frame_token AND d.layer_name IS NULL
    WHERE a.layer_name LIKE '%io.github.luckylca.liquidglass.showcase.MainActivity%' ORDER BY a.ts;
"""


def query(processor, case, name, sql):
    (case / f"{name}.sql").write_text(sql, encoding="utf-8")
    result = subprocess.run([processor, "query", "--format", "csv", "-f", str(case / f"{name}.sql"),
                             str(case / "frame-timeline.pftrace")], check=True, timeout=90,
                            capture_output=True, encoding="utf-8")
    (case / f"{name}.csv").write_text(result.stdout, encoding="utf-8")
    return list(csv.DictReader(io.StringIO(result.stdout)))


def motion_window(offsets, frames, start, end):
    samples = [row for row in offsets if start <= int(row["ts"]) <= end]
    changes = []
    for sample in samples:
        if not changes or sample["value"] != changes[-1]["value"]:
            changes.append(sample)
    if len(changes) < 2:
        return {"valid_inertia": False, "reason": "no sustained offset movement"}
    first, last = int(changes[0]["ts"]), int(changes[-1]["ts"])
    duration_ms = (last - first) / 1e6
    span = abs(float(changes[-1]["value"]) - float(changes[0]["value"]))
    rows = {row["surface_frame_token"]: row for row in frames
            if first <= int(row["present_ns"]) <= last and row["present_type"] != "Dropped Frame"}
    stamps = sorted({int(row["present_ns"]) for row in rows.values()})
    intervals = sorted((b - a) / 1e6 for a, b in zip(stamps, stamps[1:]))
    offset_intervals = [(int(b["ts"]) - int(a["ts"])) / 1e6 for a, b in zip(changes, changes[1:])]
    valid = len(changes) >= 20 and span >= 60 and duration_ms >= 350 and len(stamps) >= 30
    return {
        "valid_inertia": valid, "offset_change_count": len(changes), "offset_span_px": span,
        "offset_duration_ms": duration_ms, "offset_max_gap_ms": max(offset_intervals),
        "native_offset_change_hz": (len(changes) - 1) * 1000 / duration_ms if duration_ms else None,
        "offset_note": "Integer scroll offsets can repeat near fling stop; presentation cadence alone does not prove a fresh content position every frame",
        "activity_present_frames": len(stamps),
        "activity_present_fps": (len(stamps) - 1) * 1e9 / (stamps[-1] - stamps[0]) if len(stamps) > 1 else None,
        "present_interval_p95_ms": intervals[round((len(intervals) - 1) * .95)] if intervals else None,
        "present_gaps_over_12_5ms": sum(value > 12.5 for value in intervals),
        "app_deadline_miss_frames": sum("App Deadline Missed" in row["jank_type"] for row in rows.values()),
        "jank_types": dict(Counter(row["jank_type"] for row in rows.values())),
    }


def animation_window(frames, start, end):
    """Presentation cadence only: it does not establish scrolling or animation correctness."""
    rows = {row["surface_frame_token"]: row for row in frames
            if start <= int(row["present_ns"]) <= end and row["present_type"] != "Dropped Frame"}
    stamps = sorted({int(row["present_ns"]) for row in rows.values()})
    intervals = sorted((b - a) / 1e6 for a, b in zip(stamps, stamps[1:]))
    duration_ms = (stamps[-1] - stamps[0]) / 1e6 if len(stamps) > 1 else 0
    return {
        "valid_presentation_sample": len(stamps) >= 60 and duration_ms >= 1500,
        "activity_present_frames": len(stamps), "duration_ms": duration_ms,
        "activity_present_fps": (len(stamps) - 1) * 1000 / duration_ms if duration_ms else None,
        "present_interval_p95_ms": intervals[round((len(intervals) - 1) * .95)] if intervals else None,
        "present_gaps_over_12_5ms": sum(value > 12.5 for value in intervals),
        "app_deadline_miss_frames": sum("App Deadline Missed" in row["jank_type"] for row in rows.values()),
        "jank_types": dict(Counter(row["jank_type"] for row in rows.values())),
        "visual_review_required": "Check session tag and moving lenses in before.png / after-inertia.png; this is not a scroll result",
    }


def analyze(processor, case):
    scenario = case.name.rsplit("-", 1)[0]
    gesture = json.loads((case / "gesture.json").read_text(encoding="utf-8"))
    offsets = query(processor, case, "offsets", """
        SELECT t.name,c.ts,c.value FROM counter c JOIN counter_track t ON t.id=c.track_id
        WHERE t.name LIKE 'LiquidGlass.EffectiveScroll.%.nativeOffsetY' ORDER BY c.ts;
    """)
    # An app SurfaceFrame ends when its buffer is ready, which can precede the
    # display's presentation by several VSyncs (especially Buffer Stuffing).
    # Resolve the actual display frame token instead of calling buffer-ready FPS
    # "presented FPS". Never substitute app completion when that link is absent.
    frames = query(processor, case, "activity-frames", FRAME_PRESENTATIONS_SQL)
    unresolved = sum(row["present_ns"] in ("", "[NULL]") and row["present_type"] != "Dropped Frame"
                     for row in frames)
    frames = [row for row in frames if row["present_ns"] not in ("", "[NULL]")]
    errors = query(processor, case, "trace-errors", """
        SELECT name,value FROM stats WHERE severity='error' AND value>0;
    """)
    tracks = {}
    for row in offsets:
        tracks.setdefault(row["name"], []).append(row)
    track = max(tracks, key=lambda name: max(float(r["value"]) for r in tracks[name]) -
                min(float(r["value"]) for r in tracks[name]), default="")
    selected = tracks.get(track, [])
    correct_scenario = f".perf-{scenario}." in track
    post_start = int(gesture["uptime_after"] * 1e9)
    summary = {
        "case": case.name, "offset_track": track, "correct_session": correct_scenario,
        "valid_pid": gesture["valid_pid"], "trace_errors": errors,
        "unresolved_display_frames": unresolved,
        "present_timestamp": "actual display frame end linked by display_frame_token; surface_ready_ns is buffer readiness only",
        "input": "ADB synthetic swipe; post-touch window begins after ADB returns, conservatively excluding dispatch tail",
        "whole_movement": motion_window(selected, frames, 0, 2**63 - 1),
        "post_touch": motion_window(selected, frames, post_start, post_start + 3_000_000_000),
    }
    summary["valid"] = (correct_scenario and gesture["valid_pid"] and not errors and not unresolved
                        and summary["post_touch"].get("valid_inertia", False))
    if scenario == "animated":
        summary["animation"] = animation_window(frames, post_start, post_start + 3_000_000_000)
    (case / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_dirs", nargs="+", type=Path)
    parser.add_argument("--trace-processor", required=True)
    args = parser.parse_args()
    for directory in args.run_dirs:
        results = [analyze(args.trace_processor, case) for case in sorted(directory.iterdir())
                   if case.is_dir() and (case / "gesture.json").exists()]
        (directory / "summary.json").write_text(json.dumps(results, indent=2), encoding="utf-8")
        for result in results:
            post = result.get("animation", result["post_touch"])
            print(json.dumps({"run": str(directory), "case": result["case"], "valid": result["valid"],
                              "measurement": "animation cadence (visual review required)" if "animation" in result else "scroll",
                              "fps": post.get("activity_present_fps"),
                              "native_offset_change_hz": post.get("native_offset_change_hz"),
                              "p95_ms": post.get("present_interval_p95_ms"),
                              "app_misses": post.get("app_deadline_miss_frames")}))


if __name__ == "__main__":
    main()
