# Collection similarity review

Run this during collection review, after the ordinary production validator. It reads processed wallpaper bytes and writes technical comparison reports under `build/reports`; it never changes an artwork, review, metadata record, or approval count.

```sh
python3 tools/production/review_similarity.py
python3 tools/production/review_similarity.py --include-provisional \
  --output build/reports/calibration-similarity
```

Open the resulting `index.html`. `similarity.json` records source hashes, exact-match groups, both neighbor rankings for every selected scene, and the contact-sheet image hashes. The default selects **approved assets only**. The explicit option includes provisional studies with their status visibly labelled. Empty or single-image selections correctly produce no pairs.

## What the measurements mean

- **Encoded SHA-256** identifies byte-for-byte copies.
- **Decoded RGBA SHA-256**, including dimensions, identifies identical decoded pixels even when container metadata differs. It does not equate resized or lossy re-encodings.
- **Whole-frame and lower-region perceptual hashes** each retain 63 median-thresholded low-frequency DCT bits from a 32×32 grayscale analysis image. The lower view omits the upper quarter to reduce the influence of quiet clock space. It does not locate or recognize the subject.
- **RGB-grid difference** reports mean absolute channel difference, on a 0–255 scale, between 8×16 color grids of the lower region. It helps explain a grayscale neighbor with a different palette.

Every scene receives up to three neighbors in each view. Rankings use the corresponding Hamming distance; the other view and then the color difference break ties. There is no weighted quality score and no acceptance threshold. Contact sheets show the union of those candidates, placing exact matches first and then sorting by lower-region, whole-frame, and color difference. `--neighbors 1..20` changes the candidate count; `--contact-pairs 0..100` limits rendered pairs without dropping the JSON rankings.

## Human interpretation is required

A common dark sky, quiet upper quarter, centered silhouette, or similar lantern position can make independently composed scenes look close to these descriptors. Quiet space can extend below the quarter removed by the lower view. Conversely, a crop, mirror, localized change, fine paper texture, or recomposed derivative can look distant. Color and semantic identity are not captured reliably by a grayscale hash. A nearest neighbor is always relative to the selected collection; even completely unrelated images have one when at least two scenes exist.

Use the complete frames in the contact sheets, then inspect the full wallpapers and their subjects, folds, lighting and storytelling. The sheets use frames up to 180 pixels wide, which support composition triage but cannot establish whether folds or material details were reused. The tool makes no approval, rejection, plagiarism, or originality decision. It exits unsuccessfully for invalid input bytes or unsafe output paths, **not for visual similarity**. Exact matches remain visible for review even though the separate production validator may reject them.

The report binds each selected wallpaper to its metadata and inspected-image hash, checks byte count, decodes the WebP, checks dimensions and portrait ratio, and verifies the declared review status. Inputs are checked again before output. Only processed wallpapers are analyzed; masters and existing thumbnails still belong to the full production validator. Contact sheets uniformly downscale complete images without enlargement, crop, or painted overlays. Alpha is composited onto the declared dark backing for perceptual analysis; decoded-pixel hashes preserve alpha.

## Verification

```sh
python3 -m unittest discover -s tools/production -p 'test_similarity.py' -v
```

Fixtures cover identical files, identical pixels in different containers, resized/lossy re-encoding, distinct arrangements sharing the same dark field and palette, explicit study inclusion, changed bytes/reviews/dimensions, concurrent revisions, and read-only output boundaries. Synthetic fixtures are not product artwork or artistic approvals. The implementation uses the existing pinned Pillow installation and Python standard library only.
