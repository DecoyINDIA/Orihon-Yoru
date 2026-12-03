#!/usr/bin/env python3
"""Compare metadata and centred viewport crops without changing artwork or metadata.

Geometry is an explicit port of core ImagePlacement.kt. PNG comparison panels
are technical evidence, not wallpapers, phone mockups or Android screenshots.
Pillow's bicubic raster filtering is not Android Canvas's exact pixel filtering.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import html
import json
import math
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont, __version__ as pillow_version

ROOT = Path(__file__).resolve().parents[2]
PLACEMENT_SOURCE = Path("core/src/main/kotlin/com/orihon/yoru/core/ImagePlacement.kt")
PLACEMENT_SHA256 = "471c65c300d07b20203785347982e4281d30c86f3e5976d616041c76e492c6f0"
ASPECTS = (16, 20, 22)
NIGHT = (11, 13, 19)


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def cover_placement(sw: int, sh: int, tw: int, th: int,
                    focal_x: float = .5, focal_y: float = .5) -> dict[str, float]:
    """Match Kotlin's operations and clamped focal-point destination rectangle."""
    if min(sw, sh, tw, th) <= 0:
        raise ValueError("Image and viewport dimensions must be positive")
    if not all(math.isfinite(v) and 0 <= v <= 1 for v in (focal_x, focal_y)):
        raise ValueError("Focal point must be a finite normalized coordinate")
    scale = max(tw / sw, th / sh)
    width, height = sw * scale, sh * scale
    left = max(min(tw - width, 0.), min(tw / 2. - focal_x * width, 0.))
    top = max(min(th - height, 0.), min(th / 2. - focal_y * height, 0.))
    return dict(scale=scale, left=left, top=top, width=width, height=height)


def crop_geometry(sw: int, sh: int, tw: int, th: int,
                  focal: list[float]) -> dict:
    placement = cover_placement(sw, sh, tw, th, *focal)
    scale = placement['scale']
    x, y = -placement['left'] / scale, -placement['top'] / scale
    right, bottom = x + tw / scale, y + th / scale
    return {
        'focal_point': focal,
        'placement': placement,
        'visible_source_rectangle': [x, y, right, bottom],
        'native_pixels_clipped': {
            'left': max(0., x), 'top': max(0., y),
            'right': max(0., sw - right), 'bottom': max(0., sh - bottom),
        },
        'upscaled': scale > 1.,
    }


def render_viewport(source: Image.Image, width: int, height: int,
                    geometry: dict) -> Image.Image:
    placement = geometry['placement']
    if geometry['upscaled']:
        raise ValueError("This tool does not upscale native artwork")
    scale = placement['scale']
    # Inverse of Canvas's uniform scale/translation. No independent x/y scaling.
    return source.transform((width, height), Image.Transform.AFFINE,
        (1 / scale, 0., -placement['left'] / scale,
         0., 1 / scale, -placement['top'] / scale),
        resample=Image.Resampling.BICUBIC, fillcolor=NIGHT)


