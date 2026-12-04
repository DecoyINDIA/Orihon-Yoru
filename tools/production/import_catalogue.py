#!/usr/bin/env python3
"""Reproduce the historical 366-scene brief; it is optional inspiration under v4."""
from __future__ import annotations

import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re


ROW = re.compile(r"^(\d{3})(?: \(Leap-Day Only\))?\t")
EXPECTED_IDS = [f"{i:03d}" for i in range(1, 367)]


def parse(source: Path) -> dict:
    raw = source.read_bytes()
    lines = raw.decode("utf-8-sig").splitlines()
    scenes = []
    for index, line in enumerate(lines):
        match = ROW.match(line)
        if not match:
            continue
        fields = line.split("\t")
        if len(fields) != 8:
            raise ValueError(f"Line {index + 1}: expected 8 columns, found {len(fields)}")
        raw_id, category, title, subject, composition, palette, setting, citation = fields
        category_match = re.fullmatch(r"(\d{2}) (.+)", category)
        if not category_match:
            raise ValueError(f"Line {index + 1}: malformed category {category!r}")
        if citation.strip() and citation.strip() != "—":
            labels = [citation.strip()]
        elif not citation.strip():
            labels = []
            for next_line in lines[index + 1:]:
                if not next_line.strip() or ROW.match(next_line):
                    break
                labels.append(next_line.strip())
        else:
            labels = []
        scenes.append({
            "id": match.group(1),
            "category_id": category_match.group(1),
            "category": category_match.group(2),
            "title": title,
            "subject": subject,
            "composition": composition,
            "palette_and_light": palette,
            "setting": setting,
            "setting_kind": "real" if setting.startswith("Real — ") else "imagined",
            "source_labels": labels,
            "source_line": index + 1,
            "leap_day_only": "Leap-Day Only" in raw_id,
        })
    ids = [scene["id"] for scene in scenes]
    counts = Counter(scene["category_id"] for scene in scenes)
    if ids != EXPECTED_IDS:
        raise ValueError("IDs must appear exactly once in sequential order 001–366")
    if len({s["title"] for s in scenes}) != 366:
        raise ValueError("Scene titles must be unique")
    if set(counts) != {f"{i:02d}" for i in range(1, 62)} or set(counts.values()) != {6}:
        raise ValueError("Expected 61 categories with six scenes each")
    if [s["id"] for s in scenes if s["leap_day_only"]] != ["366"]:
        raise ValueError("Only scene 366 is the leap-day exclusive")
    for scene in scenes:
        if not all(scene[k].strip() for k in ("title", "subject", "composition", "palette_and_light", "setting")):
            raise ValueError(f"Scene {scene['id']} has missing required description")
        if not (scene["setting"].startswith("Real — ") or scene["setting"].startswith("Imagined — ")):
            raise ValueError(f"Scene {scene['id']} has unclassified setting")
    return {
        "schema_version": 1,
        "product": "Orihon Yoru",
        "source": {
            "title": lines[0],
            "original_filename": source.name,
            "sha256": hashlib.sha256(raw).hexdigest(),
            "byte_count": len(raw),
            "library_file_id": "libfile_02a271ed73488191b38ae62f5a14a838",
            "import_notes": [
                "Scene descriptions are preserved verbatim from the supplied catalogue.",
                "Source labels are source-document assertions, not independent factual verification.",
                "The pasted text export contains bibliography domains/titles but no full source hyperlinks.",
                "Scene 366 is an artistic interpretation of the leap-day concept, not an existing physical landmark.",
            ],
        },
        "annual_regular_count": 365,
        "leap_day_id": "366",
        "calibration_scene_ids": ["001", "013", "037", "061", "067", "109", "200", "217", "247", "259", "314", "366"],
        "categories": [{"id": k, "name": next(s["category"] for s in scenes if s["category_id"] == k), "scene_count": counts[k]} for k in sorted(counts)],
        "scenes": scenes,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    current = Path(__file__).resolve().parents[2] / 'catalogue/catalogue.json'
    if args.output.resolve() == current:
        parser.error('The historical importer cannot overwrite the evolving v4 collection. Use catalogue/legacy-366.json.')
    manifest = parse(args.source)
    args.output.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({
        "output": str(args.output.resolve()),
        "scenes": len(manifest["scenes"]),
        "categories": len(manifest["categories"]),
        "regular_scenes": manifest["annual_regular_count"],
        "leap_day_id": manifest["leap_day_id"],
        "source_sha256": manifest["source"]["sha256"],
        "approved_artwork_count": 0,
    }))


if __name__ == "__main__":
    main()
