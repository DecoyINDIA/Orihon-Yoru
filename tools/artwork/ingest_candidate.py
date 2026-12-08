#!/usr/bin/env python3
"""Preserve a generated native PNG and make reviewable, unapproved derivatives.

This tool never grants artistic approval, upscales a master, alters composition,
adds a catalogue entry or replaces an existing artwork. Review happens separately.
"""
from __future__ import annotations
import argparse
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import tempfile
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]


def record(path: Path) -> dict:
    with Image.open(path) as image:
        image.load()
        return {"file": path.name, "width": image.width, "height": image.height,
                "mode": image.mode, "format": image.format,
                "bytes": path.stat().st_size,
                "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}


def reject_symlinks(path: Path) -> None:
    if any(part.is_symlink() for part in (path, *path.parents)):
        raise ValueError(f"Symbolic-link paths are not accepted: {path}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("scene_id", type=int)
    parser.add_argument("title")
    parser.add_argument("--concept", required=True)
    parser.add_argument("--prompt", type=Path, required=True)
    parser.add_argument("--attempt", type=int, default=1,
                        help="Actual generation attempt number for this artwork")
    parser.add_argument("--focal", type=float, nargs=2, default=[.5, .5])
    args = parser.parse_args()
    if not 1 <= args.scene_id <= 730 or not all(0 <= x <= 1 for x in args.focal):
        parser.error("scene_id must be 1..730 and focal coordinates 0..1")
    if args.attempt < 1 or not args.title.strip() or not args.concept.strip():
        parser.error("Attempt must be positive and title/concept must be nonempty")
    sid = f"{args.scene_id:03d}"
    folder = ROOT / "artwork" / sid
    source = args.source.expanduser().absolute()
    prompt = args.prompt.expanduser().absolute()
    try:
        for path in (source, prompt, folder):
            reject_symlinks(path)
        if not source.is_file() or not prompt.is_file():
            parser.error("Source PNG and prompt must both be existing regular files")
        if folder.exists():
            parser.error("Refusing to replace an existing artwork or candidate directory")
        source_bytes = source.read_bytes()
        prompt_bytes = prompt.read_bytes()
        if not prompt_bytes.decode("utf-8").strip():
            parser.error("Prompt must contain readable UTF-8 text")
    except (OSError, ValueError) as error:
        parser.error(str(error))

    # Prepare every byte before installing the candidate directory. A failure must
    # not leave a half-written master that makes the next safe retry impossible.
    staging = None
    claimed_folder = False
    try:
        with Image.open(io.BytesIO(source_bytes)) as native:
            native.load()
            if native.format != "PNG" or native.mode not in ("RGB", "RGBA") or getattr(native, "n_frames", 1) != 1:
                parser.error("Expected one original generated RGB/RGBA PNG frame")
            if abs(native.width / native.height - 9 / 20) >= .005:
                parser.error("Native composition needs an explicit separate crop review")
            folder.parent.mkdir(parents=True, exist_ok=True)
            staging = Path(tempfile.mkdtemp(prefix=f".candidate-{sid}-", dir=folder.parent))
            (staging / "master.png").write_bytes(source_bytes)
            (staging / "prompt.txt").write_bytes(prompt_bytes)
            color_profile = {"icc_profile": native.info["icc_profile"]} if native.info.get("icc_profile") else {}
            native.save(staging / "wallpaper.webp", format="WEBP", lossless=True, method=6, exact=True, **color_profile)
            with native.copy() as thumb:
                thumb.thumbnail((360, 800), Image.Resampling.LANCZOS)
                thumb.save(staging / "thumbnail.webp", format="WEBP", quality=95, method=6, **color_profile)
            with Image.open(staging / "wallpaper.webp") as decoded, native.convert("RGBA") as original_rgba, decoded.convert("RGBA") as delivered_rgba:
                if original_rgba.tobytes() != delivered_rgba.tobytes():
                    raise ValueError("Lossless wallpaper pixels changed")
        assets = {kind: record(staging / filename) for kind, filename in
                  (("master", "master.png"), ("wallpaper", "wallpaper.webp"), ("thumbnail", "thumbnail.webp"))}
        timestamp = datetime.now(timezone.utc).isoformat()
        metadata = {"schema_version": 2, "scene_id": sid, "title": args.title,
                    "concept": args.concept, "status": "provisional", "created_at_utc": timestamp,
                    "focal_point": args.focal,
                    "generation": {"tool": "built-in image_gen", "attempts": args.attempt,
                                   "native_resolution": True,
                                   "native_source_dimensions": [assets["master"]["width"], assets["master"]["height"]],
                                   "master_resized_or_upscaled": False,
                                   "prompt_files": ["prompt.txt"]},
                    "encoding": {"wallpaper": "lossless WebP; decoded pixels identical to native master",
                                 "thumbnail": "LANCZOS fit within 360x800; WebP quality95",
                                 "artistic_approval": "pending independent exact-derivative review"},
                    "publication": {"status": "local_candidate", "remote_commit": None}, **assets}
        (staging / "metadata.json").write_text(json.dumps(metadata, indent=2) + "\n")
        reject_symlinks(folder)
        # Windows rename fails if the destination exists. On POSIX, claim the
        # name first since rename can replace an existing empty directory.
        if os.name != "nt":
            folder.mkdir(exist_ok=False)
            claimed_folder = True
        staging.rename(folder)
        staging = None
        print(json.dumps({"scene_id": sid, "status": "provisional", "assets": assets}, indent=2))
    finally:
        if staging is not None:
            shutil.rmtree(staging, ignore_errors=True)
            if claimed_folder:
                try:
                    folder.rmdir()
                except OSError:
                    pass  # Never remove a nonempty directory created by another writer.


if __name__ == "__main__":
    main()
