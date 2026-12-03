#!/usr/bin/env python3
"""Capture a stationary hold on an already-open control (visual QA, not FPS)."""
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
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--x', type=int, required=True)
    parser.add_argument('--y', type=int, required=True)
    parser.add_argument('--hold', type=float, default=1.2)
    args = parser.parse_args()
    if not 0.5 <= args.hold <= 5:
        parser.error('--hold must be between 0.5 and 5 seconds')
    adb = ['adb', '-s', args.device]

    def command(*values):
        return subprocess.run(adb + list(values), check=True, capture_output=True, timeout=30).stdout

    def shell(*values):
        return command('shell', *values).decode('utf-8').strip()

    screen = shell('wm', 'size')
    width, height = map(int, re.findall(r'(\d+)x(\d+)', screen)[-1])
    if not 0 <= args.x < width or not 0 <= args.y < height:
        parser.error('hold coordinates are outside the device viewport')
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    root = Path(__file__).resolve().parents[2]
    installed = shell('pm', 'path', args.package)
    base = next(line.removeprefix('package:') for line in installed.splitlines() if line.endswith('/base.apk'))
    manifest = {
        'device': args.device, 'package': args.package, 'screen': screen,
        'installed_apk_sha256': shell('sha256sum', shlex.quote(base)).split()[0],
        'head': subprocess.check_output(['git', '-C', str(root), 'rev-parse', 'HEAD'], text=True).strip(),
        'dirty': subprocess.check_output(['git', '-C', str(root), 'status', '--short'], text=True),
        'script_sha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'note': 'ADB synthetic stationary hold. Screenrecord cadence is not display FPS.',
        'x': args.x, 'y': args.y, 'hold_seconds': args.hold,
    }

    def screenshot(name):
        (out / f'{name}.png').write_bytes(command('exec-out', 'screencap', '-p'))

    screenshot('rest')
    remote = f'/sdcard/glass-control-hold-{time.time_ns()}.mp4'
    duration = int(args.hold + 5)
    recording_size = f'{max(2, width // 4 * 2)}x{max(2, height // 4 * 2)}'
    started = time.monotonic()
    recorder = subprocess.Popen(adb + ['shell', 'screenrecord', '--size', recording_size,
        '--time-limit', str(duration), remote], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    try:
        time.sleep(.7)
        shell('input', 'motionevent', 'DOWN', str(args.x), str(args.y))
        manifest['down_seconds'] = time.monotonic() - started
        try:
            time.sleep(args.hold)
            screenshot('held')
        finally:
            shell('input', 'motionevent', 'UP', str(args.x), str(args.y))
            manifest['up_seconds'] = time.monotonic() - started
        screenshot('released')
        stdout, stderr = recorder.communicate(timeout=duration + 5)
        if recorder.returncode:
            raise RuntimeError((stdout + stderr).decode('utf-8', errors='replace'))
        command('pull', remote, str(out / 'hold.mp4'))
    finally:
        if recorder.poll() is None:
            recorder.communicate(timeout=duration + 5)
        shell('rm', '-f', remote)
        (out / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    print(out)


if __name__ == '__main__':
    main()
