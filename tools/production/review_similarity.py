#!/usr/bin/env python3
"""Read-only exact-byte and perceptual-neighbor review; never an art approval gate."""
from __future__ import annotations

import argparse
from collections import defaultdict
from dataclasses import dataclass
from datetime import datetime, timezone
import hashlib
import html
import io
import json
import math
from pathlib import Path
import statistics
import textwrap

from PIL import Image, ImageDraw, ImageFont, __version__ as pillow_version

from validate_production import ROOT, require

NIGHT = (11, 13, 19)
COSINES = tuple(tuple(math.cos(math.pi * (2 * x + 1) * u / 64) for x in range(32))
                for u in range(8))
LIMITATIONS = [
    'Rankings suggest pairs for human inspection. No distance is an artistic approval, rejection or plagiarism judgment.',
    'Shared dark fields, quiet upper quarters, silhouettes and similar light placement can produce false neighbors.',
    'The lower-three-quarters hash reduces the influence of clock space; it is a fixed region, not subject detection.',
    'Grayscale hashes ignore hue. The reported RGB-grid difference adds context, not a quality threshold.',
    'Reframing, mirroring, local edits, fine material detail and unrelated scenes with similar layouts can evade or confuse these descriptors.',
    'Only the selected processed wallpapers are checked. This does not replace full production validation or independent pixel review.',
]


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def phash(image: Image.Image) -> int:
    """63 AC bits from a separable 32x32 DCT; implementation version is part of the report."""
    with image.convert('L') as gray, gray.resize((32, 32), Image.Resampling.LANCZOS) as small:
        pixels = list(small.tobytes())
    if min(pixels) == max(pixels):
        return 0
    rows = [[sum(pixels[y * 32 + x] * COSINES[u][x] for x in range(32))
             for u in range(8)] for y in range(32)]
    coefficients = [sum(rows[y][u] * COSINES[v][y] for y in range(32))
                    for v in range(8) for u in range(8) if (u, v) != (0, 0)]
    median = statistics.median(coefficients)
    return sum((coefficient > median) << bit for bit, coefficient in enumerate(coefficients))


@dataclass
class Artwork:
    record: dict
    full_hash: int
    lower_hash: int
    colors: bytes
    thumbnail: Image.Image

    @property
    def scene_id(self) -> str:
        return self.record['scene_id']


def read_source(path: Path, root: Path, snapshots: dict[str, str]) -> bytes:
    require(not path.is_symlink(), f'Source must not be a symlink: {path}')
    require(path.resolve().is_relative_to(root), f'Source escapes collection: {path}')
    data = path.read_bytes()
    snapshots[str(path.relative_to(root))] = digest(data)
    return data


