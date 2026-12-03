#!/usr/bin/env python3
"""Record alternating scrolls for optical continuity review, independently of FPS traces."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--device', required=True)
    parser.add_argument('--package', required=True)
    parser.add_argument('--uri', required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--x', type=int, required=True)
    parser.add_argument('--start-y', type=int, required=True)
    parser.add_argument('--end-y', type=int, required=True)
    parser.add_argument('--gesture-ms', type=int, default=180)
    args = parser.parse_args()
    adb = ['adb', '-s', args.device]

    def command(*values, timeout=30):
        return subprocess.check_output(adb + list(values), timeout=timeout)

    def shell(*values):
        return command('shell', *values).decode('utf-8').strip()

    screen = shell('wm', 'size')
    width, height = map(int, re.findall(r'(\d+)x(\d+)', screen)[-1])
    if not (0 <= args.x < width and 0 < args.start_y < height and 0 < args.end_y < height):
        parser.error('touch coordinates must stay inside the device viewport')
    if args.start_y == args.end_y or not 50 <= args.gesture_ms <= 500:
        parser.error('use a nonzero distance and a 50–500ms gesture')
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    package_path = shell('pm', 'path', args.package).splitlines()[0].removeprefix('package:')
    library = Path(__file__).resolve().parents[2]
    manifest = {
        'device': args.device, 'package': args.package, 'uri': args.uri, 'screen': screen,
        'apk_sha256': shell('sha256sum', shlex.quote(package_path)).split()[0],
        'head': subprocess.check_output(['git', '-C', str(library), 'rev-parse', 'HEAD'], text=True).strip(),
        'dirty': subprocess.check_output(['git', '-C', str(library), 'status', '--short'], text=True),
        'script_sha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'note': 'ADB synthetic input; screenrecord frames are visual evidence, not display FPS.',
        'gestures': [],
    }
    (out / 'display.txt').write_text(shell('dumpsys', 'display'), encoding='utf-8')
    (out / 'thermal.txt').write_text(shell('dumpsys', 'thermalservice'), encoding='utf-8')
    shell('am', 'force-stop', args.package)
    shell('am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', shlex.quote(args.uri), args.package)
    time.sleep(1.5)
    (out / 'activity.txt').write_text(shell('dumpsys', 'activity', 'activities'), encoding='utf-8')

    def screenshot(name):
        (out / f'{name}.png').write_bytes(command('exec-out', 'screencap', '-p'))

    screenshot('before')
    remote = f'/sdcard/glass-scroll-continuity-{time.time_ns()}.mp4'
    manifest['recording_started_ns'] = time.time_ns()
    recorder = subprocess.Popen(adb + ['shell', 'screenrecord', '--size',
        f'{width // 4 * 2}x{height // 4 * 2}', '--bit-rate', '12000000', '--time-limit', '10', remote],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    try:
        time.sleep(.8)
        for index in range(4):
            start, end = (args.start_y, args.end_y) if index % 2 == 0 else (args.end_y, args.start_y)
            manifest['gestures'].append({'start_ns': time.time_ns(), 'x': args.x,
                'start_y': start, 'end_y': end, 'duration_ms': args.gesture_ms})
            shell('input', 'swipe', str(args.x), str(start), str(args.x), str(end), str(args.gesture_ms))
            manifest['gestures'][-1]['adb_returned_ns'] = time.time_ns()
            time.sleep(.7)
        stdout, stderr = recorder.communicate(timeout=15)
        if recorder.returncode:
            raise RuntimeError((stdout + stderr).decode('utf-8', errors='replace'))
        command('pull', remote, str(out / 'scroll.mp4'))
        screenshot('after')
    finally:
        if recorder.poll() is None:
            recorder.communicate(timeout=15)
        shell('rm', '-f', remote)
        (out / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    print(out)


if __name__ == '__main__':
    main()
