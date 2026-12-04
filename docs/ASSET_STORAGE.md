# Offline artwork delivery and repository budget

Current direction, 4 December 2026: [YORU-MASTER-004](MASTER_004.md) supersedes the earlier 366-scene budget and fixed calibration sequence. The 730-artwork edition uses two install-time wallpaper packs, base thumbnails/catalogue, and a separate complete standalone APK path; see [the implemented delivery layout and its remaining verification](DELIVERY_IMPLEMENTATION.md). Production assets remain gated on all 730 approved artworks. No backend or recurring hosting cost has been introduced.

The measurements below were reviewed on 3 December 2026 and remain historical evidence for their stated snapshots. Their earlier size scenarios do not replace the current delivery decision or establish a completed release. Retain regular Git image provenance and image fidelity while monitoring the growing collection's actual storage requirements.

## Measured baseline

The independent measurements are pinned to commit `4351fa5dd14df58f1f0ddfd5d6bd1d09f1113937`. That tree is 24.44 MB; reachable Git objects occupy 27.93 MB compressed locally, and its largest tracked file is 2.21 MB. These are local measurements of a particular complete checkout, not GitHub server-pack or future clone-transfer guarantees. Later commits are outside that snapshot.

At that pinned baseline, approved scenes 013 and 037 use 293,548 and 116,746 bytes respectively for their wallpaper/thumbnail pairs. Provisional scene 001 uses 373,734 bytes and contributes only to size scenarios, not the approved count. The canonical PNGs and native-source backups are excluded from application image packaging.

The measured debug AAB has a 12.38 MB non-image baseline. It contains the earlier 037 image, so it supplies a stated overhead estimate only. It is not a current release artifact or evidence of a complete collection.

| Historical scenario | Artwork for the former 366-scene target | With measured debug non-image baseline |
| --- | ---: | ---: |
| Mean of the two approved pairs | 75.08 MB | 87.47 MB |
| Mean of all three measured pairs | 95.65 MB | 108.03 MB |
| Largest measured pair at every scene | 136.79 MB | 149.17 MB |
| Hypothetical 1 MiB wallpaper + 96 KiB thumbnail per scene | 419.76 MB | 432.14 MB |
| Hypothetical 2 MiB wallpaper + 128 KiB thumbnail per scene | 815.53 MB | 827.91 MB |

MB denotes decimal bytes; MiB denotes binary bytes. These are archive-budget models. A two-artwork, dark, sub-full-HD sample cannot forecast the final collection's detail, resolution or colour complexity reliably. Raw AAB size is not the same as device-specific download size, installed storage or bitmap memory.

The subsequent approved 061 pair adds 289,182 bytes. Its unchanged native master is stored once; that additional sample does not retroactively change the pinned measurements or justify a delivery-service change.

## Six-scene encoding review

The later [six-scene measurements](evidence/asset-delivery-six-measurements.json) capture the exact 001, 013, 037, 061, 067 and 259 image pairs before 001's lossless revision. Their 18 asset hashes match the individually published six-scene tree at `d3d7875ef8633d96236d8997623649e54973359b`. The original measurement records 067's then-provisional status; it is a size sample, not a retroactive approval claim.

Those six pairs occupied 2,057,024 bytes at that snapshot. Encoding the four images whose fine dark fields showed visible compression loss (001, 013, 037 and 061) losslessly would bring the six-pair total to 6,639,564 bytes. The 067 wallpaper was already lossless; 259 retained its encoding after targeted review. Thumbnails were unchanged. All four candidate lossless encodings were measured in memory against the exact native masters. Those measurements do not establish artistic approval of the candidate revisions.

| Historical six-scene scenario | Image payload for the former 366-scene target | Including the stated older debug overhead |
| --- | ---: | ---: |
| Selective encoding sample mean | 405.01 MB | 417.41 MB |
| Five lossless wallpaper mean plus six-thumbnail mean | 476.80 MB | 489.19 MB |
| Largest measured candidate pair at every scene | 564.45 MB | 576.84 MB |

These are arithmetic scenarios from six selected scenes, not forecasts or Play download measurements. The 12.40 MB non-image addition belongs to a pinned older debug archive; actual release code, packaging and device splits will differ. Native resolution and future image complexity remain material unknowns. The [root review](evidence/asset-delivery-six-root-review.json) checks the original hashes and arithmetic without rewriting the earlier evidence. It also records the later individually verified 001 revision at `18db7e6eaeca0147005bcbe46290c48ef350d809`, where the six image pairs occupy 3,177,332 bytes.

