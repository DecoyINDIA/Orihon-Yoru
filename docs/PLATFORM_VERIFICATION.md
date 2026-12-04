# Platform verification contract

## Verified baseline and remaining scope

Commit `6bed3e088559337eb32aa0e9bbc10e62281276f2` completed the existing API 36
development check: 31 core tests, 36 app unit tests and all ten device tests passed.
The device's before/after health records were healthy and retained the same boot
identity. Exact reports and artifact hashes are in
[`evidence/ci-v4-corrected-gallery.json`](evidence/ci-v4-corrected-gallery.json).
This was a development build with 14 available artworks, not a production release.

The API 26 and recovery checks below are newly implemented coverage. Their source
and host validation must not be described as successful Android execution until
the corresponding hosted run produces its actual evidence.

| Configuration | Purpose | Required result |
| --- | --- | --- |
| API 26, AOSP x86_64, Pixel 2 profile | Exercise the actual minimum supported Android version, including ordinary WorkManager jobs without modern job namespaces | The same ten smoke tests, exact APK inputs, healthy system and real screenshots |
| API 36, AOSP x86_64, Pixel 2 profile | Retain the existing current-platform UI, persistence, wallpaper and ordinary-worker checks | The same ten smoke tests and unchanged health/protocol gates |
| Separate fresh API 36 emulator | Observe real timezone changes and reboot recovery without previous smoke-test history | Baseline plus all four recovery phases, pre-launch OS/history evidence and healthy records for both boots |

All three jobs download the same app APK and test APK from the single build job.
`device-artifacts.json` binds those bytes, the AAB, complete source commit and test
plan. The smoke driver selects exactly `expected_tests`; recovery methods are
declared separately in `recovery_tests` within that same bound plan. The identity
guard accounts for every instrumentation method and prohibits overlap. A skipped
test, incomplete protocol, mismatched artifact, unavailable image or unhealthy
emulator does not pass.

## Real recovery sequence

`tools/ci/run_recovery_probe.py` uses a fresh emulator so it does not have to clear
app data or manufacture saved history. The preparation instrumentation method
enables automatic HOME rotation through the ordinary repository setting and waits
for the real worker to apply an installed, accepted artwork. It never calls the
explicit daily-apply method. It also verifies that the next local day's ordinary
request reached JobScheduler.

The host temporarily disables automatic timezone detection and sets
`Pacific/Honolulu` through the real AlarmManager shell command. It checks that this
command is supported and that the OS timezone actually changed. It then observes:

1. **Same-date deadline movement:** choose `Pacific/Marquesas` or, near its
   midnight, `Pacific/Pago_Pago` using the observed OS clock. Both retain Honolulu's
   civil date while moving the next midnight's UTC instant by 30 or 60 minutes.
   Require unchanged history and a replacement OS job whose positive remaining
   runtime targets the new UTC deadline before launching a verifier. The host
   brackets the OS dump with device UTC timestamps; a one-minute scheduling
   tolerance accommodates request creation and observation, not an exact-time
   delivery claim. This phase detects use of the old timezone's deadline. The
   Honolulu/Kiritimati pair alone differs by 24 hours and cannot detect that bug.
2. **Timezone advance:** change to `Pacific/Kiritimati`, which advances one civil
   day without setting the UTC clock. Before starting a verifier, read the app's
   checksummed history with `run-as` and capture JobScheduler, wallpaper metadata,
   package state, current date, epoch time, timezone and boot identity. Require one
   additional distinct cycle/annual artwork, retained previous history, a new
   committed OS wallpaper ID and a replacement future OS job.
