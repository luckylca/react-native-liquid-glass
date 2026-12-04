import importlib.util
from pathlib import Path
import unittest
import sqlite3

MODULE = Path(__file__).resolve().parents[1] / "analyze-expo-perf.py"
spec = importlib.util.spec_from_file_location("expo_analysis", MODULE)
analysis = importlib.util.module_from_spec(spec)
spec.loader.exec_module(analysis)


class MotionEvidenceTest(unittest.TestCase):
    def test_present_time_comes_from_linked_display_frame(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.execute("CREATE TABLE actual_frame_timeline_slice (ts,dur,surface_frame_token,display_frame_token,present_type,jank_type,layer_name)")
        db.executemany("INSERT INTO actual_frame_timeline_slice VALUES (?,?,?,?,?,?,?)", [
            (10, 5, 1, 42, 'Late Present', 'Buffer Stuffing', 'io.github.luckylca.liquidglass.showcase.MainActivity'),
            (20, 4, None, 42, 'On-time Present', 'None', None),
            (30, 5, 2, 999, 'On-time Present', 'None', 'io.github.luckylca.liquidglass.showcase.MainActivity'),
        ])
        cursor = db.execute(analysis.FRAME_PRESENTATIONS_SQL)
        rows = [dict(zip([c[0] for c in cursor.description], row)) for row in cursor]
        self.assertEqual(15, rows[0]['surface_ready_ns'])
        self.assertEqual(24, rows[0]['present_ns'])
        self.assertIsNone(rows[1]['present_ns'])  # no invented presentation for an unresolved token

    def data(self):
        offsets = [{"ts": str(i * 10_000_000), "value": str(i * 3)} for i in range(61)]
        frames = [{"present_ns": str(i * 10_000_000), "surface_frame_token": str(i),
                   "present_type": "On-time Present", "jank_type": "None"} for i in range(61)]
        return offsets, frames

    def test_stationary_offsets_are_not_successful_scroll(self):
        offsets, frames = self.data()
        for row in offsets:
            row["value"] = "100"
        self.assertFalse(analysis.motion_window(offsets, frames, 0, 1_000_000_000)["valid_inertia"])

    def test_dropped_frame_does_not_increase_presented_fps(self):
        offsets, frames = self.data()
        frames.append({"present_ns": "205000000", "surface_frame_token": "dropped",
                       "present_type": "Dropped Frame", "jank_type": "App Deadline Missed"})
        report = analysis.motion_window(offsets, frames, 0, 1_000_000_000)
        self.assertTrue(report["valid_inertia"])
        self.assertEqual(61, report["activity_present_frames"])
        self.assertEqual(100, report["activity_present_fps"])

    def test_window_excludes_navigation_idle_and_insufficient_inertia(self):
        offsets, frames = self.data()
        report = analysis.motion_window(offsets, frames, 500_000_000, 1_000_000_000)
        self.assertFalse(report["valid_inertia"])
        self.assertEqual(11, report["offset_change_count"])

    def test_buffer_stuffing_is_not_an_app_deadline_miss(self):
        offsets, frames = self.data()
        frames[2]["jank_type"] = "Buffer Stuffing"
        frames[3]["jank_type"] = "App Deadline Missed, Buffer Stuffing"
        report = analysis.motion_window(offsets, frames, 0, 1_000_000_000)
        self.assertEqual(1, report["app_deadline_miss_frames"])

    def test_animation_cadence_requires_sustained_presentations(self):
        _, frames = self.data()
        report = analysis.animation_window(frames, 0, 3_000_000_000)
        self.assertFalse(report["valid_presentation_sample"])
        frames = [{**frames[0], "present_ns": str(i * 10_000_000),
                   "surface_frame_token": str(i)} for i in range(301)]
        report = analysis.animation_window(frames, 0, 3_000_000_000)
        self.assertTrue(report["valid_presentation_sample"])
        self.assertEqual(100, report["activity_present_fps"])
        self.assertIn("not a scroll result", report["visual_review_required"])


if __name__ == "__main__":
    unittest.main()
