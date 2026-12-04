# Building Orihon Yoru

Run commands from the repository root. The checked-in Gradle wrapper and build
files define the toolchain; no Orihon checkout, source signing key, backend or
image-generation account is needed to build the checked-in content.

## Toolchain

| Component | Verified configuration |
| --- | --- |
| JDK | Full JDK 21; verified with Temurin 21.0.13.1+2 |
| Gradle | Wrapper 9.6.0 with a pinned distribution SHA-256 |
| Android Gradle Plugin / Kotlin | 9.4.1 / 2.4.21 |
| Android SDK platform | `platforms;android-37.1` |
| Android Build Tools | `build-tools;36.0.0` |
| Application SDK range | Minimum 26; target 36 |
| Java/Kotlin bytecode | 17 |
| Python | 3.12; Pillow pinned in `tools/production/requirements.txt` |

Install a JDK, Android SDK command-line tools and Python first. Set `JAVA_HOME`
to the JDK directory, and `ANDROID_HOME` to the SDK directory. Confirm that
`javac`, not only `java`, is installed. For a POSIX shell:

```sh
export JAVA_HOME=/absolute/path/to/jdk-21
export ANDROID_HOME=/absolute/path/to/android-sdk
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
java -version
javac -version
sdkmanager --licenses
sdkmanager 'platform-tools' 'platforms;android-37.1' 'build-tools;36.0.0'
python3 -m venv .venv
. .venv/bin/activate
python3 -m pip install --requirement tools/production/requirements.txt
```

Review and accept the SDK licences through `sdkmanager`. On Windows use the
equivalent environment settings, virtual-environment activation, `sdkmanager.bat`
and `gradlew.bat`. Android Studio should use the same JDK and SDK. Network access
is needed for the initial SDK, Gradle, Maven and Python dependency downloads;
the application itself packages its selected variant's artwork for offline use.

## Validate and build development artifacts

```sh
python3 tools/production/validate_production.py
python3 -m unittest discover -s tools/production -p 'test_*.py' -v
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:bundleDebug :app:compileDebugAndroidTestKotlin \
  --console=plain
```

`preDebugBuild` runs `prepareDebugArt`, which explicitly passes
`--include-provisional` to `tools/production/prepare_app_assets.py`. The script
verifies the inspected image bytes and writes
`app/build/generated/yoruAssets/debug`. This debug configuration includes
provisional calibration studies for engineering checks; it does not approve
their artistic quality. The generated catalogue records separate approved and
provisional counts and a `development_studies` content mode.

The Python packager excludes provisional studies unless that flag is supplied.
Release assets use separate Play and standalone directories and always require
all 730 artworks to be approved. Play bundles use two install-time wallpaper
packs, while a standalone APK bundles the full payload. See
[DELIVERY_IMPLEMENTATION.md](DELIVERY_IMPLEMENTATION.md) for exact paths and checks. A release
build cannot inherit the debug asset directory. Do not edit either generated
directory. Processed WebPs, thumbnails and catalogue metadata are shipped;
masters remain outside the application. Missing artwork has no runtime image
path and is not replaced with a placeholder.

Both variant asset tasks also package the exact UTF-8 bytes of
`release/PRIVACY_POLICY.md` as `assets/privacy-policy.md`. That document is the
single authored policy source; edit it rather than a generated asset. Packaging
rejects a missing, empty or invalid UTF-8 policy and a policy changed during
asset preparation. Both Gradle asset tasks declare the canonical file as an input,
and both Android/content workflows watch policy-only changes.
Settings → Privacy → Read the full privacy policy displays
the packaged text offline using native, selectable, scrollable text. This does
not publish a public policy webpage or submit a Play Console declaration.

| Output | Location |
| --- | --- |
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk` |
| Debug AAB | `app/build/outputs/bundle/debug/app-debug.aab` |
| Core test results | `core/build/test-results/test/` |
| Application unit-test results | `app/build/test-results/testDebugUnitTest/` |
| Lint report | `app/build/reports/lint-results-debug.html` |

The debug application ID is `com.orihon.yoru.debug`; the version has a `-preview`
suffix. Debug APKs and bundles use a local Android debug certificate. They are
development artifacts, not publisher-signed releases.

## Device verification

Use a disposable emulator: the opt-in smoke suite can change its wallpaper.
Wallpaper mutation is restricted to emulators in the test itself. A physical
device run skips that mutation test and must not be counted as wallpaper-apply
verification. The ordinary smoke suite runs separately on API 26 and API 36.
Connect only the disposable test device with ADB. The dark-theme smoke test
requires the system to be in light mode before launch. Select only the three
smoke classes named in the [device test plan](../tools/ci/device-test-plan.json):

```sh
adb devices
adb shell cmd uimode night no
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.orihon.yoru.ArtworkMemorySmokeTest,com.orihon.yoru.YoruDeviceSmokeTest,com.orihon.yoru.YoruGalleryNavigationTest \
  -Pandroid.testInstrumentationRunnerArguments.yoruIsolatedDevice=true \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true
