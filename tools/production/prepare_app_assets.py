#!/usr/bin/env python3
"""Package only hash-verified approved images; never substitute source or candidate art."""
from __future__ import annotations
import argparse
import json
import shutil
from pathlib import Path
from validate_production import ROOT, validate


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    report = validate()
    if report['errors']:
        raise SystemExit('\n'.join(report['errors']))
    output = args.output.resolve()
    # Never remove arbitrary supplied paths. This output belongs to the Android build.
    expected = (ROOT / 'app/build/generated/yoruAssets').resolve()
    if output != expected:
        raise SystemExit(f'Output must be the generated Android assets directory: {expected}')
    if output.exists():
        shutil.rmtree(output)
    (output / 'wallpapers').mkdir(parents=True)
    (output / 'thumbnails').mkdir()
    source = json.loads((ROOT / 'catalogue/catalogue.json').read_text())
    approved = set(report['approved_scene_ids'])
    entries = []
    for scene in source['scenes']:
        sid = scene['id']
        entry = {key: scene[key] for key in ('title','category','subject','setting','leap_day_only')}
        entry.update(id=int(sid), category_id=int(scene['category_id']), wallpaper=None,
                     thumbnail=None, focal_x=.5, focal_y=.65, sha256=None)
        if sid in approved:
            folder = ROOT / 'artwork' / sid
            meta = json.loads((folder / 'metadata.json').read_text())
            for kind, dest in [('wallpaper','wallpapers'),('thumbnail','thumbnails')]:
                relative = f'{dest}/{sid}.webp'
                shutil.copyfile(folder / meta[kind]['file'], output / relative)
                entry[kind] = relative
            entry.update(focal_x=meta.get('focal_point',[.5,.65])[0],
                         focal_y=meta.get('focal_point',[.5,.65])[1],
                         sha256=meta['wallpaper']['sha256'])
        entries.append(entry)
    (output / 'catalogue.json').write_text(json.dumps({'schema_version':1,'scenes':entries}, ensure_ascii=False))
    print(f'Packaged {len(approved)} approved wallpapers; {len(entries)} catalogue entries. Masters excluded.')


if __name__ == '__main__':
    main()