3. **Actual reboot:** close the first boot's health/log segment and issue `adb
   reboot`. Require a different boot identity, completed boot and a new strict
   health baseline. Before reopening the app, require unchanged history and a
   registered future OS job. The verifier then checks actual wallpaper ownership
   and the next local-midnight request.
4. **Timezone rollback:** restore Honolulu through AlarmManager. Before reopening
   the app, require a replacement future job and unchanged annual ledgers and
   collection cycle. Within the same year the complete history stays identical.
   Across New Year, restoring the prior year's already-selected artwork may
   change only the applied artwork, transaction and OS ownership fields. That
   restoration must match the existing prior-year selection and consume no draw.
   After verification, the
   helper disables automatic rotation through its ordinary setting, and the host
   restores the emulator's original timezone settings.

The verifier receives the hash of the already captured history, the registered
OS job ID, WorkSpec UUID and generation, and the independently observed next
midnight deadline. All must still match after application startup. This
prevents `YoruRepository` startup scheduling from hiding a missing background
recovery. The helper checks actual WallpaperManager IDs rather than reading
pre-existing wallpaper pixels.

Each pre-launch state and full job/WorkSpec tuple must remain stable across
successive observations. The
JobScheduler parser accepts only the Registered section, the real Yoru service,
the pinned WorkManager namespace and a positive remaining earliest runtime.
Original minimum latency alone is insufficient because that delay may already
have expired. A completed-job history mention or immediate receiver request is
also insufficient evidence of the next day's schedule.

Android may omit WorkSpec UUIDs from dumpsys while extras remain parcelled. The
host therefore reads the real WorkManager database and any present WAL through
`run-as`, twice, without starting target code. Both complete file sets and hashes
must match, including explicit WAL presence or absence. A changing checkpoint,
missing WAL or failed file read cannot fall back to a base-only database. SQLite
opens only the copied files with `mode=ro` and `query_only`; integrity, foreign-key
and schema failures reject the observation. One ENQUEUED unique daily-work row
must map the WorkSpec UUID/generation to the registered OS job. Visible OS extras
must agree with that mapping. Both source captures, their hashes and queried rows
are retained. These are successive matching file observations, not a claim of an
atomic target-side SQLite backup. Unknown/denied OS output fails with its raw bytes
preserved.

## Health, evidence and boundaries

The existing health assessor remains unchanged. Each intentional boot has a
separate strict baseline, continuous all-buffer log capture and same-boot final
assessment. The deliberate reboot boundary is recorded explicitly; unexpected
reboots, early log-reader exits, ANRs, crashes or corrupt screenshots still fail.
No protected broadcasts are synthesized, no app is force-stopped, no job is
forced to run, and no logs or app history are cleared.

The recovery artifact contains exact input bindings, device API/fingerprint/ABIs,
command exit codes and hashes, per-invocation raw instrumentation and JUnit,
pre-launch history/OS observations, two boot identities, screenshots, both health
segments, and a final `recovery-result.json`. Five instrumentation invocations
exercise two distinct helper methods; they must not be inflated into five unique
new product tests. Host fixture tests validate evidence rejection paths and are
not Android execution results.

Each background-observation phase and reboot wait has a 120-second bound, and
each helper invocation has a 180-second process bound. A shell capability denial,
image-install failure, clock/date boundary crossing, failed boot or unavailable
private debug-file observation is preserved as an explicit limitation/failure;
the harness does not replace it with a synthetic pass.

These checks do not establish exact-midnight delivery, Doze/OEM guarantees,
long-term battery or performance benchmarks, physical-device compatibility, a
16 KB page-size runtime test, signed production artifacts, or a Play install-time
asset-pack installation. Those remain separate release gates.

## Platform references

- [Android implicit-broadcast exceptions](https://developer.android.com/develop/background-work/background-tasks/broadcasts/broadcast-exceptions): boot and timezone changes have documented exceptions to the Android 8.0 manifest broadcast limits. The probe uses actual OS events.
- [AOSP AlarmManager shell implementation](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/apex/jobscheduler/service/java/com/android/server/alarm/AlarmManagerService.java): `set-timezone` calls the system timezone setter; support is also checked on the actual image before use.
- [AOSP JobScheduler dump implementation](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/apex/jobscheduler/service/java/com/android/server/job/JobSchedulerService.java): Registered and completed-job sections are distinct.
- [AOSP namespaced job identity and service fields](https://android.googlesource.com/platform/frameworks/base/+/9c748b5c58dfccad22593c042cb5e5794b0e0984/apex/jobscheduler/service/java/com/android/server/job/controllers/JobStatus.java): the host checks these concrete OS records and preserves the original dump for inspection.
- [AOSP PersistableBundle debug output](https://android.googlesource.com/platform/frameworks/base/+/b79f404eab1d/core/java/android/os/PersistableBundle.java): parcelled extras may expose only their byte size.
- [WorkManager database location](https://android.googlesource.com/platform/frameworks/support/+/dc6c3e320fde5091831af57e58e0b91f7fdf03be/work/work-runtime/src/main/java/androidx/work/impl/WorkDatabasePathHelper.kt) and [schema containing generation-aware SystemIdInfo](https://android.googlesource.com/platform/frameworks/support/+/dd97834aa54671ee1f56d65fa46668b4ffeb57e8/work/work-runtime/src/schemas/androidx.work.impl.WorkDatabase/24.json): the host requires the observed schema and mapping; it does not modify them.

References describe platform behavior and the observed dump format; only actual
hosted artifacts establish that a specific application commit passed.