def font(size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    path = ROOT / 'app/src/main/res/font/instrument_sans.ttf'
    return ImageFont.truetype(str(path), size) if path.is_file() else ImageFont.load_default(size=size)


def comparison_panel(source: Image.Image, scene: dict, denominator: int,
                     width: int, height: int, variants: dict) -> Image.Image:
    gutter, header, footer = 20, 100, 84
    panel = Image.new('RGB', (2 * width + 3 * gutter, header + height + footer), (21, 26, 36))
    draw = ImageDraw.Draw(panel)
    draw.text((gutter, 10), f"{scene['scene_id']}  {scene['title']}  |  9:{denominator}",
              font=font(23), fill=(236, 231, 221))
    draw.text((gutter, 42), "TECHNICAL CROP COMPARISON  /  NOT AN ANDROID SCREENSHOT",
              font=font(15), fill=(180, 181, 192))
    for column, (name, geometry) in enumerate(variants.items()):
        x = gutter + column * (width + gutter)
        focal = geometry['focal_point']
        label = 'Current metadata' if name == 'current' else 'Centre comparison'
        draw.text((x, 72), f"{label}  ({focal[0]:.2f}, {focal[1]:.2f})",
                  font=font(18), fill=(236, 231, 221))
        frame = render_viewport(source, width, height, geometry)
        panel.paste(frame, (x, header))
        frame.close()
        # Reference ticks are outside the artwork; no fake clock, icons or overlay.
        quarter_y = header + height // 4
        draw.line((x - 8, quarter_y, x - 2, quarter_y), fill=(200, 168, 123), width=2)
        draw.line((x + width + 2, quarter_y, x + width + 8, quarter_y), fill=(200, 168, 123), width=2)
        clips = geometry['native_pixels_clipped']
        draw.text((x, header + height + 10),
                  f"Native clip: top {clips['top']:.1f}px / bottom {clips['bottom']:.1f}px",
                  font=font(16), fill=(236, 231, 221))
        draw.text((x, header + height + 34),
                  f"Viewport {width}x{height}; uniform scale {geometry['placement']['scale']:.4f}",
                  font=font(16), fill=(180, 181, 192))
    draw.text((gutter, header + height + 60),
              f"Native source {source.width}x{source.height}. No upscale. Side ticks mark upper 25%.",
              font=font(16), fill=(180, 181, 192))
    return panel


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('scenes', nargs='+', help='Catalogue IDs, for example: 001 013 037')
    parser.add_argument('--output', type=Path, default=ROOT / 'build/reports/crop-previews')
    parser.add_argument('--width', type=int, default=540,
                        help='Requested viewport width; reduced to a multiple of 9 and capped to avoid upscaling')
    args = parser.parse_args()
    if args.width < 360:
        parser.error('--width must be at least 360 for readable technical labels')
    if sha256(ROOT / PLACEMENT_SOURCE) != PLACEMENT_SHA256:
        parser.error('Core placement reference changed; review this port before generating new evidence')
    try:
        scene_ids = list(dict.fromkeys(f'{int(value):03}' for value in args.scenes))
    except ValueError:
        parser.error('Scene IDs must be integers between 001 and 366')
    if any(not 1 <= int(value) <= 366 for value in scene_ids):
        parser.error('Scene IDs must be between 001 and 366')
    output = args.output.resolve()
    for protected in ('artwork', 'catalogue', 'app/src', 'core/src'):
        if output.is_relative_to(ROOT / protected):
            parser.error('Preview output cannot be written into production art, metadata or application source')
    output.mkdir(parents=True, exist_ok=True)
    report = {
        'schema_version': 1,
        'generated_at_utc': datetime.now(timezone.utc).isoformat(),
        'purpose': 'Technical current-focal versus centre crop comparison; not artwork or device screenshots',
        'artistic_approval': 'None. Existing studies may be previewed regardless of approval status; production packaging gates are unchanged.',
        'generator_sha256': sha256(Path(__file__)),
        'pillow_version': pillow_version,
        'geometry_reference': str(PLACEMENT_SOURCE),
        'geometry_reference_sha256': PLACEMENT_SHA256,
        'renderer': 'Pillow bicubic inverse affine; same geometry, not bit-identical Android Canvas filtering',
        'limitations': 'No launcher, clock, icons or additional Android/OEM crop is simulated. Native images are not upscaled.',
        'scenes': [],
    }
    links = []
    for scene_id in scene_ids:
        folder = ROOT / 'artwork' / scene_id
        metadata_file = folder / 'metadata.json'
        metadata_hash = sha256(metadata_file)
        metadata = json.loads(metadata_file.read_text())
        if metadata['scene_id'] != scene_id:
            raise ValueError(f'{scene_id}: a matching metadata record is required')
        asset = metadata['wallpaper']
        if Path(asset['file']).name != asset['file']:
            raise ValueError(f'{scene_id}: wallpaper path must be a local filename')
        wallpaper = folder / asset['file']
        wallpaper_hash = sha256(wallpaper)
        if wallpaper_hash != asset['sha256']:
            raise ValueError(f'{scene_id}: processed wallpaper hash differs from metadata')
        with Image.open(wallpaper) as original:
            original.load()
            if original.size != (asset['width'], asset['height']):
                raise ValueError(f'{scene_id}: processed wallpaper dimensions differ from metadata')
            # Match the renderer's dark backing if a future asset has alpha.
            rgba = original.convert('RGBA')
            source = Image.alpha_composite(Image.new('RGBA', original.size, (*NIGHT, 255)), rgba).convert('RGB')
            rgba.close()
        unit = min(args.width // 9, source.width // 9, source.height // max(ASPECTS))
        if unit * 9 < 360:
            raise ValueError(f'{scene_id}: source is too small for readable exact-ratio previews without upscaling')
        width = unit * 9
        focal = [float(v) for v in metadata.get('focal_point', [.5, .65])]
        if len(focal) != 2:
            raise ValueError(f'{scene_id}: focal point needs two normalized coordinates')
        scene_record = {
            'scene_id': scene_id, 'title': metadata['title'],
            'processed_source': str(wallpaper.relative_to(ROOT)),
            'source_dimensions': [source.width, source.height],
            'source_sha256': wallpaper_hash,
            'metadata_sha256': metadata_hash,
            'metadata_status_at_render': metadata.get('status'),
            'current_focal_point': focal,
            'comparisons': [],
        }
        for denominator in ASPECTS:
            height = unit * denominator
            variants = {name: crop_geometry(source.width, source.height, width, height, point)
                        for name, point in (('current', focal), ('centre', [.5, .5]))}
            panel = comparison_panel(source, metadata, denominator, width, height, variants)
            filename = f'{scene_id}-9x{denominator}-comparison.png'
            path = output / filename
            panel.save(path, format='PNG', optimize=True)
            panel.close()
            scene_record['comparisons'].append({
                'aspect_ratio': f'9:{denominator}', 'viewport': [width, height],
                'file': filename, 'sha256': sha256(path), 'variants': variants,
            })
            links.append(f'<figure><a href="{filename}"><img src="{filename}" alt="{html.escape(metadata["title"])} — technical 9:{denominator} crop comparison"></a></figure>')
        source.close()
        if sha256(wallpaper) != wallpaper_hash or sha256(metadata_file) != metadata_hash:
            raise ValueError(f'{scene_id}: input changed during rendering; rerun the comparison')
        report['scenes'].append(scene_record)
    (output / 'report.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
    (output / 'index.html').write_text('<!doctype html><html lang="en"><meta charset="utf-8">'
        '<meta name="viewport" content="width=device-width,initial-scale=1">'
        '<title>Yoru technical crop comparisons</title><style>'
        'body{margin:24px;background:#0b0d13;color:#ece7dd;font:16px/1.5 system-ui}'
        'figure{margin:24px 0}img{display:block;max-width:100%;height:auto}a{color:inherit}'
        '</style><h1>Technical crop comparisons</h1><p>Processed WebP sources, no upscale. '
        'Each comparison uses the current app placement geometry. These are not Android screenshots. '
        'Click a panel for its actual pixels; side ticks mark the upper quarter.</p>' + ''.join(links) + '</html>\n')
    print(json.dumps({'output': str(output), 'scenes': scene_ids, 'comparisons': len(links),
                      'native_sources_upscaled': False, 'production_inputs_modified': False}, indent=2))


if __name__ == '__main__':
    main()
