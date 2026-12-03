#!/usr/bin/env python3
"""Reproduce Yoru's vector branding and raster store layout from repository assets.

Requires Pillow and fontTools. No generated or external imagery is fetched.
The wallpaper remains unchanged; the feature graphic uses a documented crop.
"""
from __future__ import annotations

import base64
import hashlib
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw, ImageFont, ImageOps

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "branding"
PLAY = ROOT / "release/google-play/graphics"
FONTS = ROOT / "app/src/main/res/font"
NIGHT = "#0D1018"
PAPER = "#ECE7DD"
MIST = "#A8A4C6"
WARM = "#C8A87B"
ANDROID = "{http://schemas.android.com/apk/res/android}"


def vector_paths(filename: str) -> list[tuple[str, str]]:
    xml = ET.parse(ROOT / "app/src/main/res/drawable" / filename).getroot()
    return [(p.attrib[ANDROID + "pathData"], "#" + p.attrib[ANDROID + "fillColor"][-6:]) for p in xml.findall("path")]


def mark_svg(paths: list[tuple[str, str]], background: bool = False) -> str:
    shapes = (f'<rect width="108" height="108" fill="{NIGHT}"/>' if background else "")
    shapes += "".join(f'<path fill="{c}" d="{d}"/>' for d, c in paths)
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108">' + shapes + '</svg>\n'


def draw_mark(image: Image.Image, paths: list[tuple[str, str]], x: float, y: float, scale: float) -> None:
    draw = ImageDraw.Draw(image)
    for data, color in paths:
        tokens = re.findall(r"[MLZ]|-?\d+(?:\.\d+)?", data)
        index, points = 0, []
        while index < len(tokens):
            command = tokens[index]
            if command in {"M", "L"}:
                if command == "M" and points:
                    draw.polygon(points, fill=color)
                    points = []
                px, py = float(tokens[index + 1]), float(tokens[index + 2])
                points.append((x + px * scale, y + py * scale))
                index += 3
            elif command == "Z":
                if points: draw.polygon(points, fill=color)
                points = []
                index += 1
            else:
                raise ValueError("Unsupported native mark command: " + command)
        if points: draw.polygon(points, fill=color)


def wordmark_parts(size: int) -> list[tuple[str, Path, float]]:
    regular = FONTS / "fraunces_light.ttf"
    italic = FONTS / "fraunces_light_italic.ttf"
    font = ImageFont.truetype(str(regular), size)
    return [("Orihon", regular, 0), ("Yoru", italic, font.getlength("Orihon") + size * .22)]


def wordmark_width(size: int) -> float:
    parts = wordmark_parts(size)
    text, file, offset = parts[-1]
    return offset + ImageFont.truetype(str(file), size).getlength(text)


def outlined_wordmark(size: int, x: float, baseline: float) -> str:
    return f'<g fill="{PAPER}">' + ''.join(
        outlined_text(text, file, size, x + offset, baseline)
        for text, file, offset in wordmark_parts(size)
    ) + '</g>'


def outlined_text(text: str, file: Path, size: int, x: float, baseline: float) -> str:
    paths = []
    with TTFont(file) as font:
        glyphs, cmap = font.getGlyphSet(), font.getBestCmap()
        em = font["head"].unitsPerEm
        pillow_font = ImageFont.truetype(str(file), size)
        scale = size / em
        for index, char in enumerate(text):
            name = cmap.get(ord(char))
            if name is None: raise ValueError(f"Missing glyph for {char}")
            pen = SVGPathPen(glyphs)
            glyphs[name].draw(pen)
            advance = pillow_font.getlength(text[:index + 1]) - pillow_font.getlength(char)
            paths.append(f'<path transform="translate({x+advance:.4f},{baseline}) scale({scale:.6f},-{scale:.6f})" d="{pen.getCommands()}"/>')
    return ''.join(paths)


def raster_wordmark(image: Image.Image, size: int, x: float, baseline: float) -> None:
    draw = ImageDraw.Draw(image)
    for text, file, offset in wordmark_parts(size):
        draw.text((x + offset, baseline), text, font=ImageFont.truetype(str(file), size), fill=PAPER, anchor="ls")


