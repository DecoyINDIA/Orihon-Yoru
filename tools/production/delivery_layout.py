#!/usr/bin/env python3
"""Verify every runtime artwork path across base assets and install-time packs."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path

PACK_NAMES = ('yoru_first', 'yoru_second')
TARGET_ARTWORKS = 730


def pack_for_scene(scene_id: int) -> str:
    if not 1 <= scene_id <= TARGET_ARTWORKS:
        raise ValueError(f'Artwork identity outside 1..{TARGET_ARTWORKS}: {scene_id}')
    return PACK_NAMES[0 if scene_id <= 365 else 1]


def digest(path: Path) -> str:
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def verify_delivery(base: Path, packs: dict[str, Path] | None = None, *, release: bool = False) -> dict:
    """Reject missing/duplicated/misrouted assets and bind copies to catalogue hashes."""
    packs = packs or {}
    if packs and set(packs) != set(PACK_NAMES):
        raise ValueError('Install-time delivery requires both named artwork packs')
    roots = {'base': base, **packs}
    manifest = json.loads((base / 'catalogue.json').read_text())
    scenes = manifest['scenes']
    ids = [scene['id'] for scene in scenes]
    if len(ids) != len(set(ids)) or any(type(sid) is not int or not 1 <= sid <= TARGET_ARTWORKS for sid in ids):
        raise ValueError('Runtime catalogue artwork identities are invalid or duplicated')
    if manifest.get('delivery') != ('install-time' if packs else 'bundled'):
        raise ValueError('Runtime catalogue delivery mode does not match the supplied layout')
    installed = [scene for scene in scenes if scene.get('wallpaper')]
    if release:
        if manifest.get('content_mode') != 'release' or len(installed) != TARGET_ARTWORKS:
            raise ValueError('Release delivery requires all 730 approved artworks')
        if set(ids) != set(range(1, TARGET_ARTWORKS + 1)) or any(scene.get('artwork_status') != 'approved' for scene in scenes):
            raise ValueError('Release delivery cannot include missing or provisional artworks')

    expected = {name: set() for name in roots}
    expected['base'].update(('catalogue.json', 'privacy-policy.md'))
    routing = {}
    for scene in installed:
        sid = scene['id']
        wallpaper = f'wallpapers/{sid:03d}.webp'
        thumbnail = f'thumbnails/{sid:03d}.webp'
        owner = pack_for_scene(sid) if packs else 'base'
        if scene.get('wallpaper') != wallpaper or scene.get('thumbnail') != thumbnail:
            raise ValueError(f'{sid:03d} runtime paths are not canonical')
        if scene.get('asset_pack') != (owner if packs else None):
            raise ValueError(f'{sid:03d} asset-pack metadata is inconsistent')
        for path, location, checksum in (
            (wallpaper, owner, scene.get('sha256')),
            (thumbnail, 'base', scene.get('thumbnail_sha256')),
        ):
            if not isinstance(checksum, str) or len(checksum) != 64:
                raise ValueError(f'{sid:03d} {path} has no integrity checksum')
            if not (roots[location] / path).is_file():
                raise ValueError(f'{sid:03d} missing {path} in {location}')
            if digest(roots[location] / path) != checksum:
                raise ValueError(f'{sid:03d} integrity mismatch for {path}')
            expected[location].add(path)
        routing[f'{sid:03d}'] = owner

    sizes = {}
    seen = set()
    for name, root in roots.items():
        files = {str(path.relative_to(root)).replace('\\', '/'): path for path in root.rglob('*') if path.is_file()}
        if any(path.is_symlink() for path in files.values()):
            raise ValueError(f'{name} contains a symbolic-link asset')
        actual = set(files)
        if actual != expected[name]:
            raise ValueError(f'{name} payload differs: missing={sorted(expected[name]-actual)}, extra={sorted(actual-expected[name])}')
        if seen & actual:
            raise ValueError(f'Duplicate asset paths across delivery modules: {sorted(seen & actual)}')
        seen.update(actual)
        sizes[name] = {'files': len(files), 'bytes': sum(path.stat().st_size for path in files.values())}

    return {
        'schema_version': 1,
        'delivery': manifest['delivery'],
        'content_mode': manifest['content_mode'],
        'artworks': len(installed),
        'expected_artworks': TARGET_ARTWORKS,
        'complete_release': release,
        'catalogue_sha256': digest(base / 'catalogue.json'),
        'modules': sizes,
        'routing': routing,
        'all_paths_unique': True,
        'all_images_hash_verified': True,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--base', type=Path, required=True)
    parser.add_argument('--first', type=Path)
    parser.add_argument('--second', type=Path)
    parser.add_argument('--release', action='store_true')
    parser.add_argument('--report', type=Path)
    args = parser.parse_args()
    if bool(args.first) != bool(args.second):
        parser.error('Supply both --first and --second, or neither')
    packs = dict(zip(PACK_NAMES, (args.first, args.second))) if args.first else None
    try:
        report = verify_delivery(args.base, packs, release=args.release)
    except (ValueError, OSError, KeyError) as exc:
        raise SystemExit(str(exc)) from exc
    result = json.dumps(report, indent=2) + '\n'
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(result)
    print(result, end='')


if __name__ == '__main__':
    main()
