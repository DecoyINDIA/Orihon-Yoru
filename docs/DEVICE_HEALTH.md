# Emulator health and device-test evidence

The device job requires both a healthy disposable emulator and a complete passing
instrumentation protocol. These are separate results. A launcher or system failure
can obscure the app while Compose assertions and wallpaper-ID checks still pass.

This occurred in the [4017193 run](https://github.com/DecoyINDIA/Orihon-Yoru/actions/runs/47149944620): Quickstep reported an
ANR before the driver started or Yoru was installed. All seven test cases completed,
but the launcher error dialog obscured all 19 captured frames. Those test results
remain recorded; that run does not qualify the app's unobstructed visual experience.

## Driver behavior

`tools/ci/run_device_tests.sh` first verifies the downloaded APK hashes, commit and
seven-case test plan. Before installation or device setup, `device_health.py`
waits for valid boot/focus observations within a 60-second total budget. It retries
only a reported `sys.boot_completed=0` or a valid `mCurrentFocus=null` observation.
A reported ANR/crash, error dialog, crashing process, changed boot identity, or
unavailable/denied/malformed required observation fails immediately without another
readiness attempt. Every observation and wait decision is retained. No application
is installed during this phase.

Once readiness is observed, a fresh strict capture checks all log buffers,
WindowManager and ActivityManager state, the same boot identity, and a system
screenshot. The remaining readiness budget also bounds this capture. A failure or
deadline expiry rejects the environment; no instrumentation result is fabricated.

The first actual gate run, [e369ae0](https://github.com/DecoyINDIA/Orihon-Yoru/actions/runs/47160077176),
stopped before installation because the emulator still showed “Phone is starting…”
and had no focused window even though `sys.boot_completed` was already `1`. That
run executed zero of the seven cases. It motivated the bounded readiness phase;
it does not demonstrate that the revised wait succeeds on a real emulator.

After a healthy preflight, a host `adb logcat` reader preserves the run continuously.
The exit handler checks its lifetime, obtains another health snapshot, verifies the
same boot identity, and examines both the stream and final logs. It requires
recognized Android platform tags and event prefixes; mentions in test prose and
normal process teardown are not treated as crashes. A recovered incident remains
a failure even when its dialog is gone or its original ring-buffer entry rotated.

Required captures have ten-second command deadlines, shortened to the remaining
total readiness budget before installation. No new command starts after that
budget expires; an unavailable final screenshot or additional diagnostic is
recorded as incomplete, never as a healthy result. The host log reader receives
TERM and a two-second grace period; forced host-process termination or premature
exit fails the observation. This does not terminate any device application. Failure
diagnostics also request the last ANR and system-app ANR DropBox entries. The driver
does not clear logs, dismiss system dialogs, disable the launcher, or relax assertions.

## Reading an outcome

Under `build/device-evidence/`, inspect:

- `health-before-install/health.json` and `health-after-run/health.json`, with each
  command's exit status, captured bytes and hash, raw output, stderr and screenshot.
- `health-before-install/readiness.json` and `readiness/attempt-*/observation.json`
  for each bounded startup observation, its hash, elapsed time and final reason.
- `run-logcat.txt` and `logcat-monitor.json` for continuous capture and shutdown status.
- `instrumentation-process-status.json`, the unchanged raw `instrumentation.txt`,
  `instrumentation-result.json` and `device-junit.xml` for actual test outcomes.
- `device-outcome.json` for the driver phase and overall exit status. A failed health
  result makes this nonzero even if all observed test cases passed.

The workflow uploads the evidence on success or failure. A pre-install rejection
has no executed instrumentation cases. Preserve the observed failure and resolve
its cause before a focused follow-up run. Broad raw runtime logs remain private or
within their original CI retention; public repository evidence uses identified
screenshots, bounded findings and hashes rather than copying full system dumps.

## Scope and verification

Run the host guards with:

```sh
python3 -m unittest discover -s tools/ci -p 'test_*.py' -v
bash -n tools/ci/run_device_tests.sh
```

Fixtures include exact recorded 401 log lines and isolated executions of the real
driver with a synthetic `adb`, including service failures, mid-run crashes, missing
logs, a TERM-resistant recorder and failed evidence writes. These are host tests,
not additional Android passes. Readiness fixtures cover valid startup progress,
persistent startup reaching its deadline, an ANR during waiting, malformed or
denied observations, reboot detection and propagation of the remaining command
budget. A successful revised real-device run remains a separate requirement.

The observed dump structure is grounded in AOSP's
[WindowManagerService](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r3/services/core/java/com/android/server/wm/WindowManagerService.java),
[DisplayContent](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r3/services/core/java/com/android/server/wm/DisplayContent.java),
and [ProcessList](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r3/services/core/java/com/android/server/am/ProcessList.java).
This is a guard for the configured API 36 emulator, not a universal device-health
API or proof of the cause of an ANR. PNG framing/CRC checks establish captured-file
integrity, not visual acceptance. Actual screenshots still require inspection;
OEM behavior, physical display quality and absence of every possible defect remain
outside this guard's evidence.
