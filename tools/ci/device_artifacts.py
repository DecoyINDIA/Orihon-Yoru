#!/usr/bin/env python3
"""Bind the device APK inputs and expected test identities to one build commit."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re

FILES = ('apk/debug/app-debug.apk', 'apk/androidTest/debug/app-debug-androidTest.apk',
         'bundle/debug/app-debug.aab')
MANIFEST = 'device-artifacts.json'


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def load_plan(path: Path) -> dict:
    plan = json.loads(path.read_text())
    require(plan.get('schema_version') == 1, 'Unsupported test-plan schema')
    require(plan.get('instrumentation') ==
            'com.orihon.yoru.debug.test/androidx.test.runner.AndroidJUnitRunner', 'Unexpected instrumentation component')
    smoke_tests = plan.get('expected_tests', [])
    recovery_tests = plan.get('recovery_tests', [])
    live_tests = plan.get('live_tests', [])
    require(isinstance(smoke_tests, list) and bool(smoke_tests), 'The test plan must not be empty')
    require(isinstance(recovery_tests, list), 'Invalid recovery-test plan')
    require(isinstance(live_tests, list), 'Invalid live-test plan')
    tests = smoke_tests + recovery_tests + live_tests
    identities = [(test['class'], test['method']) for test in tests]
    require(all(isinstance(c, str) and isinstance(m, str) and
                re.fullmatch(r'[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+', c) and
                re.fullmatch(r'[A-Za-z_$][A-Za-z0-9_$]*', m) for c, m in identities),
            'Invalid expected test identity')
    require(len(set(identities)) == len(identities), 'Duplicate expected test identity')
    return plan


def selector(plan: dict) -> str:
    """Select only the normal smoke suite; recovery methods require host phases."""
    return ','.join(f"{row['class']}#{row['method']}" for row in plan['expected_tests'])


def describe(root: Path, commit: str, plan: dict) -> dict:
    require(re.fullmatch(r'[0-9a-f]{40}', commit) is not None, 'Expected a complete commit SHA')
    files = []
    for relative in FILES:
        path = root / relative
        require(path.is_file() and not path.is_symlink(), f'Missing or linked build artifact: {relative}')
        require(path.resolve().is_relative_to(root.resolve()), f'Artifact escapes output directory: {relative}')
        require(path.stat().st_size > 0, f'Empty build artifact: {relative}')
        files.append({'path': relative, 'bytes': path.stat().st_size, 'sha256': digest(path)})
    return {'schema_version': 1, 'commit': commit, 'test_plan': plan, 'files': files}


def create(root: Path, commit: str, plan: dict) -> dict:
    manifest = describe(root, commit, plan)
    (root / MANIFEST).write_text(json.dumps(manifest, indent=2) + '\n')
    return manifest


def verify(root: Path, commit: str, plan: dict) -> dict:
    manifest_file = root / MANIFEST
    require(manifest_file.is_file() and not manifest_file.is_symlink(), 'Missing or linked artifact manifest')
    manifest = json.loads(manifest_file.read_text())
    actual = describe(root, commit, plan)
    require(manifest == actual, 'Downloaded artifact bytes, commit or expected test plan do not match the build manifest')
    return actual


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('operation', choices=('create', 'verify', 'selector'))
    parser.add_argument('--root', type=Path)
    parser.add_argument('--commit')
    parser.add_argument('--plan', type=Path, required=True)
    args = parser.parse_args()
    if args.operation != 'selector' and (args.root is None or args.commit is None):
        parser.error('--root and --commit are required for artifact creation/verification')
    try:
        plan = load_plan(args.plan)
        if args.operation == 'selector':
            print(selector(plan))
            return
        result = (create if args.operation == 'create' else verify)(args.root, args.commit, plan)
    except (ValueError, KeyError, TypeError, OSError) as exc:
        raise SystemExit(str(exc)) from exc
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
