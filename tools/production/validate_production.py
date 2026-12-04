#!/usr/bin/env python3
"""Verify exact artwork bytes without confusing development studies with approval."""
from __future__ import annotations
import argparse
import hashlib
import io
import json
import math
from pathlib import Path
from collections import Counter
import re
from PIL import Image, ImageChops, ImageStat

ROOT = Path(__file__).resolve().parents[2]
TARGET_ARTWORKS = 730
SCENE_ID = re.compile(r'[0-9]{3}')


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def require(condition: bool, message: str) -> None:
    # A release gate must still run when Python is invoked with optimization enabled.
    if not condition:
        raise ValueError(message)


def validate_catalogue(catalogue: dict) -> tuple[list[dict], list[str]]:
    """An evolving collection has real entries, not hundreds of promised placeholders."""
    errors = []
    if catalogue.get('schema_version') != 2:
        errors.append('Current catalogue must use schema_version 2; the 366-scene plan is historical')
    if catalogue.get('expected_artworks') != TARGET_ARTWORKS:
        errors.append(f'Collection target must remain {TARGET_ARTWORKS} original artworks')
    scenes = catalogue.get('scenes', [])
    if not isinstance(scenes, list):
        return [], errors + ['Catalogue scenes must be a list']
    identities, titles = set(), set()
    for scene in scenes:
        try:
            sid = scene['id']
            require(isinstance(sid, str) and SCENE_ID.fullmatch(sid) is not None
                    and 1 <= int(sid) <= TARGET_ARTWORKS, 'identity must be zero-padded 001–730')
            require(sid not in identities, f'duplicate scene identity {sid}')
            identities.add(sid)
            for key in ('title', 'category', 'subject', 'setting'):
                require(isinstance(scene.get(key), str) and bool(scene[key].strip()), f'{sid}: missing {key}')
            title = scene['title'].strip().casefold()
            require(title not in titles, f'duplicate artistic title {scene["title"]}')
            titles.add(title)
            category_id = scene.get('category_id')
            require((type(category_id) is int and category_id > 0) or
                    (isinstance(category_id, str) and re.fullmatch(r'0*[1-9][0-9]*', category_id) is not None),
                    f'{sid}: category identity must be positive')
            require(scene.get('leap_day_only') is False, f'{sid}: no artwork is date-exclusive under mandate v4')
        except (KeyError, ValueError, TypeError) as exc:
            errors.append(f'Catalogue entry: {exc}')
    if len(scenes) > TARGET_ARTWORKS:
        errors.append(f'Current collection exceeds the {TARGET_ARTWORKS}-artwork release target')
    return scenes, errors


def decoded_pixel_hash(image: Image.Image) -> str:
    """Container metadata cannot make identical pixels a distinct artwork."""
    with image.convert('RGBA') as rgba:
        return hashlib.sha256(f'{rgba.width}x{rgba.height}:RGBA\0'.encode() + rgba.tobytes()).hexdigest()


