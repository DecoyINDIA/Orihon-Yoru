# Real timezone and reboot verification

The isolated API 36 recovery job uses the exact debug APK and instrumentation APK produced by the same commit's build job. It observes persisted history, wallpaper IDs, WorkManager state and registered OS jobs before launching the verification helper. The job is a best-effort platform check, not an exact-time, Doze or manufacturer guarantee.

## Emulator startup timezone

Start the recovery emulator with `-timezone Pacific/Kiritimati`. The probe subsequently changes the real Android timezone through `cmd alarm set-timezone`: Honolulu establishes the baseline, a same-date zone with a different UTC midnight checks deadline relocation, and Kiritimati checks civil-date reconciliation. The real reboot occurs while Kiritimati is selected. The startup option keeps the emulator's boot-time zone injection consistent with that reboot phase.

This startup option does not replace the actual AlarmManager changes, write app history, simulate a broadcast, relaunch the app after reboot, or relax the expected-zone check. Ordinary smoke and live-device job startup options are unchanged.

Android's [emulator command documentation](https://developer.android.com/studio/run/emulator-commandline) specifies that `-timezone` overrides the host timezone. The [pinned Goldfish init source](https://android.googlesource.com/device/generic/goldfish/+/f7d33365be63b4be5a647e42b74568b9693b19fd/init.ranchu.rc) assigns the persistent timezone when the vendor emulator timezone property is set. The source explains the mechanism; it is not a claim that the hosted vendor image was byte-matched to that revision.

## Observed result at 67ae675

The [historical verification summary](evidence/public-live-milestone/verification-summary.json) records a successful build, 31 core and 36 app unit tests, 87 host fixtures, and all 10 smoke tests on each of API 26 and API 36. Lint reported zero errors and 22 warnings. These are development artifacts with 29 approved artworks.

The recovery run passed both timezone phases and performed a real reboot. Its post-reboot readiness observations reached a healthy, focused launcher within the existing deadline. The emulator then had `Etc/UTC`, despite the pre-reboot Kiritimati selection. Retained log excerpts show the emulator vendor timezone property and init action. The strict zone check correctly failed before the post-reboot verifier or rollback phase ran.

The first post-reboot observation contained unchanged artwork history and a new scheduled job targeting the observed UTC midnight. Those facts do not turn the failed fixed-zone scenario into a pass. The startup correction still requires an exact hosted rerun. Its review and evidence do not establish successful live-wallpaper behavior or verify unpublished production changes.

## Gates retained

The probe still requires the expected timezone, a real changed boot identity, stable pre-launch WorkSpec identity and generation, a future OS runtime matching the next local midnight, and the documented annual/cycle history transition. Health checks continue to reject crashes, ANRs, invalid captures, unexpected boots and deadline exhaustion. No system logs are cleared and no protected broadcast is synthesized.
