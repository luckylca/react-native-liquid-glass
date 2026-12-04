#!/usr/bin/env python3
"""Verify real tab selections and switch state changes in the Release catalog."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--device', required=True)
    parser.add_argument('--package', default='io.github.luckylca.liquidglass.showcase')
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=False)
    adb = ['adb', '-s', args.device]
    results = []

    def shell(*command):
        return subprocess.check_output(adb + ['shell', *map(str, command)], timeout=45).decode('utf-8').strip()

    def ui():
        remote = f'/sdcard/catalog-check-{time.time_ns()}.xml'
        if 'dumped to:' not in shell('uiautomator', 'dump', '--compressed', remote):
            raise RuntimeError('UI dump failed')
        tree = ET.fromstring(shell('cat', remote))
        if not any(n.get('package') == args.package for n in tree.iter('node')):
            raise RuntimeError('Wrong foreground package')
        return tree

    def bounds(node):
        return tuple(map(int, re.findall(r'\d+', node.get('bounds', ''))))

    def matches(tree, label):
        nodes = [n for n in tree.iter('node') if label in (n.get('text'), n.get('content-desc'))]
        return sorted(nodes, key=lambda n: (n.get('clickable') != 'true', bounds(n)[1]))

    def center(node):
        x1, y1, x2, y2 = bounds(node)
        return (x1 + x2) // 2, (y1 + y2) // 2

    def tap(point):
        shell('input', 'tap', *point)
        time.sleep(.6)

    def held_drag(start, end):
        # A short `input draganddrop` can spend its entire duration waiting for
        # long press and inject no MOVE. Send an explicit continuous sequence.
        commands = [f'input touchscreen motionevent DOWN {start[0]} {start[1]}', 'sleep 0.45']
        for index in range(1, 9):
            x = round(start[0] + (end[0] - start[0]) * index / 8)
            y = round(start[1] + (end[1] - start[1]) * index / 8)
            commands.append(f'input touchscreen motionevent MOVE {x} {y}')
        commands.append(f'input touchscreen motionevent UP {end[0]} {end[1]}')
        shell('; '.join(commands))
        time.sleep(.9)

    def route(label, target):
        shell('am', 'force-stop', args.package)
        shell('am', 'start', '-W', '-n', args.package + '/.MainActivity')
        time.sleep(2)
        for _ in range(3):
            tree = ui()
            if matches(tree, target):
                return tree
            entries = matches(tree, label)
            if not entries:
                raise RuntimeError(f'Catalog route missing: {label}')
            tap(center(entries[0]))
        raise RuntimeError(f'Could not enter {label}')

    def verify(name, predicate, expected):
        tree = ui()
        (args.output / (name + '.xml')).write_bytes(ET.tostring(tree, encoding='utf-8'))
        (args.output / (name + '.png')).write_bytes(subprocess.check_output(adb + ['exec-out', 'screencap', '-p']))
        actual = predicate(tree)
        results.append({'step': name, 'expected': expected, 'actual': actual, 'passed': actual == expected})
        (args.output / 'results.json').write_text(json.dumps(results, indent=2), encoding='utf-8')
        if actual != expected:
            raise RuntimeError(f'{name}: expected {expected}, got {actual}')
        print(f'PASS {name}: {actual}', flush=True)

    def selected(tree, group):
        nodes = [n for n in tree.iter('node') if n.get('content-desc', '').startswith('Tab ') and n.get('selected') == 'true']
        nodes.sort(key=lambda n: bounds(n)[1])
        return nodes[group].get('content-desc')

    installed = shell('pm', 'path', args.package).splitlines()[0].split(':', 1)[1]
    manifest = {'device': args.device, 'package': args.package, 'installed_apk_sha256': shell('sha256sum', installed).split()[0]}
    (args.output / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    tree = route('Tab Navigation', 'Tab 4')
    for group, count in ((0, 3), (1, 4)):
        left = center(matches(tree, 'Tab 1')[group])
        right = center(matches(tree, 'Tab ' + str(count))[group if count == 3 else 0])
        tap(right)
        verify(f'tabs-{count}-tap', lambda t: selected(t, group), 'Tab ' + str(count))
        held_drag(right, left)
        verify(f'tabs-{count}-drag-left', lambda t: selected(t, group), 'Tab 1')
        held_drag(left, right)
        verify(f'tabs-{count}-drag-right', lambda t: selected(t, group), 'Tab ' + str(count))

    tree = route('Switches', 'Toggle on wallpaper')
    for label, suffix in (('Toggle on wallpaper', 'wallpaper'), ('Toggle on card', 'card')):
        node = matches(tree, label)[0]
        x1, y1, x2, y2 = bounds(node)
        inset = round((x2 - x1) * .28)
        left, right = (x1 + inset, (y1 + y2) // 2), (x2 - inset, (y1 + y2) // 2)
        if node.get('checked') != 'true':
            tap(center(node))
        held_drag(right, left)
        verify(f'switch-{suffix}-off', lambda t: matches(t, label)[0].get('checked'), 'false')
        held_drag(left, right)
        verify(f'switch-{suffix}-on', lambda t: matches(t, label)[0].get('checked'), 'true')


if __name__ == '__main__':
    main()