def thumbnail_correspondence(wallpaper: Image.Image, thumbnail: Image.Image) -> dict:
    """Detect swapped/mismatched previews; this is not an artistic-quality metric."""
    require(thumbnail.width <= wallpaper.width and thumbnail.height <= wallpaper.height,
            'thumbnail must not upscale the wallpaper')
    with wallpaper.convert('RGB') as rgb, thumbnail.convert('RGB') as thumb:
        with rgb.resize(thumb.size, Image.Resampling.LANCZOS) as expected:
            with ImageChops.difference(expected, thumb) as delta:
                full = sum(ImageStat.Stat(delta).mean) / 3
                with delta.crop((0, delta.height // 4, delta.width, delta.height)) as lower:
                    detail = sum(ImageStat.Stat(lower).mean) / 3
    # Existing reviewed WebP previews measure 0.87–2.35 overall. The tolerances
    # allow ordinary high-quality encoding differences without accepting a
    # different scene. Exact review hashes remain mandatory independently.
    require(full <= 6 and detail <= 8, 'thumbnail does not correspond to its wallpaper')
    return {'mean_absolute_rgb_difference': round(full, 5),
            'lower_region_mean_absolute_rgb_difference': round(detail, 5),
            'method': 'LANCZOS full-frame resize; RGB difference on 0–255 scale',
            'limits': 'Detects gross mismatches only; actual thumbnail inspection is still required'}


def validate(root: Path = ROOT, release: bool = False) -> dict:
    catalogue_bytes = (root / 'catalogue/catalogue.json').read_bytes()
    catalogue = json.loads(catalogue_bytes)
    scenes, errors = validate_catalogue(catalogue)
    counts = Counter(str(s.get('category_id')) for s in scenes if isinstance(s, dict))
    approved, provisional, hashes, pixel_hashes, verified_records, asset_metrics = [], [], {}, {}, {}, {}
    # Invalid catalogue identities remain errors without crashing the rest of
    # the diagnostic report (for example an accidental JSON object as an ID).
    identities = {s['id']: s for s in scenes
                  if isinstance(s, dict) and isinstance(s.get('id'), str)}
    scene_ids = set(identities)
    for metadata_file in sorted((root / 'artwork').glob('*/metadata.json')):
        decoded_assets = {}
        try:
            require(not metadata_file.is_symlink(), 'metadata must not be a symlink')
            metadata_bytes = metadata_file.read_bytes()
            meta = json.loads(metadata_bytes)
            scene_id = meta['scene_id']
            require(scene_id in scene_ids, 'unknown scene identity')
            require(metadata_file.parent.name == scene_id, 'directory identity mismatch')
            require(not metadata_file.parent.is_symlink(), 'artwork directory must not be a symlink')
            require(meta.get('title') == identities[scene_id]['title'], 'artistic title differs from catalogue')
            focal = meta.get('focal_point', [.5, .65])
            require(isinstance(focal, list) and len(focal) == 2 and all(
                isinstance(value, (int, float)) and not isinstance(value, bool)
                and math.isfinite(value) and 0 <= value <= 1 for value in focal), 'invalid focal point')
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
            asset_kinds = ['master', 'wallpaper', 'thumbnail']
            if 'native_source' in meta:
                asset_kinds.append('native_source')
            for kind in asset_kinds:
                asset = meta[kind]
                require(Path(asset['file']).name == asset['file'], 'unsafe relative filename')
                path = metadata_file.parent / asset['file']
                require(not path.is_symlink(), f'{kind} must not be a symlink')
                require(path.is_file(), f'missing {kind}')
                encoded = path.read_bytes()
                digest = hashlib.sha256(encoded).hexdigest()
                require(digest == asset['sha256'], f'{kind} hash mismatch')
                require(len(encoded) == asset['bytes'], f'{kind} byte count mismatch')
                with Image.open(io.BytesIO(encoded)) as decoded:
                    decoded.load()
                    require(decoded.size == (asset['width'], asset['height']), f'{kind} decoded dimensions differ')
                    require(decoded.mode in ('RGB', 'RGBA'), f'{kind} unsupported colour mode')
                    if 'mode' in asset:
                        require(decoded.mode == asset['mode'], f'{kind} colour mode differs from metadata')
                    if 'format' in asset:
                        require(decoded.format == asset['format'], f'{kind} format differs from metadata')
                    if kind in ('wallpaper', 'thumbnail'):
                        require(decoded.format == 'WEBP', f'{kind} must be WebP')
                    decoded_assets[kind] = decoded.copy()
                require(asset['width'] > 0 and asset['height'] > 0, 'invalid dimensions')
                if kind != 'native_source':
                    require(abs(asset['width'] / asset['height'] - 9/20) < .005, f'{kind} is not portrait 9:20')
                require(review['assets'][asset['file']]['sha256'] == digest, f'{kind} differs from inspected image')
                if kind == 'wallpaper':
                    require(digest not in hashes, f'identical image already used by {hashes.get(digest)}')
                    pixel_digest = decoded_pixel_hash(decoded_assets[kind])
                    require(pixel_digest not in pixel_hashes,
                            f'identical decoded pixels already used by {pixel_hashes.get(pixel_digest)}')
            native = decoded_assets.get('native_source', decoded_assets['master'])
            master, wallpaper, thumbnail = (decoded_assets[k] for k in ('master', 'wallpaper', 'thumbnail'))
            require(wallpaper.width <= master.width and wallpaper.height <= master.height,
                    'wallpaper must not upscale the master')
            generation = meta.get('generation', {})
            declared_native = generation.get('native_source_dimensions')
            if declared_native is not None:
                require(list(native.size) == declared_native, 'native source dimensions differ from actual original')
            if meta.get('schema_version', 1) >= 2:
                require(declared_native is not None, 'native source dimensions must be recorded')
                require(generation.get('master_resized_or_upscaled') is False,
                        'native master preservation must be recorded honestly')
                if 'native_source' in decoded_assets:
                    crop_box = generation.get('master_crop_box')
                    if crop_box is None:
                        require(decoded_pixel_hash(native) == decoded_pixel_hash(master),
                                'master differs from native source without an exact crop record')
                    else:
                        require(isinstance(crop_box, list) and len(crop_box) == 4 and
                                all(type(v) is int for v in crop_box), 'master crop box must have four integer bounds')
                        left, top, right, bottom = crop_box
                        require(0 <= left < right <= native.width and 0 <= top < bottom <= native.height,
                                'master crop box extends outside native source')
                        with native.crop(crop_box) as native_crop:
                            require(decoded_pixel_hash(native_crop) == decoded_pixel_hash(master),
                                    'master does not equal the declared native crop; resize or editing is not preserved native pixels')
            metrics = thumbnail_correspondence(wallpaper, thumbnail)
            hashes[meta['wallpaper']['sha256']] = scene_id
            pixel_hashes[pixel_digest] = scene_id
            asset_metrics[scene_id] = {'native_dimensions': list(native.size),
                'master_dimensions': list(master.size), 'wallpaper_dimensions': list(wallpaper.size),
                'decoded_wallpaper_sha256': pixel_digest, 'thumbnail_correspondence': metrics}
            (approved if status == 'approved' else provisional).append(meta)
            verified_records[scene_id] = {
                'metadata_sha256': hashlib.sha256(metadata_bytes).hexdigest(),
                'review_sha256': hashlib.sha256(review_bytes).hexdigest()}
        except (KeyError, ValueError, TypeError, OSError) as exc:
            errors.append(f'{metadata_file.relative_to(root)}: {exc}')
        finally:
            for decoded in decoded_assets.values():
                decoded.close()
    if release and provisional:
        errors.append('Release excludes provisional development studies: ' + ', '.join(m['scene_id'] for m in provisional))
    if release and len(approved) != TARGET_ARTWORKS:
        errors.append(f'Release requires {TARGET_ARTWORKS} approved artworks; found {len(approved)}')
    if release and len(scenes) != TARGET_ARTWORKS:
        errors.append(f'Release catalogue must contain all {TARGET_ARTWORKS} distinct completed identities')
    return {'schema_version': 2, 'expected_artworks': TARGET_ARTWORKS,
            'catalogue_scenes': len(scenes), 'categories': len(counts),
            'catalogue_sha256': hashlib.sha256(catalogue_bytes).hexdigest(),
            'approved_count': len(approved), 'provisional_count': len(provisional),
            'remaining_count': TARGET_ARTWORKS - len(approved),
            'release_check': release, 'errors': errors,
            'approved_scene_ids': [m['scene_id'] for m in approved],
            'provisional_scene_ids': [m['scene_id'] for m in provisional],
            'verified_records': verified_records, 'asset_metrics': asset_metrics}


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

