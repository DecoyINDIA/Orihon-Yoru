# Collection contract — mandate v4

`catalogue/catalogue.json` is the evolving collection, with `schema_version: 2`
and `expected_artworks: 730`. Its `scenes` list describes actual distinct
concepts entering production. It is not prefilled with 730 promised images.
The former complete brief is preserved byte-for-byte in
`catalogue/legacy-366.json` as optional historical inspiration.

Scene IDs are stable zero-padded strings from `001` through `730`. They need not
be contiguous while production is incomplete. A scene has a nonempty `title`,
`subject`, `setting`, `category`, a positive integer `category_id` (legacy digit
strings are accepted), and `leap_day_only: false`. There are no category quotas
or date-exclusive artworks. Titles and IDs are unique. Rejected alternatives
of an existing composition do not receive another completed-art identity.

## Exact asset records

Each `artwork/<id>/metadata.json` contains the matching `scene_id` and `title`,
`status` (`approved` or `provisional`), and `master`, `wallpaper`, and `thumbnail`
records. Each asset record names a file in that directory and records its actual
`width`, `height`, `bytes`, and `sha256`. Record `format` and `mode` when writing
new metadata; the validator compares them with the actual decode. The processed
wallpaper and thumbnail are WebP. The source master remains the original
selected generated file. Native and delivered dimensions are not interchangeable.

New metadata uses `schema_version: 2` and records:

- `generation.native_source_dimensions`: actual original decoded dimensions.
- `generation.master_resized_or_upscaled: false`: a claim verified where a
  separate native source is present, not permission to describe resized output
  as native resolution.
- `focal_point`: two finite numbers between zero and one, reviewed separately
  for each composition.

If a native image is cropped for delivery, retain a `native_source` asset record
and the source bytes. `generation.master_crop_box` must contain exact integer
`[left, top, right, bottom]` coordinates inside that source. The decoded master
must equal those source-crop pixels without resizing. Without a crop record,
a separate native source and master must have identical decoded pixels. Legacy
schema 1 records retain their historical evidence and are not silently rewritten.

## Reviews and packaging

`review.json` names the same scene, explicitly sets
`approved_for_collection_integration`, and binds the inspected files through
`assets[filename].sha256`. Approval requires a reviewer with both
`independent_of_generation: true` and `actual_pixels_inspected: true`. Provisional
studies explicitly withhold collection approval and still require actual pixel
inspection. These fields record work actually performed; they are not a way to
approve an uninspected image automatically.

The validator checks hashes, byte lengths, valid decoding, recorded dimensions,
portrait framing, focal points, exact encoded and decoded duplicates, native
preservation, and gross thumbnail correspondence. The thumbnail check compares
an actual downsampled wallpaper with its declared thumbnail; it does not replace
visual review or establish artistic quality.

Run `validate_production.py` for development integrity and
`validate_production.py --release` for the complete collection gate. Release
requires exactly 730 independently approved, technically valid identities and
rejects provisional images. Debug packaging can explicitly include reviewed
provisional studies; the runtime manifest labels them honestly. Master PNGs and
historical alternatives never enter application image packaging.

Run `review_similarity.py` for perceptual-neighbor triage and inspect actual
images before deciding whether a pair repeats a composition. Small descriptor
distances are not automatic rejection, and large distances do not prove
originality. `preview_crops.py` renders the current application geometry for
9:16, 9:20 and 9:22; those previews are not device screenshots.

Publish reviewed work in batches of 5–10 accepted artworks, with metadata,
reviews, current catalogue and the production ledger. Ordinary technical checks
cannot replace the twelve artistic criteria or physical-display release checks.
