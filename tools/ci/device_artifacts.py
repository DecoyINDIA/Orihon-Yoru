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
    tests = plan.get('expected_tests', [])
    require(bool(tests), 'The test plan must not be empty')
    identities = [(test['class'], test['method']) for test in tests]
    require(all(isinstance(c, str) and isinstance(m, str) and c and m for c, m in identities),
            'Invalid expected test identity')
    require(len(set(identities)) == len(identities), 'Duplicate expected test identity')
    return plan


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
    parser.add_argument('operation', choices=('create', 'verify'))
    parser.add_argument('--root', type=Path, required=True)
    parser.add_argument('--commit', required=True)
    parser.add_argument('--plan', type=Path, required=True)
    args = parser.parse_args()
    try:
        result = (create if args.operation == 'create' else verify)(args.root, args.commit, load_plan(args.plan))
    except (ValueError, KeyError, TypeError, OSError) as exc:
        raise SystemExit(str(exc)) from exc
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
