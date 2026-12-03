#!/usr/bin/env python3
"""Package verified artwork and the canonical offline privacy policy."""
from __future__ import annotations
import argparse
import hashlib
import json
import shutil
import tempfile
from pathlib import Path
from validate_production import ROOT, require, sha256, validate


def prepare_assets(output: Path, root: Path = ROOT, *, include_provisional: bool = False,
                   release: bool = False) -> dict:
    base = root.resolve() / 'app/build/generated/yoruAssets'
    debug_output, release_output = base / 'debug', base / 'release'
    output = output.resolve()
    # Fixed variant paths prevent removing arbitrary caller-supplied directories and
    # prevent a release task from consuming yesterday's development asset directory.
    require(output in (debug_output, release_output),
            f'Output must be a generated Android variant assets directory: {debug_output} or {release_output}')
    require(not include_provisional or output == debug_output,
            '--include-provisional is allowed only for the debug study directory')
    require(not release or output == release_output, '--release requires the release assets directory')
    release = release or output == release_output
    policy_file = root / 'release/PRIVACY_POLICY.md'
    policy_bytes = policy_file.read_bytes()
    require(bool(policy_bytes.decode('utf-8').strip()), 'Privacy policy must contain readable UTF-8 text')
    policy_sha256 = hashlib.sha256(policy_bytes).hexdigest()
    report = validate(root, release=release)
    if report['errors']:
        raise ValueError('\n'.join(report['errors']))

    approved = set(report['approved_scene_ids'])
    provisional = set(report['provisional_scene_ids']) if include_provisional else set()
    included = approved | provisional
    catalogue_file = root / 'catalogue/catalogue.json'
    catalogue_bytes = catalogue_file.read_bytes()
    require(hashlib.sha256(catalogue_bytes).hexdigest() == report['catalogue_sha256'],
            'Catalogue changed after validation')
    source = json.loads(catalogue_bytes)
    base.mkdir(parents=True, exist_ok=True)
    staging = Path(tempfile.mkdtemp(prefix='.preparing-', dir=base))
    try:
        (staging / 'wallpapers').mkdir()
        (staging / 'thumbnails').mkdir()
        # Keep one authored policy. Android reads these exact bytes offline;
        # presentation formatting is applied by the native text view.
        (staging / 'privacy-policy.md').write_bytes(policy_bytes)
        entries = []
        for scene in source['scenes']:
            sid = scene['id']
            entry = {key: scene[key] for key in ('title', 'category', 'subject', 'setting', 'leap_day_only')}
            entry.update(id=int(sid), category_id=int(scene['category_id']), wallpaper=None,
                         thumbnail=None, focal_x=.5, focal_y=.65, sha256=None, artwork_status='unavailable')
            if sid in included:
                folder = root / 'artwork' / sid
                snapshot = report['verified_records'][sid]
                metadata_bytes = (folder / 'metadata.json').read_bytes()
                require(hashlib.sha256(metadata_bytes).hexdigest() == snapshot['metadata_sha256'],
                        f'{sid} metadata changed after validation')
                require(sha256(folder / 'review.json') == snapshot['review_sha256'],
                        f'{sid} review changed after validation')
                meta = json.loads(metadata_bytes)
                expected_status = 'provisional' if sid in provisional else 'approved'
                require(meta['status'] == expected_status, f'{sid} approval status changed while packaging')
                for kind, dest in [('wallpaper', 'wallpapers'), ('thumbnail', 'thumbnails')]:
                    relative = f'{dest}/{sid}.webp'
                    copied = staging / relative
                    shutil.copyfile(folder / meta[kind]['file'], copied)
                    require(sha256(copied) == meta[kind]['sha256'], f'{sid} {kind} changed while packaging')
                    entry[kind] = relative
                entry.update(focal_x=meta.get('focal_point', [.5, .65])[0],
                             focal_y=meta.get('focal_point', [.5, .65])[1],
                             sha256=meta['wallpaper']['sha256'], artwork_status=expected_status)
            entries.append(entry)
        mode = 'release' if release else ('development_studies' if include_provisional else 'approved_only')
        manifest = {'schema_version': 1, 'content_mode': mode, 'approved_count': len(approved),
                    'provisional_count': len(provisional), 'scenes': entries}
        (staging / 'catalogue.json').write_text(json.dumps(manifest, ensure_ascii=False))
        # Detect a concurrent revision or approval revocation while files were
        # copied. Asset hashes above are bound to the metadata validation parsed.
        for sid in included:
            for filename, key in [('metadata.json', 'metadata_sha256'), ('review.json', 'review_sha256')]:
                require(sha256(root / 'artwork' / sid / filename) == report['verified_records'][sid][key],
                        f'{sid} {filename} changed while packaging')
        require(sha256(catalogue_file) == report['catalogue_sha256'], 'Catalogue changed while packaging')
        require(sha256(policy_file) == policy_sha256, 'Privacy policy changed while packaging')
        require(sha256(staging / 'privacy-policy.md') == policy_sha256, 'Packaged privacy policy bytes differ')
        # Replace only after the complete candidate directory was copied and verified.
        # A default approved-only run also removes previously opted-in study files.
        if output.exists():
            shutil.rmtree(output)
        staging.replace(output)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
    return {'content_mode': mode, 'packaged_count': len(included), 'approved_count': len(approved),
            'provisional_count': len(provisional), 'catalogue_scenes': len(entries), 'output': str(output),
            'privacy_policy_sha256': policy_sha256, 'privacy_policy_bytes': len(policy_bytes)}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--include-provisional', action='store_true',
                        help='Include hash-verified provisional studies only in the debug variant directory')
    parser.add_argument('--release', action='store_true', help='Require all 366 approved artworks for release output')
    args = parser.parse_args()
    try:
        report = prepare_assets(args.output, include_provisional=args.include_provisional, release=args.release)
    except (ValueError, OSError) as exc:
        raise SystemExit(str(exc)) from exc
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()

