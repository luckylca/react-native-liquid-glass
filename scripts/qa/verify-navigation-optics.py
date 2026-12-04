#!/usr/bin/env python3
"""Check independent chrome transforms and both ends of a consumer's tab lens.

Requires Pillow/NumPy. Use a static background and a title ROI containing only
the title. This is pixel/interaction QA, not a display-FPS measurement.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shlex
import subprocess
import time

import numpy as np
from PIL import Image


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('device', 'package', 'topbar-uri', 'tabs-uri'):
        parser.add_argument('--' + flag, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--back', type=int, nargs=2, required=True, metavar=('X', 'Y'))
    parser.add_argument('--title-rect', type=int, nargs=4, required=True, metavar=('X', 'Y', 'W', 'H'))
    parser.add_argument('--tab-rect', type=int, nargs=4, required=True, metavar=('X', 'Y', 'W', 'H'))
    parser.add_argument('--repeats', type=int, default=3)
    parser.add_argument('--foreground', choices=('dark', 'light'), default='dark')
    parser.add_argument('--source-manifest', type=Path,
                        help='Retained APK provenance; its SHA-256 must match the installed package')
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    adb = ['adb', '-s', args.device]

    def call(*values):
        return subprocess.check_output(adb + list(values), timeout=45)

    def shell(*values):
        return call('shell', *map(str, values)).decode().strip()

    def snapshot(name):
        target = out / (name + '.png')
        target.write_bytes(call('exec-out', 'screencap', '-p'))
        return np.asarray(Image.open(target).convert('RGB')).astype(int)

    def crop(image, rect):
        x, y, w, h = rect
        if x < 0 or y < 0 or w <= 0 or h <= 0 or x+w > image.shape[1] or y+h > image.shape[0]:
            raise ValueError('ROI is outside the viewport')
        return image[y:y+h, x:x+w]

    def title_mask(image):
        roi = crop(image, args.title_rect)
        return roi.max(axis=2) < 100 if args.foreground == 'dark' else roi.min(axis=2) > 220

    def blue_count(image, index):
        roi = crop(image, args.tab_rect)
        half = roi.shape[1] // 2
        roi = roi[:, :half] if index == 0 else roi[:, half:]
        blue = (roi[:, :, 2] > roi[:, :, 0]+55) & (roi[:, :, 2] > roi[:, :, 1]+5) & (roi[:, :, 0] < 100)
        return int(blue.sum())

    def open_uri(uri):
        shell('am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', shlex.quote(uri), args.package)
        time.sleep(1)

    installed = shell('pm', 'path', args.package).splitlines()[0].removeprefix('package:')
    library = Path(__file__).resolve().parents[2]
    manifest = {'device': args.device, 'package': args.package,
        'apk_sha256': shell('sha256sum', shlex.quote(installed)).split()[0],
        'head': subprocess.check_output(['git', '-C', str(library), 'rev-parse', 'HEAD']).decode().strip(),
        'dirty': subprocess.check_output(['git', '-C', str(library), 'status', '--short']).decode(),
        'script_sha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'note': 'ADB synthetic input; screenshots do not measure physical-finger feel or FPS.',
        'options': {key: str(value) if isinstance(value, Path) else value for key, value in vars(args).items()},
        'checks': []}
    if args.source_manifest:
        original = json.loads(args.source_manifest.read_text(encoding='utf-8'))
        if original['apk_sha256'] != manifest['apk_sha256']:
            raise RuntimeError('Source provenance does not match installed APK')
        manifest['source_provenance'] = original
    else:
        manifest['package_sources'] = {str(path.relative_to(library)): hashlib.sha256(path.read_bytes()).hexdigest()
            for folder in ('src', 'android/src/main', 'android-core/src/main')
            for path in (library / folder).rglob('*') if path.is_file() and path.suffix in ('.ts', '.tsx', '.kt')}
    pid = ''
    try:
        open_uri(args.topbar_uri)
        pid = shell('pidof', args.package)
        reference = title_mask(snapshot('title-rest'))
        if reference.sum() < 50:
            raise RuntimeError('Title ROI contains no usable foreground')
        x, y = args.back
        shell('input', 'motionevent', 'DOWN', x, y)
        try:
            time.sleep(.7)
            held = title_mask(snapshot('back-held'))
            for dx, dy in ((7, 0), (22, 0), (42, 8), (67, 18)):
                shell('input', 'motionevent', 'MOVE', x+dx, y+dy)
                time.sleep(.12)
            time.sleep(.3)
            dragged = title_mask(snapshot('back-dragged'))
        finally:
            # Release far outside the action so this visual test does not navigate.
            shell('input', 'motionevent', 'UP', x+500, y+400)
        manifest['checks'].append({'kind': 'independent_title',
            'hold_changed_pixels': int(np.count_nonzero(reference != held)),
            'drag_changed_pixels': int(np.count_nonzero(reference != dragged)),
            'passed': np.array_equal(reference, held) and np.array_equal(reference, dragged)})
        open_uri(args.tabs_uri)
        tx, ty, tw, th = args.tab_rect
        for repeat in range(args.repeats):
            for index in (0, 1):
                x, y = round(tx + tw*(.25 if index == 0 else .75)), round(ty+th/2)
                stem = f'tab-{repeat+1}-{index}'
                shell('input', 'tap', x, y)
                time.sleep(.9)
                rest = snapshot(stem+'-rest')
                shell('input', 'motionevent', 'DOWN', x, y)
                try:
                    time.sleep(.7)
                    held = snapshot(stem+'-held')
                finally:
                    shell('input', 'motionevent', 'UP', x, y)
                time.sleep(.7)
                active, inactive, enlarged = blue_count(rest, index), blue_count(rest, 1-index), blue_count(held, index)
                manifest['checks'].append({'kind': 'tab', 'repeat': repeat+1, 'index': index,
                    'active_blue': active, 'inactive_blue': inactive, 'held_blue': enlarged,
                    'passed': active > inactive+200 and enlarged > active*1.1})
        manifest['valid_pid'] = bool(pid) and pid == shell('pidof', args.package)
        manifest['passed'] = manifest['valid_pid'] and all(check['passed'] for check in manifest['checks'])
    finally:
        (out / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    print(json.dumps(manifest['checks'], indent=2))
    if not manifest['passed']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