def collect(root: Path, include_provisional: bool = False) -> tuple[list[Artwork], dict, list[str]]:
    """Bind descriptors and review thumbnails to the same verified encoded bytes."""
    root = root.resolve()
    snapshots: dict[str, str] = {}
    catalogue = json.loads(read_source(root / 'catalogue/catalogue.json', root, snapshots))
    identities = {scene['id']: scene for scene in catalogue['scenes']}
    require(len(identities) == len(catalogue['scenes']), 'Duplicate catalogue identity')
    artworks, excluded = [], []
    try:
        for path in sorted((root / 'artwork').glob('*/metadata.json')):
            require(not path.parent.is_symlink(), 'Artwork directory must not be a symlink')
            metadata = json.loads(read_source(path, root, snapshots))
            sid, status = metadata['scene_id'], metadata['status']
            require(sid in identities and sid == path.parent.name, 'Unknown or mismatched scene identity')
            require(status in ('approved', 'provisional'), f'{sid}: unsupported artwork status')
            if status == 'provisional' and not include_provisional:
                excluded.append(sid)
                continue
            review = json.loads(read_source(path.parent / 'review.json', root, snapshots))
            require(review['scene_id'] == sid, f'{sid}: review identity differs')
            require(review['approved_for_collection_integration'] is (status == 'approved'),
                    f'{sid}: metadata and review status disagree')
            require(any(row.get('actual_pixels_inspected') is True and
                        (status != 'approved' or row.get('independent_of_generation') is True)
                        for row in review.get('reviewers', [])), f'{sid}: missing applicable pixel review')
            asset = metadata['wallpaper']
            require(Path(asset['file']).name == asset['file'], f'{sid}: unsafe wallpaper filename')
            wallpaper = path.parent / asset['file']
            encoded = read_source(wallpaper, root, snapshots)
            encoded_hash = digest(encoded)
            require(encoded_hash == asset['sha256'], f'{sid}: wallpaper hash differs from metadata')
            require(len(encoded) == asset['bytes'], f'{sid}: wallpaper byte count differs from metadata')
            require(review['assets'][asset['file']]['sha256'] == encoded_hash,
                    f'{sid}: wallpaper differs from inspected bytes')
            with Image.open(io.BytesIO(encoded)) as decoded:
                decoded.load()
                require(decoded.format == 'WEBP', f'{sid}: processed wallpaper must be WebP')
                require(decoded.mode in ('RGB', 'RGBA'), f'{sid}: unsupported color mode')
                require(decoded.size == (asset['width'], asset['height']), f'{sid}: dimensions differ from metadata')
                require(abs(decoded.width / decoded.height - 9 / 20) < .005, f'{sid}: expected portrait 9:20')
                with decoded.convert('RGBA') as rgba:
                    pixel_hash = digest(f'{rgba.width}x{rgba.height}:RGBA\0'.encode() + rgba.tobytes())
                    with Image.new('RGBA', rgba.size, (*NIGHT, 255)) as backing:
                        with Image.alpha_composite(backing, rgba) as composite:
                            rgb = composite.convert('RGB')
            try:
                with rgb.crop((0, rgb.height // 4, rgb.width, rgb.height)) as lower:
                    lower_hash = phash(lower)
                    with lower.resize((8, 16), Image.Resampling.LANCZOS) as grid:
                        colors = grid.tobytes()
                thumb = rgb.copy()
                thumb.thumbnail((180, 400), Image.Resampling.LANCZOS)
                record = {'scene_id': sid, 'title': identities[sid]['title'], 'status': status,
                          'wallpaper': str(wallpaper.relative_to(root)), 'sha256': encoded_hash,
                          'decoded_rgba_sha256': pixel_hash, 'bytes': len(encoded),
                          'dimensions': [rgb.width, rgb.height],
                          'full_phash63': f'{phash(rgb):016x}', 'lower_phash63': f'{lower_hash:016x}'}
                artworks.append(Artwork(record, int(record['full_phash63'], 16), lower_hash, colors, thumb))
            finally:
                rgb.close()
    except Exception:
        for artwork in artworks:
            artwork.thumbnail.close()
        raise
    return artworks, snapshots, excluded


def compare(a: Artwork, b: Artwork) -> dict:
    return {'a': a.scene_id, 'b': b.scene_id,
            'full_hamming': (a.full_hash ^ b.full_hash).bit_count(),
            'lower_hamming': (a.lower_hash ^ b.lower_hash).bit_count(),
            'lower_rgb_grid_mae': round(sum(abs(x - y) for x, y in zip(a.colors, b.colors)) / len(a.colors), 4),
            'same_encoded_bytes': a.record['sha256'] == b.record['sha256'],
            'same_decoded_pixels': a.record['decoded_rgba_sha256'] == b.record['decoded_rgba_sha256']}


def analyze(artworks: list[Artwork], neighbors: int = 3) -> dict:
    require(1 <= neighbors <= 20, 'Neighbors must be between 1 and 20')
    pairs = [compare(a, b) for index, a in enumerate(artworks) for b in artworks[index + 1:]]
    selected: dict[tuple[str, str], dict] = {}
    scenes = []
    for artwork in artworks:
        incident = [pair for pair in pairs if artwork.scene_id in (pair['a'], pair['b'])]
        rankings = {}
        for name, primary, secondary in (('whole_frame', 'full_hamming', 'lower_hamming'),
                                         ('lower_three_quarters', 'lower_hamming', 'full_hamming')):
            ordered = sorted(incident, key=lambda pair: (pair[primary], pair[secondary],
                                                         pair['lower_rgb_grid_mae'], pair['a'], pair['b']))[:neighbors]
            rankings[name] = []
            for rank, pair in enumerate(ordered, 1):
                other = pair['b'] if pair['a'] == artwork.scene_id else pair['a']
                rankings[name].append({'scene_id': other, 'rank': rank, **{
                    key: pair[key] for key in ('full_hamming', 'lower_hamming', 'lower_rgb_grid_mae')}})
                candidate = selected.setdefault((pair['a'], pair['b']), {**pair, 'suggested_by': []})
                candidate['suggested_by'].append(f'{artwork.scene_id}:{name}:{rank}')
        scenes.append({**artwork.record, 'nearest_neighbors': rankings})
    groups = {}
    for label, field in (('exact_encoded_groups', 'sha256'), ('exact_decoded_pixel_groups', 'decoded_rgba_sha256')):
        by_hash: dict[str, list[str]] = defaultdict(list)
        for artwork in artworks:
            by_hash[artwork.record[field]].append(artwork.scene_id)
        groups[label] = [{'sha256': key, 'scene_ids': ids} for key, ids in sorted(by_hash.items()) if len(ids) > 1]
    candidates = sorted(selected.values(), key=lambda pair: (not pair['same_encoded_bytes'],
        not pair['same_decoded_pixels'], pair['lower_hamming'], pair['full_hamming'],
        pair['lower_rgb_grid_mae'], pair['a'], pair['b']))
    return {'scene_count': len(artworks), 'compared_pair_count': len(pairs),
            'neighbors_per_scene_per_view': neighbors, 'scenes': scenes, **groups, 'candidate_pairs': candidates}


def contact_sheets(artworks: list[Artwork], pairs: list[dict]) -> list[bytes]:
    """Show complete, uniformly downscaled source frames; labels stay outside the art."""
    lookup = {artwork.scene_id: artwork for artwork in artworks}
    sheets = []
    font, small = ImageFont.load_default(size=17), ImageFont.load_default(size=14)
    for start in range(0, len(pairs), 4):
        group = pairs[start:start + 4]
        with Image.new('RGB', (800, 90 + 465 * len(group)), (21, 26, 36)) as sheet:
            draw = ImageDraw.Draw(sheet)
            draw.text((20, 14), 'COLLECTION SIMILARITY REVIEW / HUMAN DECISION REQUIRED', font=font, fill='#eee9df')
            draw.text((20, 42), 'Nearest neighbors are not proof of duplication. Complete source frames; no upscale.',
                      font=small, fill='#bbc0cc')
            for row, pair in enumerate(group):
                y = 90 + row * 465
                for column, key in enumerate(('a', 'b')):
                    artwork = lookup[pair[key]]
                    x = 20 + column * 400
                    label = f"{artwork.scene_id}  [{artwork.record['status']}]  {artwork.record['title']}"
                    for line, text in enumerate(textwrap.wrap(label, width=43)[:2]):
                        draw.text((x, y + line * 18), text, font=small, fill='#eee9df')
                    sheet.paste(artwork.thumbnail, (x + 90, y + 42))
                description = (f"Hash distance / 63: whole {pair['full_hamming']}, lower {pair['lower_hamming']}"
                               f" | RGB-grid difference / 255: {pair['lower_rgb_grid_mae']:.2f}")
                draw.text((20, y + 445), description, font=small, fill='#bbc0cc')
            output = io.BytesIO()
            sheet.save(output, format='PNG')
            sheets.append(output.getvalue())
    return sheets


def write_review(output: Path, root: Path = ROOT, *, include_provisional: bool = False,
                 neighbors: int = 3, contact_pairs: int = 12) -> dict:
    root, output = root.resolve(), output.resolve()
    reports = root / 'build/reports'
    require(output != reports and output.is_relative_to(reports), 'Output must be a subdirectory of build/reports')
    require(0 <= contact_pairs <= 100, 'Contact pairs must be between 0 and 100')
    artworks, snapshots, excluded = collect(root, include_provisional)
    try:
        report = analyze(artworks, neighbors)
        report.update(schema_version=1, generated_at_utc=datetime.now(timezone.utc).isoformat(),
            purpose='Read-only collection similarity review; no artistic decision is made',
            approval_or_rejection='none', include_provisional=include_provisional,
            approved_count=sum(art.record['status'] == 'approved' for art in artworks),
            provisional_count=sum(art.record['status'] == 'provisional' for art in artworks),
            excluded_provisional_scene_ids=excluded, input_sha256=snapshots,
            generator_sha256=digest(Path(__file__).read_bytes()), pillow_version=pillow_version,
            method={'version': 'yoru-dct63-v1', 'whole_frame': '32x32 grayscale DCT, top8x8 AC coefficients, median63 bits',
                    'lower_three_quarters': 'Same descriptor after removing the upper25%; not subject recognition',
                    'color_context': 'Mean absolute byte difference between 8x16 RGB grids of the lower region',
                    'ranking': 'Separate whole/lower Hamming rankings; other Hamming then color distance break ties. No weighted quality score.',
                    'contact_order': 'Exact encoded/pixel matches first, then lower/whole/color distance and scene IDs',
                    'alpha_backing_rgb': list(NIGHT)}, limitations=LIMITATIONS)
        sheet_bytes = contact_sheets(artworks, report['candidate_pairs'][:contact_pairs])
        # Input changes must not silently attach a report to a different approval or image revision.
        for relative, expected in snapshots.items():
            require(digest((root / relative).read_bytes()) == expected, f'Input changed during review: {relative}')
        planned_outputs = ['similarity.json', 'index.html'] + [
            f'neighbors-{index:03}.png' for index in range(1, len(sheet_bytes) + 1)]
        require(all(not (output / name).is_symlink() for name in planned_outputs),
                'Report outputs must not be symlinks')
        output.mkdir(parents=True, exist_ok=True)
        report['contact_sheets'] = []
        for index, encoded in enumerate(sheet_bytes, 1):
            filename = f'neighbors-{index:03}.png'
            (output / filename).write_bytes(encoded)
            report['contact_sheets'].append({'file': filename, 'sha256': digest(encoded)})
        (output / 'similarity.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n')
        note = ''.join(f'<li>{html.escape(text)}</li>' for text in LIMITATIONS)
        pictures = ''.join(f'<p><a href="{row["file"]}"><img src="{row["file"]}" alt="Technical neighbor comparison {index}"></a></p>'
                           for index, row in enumerate(report['contact_sheets'], 1))
        page = ('<!doctype html><meta charset="utf-8"><title>Yoru collection similarity review</title>'
                '<style>body{background:#0b0d13;color:#eee9df;font:16px system-ui;max-width:1000px;margin:2rem auto;padding:0 1rem}'
                'a{color:#cbb69b}img{max-width:100%;height:auto}</style><h1>Collection similarity review</h1>'
                f'<p>{report["approved_count"]} approved assets; {report["provisional_count"]} explicitly included studies. '
                f'{report["compared_pair_count"]} pairs compared. No artwork is approved or rejected by this tool.</p>'
                '<p><a href="similarity.json">Exact input hashes, neighbor rankings and duplicate groups</a></p>'
                f'<ul>{note}</ul>' + (pictures or '<p>There are no candidate pairs in this selected set.</p>'))
        (output / 'index.html').write_text(page)
        return report
    finally:
        for artwork in artworks:
            artwork.thumbnail.close()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / 'build/reports/collection-similarity')
    parser.add_argument('--include-provisional', action='store_true', help='Explicitly include verified calibration studies')
    parser.add_argument('--neighbors', type=int, default=3, help='Neighbors per scene in each view; no pass/fail threshold')
    parser.add_argument('--contact-pairs', type=int, default=12, help='Maximum ranked pairs to render; 0 produces JSON/HTML only')
    args = parser.parse_args()
    try:
        report = write_review(args.output, include_provisional=args.include_provisional,
                              neighbors=args.neighbors, contact_pairs=args.contact_pairs)
    except (ValueError, KeyError, TypeError, OSError) as error:
        raise SystemExit(str(error)) from error
    print(json.dumps({key: report[key] for key in ('scene_count', 'approved_count', 'provisional_count',
        'compared_pair_count', 'exact_encoded_groups', 'exact_decoded_pixel_groups', 'approval_or_rejection')}, indent=2))


if __name__ == '__main__':
    main()
