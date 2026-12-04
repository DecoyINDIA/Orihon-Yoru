#!/usr/bin/env python3
"""Bind the isolated live selector and require complete, intact real-device evidence."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import struct

from device_artifacts import load_plan, require
from device_health import png_complete

PHASES = ('01-before-picker', '02-system-picker-preview', '03-system-picker-destination',
          '04-live-home-posted', '05-manual-lock-home-held', '06-daily-lock-home-held',
          '07-explicit-today-posted', '08-automatic-live-ready', '09-outside-replacement-before-worker',
          '10-worker-paused-without-overwrite', '11-complete')
SURFACE_PHASES = ('preview', 'manual-lock', 'daily-lock', 'explicit-home')
FILES = {'history.json', 'hierarchy.json', 'wallpaper.txt', 'service.txt', 'screen.png'}


def digest(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def live_plan(source: dict) -> dict:
    tests = source.get('live_tests')
    expected = {
        ('com.orihon.yoru.LiveSurfaceEvidenceTest', 'surfaceIdentityAndCompletedFrameGuardsRejectFalseEvidence'),
        ('com.orihon.yoru.YoruLiveWallpaperProbeTest',
         'realPickerFramesHoldExcludedHomeAndOutsideReplacementPausesDailyWork'),
    }
    require(isinstance(tests, list) and len(tests) == len(expected) and
            {(row['class'], row['method']) for row in tests} == expected,
            'The isolated live plan must contain its exact device scenario and frame-evidence guard')
    return {'schema_version': 1, 'instrumentation': source['instrumentation'], 'expected_tests': tests}


def checked_file(root: Path, relative: str) -> bytes:
    path = root / relative
    require(path.is_file() and not path.is_symlink() and path.resolve().is_relative_to(root.resolve()),
            f'Missing or linked live evidence: {relative}')
    return path.read_bytes()


def verify(root: Path) -> dict:
    result = json.loads(checked_file(root, 'result.json'))
    require(result.get('schema_version') == 1 and result.get('api') == 36 and result.get('complete') is True,
            'The live scenario did not complete on the required API36 configuration')
    scenes = [result.get(key) for key in ('scene_a_daily', 'scene_b_held_home', 'scene_c_manual_lock')]
    require(all(type(scene) is int and 1 <= scene <= 730 for scene in scenes) and len(set(scenes)) == 3,
            'The real live scenario must use three distinct installed artworks')
    observations = result.get('observations', [])
    require([row.get('phase') for row in observations] == list(PHASES),
            'A required actual picker, frame, hold or worker observation is missing')
    for row in observations:
        phase = row['phase']
        require(json.loads(checked_file(root, f'{phase}/observation.json')) == row,
                f'Live observation disagrees with its result record: {phase}')
        files = row.get('files', [])
        require(len(files) == len(FILES) and {item.get('name') for item in files} == FILES,
                f'Incomplete actual observation files: {phase}')
        for item in files:
            raw = checked_file(root, f"{phase}/{item['name']}")
            require(type(item.get('bytes')) is int and len(raw) == item['bytes'] and digest(raw) == item.get('sha256'),
                    f"Live observation integrity mismatch: {phase}/{item['name']}")
        image = checked_file(root, f'{phase}/screen.png')
        require(png_complete(image) and struct.unpack('>II', image[16:24]) == (1080, 1920),
                f'Invalid actual portrait Pixel2 capture: {phase}')
        history = checked_file(root, f'{phase}/history.json')
        envelope = json.loads(history)
        require(envelope.get('schema_version') == 3 and isinstance(envelope.get('payload'), str) and
                digest(envelope['payload'].encode()) == envelope.get('sha256') and digest(history) == row.get('history_sha256'),
                f'Invalid actual schema3 history: {phase}')
    surface = result.get('surface_observations', [])
    require(isinstance(surface, list) and bool(surface), 'No actual fresh buffer-presentation evidence')
    require({row.get('phase') for row in surface} == set(SURFACE_PHASES), 'A live refresh phase lacks OS presentation evidence')
    for phase in SURFACE_PHASES:
        rows = [row for row in surface if row['phase'] == phase]
        require([row.get('attempt') for row in rows] == list(range(1, len(rows) + 1)),
                f'OS presentation observations were dropped or reordered: {phase}')
        require(all(row.get('accepted') is False for row in rows[:-1]) and rows[-1].get('accepted') is True,
                f'No final accepted actual buffer presentation: {phase}')
        for row in rows:
            directory = f"surface-{phase}-{row['attempt']}"
            require(json.loads(checked_file(root, f'{directory}/observation.json')) == row,
                    f'OS presentation observation mismatch: {directory}')
            require(digest(checked_file(root, f'{directory}/layers.txt')) == row.get('inventory_sha256'),
                    f'OS layer inventory integrity mismatch: {directory}')
            if row.get('latency_sha256') is not None:
                raw = checked_file(root, f'{directory}/latency.txt')
                require(digest(raw) == row['latency_sha256'], f'OS frame-dump integrity mismatch: {directory}')
            if row['accepted']:
                for field in ('requested_at_monotonic_ns', 'presented_ns', 'ready_ns'):
                    require(type(row.get(field)) is int and 0 < row[field] < 2**63 - 1,
                            f'Invalid completed-frame timestamp: {directory}')
                require(row['presented_ns'] >= row['requested_at_monotonic_ns'] and
                        row['ready_ns'] >= row['requested_at_monotonic_ns'],
                        f'An old frame cannot prove a subsequent refresh: {directory}')
                require(type(row.get('layer_id')) is int and row['layer_id'] >= 0 and
                        row.get('layer_name') == f"Wallpaper BBQ wrapper#{row['layer_id']}",
                        f'Invalid actual wallpaper buffer identity: {directory}')
                raw = checked_file(root, f'{directory}/latency.txt').decode()
                records = [line.split() for line in raw.splitlines()[1:] if line.strip()]
                require(any(len(fields) == 3 and fields[1] == str(row['presented_ns']) and
                            fields[2] == str(row['ready_ns']) for fields in records),
                        f'Claimed presentation is absent from the actual OS frame dump: {directory}')
    return {'schema_version': 1, 'passed': True, 'api': 36, 'actual_scene_ids': scenes,
            'actual_observation_count': len(observations), 'actual_surface_observation_count': len(surface),
            'result_sha256': digest(checked_file(root, 'result.json')),
            'scope': 'Artifact completeness and integrity only; instrumentation and unchanged device-health gates must also pass.'}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('operation', choices=('plan', 'verify'))
    parser.add_argument('--source', type=Path)
    parser.add_argument('--root', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if (args.operation == 'plan' and args.source is None) or (args.operation == 'verify' and args.root is None):
        parser.error('plan requires --source; verify requires --root')
    try:
        result = live_plan(load_plan(args.source)) if args.operation == 'plan' else verify(args.root)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(result, indent=2) + '\n')
    except (OSError, ValueError, TypeError, KeyError) as exc:
        raise SystemExit(str(exc)) from exc


if __name__ == '__main__':
    main()
