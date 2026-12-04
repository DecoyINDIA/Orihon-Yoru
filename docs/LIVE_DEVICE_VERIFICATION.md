# Real live-wallpaper verification

The isolated API 36 job verifies a real Android picker, installed live Engine, presented buffers and the ordinary daily worker. Its implementation is not a passing device result. Read the exact-commit workflow reports before claiming that a scenario passed.

## Configuration and boundaries

`live` in `.github/workflows/android.yml` downloads the exact debug APK and test APK produced by the same build job. The existing artifact manifest binds both APKs, the debug AAB and the complete device-test plan to the commit. The ordinary API 26/36 smoke suites and API 36 recovery job remain separate.

The live job uses a fresh, disposable API 36 AOSP x86_64 Pixel 2 emulator with a 1080×1920 portrait display. Before installation, the runner selects a real fixed-offset timezone that places the observed device time near noon. It records the original epoch, requested/observed timezone and local hour; it does not change the wall clock. This keeps a destination/ownership scenario from accidentally crossing midnight. Calendar transitions remain the recovery job's responsibility.

The app retains its normal permissions. The probe verifies that privileged wallpaper setters, broad package queries, internal wallpaper reading and broad storage access were not added. It does not adopt a shell permission identity, write history, erase app data, use a fake Engine, or substitute a successful render callback.

Android's ordinary live picker performs the component installation. The test uses accessibility nodes identified by the actual picker resource ID and localized destination string. An unavailable or changed picker fails with the retained UI hierarchy and screenshots; there is no hidden-setter fallback.

## Scenario

Three distinct, available catalogue artworks establish different daily, held-Home and manual-Lock identities. The probe first applies the daily artwork manually to Lock, requires a positive platform ID and matching persisted ownership, and then applies the distinct held artwork to Home. That exact Lock ID must survive Home setup and Home-only live selection. Both setup actions use the ordinary manual apply path and consume no annual or cycle draws. No generated test artwork is installed. The small solid bitmap used for the final outside replacement represents an external platform change and is not collection content.

| Observation | Required evidence |
| --- | --- |
| Before picker | Fresh annual/cycle state; explicitly established static Lock and Home; positive Lock ID matches persisted ownership and survives Home setup; zero daily draws |
| Picker preview and destination dialog | Actual screenshots and hierarchy; a fresh Yoru preview buffer is presented while the prior static Home ID/component remain installed, then preview leaves history bytes unchanged |
| Installed Home live wallpaper | Own Home component, real post-confirmed held scene, no pending journal, zero daily draws, exact independently established Lock ID and persisted ownership preserved |
| Manual Lock change | Accepted Lock ID; live Home retains its distinct scene after a newly presented buffer |
| Automatic daily Lock rotation | Static Lock receives the daily scene, then enabled rotation reaches a future OS-backed request; live Home still holds its earlier scene after a newly presented buffer while automatic rotation remains enabled; exactly one annual/cycle draw |
| Explicit Today applied to live Home | Real post commits the daily scene and consumes the pending request; no extra annual draw |
| Automatic live rotation enabled | Future WorkManager request binds to the OS JobScheduler WorkSpec UUID and generation |
| Outside Home replacement | Home Engine is hidden first; normal `WallpaperManager.setBitmap` bypasses the repository; platform confirms the different static ID |
| Ordinary worker detects replacement | A newly executed `RotationWorker` pauses rotation; outside ID, annual ledger and cycle remain unchanged; no unfinished daily work or pending transaction |

The excluded-Home check explicitly runs with automatic rotation enabled. Rotation is then disabled before the separate explicit Today-to-Home request. The outside-change phase later requires rotation still enabled before the new worker is enqueued. If another legitimate callback pauses it first, the scenario fails instead of attributing that pause to the worker.

## Frame proof and asynchronous work

`live_owned` records confirmed installation before the first draw. It is not presentation evidence. The scenario requires `live_scenes` and `last_live`, which production writes only after a successful non-preview post and metadata confirmation.

For destination-hold checks, an unchanged old record alone is insufficient. The test requests an ordinary production refresh, records a monotonic timestamp, and reads SurfaceFlinger's actual layer inventory and frame timestamps. It follows the alive buffer layer's ancestry to the Yoru service window and requires a single matching `Wallpaper BBQ wrapper` layer. Ambiguous preview/installed layers remain pending. Unknown formats, duplicate identities and cyclic ancestry fail.

The accepted frame must have positive, completed ready/presentation timestamps at or after the request. Zero, negative and unsignaled `Long.MAX_VALUE` timestamps cannot pass. The test then crosses the repository mutex through its normal `refresh()` operation before checking the held-scene state, so a successful post's state commit cannot remain in flight behind the assertion.