mkdir -p build/device-evidence
adb pull /sdcard/Android/data/com.orihon.yoru.debug/files/screenshots build/device-evidence/
```

This selects the ten ordinary smoke tests. An unfiltered instrumentation run
also discovers the recovery and live probes, whose phases require separate
host orchestration and fresh saved state; do not combine them with smoke tests.
For the CI artifact-bound smoke path, use
[`run_device_tests.sh`](../tools/ci/run_device_tests.sh).

Each additional probe requires its own fresh disposable API 36 emulator and the
same build's verified APK pair, test plan and `device-artifacts.json` staged in
`build/device-inputs`, as prepared by the Android workflow:

- [`run_recovery_probe.py`](../tools/ci/run_recovery_probe.py) performs the real
  timezone changes, reboot and prelaunch state capture. Follow
  [recovery verification](RECOVERY_DEVICE_VERIFICATION.md), including the
  emulator startup option `-timezone Pacific/Kiritimati`.
- [`run_live_probe.sh`](../tools/ci/run_live_probe.sh) owns the actual picker,
  preview/frame observations and outside-replacement scenario. Follow
  [live verification](LIVE_DEVICE_VERIFICATION.md).

Use the host runners to supply their phase arguments and retain their evidence.
Do not run either probe on the emulator used for the ordinary smoke suite.
These commands describe verification procedures, not successful execution.

Actual device results appear in `app/build/outputs/androidTest-results/` and
`app/build/reports/androidTests/`. The smoke suite writes screenshots and device
metadata under the target debug application's directory shown above, not the
instrumentation APK's directory. Compiling the suite does not mean it ran. The
initial local software emulator failed to finish booting; its attempted run
supplies no UI, wallpaper or performance approval.
The later hosted baseline run and its test-selector failure are documented in
[ci-639f42a.json](evidence/ci-639f42a.json). Use fresh device results for revised
test, UI, manifest or asset-gate sources.

## Production gate and signing

```sh
python3 tools/production/validate_production.py --release
./gradlew -PyoruDelivery=play :app:bundleRelease --console=plain
./gradlew -PyoruDelivery=standalone :app:assembleRelease --console=plain
```

`preReleaseBuild` requires all 730 individually reviewed, hash-verified artworks.
An incomplete collection deliberately fails this gate. Do not bypass it to
produce a release-labelled preview.

Release signing reads these four environment variables together:

- `YORU_KEYSTORE`: path to the independent Yoru keystore.
- `YORU_KEYSTORE_PASSWORD`: keystore password.
- `YORU_KEY_ALIAS`: publisher key alias.
- `YORU_KEY_PASSWORD`: key password.

Provide them through a secure local environment or CI secret store. Do not put
credentials in repository files or logs. Partial configuration fails immediately.
If all four are absent, no publisher signing configuration is attached: a
successful unsigned release build would still not be a publishable signed
release. Never reuse or transfer the original Orihon signing material.

Release builds enable R8 and resource shrinking, so release compilation, signing,
installation and device checks must be verified independently when the content
gate passes. Inspect the resulting APK with `apksigner verify --verbose
--print-certs`, and validate the AAB with the official `bundletool validate`.
Neither command proves Google Play acceptance or product readiness.

## Evidence and reproducibility

[android-tests.json](evidence/android-tests.json) records the verified 2026-12-03
debug snapshot: 70 passing tests, 12,785 simulated civil dates, zero lint errors,
22 assessed warnings, source hashes and binary hashes. Those exact binaries
contained scene 001 only; later artwork commits require new builds. Raw JUnit,
lint and build records accompany the report. Independent packaging checks are
in [debug-artifact-review.json](../release/evidence/debug-artifact-review.json).

[responsive-android-build.json](evidence/responsive-android-build.json) records a
later frozen local snapshot with three packaged development studies, responsive
UI changes and revised instrumentation. It preserves 28 rerun application tests,
42 unchanged core test results, zero lint errors and the exact new binary
hashes. Those binaries predate the explicit provisional-content gate and later
UI clipping assertions; they are historical engineering evidence, not artistic
or release approval.

[product-ui-privacy.json](evidence/product-ui-privacy.json) records the later
local policy/feedback integration: exact canonical policy bytes in APK/AAB,
configured Gradle inputs, 46 production/similarity fixtures, 32 host fixtures,
zero lint errors and the compiled seven-case instrumentation scope. Its four
bundled images include the then-provisional scene 001; new policy/feedback
device checks are not inferred from that local build.

Rebuild from an exact commit with the pinned toolchain and preserve its new
reports and hashes. Byte-for-byte reproducibility across different machines has
not been demonstrated. Do not substitute an earlier artifact's evidence for a
new source, dependency, manifest or artwork revision.
