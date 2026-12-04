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
from delivery_layout import PACK_NAMES, pack_for_scene, verify_delivery


def prepare_assets(output: Path, root: Path = ROOT, *, include_provisional: bool = False,
                   release: bool = False, delivery: str = 'bundled') -> dict:
    root = root.resolve()
    base = root.resolve() / 'app/build/generated/yoruAssets'
    debug_output, release_output = base / 'debug', base / 'release'
    standalone_output = base / 'standalone-release'
    preview_output = base / 'delivery-preview/base'
    output = output.resolve()
    # Fixed variant paths prevent removing arbitrary caller-supplied directories and
    # prevent a release task from consuming yesterday's development asset directory.
    require(output in (debug_output, release_output, standalone_output, preview_output),
            'Output must be a generated Android variant assets directory: debug, release, standalone-release or delivery-preview/base')
    require(delivery in ('bundled', 'install-time'), 'Unsupported asset delivery mode')
    require(not include_provisional or output in (debug_output, preview_output),
            '--include-provisional is allowed only for a debug study directory')
    require(not release or output in (release_output, standalone_output), '--release requires a release assets directory')
    require(delivery != 'install-time' or output in (release_output, preview_output),
            'Install-time assets require release or the isolated delivery-preview/base directory')
    require(output != preview_output or delivery == 'install-time', 'Delivery preview requires install-time routing')
    release = release or output in (release_output, standalone_output)
    pack_outputs = {}
    if delivery == 'install-time':
        pack_outputs = {name: (base / 'delivery-preview' / name / 'assets' if output == preview_output
            else root / 'assetpacks' / name / 'src/main/assets') for name in PACK_NAMES}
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
    staged_base = staging / 'base'
    staged_packs = {name: staging / name for name in pack_outputs}
    try:
        (staged_base / 'thumbnails').mkdir(parents=True)
        if delivery == 'bundled':
            (staged_base / 'wallpapers').mkdir()
        for location in staged_packs.values():
            (location / 'wallpapers').mkdir(parents=True)
        # Keep one authored policy. Android reads these exact bytes offline;
        # presentation formatting is applied by the native text view.
        (staged_base / 'privacy-policy.md').write_bytes(policy_bytes)
        entries = []
        for scene in source['scenes']:
            sid = scene['id']
            entry = {key: scene[key] for key in ('title', 'category', 'subject', 'setting', 'leap_day_only')}
            entry.update(id=int(sid), category_id=int(scene['category_id']), wallpaper=None,
                         thumbnail=None, focal_x=.5, focal_y=.65, sha256=None, thumbnail_sha256=None,
                         asset_pack=None, artwork_status='unavailable')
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
                    location = staged_packs[pack_for_scene(int(sid))] if kind == 'wallpaper' and staged_packs else staged_base
                    copied = location / relative
                    shutil.copyfile(folder / meta[kind]['file'], copied)
                    require(sha256(copied) == meta[kind]['sha256'], f'{sid} {kind} changed while packaging')
                    entry[kind] = relative
                entry.update(focal_x=meta.get('focal_point', [.5, .65])[0],
                             focal_y=meta.get('focal_point', [.5, .65])[1],
                             sha256=meta['wallpaper']['sha256'], thumbnail_sha256=meta['thumbnail']['sha256'],
                             asset_pack=pack_for_scene(int(sid)) if staged_packs else None, artwork_status=expected_status)
            entries.append(entry)
        mode = 'release' if release else ('development_studies' if include_provisional else 'approved_only')
        manifest = {'schema_version': 2, 'expected_artworks': report['expected_artworks'],
                    'content_mode': mode, 'delivery': delivery, 'approved_count': len(approved),
                    'provisional_count': len(provisional), 'scenes': entries}
        (staged_base / 'catalogue.json').write_text(json.dumps(manifest, ensure_ascii=False))
        # Detect a concurrent revision or approval revocation while files were
        # copied. Asset hashes above are bound to the metadata validation parsed.
        for sid in included:
            for filename, key in [('metadata.json', 'metadata_sha256'), ('review.json', 'review_sha256')]:
                require(sha256(root / 'artwork' / sid / filename) == report['verified_records'][sid][key],
                        f'{sid} {filename} changed while packaging')
        require(sha256(catalogue_file) == report['catalogue_sha256'], 'Catalogue changed while packaging')
        require(sha256(policy_file) == policy_sha256, 'Privacy policy changed while packaging')
        require(sha256(staged_base / 'privacy-policy.md') == policy_sha256, 'Packaged privacy policy bytes differ')
        delivery_report = verify_delivery(staged_base, staged_packs, release=release)
        # Replace only after the complete candidate directory was copied and verified.
        # A default approved-only run also removes previously opted-in study files.
        targets = {output: staged_base, **{pack_outputs[name]: location for name, location in staged_packs.items()}}
        for target in targets:
            require(not target.is_symlink() and target.resolve().is_relative_to(root),
                    f'Generated delivery path must remain inside the repository: {target}')
        for target, candidate in targets.items():
            target.parent.mkdir(parents=True, exist_ok=True)
            if target.exists():
                shutil.rmtree(target)
            candidate.replace(target)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
    return {'content_mode': mode, 'packaged_count': len(included), 'approved_count': len(approved),
            'provisional_count': len(provisional), 'catalogue_scenes': len(entries), 'output': str(output),
            'privacy_policy_sha256': policy_sha256, 'privacy_policy_bytes': len(policy_bytes),
            'delivery': delivery, 'packs': {name: str(path) for name, path in pack_outputs.items()},
            'delivery_verification': delivery_report}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--include-provisional', action='store_true',
                        help='Include hash-verified provisional studies only in the debug variant directory')
    parser.add_argument('--release', action='store_true', help='Require all 730 approved artworks for release output')
    parser.add_argument('--delivery', choices=('bundled', 'install-time'), default='bundled')
    parser.add_argument('--report', type=Path, help='Write machine-readable packaging and delivery verification evidence')
    args = parser.parse_args()
    try:
        report = prepare_assets(args.output, include_provisional=args.include_provisional,
                                release=args.release, delivery=args.delivery)
    except (ValueError, OSError) as exc:
        raise SystemExit(str(exc)) from exc
    result = json.dumps(report, indent=2) + '\n'
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(result)
    print(result, end='')


if __name__ == '__main__':
    main()