All frame observations and raw dumps remain in the artifact. The probe does not clear SurfaceFlinger history. These timestamps establish a newly completed buffer, not a performance benchmark or a claim that every physical display scanned out identical pixels.

The preview check uses the same presentation observation with a timestamp taken before launching the picker. It verifies that the picker remains foreground and the prior static Home wallpaper remains installed, then crosses the repository mutex before comparing saved history. The presence of the picker's Set button alone cannot establish that a preview frame ran.

History observations read the committed base file directly and validate its envelope checksum. They never create a separate `AtomicFile` reader: Android 16's `AtomicFile.openRead()` can delete an active `.new` file or restore a legacy backup. A separate polling reader could therefore interfere with the production writer. Plain base-file reads observe the complete old or new inode across the production atomic rename; a missing file fails. The retained independent Robolectric interleaving reproduces the observer interference and confirms that the plain read leaves the writer's staging file intact.

`UiAutomationConnection` executes a String command using `Runtime.exec(String)`, which does not interpret shell quoting. Read-only dumps therefore use the public `executeShellCommandRw("sh")` API and write the quoted command to the shell's stdin. This preserves the spaces in the actual surface name. It does not grant shell permissions to the application.

## Evidence gates

`tools/ci/run_live_probe.sh` retains the existing strict pre-install and post-run health checks, continuous all-buffer log capture, boot identity, raw instrumentation protocol and exact test identities. It adds a separate live-evidence gate. JUnit success, evidence retrieval/integrity and system health must all pass.

The live plan contains one real scenario and one pure parser guard. The latter is explicitly a fixture, not an additional live-device scenario. The normal smoke selector excludes both; neither suite may hide skipped, missing or unexpected tests behind an optimistic summary.

The host verifier requires all eleven ordered capture phases, complete portrait PNG framing, checksummed schema 3 history, matching per-file hashes, all frame-attempt records and the claimed completed timestamps in their raw OS dumps. Its synthetic unit fixtures prove integrity rejection only. They are never retained or described as actual device screenshots.

On failure, the job uploads the observations reached so far, raw logs, final screen, package/memory information and separate driver, health, pull and evidence outcomes. Missing observations fail the scenario. There is no retry loop that discards failed attempts.

## Scope still requiring separate evidence

This scenario starts with explicitly established independent static surfaces. It does not establish fresh-default or zero-ID Lock behavior, physical-device or OEM behavior, API 34/35 execution, two independent live engines, a shared Home/Lock live engine, midnight scheduling, reboot recovery, release performance or the complete 730-artwork release. The separate recovery suite retains its own timezone/reboot requirements. API 26–33 compatibility rendering remains distinct from supported API 34+ daily live rotation.

## Primary references

- [WallpaperManager component visibility and metadata APIs](https://developer.android.com/reference/android/app/WallpaperManager#getWallpaperInfo())
- [UiAutomation public shell input/output API](https://developer.android.com/reference/android/app/UiAutomation#executeShellCommandRw(java.lang.String))
- [Android 16 UiAutomationConnection command execution](https://android.googlesource.com/platform/frameworks/base/+/android-16.0.0_r3/core/java/android/app/UiAutomationConnection.java)
- [Android 16 AtomicFile read and rename behavior](https://android.googlesource.com/platform/frameworks/base/+/android-16.0.0_r3/core/java/android/util/AtomicFile.java)
- [Android 16 live wallpaper picker](https://android.googlesource.com/platform/packages/wallpapers/LivePicker/+/android-16.0.0_r3/src/com/android/wallpaper/livepicker/LiveWallpaperPreview.java)
- [Android 16 WallpaperService window and buffer construction](https://android.googlesource.com/platform/frameworks/base/+/android-16.0.0_r3/core/java/android/service/wallpaper/WallpaperService.java)
- [Android 16 SurfaceFlinger dump entry points](https://android.googlesource.com/platform/frameworks/native/+/android-16.0.0_r3/services/surfaceflinger/SurfaceFlinger.cpp)
- [Android 16 requested-layer identity format](https://android.googlesource.com/platform/frameworks/native/+/android-16.0.0_r3/services/surfaceflinger/FrontEnd/RequestedLayerState.cpp)
- [Android 16 layer frame statistics](https://android.googlesource.com/platform/frameworks/native/+/android-16.0.0_r3/services/surfaceflinger/Layer.cpp)

Selected source hashes, local validation scope and independent review findings accompany the milestone in the [implementation review summary](evidence/public-live-milestone/implementation-review-summary.json). This summary does not replace exact-commit device results.