The selective scenario crossed the 400 MB internal review threshold. The earlier instruction to complete a fixed 12-scene calibration before scaling is superseded by YORU-MASTER-004. Continue measured production batches of 5–10 accepted artworks while preserving image fidelity; the current two-pack architecture is documented in [DELIVERY_IMPLEMENTATION.md](DELIVERY_IMPLEMENTATION.md).

The earlier fallback evaluation considered one install-time asset pack. The implemented 730-artwork layout instead uses two packs for full wallpapers, with catalogue, thumbnails, policy and code in base. Google's [Kotlin/Java guide](https://developer.android.com/guide/playcore/asset-delivery/integrate-java) documents launch-time access through `AssetManager`; a complete split installation still requires verification. Install-time delivery preserves first-launch offline availability after successful installation, but does not reduce total payload and adds installation/update storage requirements. The complete standalone APK path remains required; a bare base APK is not the full application. [Local bundletool testing](https://developer.android.com/guide/playcore/asset-delivery/test) must be followed by actual Play install/update testing before release.

## Retention decisions

Keep each approved master and the exact processed files bound to its review. If a native source is cropped, retain the original when its discarded content or provenance cannot otherwise be faithfully recovered. Scene 037 retains its exact native source and cropped master for that reason. Do not duplicate an unchanged source under two names.

Existing published revisions and evidence remain in history. Record future rejected candidates with their identities, hashes and specific rejection findings; do not routinely commit every unapproved full-resolution attempt.

Generate and actually inspect the required device-aspect previews locally. For routine future artwork, retain their source hashes, focal coordinates, viewport geometry, rendering version and review outcome. Commit a compact comparison when it resolves a material framing dispute; do not automatically add several full-size reproducible PNG panels for every scene. Actual device captures and non-reproducible failure evidence retain their original bytes.

The historical image-content scenarios reached approximately 0.80–2.39 GB depending on PNG/source retention, revisions and repeated QA panels, before unrelated repository files. These are not current 730-artwork estimates. Master/history retention needs continued measurement alongside the application's processed assets.

## Review thresholds

Recalculate actual mean/max processed sizes and complete-history footprint after each additional 25 approved artworks and whenever native resolution, encoding or retention changes. Review any individual image above 10 MiB before publishing it; that is an internal review threshold, not a GitHub limit.

GitHub's [large-file guidance](https://docs.github.com/en/repositories/working-with-files/managing-large-files/about-large-files-on-github) warns above 50 MiB, blocks files above 100 MiB, and recommends repositories ideally below 1 GB and strongly below 5 GB. Its separate [repository guidance](https://docs.github.com/en/repositories/creating-and-managing-repositories/repository-limits) lists a 10 GB on-disk recommendation, a 2 GB push limit and activity guidance; these are not a product storage budget or a guarantee of supportability. Open a storage/clone-time review at 500 MB of locally compressed Git or a forecast approaching 5 GB of reachable history. Preserve history; do not force-push a cleanup.

Current [Google Play limits](https://support.google.com/googleplay/android-developer/answer/9859372) use Play-calculated compressed download size: 500 MB for the base module and 4 GB cumulatively for modules plus install-time asset packs. A mobile-data notice appears above 200 MB. The earlier 150/400 MB planning thresholds prompted delivery review; two install-time packs are now implemented as described in [DELIVERY_IMPLEMENTATION.md](DELIVERY_IMPLEMENTATION.md). Their actual release sizes and installation behavior remain unverified. The specific current limits table and [AAB FAQ](https://developer.android.com/guide/app-bundle/faq) agree on 500 MB, despite older 200 MB wording on some general delivery pages.

Before release, measure the complete release bundle with bundletool and verify device-specific download/install sizes in Play Console and on representative devices. Keep offline availability and artistic quality as product requirements. Any material cost or business-model change requires explicit justification and the applicable authorization.

## Evidence

- [Independent review](evidence/asset-storage-review.json)
- [Pinned raw measurements](evidence/asset-storage-measurements.json)
- [Six-scene delivery assessment](evidence/asset-delivery-six-review.md)
- [Six-scene exact decision inputs](evidence/asset-delivery-six-review.json)
- [Independent root verification](evidence/asset-delivery-six-root-review.json)

The source Orihon repository was not opened or changed for this storage review. The evidence's current-working-file notes distinguish the pending offline-policy packager change from the pinned Git-size snapshot.
