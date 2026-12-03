# Six-scene asset-delivery review

## Decision

Keep the current base-asset architecture through the remaining calibration. The four flagged images can be preserved losslessly without an immediate delivery change. If the measured collection approaches or exceeds the base-module budget, the smallest compatible fallback is **one install-time asset pack for full wallpapers**, retaining catalogue, thumbnails, policy and code in base. This is research only; no module or product encoding was changed.

## Measured payload

| Scene | Current wallpaper bytes | Lossless bytes measured in memory | Thumbnail bytes |
|---|---:|---:|---:|
|001|157,306|1,277,614|30,338|
|013|253,722|1,433,240|39,826|
|037|99,186|1,128,882|17,560|
|061|245,606|1,498,624|43,576|
|067|1,031,644|Already lossless|19,458|
|259|97,192|Not changed; retain Q94 candidate|21,610|

The current six wallpaper/thumbnail pairs total **2,057,024 bytes**. Substituting the four in-memory lossless results gives **6,639,564 bytes**, an increase of 4,582,540 bytes. All four decode identically to their masters; no variant files were written. Masters total 10,941,581 bytes and are excluded from app packaging. Scene067 was provisional at this measurement snapshot.

## Projections, not a completed collection

| Explicit 366-scene arithmetic scenario | Images only | Plus pinned debug archive overhead |
|---|---:|---:|
|Selective mean of the six candidates|405.01MB|417.41MB|
|Mean of five lossless wallpapers, plus mean thumbnails|476.80MB|489.19MB|
|Every pair as large as the measured 061 pair|564.45MB|576.84MB|

MB is decimal. The 12,395,322-byte overhead comes from an existing older four-scene debug AAB, SHA`98ca08f7f8dacf6f551fe585724aec3b05031d6ff345179caddbdb2761384222`. It is a stated modelling input, not a current release build. Six selected images cannot forecast all 366: the planned 12-scene calibration is unfinished, and future detail/resolution can change sizes. Raw image/archive bytes are not Play-calculated device downloads.

The raw master-plus-delivery image-tree scenario is **1.072 GB** at the same six-scene mean, before cropped-source backups or historical revisions. That is a repository planning scenario, not measured Git object or clone size. Preserve the current master/history policy and review its existing storage checkpoint at calibration; this research introduces no LFS migration or history rewrite.

## Current primary-source rules

The [central Play limits table](https://support.google.com/googleplay/android-developer/answer/9859372?hl=en) lists a **500 MB compressed base-module limit**, 1.5 GB per asset pack and 4 GB for modules plus install-time packs. The [AAB FAQ](https://developer.android.com/guide/app-bundle/faq) independently confirms the 500 MB base and 4 GB cumulative limits. Play permits up to 100 asset packs; a mobile-data size notice appears above 200 MB. Generic pages still mentioning200MB conflict with the specific current table; they are not used as the base cap here. Play Console calculates the final size; bundletool estimates it.

[Install-time delivery](https://developer.android.com/guide/playcore/asset-delivery) makes packs part of installation and available at launch. It is hosted by Play without a separate CDN. It does not reduce total payload and can require at least twice the pack size in free space during installation/update. Fast-follow/on-demand introduce availability and download states that do not fit the present first-launch offline requirement.

## Conditional implementation impact

The [Kotlin/Java guide](https://developer.android.com/guide/playcore/asset-delivery/integrate-java) supports an asset-pack Gradle module with install-time delivery and `AssetManager` access. Its optional delivery-library step is for fast-follow/on-demand; an install-time-only design need not introduce a runtime downloader. The [bundle format documentation](https://developer.android.com/guide/app-bundle/app-bundle-format) explicitly covers graphically demanding apps as well as games.

The current loader already reads `wallpapers/<id>.webp` through AssetManager. Preserve that API and the hash/approval gates; partition only generated build outputs. Confirm the existing application context resolves the pack in an actual split installation. Keep separate debug/release inputs and all 366 release approvals mandatory.

If a pack is introduced, CI must test the complete AAB split set using [bundletool local asset-delivery testing](https://developer.android.com/guide/playcore/asset-delivery/test), followed by Play internal testing for installation and updates that local tests cannot cover. Verify airplane-mode access, rotation and restart. A bare base APK must never be presented as the complete offline app; retain an explicit fully bundled standalone APK/export path if that deliverable is required.

The selective mean already crosses the repository's 400 MB internal review threshold, so this evaluation is timely. Recalculate after 12 calibration images before choosing architecture. No backend, paid delivery service, new permission, product variant or global storage change was introduced. Exact input hashes, alternatives and source claims are in `asset-delivery-six-review.json`; raw measurements are in `asset-delivery-six-measurements.json`.
