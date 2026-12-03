#!/usr/bin/env python3
"""Capture and assess disposable-emulator health, independently of JUnit results.

No log clearing, dialog dismissal, process killing or device setting changes.
The stream supplied after a run is collected continuously by run_device_tests.sh.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import zlib

LOG_LINE = re.compile(
    r'^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s+'
    r'(?P<priority>[VDIWEFAS])\s+(?P<tag>[^:]+?)\s*:\s?(?P<message>.*)$')
BOOT_ID = re.compile(r'^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$')
COMMANDS = {
    'logcat.txt': ['logcat', '-b', 'all', '-d', '-v', 'threadtime'],
    'windows.txt': ['shell', 'dumpsys', 'window'],
    'processes.txt': ['shell', 'dumpsys', 'activity', 'processes'],
    'boot-completed.txt': ['shell', 'getprop', 'sys.boot_completed'],
    'boot-id.txt': ['shell', 'cat', '/proc/sys/kernel/random/boot_id'],
    'screen.png': ['exec-out', 'screencap', '-p'],
}


def log_events(text: str) -> tuple[int, list[dict]]:
    """Only platform event signatures, not mentions in test/debug prose."""
    records, events = 0, []
    for number, line in enumerate(text.splitlines(), 1):
        match = LOG_LINE.fullmatch(line)
        if not match:
            continue
        records += 1
        priority, tag, message = (match[k].strip() for k in ('priority', 'tag', 'message'))
        kind = None
        if tag in {'ActivityManager', 'WindowManager'} and priority in {'I', 'W', 'E', 'F'} \
                and message.startswith('ANR in '):
            kind = 'anr'
        elif tag in {'am_anr', 'am_crash'} and priority == 'I' and re.match(r'^\[\d+,', message):
            kind = 'anr' if tag == 'am_anr' else 'crash'
        elif tag == 'AndroidRuntime' and priority in {'E', 'F'} and re.match(
                r'^(?:FATAL EXCEPTION:|\*\*\* FATAL EXCEPTION IN SYSTEM PROCESS:)', message):
            kind = 'java_crash'
        elif tag == 'libc' and priority == 'F' and re.match(r'^Fatal signal [1-9]\d*\b', message):
            kind = 'native_crash'
        elif tag == 'DEBUG' and priority == 'F' and re.match(r'^signal [1-9]\d* \(', message):
            kind = 'native_crash'
        if kind:
            events.append({'kind': kind, 'line_number': number, 'tag': tag, 'text': line})
    return records, events


def png_complete(data: bytes) -> bool:
    """Check captured PNG framing and CRCs; no visual-health judgment is inferred."""
    if not data.startswith(b'\x89PNG\r\n\x1a\n'):
        return False
    offset, header, pixels = 8, False, False
    while offset + 12 <= len(data):
        length = struct.unpack('>I', data[offset:offset + 4])[0]
        end = offset + length + 12
        if end > len(data):
            return False
        kind = data[offset + 4:offset + 8]
        payload = data[offset + 8:end - 4]
        if zlib.crc32(kind + payload) & 0xffffffff != struct.unpack('>I', data[end - 4:end])[0]:
            return False
        if not header:
            if kind != b'IHDR' or length != 13 or min(struct.unpack('>II', payload[:8])) <= 0:
                return False
            header = True
        pixels |= kind == b'IDAT'
        if kind == b'IEND':
            return length == 0 and pixels and end == len(data)
        offset = end
    return False


def assess(snapshot: dict[str, str], *, phase: str, stream: str | None = None,
           baseline: dict | None = None, monitor: dict | None = None) -> dict:
    errors, events = [], []
    for field in ('logcat.txt', 'windows.txt', 'processes.txt'):
        observed = snapshot.get(field, '').strip()
        if not observed or observed.startswith('Permission Denial'):
            errors.append(f'Required {field} observation is missing or denied')
    count, found = log_events(snapshot.get('logcat.txt', ''))
    events.extend(dict(event, source='snapshot-logcat') for event in found)
    if not count:
        errors.append('Snapshot has no parseable threadtime log records')
    boot_id = snapshot.get('boot-id.txt', '').strip()
    if not BOOT_ID.fullmatch(boot_id):
        errors.append('Device boot identity is missing or invalid')
    if snapshot.get('boot-completed.txt', '').strip() != '1':
        errors.append('Android has not reported completed boot')
    windows = snapshot.get('windows.txt', '')
    processes = snapshot.get('processes.txt', '')
    focus = re.findall(r'^\s*mCurrentFocus=(.+)$', windows, re.MULTILINE)
    # dumpsys can print a service-unavailable message and still exit zero.
    # Require recognizable platform output, not merely nonempty bytes.
    if 'WINDOW MANAGER WINDOWS (dumpsys window windows)' not in windows or not focus:
        errors.append('Window-manager observation lacks its windows section or current-focus record')
    if 'ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)' not in processes or \
            not re.search(r'\bProcessRecord\{[^}\n]+\}', processes):
        errors.append('Activity-manager observation lacks its processes section or process records')
    if phase == 'before-install' and (not focus or all(value.strip() == 'null' for value in focus)):
        errors.append('No focused window is established before installation')
    if re.search(r'Window\{[^}\n]*Application (?:Not Responding|Error):', windows):
        errors.append('System error dialog is present in the window snapshot')
    if re.search(r'\b(?:m)?(?:crashing|notResponding)=true\b',
                 processes, re.IGNORECASE):
        errors.append('A process is reported crashing or not responding')
    if phase == 'after-run':
        if not isinstance(baseline, dict) or baseline.get('passed') is not True or baseline.get('boot_id') != boot_id:
            errors.append('Healthy pre-install boot identity was not preserved')
        if not isinstance(monitor, dict) or monitor.get('started') is not True or \
                monitor.get('alive_before_stop') is not True or \
                monitor.get('stop_requested') is not True or monitor.get('forced_stop') is not False or \
                type(monitor.get('exit_code')) is not int or monitor.get('exit_code') not in (0, 143, -15):
            errors.append('Continuous log capture did not remain alive until intentional shutdown')
        stream_count, found = log_events(stream or '')
        if not stream_count:
            errors.append('Continuous run log is missing or has no parseable records')
        events.extend(dict(event, source='continuous-run-logcat') for event in found)
    if events:
        errors.append('Platform ANR or crash event detected; inspect preserved event records')
    return {'passed': not errors, 'phase': phase, 'boot_id': boot_id,
            'focused_windows': focus, 'errors': errors, 'events': events,
            'snapshot_log_records': count}


def capture(command: list[str], destination: Path) -> dict:
    error_file = destination.with_name(destination.name + '.stderr.txt')
    result = {'command': ['adb', *command], 'stdout': destination.name,
              'stderr': error_file.name, 'timeout_seconds': 10}
    with destination.open('wb') as output, error_file.open('wb') as error:
        try:
            process = subprocess.run(['adb', *command], stdout=output, stderr=error, timeout=10)
            result['exit_code'] = process.returncode
        except (subprocess.TimeoutExpired, OSError) as failure:
            result.update(exit_code=None, error=str(failure))
    result.update(bytes=destination.stat().st_size,
                  sha256=hashlib.sha256(destination.read_bytes()).hexdigest())
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--phase', required=True, choices=('before-install', 'after-run'))
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--baseline', type=Path)
    parser.add_argument('--stream', type=Path)
    parser.add_argument('--monitor', type=Path)
    args = parser.parse_args()
    # Do not overwrite a previous health record or erase logs to make a rerun pass.
    args.output.mkdir(parents=True, exist_ok=False)
    commands = {name: capture(command, args.output / name) for name, command in COMMANDS.items()}
    snapshot = {name: (args.output / name).read_text(errors='replace')
                for name in COMMANDS if name != 'screen.png'}
    extra_errors = []
    extras = {}
    for name in ('baseline', 'monitor'):
        path = getattr(args, name)
        try:
            extras[name] = json.loads(path.read_text()) if path else None
            if path and not isinstance(extras[name], dict):
                raise ValueError('expected a JSON object')
        except (OSError, ValueError) as failure:
            extras[name] = None
            extra_errors.append(f'Cannot read {name}: {failure}')
    try:
        stream = args.stream.read_text(errors='replace') if args.stream else None
    except OSError as failure:
        stream = None
        extra_errors.append(f'Cannot read continuous stream: {failure}')
    report = assess(snapshot, phase=args.phase, stream=stream, **extras)
    report['errors'].extend(extra_errors)
    report['commands'] = commands
    for name, result in commands.items():
        if result['exit_code'] != 0:
            report['errors'].append(f'Required {name} command failed: {result}')
    report['screenshot_complete_png'] = png_complete((args.output / 'screen.png').read_bytes())
    if not report['screenshot_complete_png']:
        report['errors'].append('Required system screenshot is missing, corrupt or truncated')
    report['passed'] = not report['errors']
    report['status'] = 'healthy' if report['passed'] else (
        'environment_rejected_before_install' if args.phase == 'before-install' else 'system_health_failed')
    if not report['passed']:
        report['additional_diagnostics'] = {
            'last-anr.txt': capture(['shell', 'dumpsys', 'activity', 'lastanr'], args.output / 'last-anr.txt'),
            'dropbox-system-app-anr.txt': capture(
                ['shell', 'dumpsys', 'dropbox', '--print', 'system_app_anr'],
                args.output / 'dropbox-system-app-anr.txt'),
        }
    report['scope'] = ('System/emulator observation only. JUnit counts remain in instrumentation-result.json. '
                       'No logs cleared, dialogs dismissed or launcher disabled; screenshot CRCs do not confer visual approval.')
    (args.output / 'health.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps({'phase': args.phase, 'passed': report['passed'], 'status': report['status'],
                      'report': str(args.output / 'health.json'), 'errors': report['errors']}))
    return 0 if report['passed'] else 1


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (OSError, ValueError) as failure:
        print(f'Device health observation could not be completed: {failure}', file=sys.stderr)
        sys.exit(2)
