#!/usr/bin/env python3
"""Verify an already-open row-bound switch using synthetic touch; restore its value."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--device', required=True)
    parser.add_argument('--package', required=True)
    parser.add_argument('--row-title', required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    adb = ['adb', '-s', args.device]
    events = []
    initial = None
    x = y = 0

    def command(*values):
        return subprocess.check_output(adb + list(values), timeout=30)

    def touch(action, px, py):
        events.append({'action': action, 'x': px, 'y': py, 'time_ns': time.time_ns()})
        command('shell', 'input', 'motionevent', action, str(px), str(py))

    def screenshot(name):
        (out / f'{name}.png').write_bytes(command('exec-out', 'screencap', '-p'))

    def state(name):
        remote = '/sdcard/glass-switch-drag.xml'
        command('shell', 'rm', '-f', remote)
        message = command('shell', 'uiautomator', 'dump', remote)
        if b'dumped to:' not in message:
            raise RuntimeError('UI dump failed')
        raw = command('exec-out', 'cat', remote)
        (out / f'{name}.xml').write_bytes(raw)
        root = ET.fromstring(raw)
        parents = {child: parent for parent in root.iter() for child in parent}
        title = next(n for n in root.iter() if n.get('text') == args.row_title)
        container = title
        while container in parents:
            switches = [n for n in container.iter() if n.get('class') == 'android.widget.Switch']
            if len(switches) == 1:
                node = switches[0]
                bounds = list(map(int, re.findall(r'\d+', node.attrib['bounds'])))
                screenshot(name)
                result = node.get('checked') == 'true'
                events.append({'state': name, 'checked': result, 'bounds': bounds})
                return result, bounds
            container = parents[container]
        raise RuntimeError('No unique switch in the requested row')

    def held_drag(name, points):
        touch('DOWN', x, y)
        try:
            time.sleep(.8)
            screenshot(f'{name}-held')
            for px, py in points:
                touch('MOVE', px, py)
                time.sleep(.04)
            screenshot(f'{name}-dragged')
        finally:
            px, py = points[-1]
            touch('UP', px, py)
        time.sleep(.7)
        return state(name)[0]

    installed = command('shell', 'pm', 'path', args.package).decode().strip().splitlines()[0].removeprefix('package:')
    root = Path(__file__).resolve().parents[2]
    manifest = {
        'device': args.device, 'package': args.package, 'row_title': args.row_title,
        'installed_apk_sha256': command('shell', 'sha256sum', installed).decode().split()[0],
        'head': subprocess.check_output(['git', '-C', str(root), 'rev-parse', 'HEAD'], text=True).strip(),
        'dirty': subprocess.check_output(['git', '-C', str(root), 'status', '--short'], text=True),
        'script_sha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'note': 'ADB synthetic input, screenshots are visual evidence, not refresh-rate measurements.',
        'events': events,
    }
    try:
        initial, bounds = state('initial')
        x, y = (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2
        distance = round((bounds[2] - bounds[0]) * .6)
        direction = -1 if initial else 1
        points = [(round(x + direction * distance * i / 8), y) for i in range(1, 9)]
        changed = held_drag('opposite-end', points)
        assert changed != initial, 'Long hold + horizontal drag must change value exactly once'
        # Pushing farther toward the current end must not toggle the row again.
        same = held_drag('same-end', points)
        assert same == changed, 'Dragging toward the selected end must not toggle'
        reverse = held_drag('reverse-to-origin',
            [(round(x - direction * distance * i / 8), y) for i in range(1, 9)] +
            [(round(x - direction * distance * i / 8), y) for i in range(7, -1, -1)])
        assert reverse == changed, 'Reversing a drag back to its start must preserve the value'
        vertical = held_drag('vertical-cancel', [(x, y + i * 24) for i in range(1, 9)])
        assert vertical == changed, 'Vertical scrolling must cancel without changing the value'
        command('shell', 'input', 'tap', str(x), str(y))
        time.sleep(.7)
        tapped, _ = state('tap')
        assert tapped == initial, 'A direct switch tap must toggle exactly once'
        command('shell', 'input', 'tap', str(bounds[0] // 2), str(y))
        time.sleep(.7)
        label_tap, _ = state('row-tap')
        assert label_tap != initial, 'A row-label tap must retain its action'
        manifest['passed'] = True
    finally:
        touch('UP', x, y)
        if initial is not None:
            current, bounds = state('before-restore')
            if current != initial:
                command('shell', 'input', 'tap', str((bounds[0] + bounds[2]) // 2),
                        str((bounds[1] + bounds[3]) // 2))
                time.sleep(.7)
            restored, _ = state('restored')
            manifest['restored'] = restored == initial
        (out / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding='utf-8')
    assert manifest.get('restored'), 'Original setting was not restored'
    print(json.dumps({'passed': manifest['passed'], 'restored': manifest['restored']}, ensure_ascii=False))


if __name__ == '__main__':
    main()
