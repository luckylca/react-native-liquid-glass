#!/usr/bin/env python3
"""Measure real Activity presentation during magnifier drags; no recording overhead."""
import argparse
import csv
import hashlib
import io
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
    parser.add_argument('--route-label', default='Magnifier')
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--trace-processor', required=True)
    parser.add_argument('--repeats', type=int, default=3)
    parser.add_argument('--source-manifest', type=Path, help='Original manifest for an already built baseline APK')
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    adb = ['adb', '-s', args.device]

    def call(command, **kwargs):
        return subprocess.check_output(command, timeout=90, **kwargs)

    def shell(*command):
        return call(adb + ['shell', *map(str, command)]).decode('utf-8').strip()

    def ui():
        remote = f'/sdcard/magnifier-{time.time_ns()}.xml'
        message = shell('uiautomator', 'dump', '--compressed', remote)
        if 'dumped to:' not in message:
            raise RuntimeError(message)
        return ET.fromstring(shell('cat', remote))

    def node(tree, label):
        matches = [n for n in tree.iter('node') if label in (n.get('text'), n.get('content-desc'))]
        matches.sort(key=lambda n: n.get('clickable') != 'true')
        if not matches:
            raise RuntimeError(f'Missing {label}')
        return list(map(int, re.findall(r'\d+', matches[0].get('bounds', ''))))

    installed = shell('pm', 'path', args.package).splitlines()[0].split(':', 1)[1]
    library = Path(__file__).resolve().parents[2]
    installed_package = library / 'example/node_modules/@luckylca/react-native-liquid-glass'
    source_hashes = {str(p.relative_to(installed_package)): hashlib.file_digest(p.open('rb'), 'sha256').hexdigest()
                     for p in (installed_package / 'src').rglob('*') if p.is_file()}
    manifest = {
        'device': args.device, 'model': shell('getprop', 'ro.product.model'),
        'installed_apk_sha256': shell('sha256sum', installed).split()[0],
        'git_head': call(['git', '-C', str(library), 'rev-parse', 'HEAD']).decode().strip(),
        'git_status': call(['git', '-C', str(library), 'status', '--short']).decode(),
        'package_source_sha256': source_hashes,
        'input': 'ADB synthetic 600ms swipes; seven alternating diagonals per run',
        'note': 'Presentation cadence is not physical touch latency or proof of a distinct position each frame',
    }
    if args.source_manifest:
        original = json.loads(args.source_manifest.read_text(encoding='utf-8'))
        if original['installed_apk_sha256'] != manifest['installed_apk_sha256']:
            raise RuntimeError('Source manifest does not match the installed APK')
        manifest['package_source_sha256'] = original['package_source_sha256']
    (out / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    rows = []
    for repeat in range(args.repeats):
        case = out / f'run-{repeat + 1}'
        case.mkdir()
        shell('am', 'force-stop', args.package)
        shell('am', 'start', '-W', '-n', args.package + '/.MainActivity')
        time.sleep(2)
        bounds = node(ui(), args.route_label)
        shell('input', 'tap', bounds[0] + min(70, (bounds[2] - bounds[0]) // 2), (bounds[1] + bounds[3]) // 2)
        time.sleep(1)
        lens = node(ui(), 'Drag the liquid glass magnifier')
        x, y = (lens[0] + lens[2]) // 2, (lens[1] + lens[3]) // 2
        (case / 'before.png').write_bytes(call(adb + ['exec-out', 'screencap', '-p']))
        (case / 'thermal-before.txt').write_text(shell('dumpsys', 'thermalservice'), encoding='utf-8')
        remote = f'/data/misc/perfetto-traces/magnifier-{time.time_ns()}.pftrace'
        config = f'''buffers {{ size_kb: 65536 fill_policy: DISCARD }}
duration_ms: 12000
data_sources {{ config {{ name: "linux.ftrace" ftrace_config {{
 atrace_categories: "gfx" atrace_categories: "view" atrace_categories: "input"
 atrace_categories: "app" atrace_apps: "{args.package}" buffer_size_kb: 8192
}} }} }}
data_sources {{ config {{ name: "android.surfaceflinger.frametimeline" }} }}
'''
        call(adb + ['shell', 'perfetto', '--txt', '--background-wait', '-c', '-', '-o', remote], input=config.encode())
        started = time.monotonic()
        start = float(shell('cat', '/proc/uptime').split()[0]) * 1e9
        for index in range(7):
            a, b = ((x, y), (x + 180, y + 135)) if index % 2 == 0 else ((x + 180, y + 135), (x, y))
            shell('input', 'touchscreen', 'swipe', *a, *b, 600)
        end = float(shell('cat', '/proc/uptime').split()[0]) * 1e9
        (case / 'after.png').write_bytes(call(adb + ['exec-out', 'screencap', '-p']))
        end_bounds = node(ui(), 'Drag the liquid glass magnifier')
        moved = abs(end_bounds[0] - lens[0]) > 80 and abs(end_bounds[1] - lens[1]) > 60
        time.sleep(max(0, 12.5 - (time.monotonic() - started)))
        call(adb + ['pull', remote, str(case / 'frame-timeline.pftrace')])
        sql = f'''SELECT a.ts, a.jank_type, a.present_type, d.ts+d.dur AS present_ns
FROM actual_frame_timeline_slice a
LEFT JOIN actual_frame_timeline_slice d ON d.display_frame_token=a.display_frame_token AND d.layer_name IS NULL
WHERE a.layer_name LIKE '%{args.package}.MainActivity%' AND a.ts BETWEEN {int(start)} AND {int(end)}
ORDER BY a.ts;'''
        (case / 'frames.sql').write_text(sql, encoding='utf-8')
        data = call([args.trace_processor, 'query', '--format', 'csv', '-f', str(case / 'frames.sql'), str(case / 'frame-timeline.pftrace')]).decode()
        (case / 'frames.csv').write_text(data, encoding='utf-8')
        frames = list(csv.DictReader(io.StringIO(data)))
        stamps = sorted({int(r['present_ns']) for r in frames if r['present_ns'] not in ('', '[NULL]') and r['present_type'] != 'Dropped Frame'})
        gaps = sorted((b - a) / 1e6 for a, b in zip(stamps, stamps[1:]))
        row = {
            'run': repeat + 1, 'moved': moved, 'start_ns': start, 'end_ns': end,
            'valid': moved and len(stamps) > 100,
            'activity_present_fps': (len(stamps) - 1) * 1e9 / (stamps[-1] - stamps[0]) if len(stamps) > 1 else None,
            'present_interval_p95_ms': gaps[round((len(gaps) - 1) * .95)] if gaps else None,
            'app_deadline_misses': sum('App Deadline Missed' in r['jank_type'] for r in frames),
            'unresolved_present': sum(r['present_ns'] in ('', '[NULL]') and r['present_type'] != 'Dropped Frame' for r in frames),
        }
        rows.append(row)
        (out / 'summary.json').write_text(json.dumps(rows, indent=2), encoding='utf-8')
        print(json.dumps(row), flush=True)


if __name__ == '__main__':
    main()