def contrast(a: str, b: str) -> float:
    def luminance(value: str) -> float:
        rgb = [int(value[i:i+2], 16) / 255 for i in (1, 3, 5)]
        linear = [c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4 for c in rgb]
        return sum(c*w for c,w in zip(linear,[.2126,.7152,.0722]))
    first, second = sorted([luminance(a), luminance(b)], reverse=True)
    return (first + .05) / (second + .05)


def promotional_publication(source_metadata: dict) -> dict:
    """Describe prepared derivatives without granting publication approval."""
    source_status = source_metadata['status']
    provisional = source_status == 'provisional'
    return {
        'status': 'provisional_development_asset' if provisional else 'prepared_requires_review',
        'publication_allowed': False,
        'source_scene_id': source_metadata['scene_id'],
        'source_artwork_status': source_status,
        'source_master_sha256': source_metadata['master']['sha256'],
        'governing_owner_commit': source_metadata.get('artistic_reassessment', {}).get('owner_commit'),
        'reason': ('Scene001 artistic approval is reopened. Recalibrate and approve the artwork, '
                   'refresh its promotional derivatives, then independently review the final graphic.'
                   if provisional else
                   'Prepared derivatives require independent promotional review and project release gates; '
                   'source artwork approval does not approve store publication.'),
        'affected_artifacts': ['branding/feature-layout.svg',
                               'release/google-play/graphics/feature-1024x500.png'],
    }


