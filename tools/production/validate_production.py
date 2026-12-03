#!/usr/bin/env python3
"""Fail closed on missing, changed, unreviewed or duplicated production artwork."""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
from collections import Counter
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def validate(root: Path = ROOT, release: bool = False) -> dict:
    catalogue = json.loads((root / 'catalogue/catalogue.json').read_text())
    scenes = catalogue['scenes']
    errors = []
    if [s['id'] for s in scenes] != [f'{i:03}' for i in range(1, 367)]:
        errors.append('Catalogue must preserve every ID from 001 to 366 exactly once')
    counts = Counter(s['category_id'] for s in scenes)
    if len(counts) != 61 or set(counts.values()) != {6}:
        errors.append('Catalogue must preserve 61 categories of six artworks')
    if [s['id'] for s in scenes if s['leap_day_only']] != ['366']:
        errors.append('Scene 366 alone must be leap-day exclusive')
    approved, hashes = [], {}
    for metadata_file in sorted((root / 'artwork').glob('*/metadata.json')):
        try:
            meta = json.loads(metadata_file.read_text())
            scene_id = meta['scene_id']
            assert scene_id in {s['id'] for s in scenes}, 'unknown scene identity'
            assert metadata_file.parent.name == scene_id, 'directory identity mismatch'
            assert meta['status'] == 'approved', 'candidate is not approved'
            review = json.loads((metadata_file.parent / 'review.json').read_text())
            assert review['approved_for_collection_integration'] is True, 'independent review did not approve'
            assert any(r.get('independent_of_generation') and r.get('actual_pixels_inspected')
                       for r in review.get('reviewers', [])), 'missing independent pixel review'
            for kind in ('master', 'wallpaper', 'thumbnail'):
                asset = meta[kind]
                assert Path(asset['file']).name == asset['file'], 'unsafe relative filename'
                path = metadata_file.parent / asset['file']
                assert path.is_file(), f'missing {kind}'
                digest = sha256(path)
                assert digest == asset['sha256'], f'{kind} hash mismatch'
                assert path.stat().st_size == asset['bytes'], f'{kind} byte count mismatch'
                with Image.open(path) as decoded:
                    decoded.load()
                    assert decoded.size == (asset['width'], asset['height']), f'{kind} decoded dimensions differ'
                    assert decoded.mode in ('RGB', 'RGBA'), f'{kind} unsupported colour mode'
                assert asset['width'] > 0 and asset['height'] > 0, 'invalid dimensions'
                assert abs(asset['width'] / asset['height'] - 9/20) < .005, f'{kind} is not portrait 9:20'
                assert review['assets'][asset['file']]['sha256'] == digest, f'{kind} differs from inspected image'
                if kind == 'wallpaper':
                    assert digest not in hashes, f'identical image already used by {hashes.get(digest)}'
                    hashes[digest] = scene_id
            approved.append(meta)
        except (KeyError, ValueError, AssertionError, OSError) as exc:
            errors.append(f'{metadata_file.relative_to(root)}: {exc}')
    if release and len(approved) != 366:
        errors.append(f'Release requires 366 approved artworks; found {len(approved)}')
    return {'schema_version': 1, 'catalogue_scenes': len(scenes), 'categories': len(counts),
            'approved_count': len(approved), 'release_check': release, 'errors': errors,
            'approved_scene_ids': [m['scene_id'] for m in approved]}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--release', action='store_true')
    parser.add_argument('--report', type=Path)
    args = parser.parse_args()
    report = validate(release=args.release)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report, indent=2))
    raise SystemExit(bool(report['errors']))


if __name__ == '__main__':
    main()

