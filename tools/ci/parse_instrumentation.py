#!/usr/bin/env python3
"""Fail closed on AndroidJUnitRunner's raw status protocol; retain real outcomes."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

from device_artifacts import load_plan


def parse(raw: str, plan: dict, adb_exit_code: int = 0) -> dict:
    expected = {(row['class'], row['method']) for row in plan['expected_tests']}
    errors: list[str] = []
    starts: dict[tuple[str, str], int] = {}
    completed: dict[tuple[str, str], dict] = {}
    indexes: dict[int, tuple[str, str]] = {}
    bundle: dict[str, str] = {}
    result: dict[str, str] = {}
    result_codes: list[int] = []
    continuation: tuple[dict, str] | None = None
    results_started = False
    finished = False

    def event(code: int) -> None:
        identity = (bundle.get('class', ''), bundle.get('test', ''))
        label = '#'.join(identity)
        if bundle.get('id') != 'AndroidJUnitRunner':
            errors.append(f'Unexpected status reporter for {label}')
        if identity not in expected:
            errors.append(f'Unexpected test identity: {label}')
        try:
            total, current = int(bundle['numtests']), int(bundle['current'])
            if total != len(expected):
                errors.append(f'Runner announced {total} tests; expected {len(expected)}')
            if current < 1 or current > len(expected):
                errors.append(f'Invalid current test number for {label}: {current}')
            if current in indexes and indexes[current] != identity:
                errors.append(f'Test number {current} was reused for another identity')
            indexes[current] = identity
        except (ValueError, KeyError):
            errors.append(f'Missing or invalid runner test counts for {label}')
            current = -1
        if code == 1:
            if identity in starts or identity in completed:
                errors.append(f'Duplicate test start: {label}')
            starts[identity] = current
        elif code in (0, -1, -2, -3, -4):
            if identity not in starts:
                errors.append(f'Test finished without a start: {label}')
            elif starts[identity] != current:
                errors.append(f'Test number changed between start and finish: {label}')
            if identity in completed:
                errors.append(f'Duplicate test completion: {label}')
            completed[identity] = {'class': identity[0], 'method': identity[1], 'status_code': code,
                                   'stack': bundle.get('stack', ''), 'stream': bundle.get('stream', '')}
        else:
            errors.append(f'Unsupported instrumentation status code: {code}')

    for line in raw.splitlines():
        if finished:
            if line.strip():
                errors.append('Nonblank output followed the final instrumentation code: ' + line)
            continue
        if line.startswith('INSTRUMENTATION_STATUS: '):
            if results_started:
                errors.append('Test status followed the final result bundle')
            key, separator, value = line.removeprefix('INSTRUMENTATION_STATUS: ').partition('=')
            if not separator or key in bundle:
                errors.append('Malformed or duplicate status field')
            bundle[key] = value
            continuation = (bundle, key)
        elif line.startswith('INSTRUMENTATION_STATUS_CODE: '):
            if results_started:
                errors.append('Test status code followed the final result bundle')
            try:
                event(int(line.removeprefix('INSTRUMENTATION_STATUS_CODE: ').strip()))
            except ValueError:
                errors.append('Non-numeric instrumentation status code')
            bundle = {}
            continuation = None
        elif line.startswith('INSTRUMENTATION_RESULT: '):
            results_started = True
            key, separator, value = line.removeprefix('INSTRUMENTATION_RESULT: ').partition('=')
            if not separator or key in result:
                errors.append('Malformed or duplicate result field')
            result[key] = value
            continuation = (result, key)
        elif line.startswith('INSTRUMENTATION_CODE: '):
            try:
                result_codes.append(int(line.removeprefix('INSTRUMENTATION_CODE: ').strip()))
            except ValueError:
                errors.append('Non-numeric final instrumentation code')
            continuation = None
            finished = True
        elif line.startswith(('INSTRUMENTATION_FAILED:', 'INSTRUMENTATION_ABORTED:')):
            errors.append(line)
            continuation = None
        elif continuation is not None:
            destination, key = continuation
            destination[key] += '\n' + line

    if adb_exit_code != 0:
        errors.append(f'adb/timeout process exited with status {adb_exit_code}')
    if bundle:
        errors.append('Unterminated instrumentation status bundle')
    if result_codes != [-1]:
        errors.append(f'Expected one normal final instrumentation code -1; observed {result_codes}')
    if any(key in result for key in ('shortMsg', 'longMsg', 'Error', 'error')):
        errors.append('Runner reported a crash or setup error: ' + json.dumps(result))
    missing = expected - set(completed)
    if missing:
        errors.append('Expected tests did not finish: ' + ', '.join('#'.join(i) for i in sorted(missing)))
    if set(starts) != expected or set(completed) != expected:
        errors.append('Executed test identities do not exactly match the committed test plan')
    rows = sorted(completed.values(), key=lambda row: (row['class'], row['method']))
    passed = sum(row['status_code'] == 0 for row in rows)
    failed = sum(row['status_code'] in (-1, -2) for row in rows)
    skipped = sum(row['status_code'] in (-3, -4) for row in rows)
    if not failed and not skipped:
        summary = re.findall(r'(?m)^OK \((\d+) tests?\)\s*$', result.get('stream', ''))
        if summary != [str(len(expected))]:
            errors.append('Missing or wrong-count successful JUnit summary')
    protocol_errors = list(errors)
    if failed:
        errors.append(f'{failed} device test(s) failed or errored')
    if skipped:
        errors.append(f'{skipped} device test(s) were skipped or failed assumptions')
    return {'schema_version': 1, 'expected_count': len(expected), 'started_count': len(starts),
            'completed_count': len(rows), 'passed_count': passed, 'failed_count': failed,
            'skipped_count': skipped, 'adb_exit_code': adb_exit_code, 'final_codes': result_codes,
            'passed': not errors, 'errors': errors, 'protocol_errors': protocol_errors, 'tests': rows,
            'raw_stream_sha256': hashlib.sha256(raw.encode()).hexdigest()}


def junit(report: dict) -> bytes:
    # Product cases come only from terminal runner events. A protocol error is an
    # explicitly named harness error, never a fabricated passing product test.
    protocol_errors = report['protocol_errors']
    suite = ET.Element('testsuite', name='AndroidJUnitRunner', tests=str(len(report['tests']) + bool(protocol_errors)),
                       failures=str(report['failed_count']), skipped=str(report['skipped_count']),
                       errors=str(int(bool(protocol_errors))))
    for row in report['tests']:
        case = ET.SubElement(suite, 'testcase', classname=row['class'], name=row['method'])
        if row['status_code'] in (-1, -2):
            ET.SubElement(case, 'failure', message='AndroidJUnitRunner reported failure').text = row['stack'] or row['stream']
        elif row['status_code'] in (-3, -4):
            ET.SubElement(case, 'skipped', message='Ignored test or failed assumption').text = row['stack'] or row['stream']
    if protocol_errors:
        case = ET.SubElement(suite, 'testcase', classname='yoru.ci', name='instrumentation_protocol')
        ET.SubElement(case, 'error', message='Device run did not satisfy the committed plan').text = '\n'.join(protocol_errors)
    ET.indent(suite)
    return ET.tostring(suite, encoding='utf-8', xml_declaration=True)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--stream', type=Path, required=True)
    parser.add_argument('--plan', type=Path, required=True)
    parser.add_argument('--json', type=Path, required=True)
    parser.add_argument('--junit', type=Path, required=True)
    parser.add_argument('--adb-exit-code', type=int, default=0)
    args = parser.parse_args()
    report = parse(args.stream.read_text(), load_plan(args.plan), args.adb_exit_code)
    # Hash the original bytes, including the original newline convention.
    report['raw_stream_sha256'] = hashlib.sha256(args.stream.read_bytes()).hexdigest()
    args.json.parent.mkdir(parents=True, exist_ok=True)
    args.junit.parent.mkdir(parents=True, exist_ok=True)
    args.json.write_text(json.dumps(report, indent=2) + '\n')
    args.junit.write_bytes(junit(report))
    print(json.dumps({key: value for key, value in report.items() if key != 'tests'}, indent=2))
    raise SystemExit(not report['passed'])


if __name__ == '__main__':
    main()
