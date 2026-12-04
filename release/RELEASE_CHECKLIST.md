# Orihon Yoru release checklist

Requirements checked against the linked official documentation on 4 December 2026. Current decision: **not ready for a production release**. The artwork collection is incomplete, signed production artifacts and publisher access are unverified, and device evidence must be produced and inspected. Debug APK/AAB files are development artifacts.

## Product and content gates

- [ ] `python tools/production/validate_production.py --release` passes with exactly 730 independently approved, distinct artworks and a complete validated collection manifest.
- [ ] Every approved artwork belongs to a verified batch of 5–10 accepted pieces with verified remote binaries. Replacement history and rejection evidence remain in the ledger.
- [ ] Every focal subject passes the four origami-first gates at native and thumbnail size. Review collection diversity rather than treating asset count as artistic completion.
- [ ] Verify final wallpaper quality on representative displays and launcher crops. Current reviewed masters are 841 × 1870 except scene 037's documented 810 × 1800 crop; source and final dimensions are recorded per artwork. Do not claim native full-HD, 1440p or 4K quality.
- [ ] Confirm complete offline availability from a clean install with networking unavailable. The application packages approved wallpaper/thumbnail WebPs and catalogue data; masters are production source assets.
- [ ] Complete all-calendar simulations, leap years, full-collection reachability, per-surface ownership, clock rollback, corrected-year, timezone/DST, process restart, reboot and uncertain-apply recovery verification.
- [ ] Verify static Home, Lock and Both actions and the Android live-wallpaper picker on supported devices. Check unsupported/managed-device refusal and changes made by another wallpaper app.
- [ ] Exercise exclusively dark app surfaces under a light system theme, onboarding, previews, dialogs, empty/error states, text scaling, accessibility and disabled animations. System picker appearance is controlled by Android.
- [ ] Measure startup, decoding/apply latency, peak memory, scroll/frame behaviour and background battery impact on representative hardware. Instrumented emulator point samples alone are not a performance profile.

Automatic static rotation is scheduled using persistent, inexact work. Doze and manufacturer restrictions can delay execution; a force-stopped application cannot promise automatic recovery before the user interacts with it. Explain these platform limits accurately instead of promising an exact midnight switch. Official references: [WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent-work), [Doze](https://developer.android.com/training/monitoring-device-state/doze-standby), and [Android 15 stopped-state changes](https://developer.android.com/about/versions/15/behavior-changes-all#stopped-state).

## Build, security and delivery gates

- [ ] Reproduce the build from a clean checkout using the checksummed Gradle 9.6.0 wrapper, JDK 21, SDK 37.1, build-tools 36.0.0 and pinned Python requirements.
- [ ] Pass core tests, Android unit tests, lint and the actual instrumentation suite. Preserve report artifacts and inspect the real screenshots; a configured CI workflow is not a passing result.
- [ ] Inspect the final release dependency graph, merged manifest, exported components, backup configuration, runtime permissions and APK contents. Resolve the remaining items in `PLAY_DECLARATIONS.md`.
- [ ] Build the final **release** APK and AAB with the complete collection. Record commit, toolchain, artifact sizes, SHA-256 hashes, certificate fingerprints and verification commands.
- [ ] Supply the independent Yoru signing material through a secure publisher-controlled mechanism. The project requires the complete set `YORU_KEYSTORE`, `YORU_KEYSTORE_PASSWORD`, `YORU_KEY_ALIAS` and `YORU_KEY_PASSWORD`; never commit their values or Orihon's keys.
- [ ] Enrol/configure Play App Signing and register the upload certificate. Verify APK signatures and validate the upload-signed AAB with bundletool. A debug certificate is not a production upload identity.
- [ ] Install APKs derived from the actual AAB on representative phones; compare installed assets and behaviour with the audited release candidate.
- [ ] Inspect all packaged native libraries, including transitive dependencies, and test a 16 KB page-size environment. Kotlin-only application source does not prove that every dependency is native-free.
- [ ] Measure compressed download size with bundletool and confirm it in Play Console. Keep the base module below its limit; validate both install-time packs, the complete standalone APK, clean installation and update behaviour.

Google Play currently requires new phone apps and updates to target API 36 or later; the configured target is 36. See [target API policy](https://support.google.com/googleplay/android-developer/answer/11926878). [App signing documentation](https://developer.android.com/studio/publish/app-signing) explains upload-key signing and Play App Signing. The current [16 KB guidance](https://developer.android.com/guide/practices/page-sizes) identifies 1 February 2027 as the update enforcement date for unsupported packages; verify compatibility before this product's first release.

The current [size limits](https://support.google.com/googleplay/android-developer/answer/9859372) are based on compressed download size: a 500 MB base module, 1.5 GB individual asset packs and 4 GB combined modules/install-time assets. A download above 200 MB can show a mobile-data warning. Raw repository or AAB size is not the final Play measurement.

## Store and publisher gates

- [ ] Verify the publisher's Play Console access, developer identity and contact email; reserve/confirm `com.orihon.yoru` before uploading. Package names are permanent: [create and set up an app](https://support.google.com/googleplay/android-developer/answer/9859152).
- [ ] Confirm account-specific production eligibility. For applicable personal accounts created after 13 November 2023, complete the required closed test with at least 12 opted-in testers for 14 continuous days, then obtain production access. The account's status is presently unknown: [testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465).
- [ ] Confirm distribution pricing, countries and support contacts. If the publisher chooses paid distribution, verify the required merchant/tax setup. No price, payment model, subscription or merchant configuration has been introduced or submitted.
- [ ] Publish the policy in `PRIVACY_POLICY.md` at a public HTTPS webpage and link it from both the app and Play listing. Verify it without authentication on mobile.
- [ ] Complete Data safety, ads, app access, target audience, content-rating and applicable permission declarations against the final release. These inputs are prepared, not submitted or approved.
- [ ] Prepare accurate title, short description and full description. Do not advertise unfinished artwork, exact midnight reliability, unverified image resolution, awards, rankings or affiliation with OpenAI.
- [ ] Validate the 512 × 512 RGBA PNG icon and 1024 × 500 non-alpha feature graphic. Capture 2–8 genuine phone screenshots, including the requested 9:16 portrait or 16:9 landscape format, with each side 320–3840 px and each file at most 8 MB. Recheck [preview asset requirements](https://support.google.com/googleplay/android-developer/answer/9866151) before upload.
- [ ] Replace development screenshots only with captures of the actual release candidate. The CI Pixel 2 profile uses a native 1080 × 1920 display; no fabricated UI or unavailable scenes should appear.
- [ ] Review Play pre-launch reports, resolve release blockers, complete staged/internal testing as applicable, and archive the publisher's final release decision and externally verified production artifact identifiers.

## Evidence and unresolved dependencies

Repository production records remain authoritative for changing counts and commits. CI uploads debug packages, unit/lint reports and, only after a successful device run, actual display captures and metadata. This checklist does not certify that any pending test has run.

Outstanding external requirements include authenticated Play Console access, account eligibility, a public publisher contact, a publisher distribution/pricing decision and any applicable merchant configuration, secure Yoru signing credentials, privacy-page publication and representative physical-device testing. Collection completion and remaining engineering verification are internal work, not external permissions to invent or bypass.
