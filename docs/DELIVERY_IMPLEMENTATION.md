# Artwork delivery for the 730-work edition

Implemented 4 December 2026. This supersedes the earlier decision to keep every
production wallpaper in the base module. It preserves the existing offline
runtime and does not introduce a backend, a download service, a Play Core runtime
SDK, an account, tracking, or a recurring hosting cost.

## Why the collection is split

The eleven real packaged wallpapers at this checkpoint contain 13,974,350 bytes.
The two packs contain 6,467,196 and 7,507,154 bytes; base artwork metadata,
thumbnails and policy contain 487,088 bytes. These are raw generated asset
directory measurements, not Google Play download measurements or installed size.
Extending this small sample's wallpaper mean to 730 gives approximately 927 MB,
before thumbnails and application code. It is a sizing scenario, not a prediction
that future artwork will have the same complexity or native resolution.

Google Play's current [size table](https://support.google.com/googleplay/android-developer/answer/9859372)
sets a 500 MB compressed-download base limit, 1.5 GB per asset pack and 4 GB for
all modules plus install-time packs. The same source permits up to 100 packs.
Two packs provide headroom while keeping the runtime and installation model
simple. Measure the complete release using bundletool and Play Console; the
sample arithmetic does not establish compliance.

## Production layout

| Module | Contents |
| --- | --- |
| Base application | Code, fonts, runtime catalogue, all thumbnails, offline privacy policy |
| `yoru_first` | Full wallpaper assets whose stable IDs are 001–365 |
| `yoru_second` | Full wallpaper assets whose stable IDs are 366–730 |

The boundary is a storage partition. It does not define artistic categories,
dates, creative quotas or leap-day behavior. Every installed artwork remains
reachable through the same catalogue and rotation engine.

