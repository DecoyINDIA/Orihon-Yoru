#!/usr/bin/env python3
"""Verify exact artwork bytes without confusing development studies with approval."""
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


def require(condition: bool, message: str) -> None:
    # A release gate must still run when Python is invoked with optimization enabled.
    if not condition:
        raise ValueError(message)


def validate(root: Path = ROOT, release: bool = False) -> dict:
    catalogue_bytes = (root / 'catalogue/catalogue.json').read_bytes()
    catalogue = json.loads(catalogue_bytes)
    scenes = catalogue['scenes']
    errors = []
    if [s['id'] for s in scenes] != [f'{i:03}' for i in range(1, 367)]:
        errors.append('Catalogue must preserve every ID from 001 to 366 exactly once')
    counts = Counter(s['category_id'] for s in scenes)
    if len(counts) != 61 or set(counts.values()) != {6}:
        errors.append('Catalogue must preserve 61 categories of six artworks')
    if [s['id'] for s in scenes if s['leap_day_only']] != ['366']:
        errors.append('Scene 366 alone must be leap-day exclusive')
    approved, provisional, hashes, verified_records = [], [], {}, {}
    scene_ids = {s['id'] for s in scenes}
    for metadata_file in sorted((root / 'artwork').glob('*/metadata.json')):
        try:
            require(not metadata_file.is_symlink(), 'metadata must not be a symlink')
            metadata_bytes = metadata_file.read_bytes()
            meta = json.loads(metadata_bytes)
            scene_id = meta['scene_id']
            require(scene_id in scene_ids, 'unknown scene identity')
            require(metadata_file.parent.name == scene_id, 'directory identity mismatch')
            require(not metadata_file.parent.is_symlink(), 'artwork directory must not be a symlink')
            status = meta['status']
            require(status in ('approved', 'provisional'), 'status must be approved or provisional')
            review_file = metadata_file.parent / 'review.json'
            require(not review_file.is_symlink(), 'review must not be a symlink')
            review_bytes = review_file.read_bytes()
            review = json.loads(review_bytes)
            require(review['scene_id'] == scene_id, 'review scene identity mismatch')
            if status == 'approved':
                require(review['approved_for_collection_integration'] is True, 'independent review did not approve')
                require(any(r.get('independent_of_generation') is True and r.get('actual_pixels_inspected') is True
                            for r in review.get('reviewers', [])), 'missing independent pixel review')
            else:
                require(review['approved_for_collection_integration'] is False,
                        'provisional artwork must explicitly withhold collection approval')
                # Reopening an earlier approval does not create a new independent
                # approval. Studies still require inspected exact bytes, and they
                # cannot enter a release or contribute to the approved count.
                require(any(r.get('actual_pixels_inspected') is True for r in review.get('reviewers', [])),
                        'missing provisional pixel inspection')
            for kind in ('master', 'wallpaper', 'thumbnail'):
                asset = meta[kind]
                require(Path(asset['file']).name == asset['file'], 'unsafe relative filename')
                path = metadata_file.parent / asset['file']
                require(not path.is_symlink(), f'{kind} must not be a symlink')
                require(path.is_file(), f'missing {kind}')
                digest = sha256(path)
                require(digest == asset['sha256'], f'{kind} hash mismatch')
                require(path.stat().st_size == asset['bytes'], f'{kind} byte count mismatch')
                with Image.open(path) as decoded:
                    decoded.load()
                    require(decoded.size == (asset['width'], asset['height']), f'{kind} decoded dimensions differ')
                    require(decoded.mode in ('RGB', 'RGBA'), f'{kind} unsupported colour mode')
                    if kind != 'master':
                        require(decoded.format == 'WEBP', f'{kind} must be WebP')
                require(asset['width'] > 0 and asset['height'] > 0, 'invalid dimensions')
                require(abs(asset['width'] / asset['height'] - 9/20) < .005, f'{kind} is not portrait 9:20')
                require(review['assets'][asset['file']]['sha256'] == digest, f'{kind} differs from inspected image')
                if kind == 'wallpaper':
                    require(digest not in hashes, f'identical image already used by {hashes.get(digest)}')
                    hashes[digest] = scene_id
            (approved if status == 'approved' else provisional).append(meta)
            verified_records[scene_id] = {
                'metadata_sha256': hashlib.sha256(metadata_bytes).hexdigest(),
                'review_sha256': hashlib.sha256(review_bytes).hexdigest()}
        except (KeyError, ValueError, TypeError, OSError) as exc:
            errors.append(f'{metadata_file.relative_to(root)}: {exc}')
    if release and provisional:
        errors.append('Release excludes provisional development studies: ' + ', '.join(m['scene_id'] for m in provisional))
    if release and len(approved) != 366:
        errors.append(f'Release requires 366 approved artworks; found {len(approved)}')
    return {'schema_version': 1, 'catalogue_scenes': len(scenes), 'categories': len(counts),
            'catalogue_sha256': hashlib.sha256(catalogue_bytes).hexdigest(),
            'approved_count': len(approved), 'provisional_count': len(provisional),
            'release_check': release, 'errors': errors,
            'approved_scene_ids': [m['scene_id'] for m in approved],
            'provisional_scene_ids': [m['scene_id'] for m in provisional],
            'verified_records': verified_records}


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