def main() -> None:
    master = ROOT/'artwork/001/master.png'
    source_metadata = json.loads(master.with_name('metadata.json').read_text())
    if hashlib.sha256(master.read_bytes()).hexdigest() != source_metadata['master']['sha256']:
        raise ValueError('Scene001 master differs from its metadata; verify artwork before deriving assets')
    OUT.mkdir(exist_ok=True)
    PLAY.mkdir(parents=True, exist_ok=True)
    (OUT / "previews").mkdir(exist_ok=True)
    native = vector_paths("ic_yoru_mark.xml")
    monochrome = vector_paths("ic_yoru_mono.xml")
    (OUT / "mark.svg").write_text(mark_svg(native))
    (OUT / "mark-on-dark.svg").write_text(mark_svg(native, background=True))
    (OUT / "mark-monochrome.svg").write_text(mark_svg(monochrome))
    word = outlined_wordmark(80, 18, 102)
    word_width = int(wordmark_width(80) + 36)
    (OUT / "wordmark.svg").write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {word_width} 132">{word}</svg>\n')
    logo_content = '<g transform="translate(10,10) scale(1.38)">' + ''.join(f'<path fill="{c}" d="{d}"/>' for d,c in native) + '</g>' + outlined_wordmark(72, 180, 108)
    width = int(180 + wordmark_width(72) + 40)
    for name, background in [('logo-horizontal-dark.svg',True),('logo-horizontal-transparent.svg',False)]:
        backdrop = f'<rect width="{width}" height="170" fill="{NIGHT}"/>' if background else ''
        (OUT/name).write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} 170">{backdrop}{logo_content}</svg>\n')

    # Full square Play icon. Do not bake platform corner masks into the store file.
    icon = Image.new('RGB',(2048,2048),NIGHT)
    draw_mark(icon,native,0,0,2048/108)
    icon = icon.resize((512,512),Image.Resampling.LANCZOS)
    # Play requires a 32-bit PNG. The alpha channel is fully opaque; the store
    # applies its own rounded mask rather than receiving pre-rounded corners.
    icon.convert('RGBA').save(PLAY/'icon-512.png')
    for side in (48,96):
        icon.resize((side,side),Image.Resampling.LANCZOS).save(OUT/f'previews/icon-{side}.png')
    # Illustrative mask checks, not emulator/OEM screenshots.
    for name in ('circle', 'rounded-square'):
        mask = Image.new('L', (432,432), 0)
        draw = ImageDraw.Draw(mask)
        if name == 'circle': draw.ellipse((0,0,431,431),fill=255)
        else: draw.rounded_rectangle((0,0,431,431),radius=96,fill=255)
        preview = Image.new('RGBA',(432,432),(0,0,0,0))
        preview.paste(icon.resize((432,432),Image.Resampling.LANCZOS),(0,0),mask)
        preview.resize((108,108),Image.Resampling.LANCZOS).save(OUT/f'previews/adaptive-{name}-108.png')
    mono = Image.new('RGBA',(432,432),(0,0,0,0))
    draw_mark(mono,monochrome,0,0,4)
    mono.resize((108,108),Image.Resampling.LANCZOS).save(OUT/'previews/monochrome-108.png')

    # Prepared promotional layout. Source status is recorded below; rendering
    # a provisional development artwork does not approve its publication.
    scene = Image.open(master).convert('RGB')
    canvas = Image.new('RGB',(2048,1000),NIGHT)
    art = ImageOps.fit(scene,(1004,1000),method=Image.Resampling.LANCZOS,centering=(.5,.66))
    mask = Image.new('L',art.size,255)
    pixels = mask.load()
    for x in range(160):
        value = round(255 * x / 159)
        for y in range(mask.height): pixels[x,y] = value
    canvas.paste(art,(1044,0),mask)
    # Mark uses the same native path family as the app icon, with intrinsic clear space removed here.
    draw_mark(canvas,native,112-29*2,118-31*2,2)
    raster_wordmark(canvas,142,112,446)
    draw = ImageDraw.Draw(canvas)
    reading = ImageFont.truetype(str(FONTS/'instrument_sans.ttf'),52)
    draw.multiline_text((116,510),'Night worlds,\nfolded in paper.',font=reading,fill=MIST,spacing=16)
    feature = canvas.resize((1024,500),Image.Resampling.LANCZOS)
    feature.save(PLAY/'feature-1024x500.png')
    # Editable layout source embeds the actual derivative; the main wordmark is outlined.
    art_crop = ImageOps.fit(scene,(502,500),method=Image.Resampling.LANCZOS,centering=(.5,.66))
    from io import BytesIO
    buffer=BytesIO();art_crop.save(buffer,'PNG')
    encoded=base64.b64encode(buffer.getvalue()).decode()
    svg=f'''<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 1024 500">
<defs><linearGradient id="edge"><stop offset="0" stop-color="black"/><stop offset=".16" stop-color="white"/></linearGradient><mask id="fade"><rect x="522" width="502" height="500" fill="url(#edge)"/></mask></defs>
<rect width="1024" height="500" fill="{NIGHT}"/>
<image x="522" y="0" width="502" height="500" xlink:href="data:image/png;base64,{encoded}" mask="url(#fade)"/>
<g transform="translate(27,28)">{''.join(f'<path fill="{c}" d="{d}"/>' for d,c in native)}</g>
{outlined_wordmark(71,56,223)}
<g fill="{MIST}">{outlined_text('Night worlds,',FONTS/'instrument_sans.ttf',26,58,282)}{outlined_text('folded in paper.',FONTS/'instrument_sans.ttf',26,58,316)}</g>
</svg>\n'''
    (OUT/'feature-layout.svg').write_text(svg)

    artifacts=[]
    for p in sorted(list(OUT.glob('*.svg'))+list((OUT/'previews').glob('*.png'))+list(PLAY.glob('*.png'))):
        item={'path':str(p.relative_to(ROOT)),'bytes':p.stat().st_size,'sha256':hashlib.sha256(p.read_bytes()).hexdigest()}
        if p.suffix=='.png':
            with Image.open(p) as im:item.update(width=im.width,height=im.height,mode=im.mode)
        artifacts.append(item)
    report={
        'schema_version':1,'artwork_source':'artwork/001/master.png',
        'artwork_sha256':hashlib.sha256(master.read_bytes()).hexdigest(),
        'promotional_publication':promotional_publication(source_metadata),
        'native_artwork_dimensions':list(scene.size),
        'feature_artwork_crop':'Aspect-preserving cover crop, centered horizontally and at 66% of excess vertical extent; original artwork unchanged.',
        'palette_contrast_on_night':{name:round(contrast(color,NIGHT),2) for name,color in [('paper',PAPER),('mist',MIST),('lamplight',WARM)]},
        'artifacts':artifacts,
        'device_mask_validation':'not performed; 48px and 96px files are deterministic size previews, not device screenshots',
        'illustrative_mask_previews':'circle and rounded square; native foreground survives both. OEM adaptive motion and actual launcher rendering remain unverified.',
        'trademark_clearance':'not performed',
        'external_publication':'not performed',
    }
    (OUT/'asset-manifest.json').write_text(json.dumps(report,indent=2)+'\n')
    print(json.dumps(report,indent=2))


if __name__=='__main__':main()