Both packs use `install-time` delivery. Successful installation includes the
entire collection before first launch. Runtime paths remain
`wallpapers/NNN.webp` and `thumbnails/NNN.webp`; the existing `AssetManager` loader
does not need to know which split contains the file. Google's
[Kotlin/Java integration guide](https://developer.android.com/guide/playcore/asset-delivery/integrate-java)
specifies `AssetManager` access for install-time assets and makes the Play Asset
Delivery library optional for fast-follow/on-demand integration. We do not add
that library for this layout.

Install-time delivery does not reduce the total artwork download. Its
[installation/update free-space overhead](https://developer.android.com/guide/playcore/asset-delivery)
must be tested on representative devices. A standalone base APK from the Play
configuration would omit its packs and is therefore blocked by the build.

## Build modes

AGP exposes `assetPacks` on the application-wide
[ApplicationExtension](https://developer.android.com/reference/tools/gradle-api/9.4/com/android/build/api/dsl/ApplicationExtension),
so separate Gradle invocations select a delivery mode. Standard explicit release
task names select `play`; standard debug commands select `debug`. The optional
`yoruDelivery` property makes the choice explicit. Mixed debug/release invocations
are rejected. Abbreviated or aggregate task requests that fail to identify a
release cannot silently use development assets: the release preparation gate
requires `play` or `standalone`.

### Complete bundled development APK and AAB

```sh
./gradlew -PyoruDelivery=debug :app:assembleDebug :app:bundleDebug
```

The existing debug application ID, debug output locations and explicit
provisional-study behavior remain. Only currently integrated artwork is included;
a development build does not claim the complete production collection. Debug has
no asset-pack references and is installable as an ordinary standalone APK.

### Google Play production AAB

```sh
./gradlew -PyoruDelivery=play :app:bundleRelease
```

`./gradlew :app:bundleRelease` selects the same Play mode. Output is
`app/build/outputs/bundle/release/app-release.aab`.

`prepareReleaseArt` first requires the strict 730-artwork release gate. It then
generates base assets under `app/build/generated/yoruAssets/release` and full
wallpapers in each pack's conventional `src/main/assets` directory. The generated
pack directories are ignored by Git. They are derived from the reviewed artwork,
not separately authored or committed copies. Pack tasks depend on the same
preparation task, preventing packaging before asset generation completes.

### Complete standalone production APK

```sh
./gradlew -PyoruDelivery=standalone :app:assembleRelease
```

Output is `app/build/outputs/apk/release/`. Without publisher signing credentials,
the APK remains unsigned; it must not be described as a signed installable release.
The existing four `YORU_*` signing variables continue to select the owner's
publisher key. No credentials are generated, copied or committed here.

This path requires the same 730 approved artworks and uses a separate
`app/build/generated/yoruAssets/standalone-release` directory containing all
wallpapers, thumbnails, catalogue and policy. Asset packs are not referenced.
Producing a Play bundle from `standalone` mode is blocked, so a large bundled APK
configuration cannot accidentally become the Google Play AAB.

Run the two production commands separately. Their asset inputs and reports are
mode-specific; report paths are `app/build/reports/delivery/play.json` and
`app/build/reports/delivery/standalone.json`.

## Verification and release isolation

`tools/production/delivery_layout.py` verifies the actual generated directories.
It rejects missing, extra, duplicated and misrouted files, incorrect metadata,
and wallpaper or thumbnail checksum mismatches. Every published runtime path
must occur in exactly one module. The release check requires all 730 identities,
approved statuses and the release content mode. The existing source validator
still verifies artwork review and integrity before any packaging begins.

The packager constructs and verifies a complete staging tree before replacing
generated outputs. All output directories are fixed inside the repository. A
copy, validation or source-concurrency failure leaves the previous generated
payload intact. A filesystem failure during final multi-directory replacement
fails the Gradle task and must be recovered by rerunning preparation; no bundle
may proceed after that failure.

For development-only delivery-layout inspection using real available artwork:

```sh
python3 tools/production/prepare_app_assets.py \
  --include-provisional --delivery install-time \
  --output app/build/generated/yoruAssets/delivery-preview/base \
  --report build/reports/delivery/preview-packaging.json

python3 tools/production/delivery_layout.py \
  --base app/build/generated/yoruAssets/delivery-preview/base \
  --first app/build/generated/yoruAssets/delivery-preview/yoru_first/assets \
  --second app/build/generated/yoruAssets/delivery-preview/yoru_second/assets \
  --report build/reports/delivery/preview-layout.json
```

This isolated preview directory is never a Gradle release source. It cannot be
used with `--release` and cannot populate production asset-pack directories.

The recorded [eleven-artwork verification](../assetpacks/evidence/delivery-preview-11.json)
checks both packs and proves that their wallpapers and base thumbnails are
byte-identical to the complete bundled development payload. Both real production
packaging attempts failed on the incomplete 730-artwork gate without creating
release output. `test_delivery.py` adds four regression tests covering routing,
complete standalone parity, tampering and release isolation. Its 730-item case
uses explicitly synthetic test pixels; those pixels are never product artwork,
an artistic review or production progress.

## Remaining verification

The local directory checks do not establish that an AAB has been built or installed.
Hosted Android compilation, a real split install, and Google Play delivery/update
verification remain required. Once the collection and signing prerequisites are
complete:

```sh
java -jar bundletool-all.jar validate --bundle=app/build/outputs/bundle/release/app-release.aab
java -jar bundletool-all.jar build-apks \
  --bundle=app/build/outputs/bundle/release/app-release.aab \
  --output=yoru-release.apks --local-testing
java -jar bundletool-all.jar install-apks --apks=yoru-release.apks
```

Use the appropriate owner-provided signing options for final artifact testing.
Verify all 730 wallpaper paths through `AssetManager`, cold launch offline,
wallpaper application, rotation, and an application update retaining preferences.
Inspect the generated AAB to confirm exactly two install-time packs, no wallpaper
duplication in base, and the expected catalogue/thumbnail hashes.

Google's [PAD testing guide](https://developer.android.com/guide/playcore/asset-delivery/test)
states that local testing does not verify Play network behavior or updates.
Internal app sharing or an internal test track must therefore verify real Play
installation and update behavior before release. Play Console access and
publisher signing remain external prerequisites, not completed verification.
