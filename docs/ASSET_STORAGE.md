# Offline artwork delivery and repository budget

Reviewed 3 December 2026. Retain regular Git image provenance and offline WebP delivery during calibration. Current evidence does not justify Git LFS, a backend, a delivery service or a recurring cost. Revisit the decision as the actual collection grows; do not reduce artwork quality merely to meet an assumed byte target.

## Measured baseline

The independent measurements are pinned to commit `4351fa5dd14df58f1f0ddfd5d6bd1d09f1113937`. That tree is 24.44 MB; reachable Git objects occupy 27.93 MB compressed locally, and its largest tracked file is 2.21 MB. These are local measurements of a particular complete checkout, not GitHub server-pack or future clone-transfer guarantees. Later commits are outside that snapshot.

At that pinned baseline, approved scenes 013 and 037 use 293,548 and 116,746 bytes respectively for their wallpaper/thumbnail pairs. Provisional scene 001 uses 373,734 bytes and contributes only to size scenarios, not the approved count. The canonical PNGs and native-source backups are excluded from application image packaging.

The measured debug AAB has a 12.38 MB non-image baseline. It contains the earlier 037 image, so it supplies a stated overhead estimate only. It is not a current release artifact or evidence of a complete collection.

| Explicit scenario | Artwork for 366 scenes | With measured debug non-image baseline |
| --- | ---: | ---: |
| Mean of the two approved pairs | 75.08 MB | 87.47 MB |
| Mean of all three measured pairs | 95.65 MB | 108.03 MB |
| Largest measured pair at every scene | 136.79 MB | 149.17 MB |
| Hypothetical 1 MiB wallpaper + 96 KiB thumbnail per scene | 419.76 MB | 432.14 MB |
| Hypothetical 2 MiB wallpaper + 128 KiB thumbnail per scene | 815.53 MB | 827.91 MB |

MB denotes decimal bytes; MiB denotes binary bytes. These are archive-budget models. A two-artwork, dark, sub-full-HD sample cannot forecast the final collection's detail, resolution or colour complexity reliably. Raw AAB size is not the same as device-specific download size, installed storage or bitmap memory.

The subsequent approved061 pair adds289,182 bytes. Its unchanged native master is stored once; that additional sample does not retroactively change the pinned measurements or justify a delivery-service change.

## Retention decisions

Keep each approved master and the exact processed files bound to its review. If a native source is cropped, retain the original when its discarded content or provenance cannot otherwise be faithfully recovered. Scene 037 retains its exact native source and cropped master for that reason. Do not duplicate an unchanged source under two names.

Existing published revisions and evidence remain in history. Record future rejected candidates with their identities, hashes and specific rejection findings; do not routinely commit every unapproved full-resolution attempt.

Generate and actually inspect the required device-aspect previews locally. For routine future artwork, retain their source hashes, focal coordinates, viewport geometry, rendering version and review outcome. Commit a compact comparison when it resolves a material framing dispute; do not automatically add several full-size reproducible PNG panels for every scene. Actual device captures and non-reproducible failure evidence retain their original bytes.

Current-size image-content scenarios reach approximately 0.80–2.39 GB depending on PNG/source retention, revisions and repeated QA panels, before unrelated repository files. This is why master/history retention needs continued measurement even when the application's processed assets are comfortably smaller.

## Review thresholds

Recalculate actual mean/max processed sizes and complete-history footprint after calibration, after each additional 25 approved scenes, and whenever native resolution, encoding or retention changes. Review any individual image above 10 MiB before publishing it; that is an internal review threshold, not a GitHub limit.

GitHub's [large-file guidance](https://docs.github.com/en/repositories/working-with-files/managing-large-files/about-large-files-on-github) warns above 50 MiB, blocks files above 100 MiB, and recommends repositories ideally below 1 GB and strongly below 5 GB. Its separate [repository guidance](https://docs.github.com/en/repositories/creating-and-managing-repositories/repository-limits) lists a 10 GB on-disk recommendation, a 2 GB push limit and activity guidance; these are not a product storage budget or a guarantee of supportability. Open a storage/clone-time review at 500 MB of locally compressed Git or a forecast approaching 5 GB of reachable history. Preserve history; do not force-push a cleanup.

Current [Google Play limits](https://support.google.com/googleplay/android-developer/answer/9859372) use Play-calculated compressed download size: 500 MB for the base module and 4 GB cumulatively for modules plus install-time asset packs. A mobile-data notice appears above 200 MB. Review the download budget at a 150 MB projection; at 400 MB projected/measured compressed base, evaluate verified install-time asset delivery if necessary before scaling further. Those 150/400 MB checkpoints are internal planning thresholds. No asset-pack change is currently justified or implemented.

Before release, measure the complete release bundle with bundletool and verify device-specific download/install sizes in Play Console and on representative devices. Keep offline availability and artistic quality as product requirements. Any material cost or business-model change requires explicit justification and the applicable authorization.

## Evidence

- [Independent review](evidence/asset-storage-review.json)
- [Pinned raw measurements](evidence/asset-storage-measurements.json)

The source Orihon repository was not opened or changed for this storage review. The evidence's current-working-file notes distinguish the pending offline-policy packager change from the pinned Git-size snapshot.
