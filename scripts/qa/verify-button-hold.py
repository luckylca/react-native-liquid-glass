#!/usr/bin/env python3
"""Check that a button remains pressed and follows held movement on both axes.

Use a static, light background and a dark button label. Requires NumPy/Pillow.
This checks visual interaction, not physical-finger feel or display FPS.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET

import numpy as np
from PIL import Image


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('device', 'package', 'uri', 'label'):
        parser.add_argument('--' + flag, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--distance', type=int, default=60, help='Physical pixels per axis')
    parser.add_argument('--hold-ms', type=int, default=650)
    parser.add_argument('--scroll-before', type=int, default=0, help='Scroll upward this many physical pixels before locating the button')
    parser.add_argument('--click-dismisses', help='After visual checks, tap and verify this dialog title disappears')
    parser.add_argument('--source-manifest', type=Path, help='Known build provenance; installed APK SHA must match')
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    adb = ['adb', '-s', args.device]

    def call(*parts):
        return subprocess.check_output(adb + list(map(str, parts)), timeout=45)

    def shell(*parts):
        return call('shell', *parts).decode().strip()

    def ui(name):
        shell('uiautomator', 'dump', '/sdcard/glass-button-hold.xml')
        raw = call('exec-out', 'cat', '/sdcard/glass-button-hold.xml')
        (out / (name + '.xml')).write_bytes(raw)
        tree = ET.fromstring(raw)
        if not any(node.get('package') == args.package for node in tree.iter('node')):
            raise RuntimeError('Target app left the foreground')
        return tree

    def snapshot(name):
        target = out / (name + '.png')
        target.write_bytes(call('exec-out', 'screencap', '-p'))
        return np.asarray(Image.open(target).convert('RGB'))

    shell('am', 'force-stop', args.package)
    shell('am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', shlex.quote(args.uri), args.package)
    time.sleep(3)
    intent = shell('dumpsys', 'activity', 'activities')
    (out / 'intent.txt').write_text(intent, encoding='utf-8')
    if args.uri not in intent:
        raise RuntimeError('Actual Intent does not contain the requested URI/query')
    if args.scroll_before:
        image = snapshot('before-scroll')
        swipe_x, swipe_y = image.shape[1]-100, round(image.shape[0]*.8)
        shell('input', 'swipe', swipe_x, swipe_y, swipe_x, max(400, swipe_y-args.scroll_before), 450)
        time.sleep(1)
    tree = ui('rest')
    matches = [node for node in tree.iter('node') if node.get('content-desc') == args.label
               and node.get('class') == 'android.widget.Button']
    if len(matches) != 1:
        raise RuntimeError('Expected one visible accessible button: ' + args.label)
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', matches[0].get('bounds')))
    x, y = (x1+x2)//2, (y1+y2)//2
    base = shell('pm', 'path', args.package).splitlines()[0].removeprefix('package:')
    library = Path(__file__).resolve().parents[2]
    manifest = {'options': {key: str(value) if isinstance(value, Path) else value for key, value in vars(args).items()},
        'head': subprocess.check_output(['git', '-C', str(library), 'rev-parse', 'HEAD']).decode().strip(),
        'dirty': subprocess.check_output(['git', '-C', str(library), 'status', '--short']).decode(),
        'script_sha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'apk_sha256': shell('sha256sum', shlex.quote(base)).split()[0],
        'bounds': [x1, y1, x2, y2], 'samples': {}, 'checks': {},
        'note': 'ADB synthetic input, visual interaction checks only; no FPS measurement.'}
    pid = shell('pidof', args.package)
    if args.source_manifest:
        provenance = json.loads(args.source_manifest.read_text(encoding='utf-8'))
        if provenance['apk_sha256'] != manifest['apk_sha256']:
            raise RuntimeError('Installed APK differs from source manifest')
        manifest['source_provenance'] = provenance

    def measure(name):
        image = snapshot(name)
        rx1, ry1 = max(0, x1-30), max(0, y1-30)
        roi = image[ry1:min(image.shape[0], y2+30), rx1:min(image.shape[1], x2+30)]
        yy, xx = np.nonzero(roi.max(axis=2) < 95)
        if len(xx) < 50:
            raise RuntimeError('No usable dark label in button ROI')
        sample = {'area': int(len(xx)), 'cx': float(xx.mean()+rx1), 'cy': float(yy.mean()+ry1)}
        manifest['samples'][name] = sample
        return sample

    def point(phase, px, py):
        shell('input', 'motionevent', phase, px, py)

    try:
        rest = measure('rest')
        screen_w, screen_h = Image.open(out / 'rest.png').size
        outside_x, outside_y = x, y2+180
        if outside_y >= screen_h:
            outside_x, outside_y = (x2+180 if x2+180 < screen_w else x1-180), y
            if outside_x < 0:
                raise RuntimeError('No on-screen location outside the button release tolerance')
        manifest['outside_coordinates'] = [outside_x, outside_y]
        point('DOWN', x, y)
        try:
            time.sleep(args.hold_ms/1000)
            measure('held')
            for name, dx, dy in (('small', 2, 0), ('right', args.distance, 0), ('left', -args.distance, 0),
                                 ('up', 0, -args.distance), ('down', 0, args.distance), ('returned', 0, 0)):
                point('MOVE', x+dx, y+dy)
                time.sleep(.5)
                measure(name)
            # Keep feedback even outside the original control. Release there
            # to exercise cancellation without invoking the consumer's action.
            point('MOVE', outside_x, outside_y)
            time.sleep(.5)
            measure('outside-held')
        finally:
            point('UP', outside_x, outside_y)
        time.sleep(1.2)
        released = measure('released')
        tree = ui('cancelled')
        samples = manifest['samples']
        manifest['checks'] = {
            'pressed_through_movement': min(samples[name]['area'] for name in ('held', 'small', 'right', 'left', 'up', 'down', 'returned', 'outside-held')) > rest['area'] * 1.05,
            'horizontal_follow': samples['right']['cx'] - samples['left']['cx'] > 2,
            'vertical_follow': samples['down']['cy'] - samples['up']['cy'] > 2,
            'returned_after_release': abs(released['area']/rest['area']-1) < .05 and abs(released['cx']-rest['cx']) < 2 and abs(released['cy']-rest['cy']) < 2,
            'same_process': bool(pid) and pid == shell('pidof', args.package),
            'outside_release_did_not_dismiss': any(n.get('content-desc') == args.label for n in tree.iter('node')),
        }
        if args.click_dismisses:
            shell('input', 'tap', x, y)
            time.sleep(1)
            after = ui('clicked')
            manifest['checks']['inside_release_dismissed'] = not any(n.get('text') == args.click_dismisses for n in after.iter('node'))
        manifest['passed'] = all(manifest['checks'].values())
    finally:
        (out / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    print(json.dumps({'checks': manifest['checks'], 'samples': manifest['samples']}, indent=2))
    if not manifest.get('passed'):
        raise SystemExit(1)


if __name__ == '__main__':
    main()
