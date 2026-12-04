#!/usr/bin/env bash
# Isolated real live-wallpaper scenario on a fresh disposable API36 emulator.
# The app keeps normal permissions; the actual Android picker installs its component.
set -euo pipefail

yoru_evidence="$PWD/build/live-evidence"
yoru_artifacts="$PWD/build/device-inputs"
mkdir -p "$yoru_evidence"
yoru_phase=artifact-verification
yoru_preflight_passed=false
yoru_log_pid=
collect_evidence() {
  yoru_test_status=$?
  trap - EXIT
  set +e
  yoru_health_status=0
  if [ "$yoru_preflight_passed" = true ]; then
    yoru_log_alive=false
    yoru_stop_requested=false
    yoru_stop_forced=false
    if [ -n "$yoru_log_pid" ] && kill -0 "$yoru_log_pid" 2>/dev/null; then
      yoru_log_alive=true
      kill "$yoru_log_pid"
      if [ "$?" -eq 0 ]; then yoru_stop_requested=true; fi
    fi
    yoru_log_status=1
    if [ -n "$yoru_log_pid" ]; then
      # Only stop our host adb log reader. A stuck reader must not block evidence
      # collection; forced shutdown makes the health result fail below.
      for yoru_stop_attempt in {1..20}; do
        if ! kill -0 "$yoru_log_pid" 2>/dev/null; then break; fi
        sleep 0.1
      done
      if kill -0 "$yoru_log_pid" 2>/dev/null; then
        yoru_stop_forced=true
        kill -KILL "$yoru_log_pid"
      fi
      wait "$yoru_log_pid"; yoru_log_status=$?
    fi
    printf '{"started": %s, "alive_before_stop": %s, "stop_requested": %s, "forced_stop": %s, "exit_code": %s}\n' \
      "$([ -n "$yoru_log_pid" ] && printf true || printf false)" "$yoru_log_alive" \
      "$yoru_stop_requested" "$yoru_stop_forced" "$yoru_log_status" > "$yoru_evidence/logcat-monitor.json"
    if [ "$?" -ne 0 ]; then yoru_health_status=1; fi
    python3 tools/ci/device_health.py --phase after-run --output "$yoru_evidence/health-after-run" \
      --baseline "$yoru_evidence/health-before-install/health.json" \
      --stream "$yoru_evidence/run-logcat.txt" --monitor "$yoru_evidence/logcat-monitor.json"
    if [ "$?" -ne 0 ]; then yoru_health_status=1; fi
  fi
  yoru_pull_status=0
  timeout 20s adb pull /sdcard/Android/data/com.orihon.yoru.debug/files/live-probe "$yoru_evidence/live-probe"
  yoru_pull_status=$?
  timeout 10s adb logcat -b all -d -v threadtime > "$yoru_evidence/logcat.txt"
  timeout 10s adb exec-out screencap -p > "$yoru_evidence/exit-screen.png"
  timeout 10s adb shell dumpsys meminfo com.orihon.yoru.debug > "$yoru_evidence/memory-after-tests.txt"
  timeout 10s adb shell dumpsys package com.orihon.yoru.debug > "$yoru_evidence/package.txt"
  yoru_evidence_status=0
  yoru_evidence_checked=false
  if [ "$yoru_test_status" -eq 0 ]; then
    if [ "$yoru_pull_status" -ne 0 ]; then
      yoru_evidence_status=1
    else
      yoru_evidence_checked=true
      python3 tools/ci/live_probe_evidence.py verify --root "$yoru_evidence/live-probe" \
        --output "$yoru_evidence/verified-live-evidence.json"
      yoru_evidence_status=$?
    fi
  fi
  yoru_final_status=$yoru_test_status
  if [ "$yoru_health_status" -ne 0 ] && [ "$yoru_final_status" -eq 0 ]; then yoru_final_status=1; fi
  if [ "$yoru_evidence_status" -ne 0 ] && [ "$yoru_final_status" -eq 0 ]; then yoru_final_status=1; fi
  printf '{"phase_at_exit": "%s", "preflight_passed": %s, "driver_exit_code": %s, "postrun_health_exit_code": %s, "pull_exit_code": %s, "live_evidence_checked": %s, "live_evidence_exit_code": %s, "overall_exit_code": %s}\n' \
    "$yoru_phase" "$yoru_preflight_passed" "$yoru_test_status" "$yoru_health_status" \
    "$yoru_pull_status" "$yoru_evidence_checked" "$yoru_evidence_status" "$yoru_final_status" \
    > "$yoru_evidence/device-outcome.json"
  if [ "$?" -ne 0 ]; then yoru_final_status=1; fi
  exit "$yoru_final_status"
}
trap collect_evidence EXIT

python3 tools/ci/device_artifacts.py verify --root "$yoru_artifacts" \
  --commit "$GITHUB_SHA" --plan tools/ci/device-test-plan.json > "$yoru_evidence/verified-inputs.json"
python3 tools/ci/live_probe_evidence.py plan --source tools/ci/device-test-plan.json \
  --output "$yoru_evidence/live-test-plan.json"
yoru_phase=preflight
python3 tools/ci/device_health.py --phase before-install --output "$yoru_evidence/health-before-install"
yoru_preflight_passed=true
# Preserve all buffers continuously; do not clear away a boot failure or lose a
# recovered mid-run incident to ring-buffer rotation. The trap verifies lifetime.
adb logcat -b all -v threadtime > "$yoru_evidence/run-logcat.txt" 2> "$yoru_evidence/run-logcat.stderr.txt" &
yoru_log_pid=$!
yoru_phase=device-setup
adb shell getprop ro.build.version.sdk > "$yoru_evidence/device-api.txt"
test "$(tr -d '\r\n' < "$yoru_evidence/device-api.txt")" = 36
# Keep this destination/ownership scenario away from a civil-date boundary. Set
# only the real disposable device's timezone before installing the app; never
# alter its wall clock or replace an observed application date with a fixture.
adb shell date +%s > "$yoru_evidence/setup-device-epoch.txt"
yoru_zone=$(python3 - "$yoru_evidence/setup-device-epoch.txt" <<'PY'
from datetime import datetime, timezone
from pathlib import Path
import sys
hour = datetime.fromtimestamp(int(Path(sys.argv[1]).read_text().strip()), timezone.utc).hour
inverted_offset = hour - 12
print(f'Etc/GMT{inverted_offset:+d}' if inverted_offset else 'Etc/GMT')
PY
)
printf '%s\n' "$yoru_zone" > "$yoru_evidence/setup-requested-timezone.txt"
adb shell cmd alarm set-timezone "$yoru_zone" > "$yoru_evidence/setup-timezone-command.txt" 2>&1
adb shell getprop persist.sys.timezone > "$yoru_evidence/setup-observed-timezone.txt"
test "$(tr -d '\r\n' < "$yoru_evidence/setup-observed-timezone.txt")" = "$yoru_zone"
adb shell date +%H > "$yoru_evidence/setup-local-hour.txt"
yoru_local_hour=$(tr -d '\r\n' < "$yoru_evidence/setup-local-hour.txt")
test "$yoru_local_hour" -ge 12
test "$yoru_local_hour" -le 13
adb shell cmd uimode night no
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb install -r -t "$yoru_artifacts/apk/debug/app-debug.apk"
adb install -r -t "$yoru_artifacts/apk/androidTest/debug/app-debug-androidTest.apk"
adb shell pm list instrumentation > "$yoru_evidence/installed-instrumentation.txt"

# adb's process exit alone does not reflect JUnit failures. Preserve the raw status
# protocol, then validate every expected identity, count and terminal status.
yoru_phase=instrumentation
yoru_test_selector=$(python3 tools/ci/device_artifacts.py selector --plan "$yoru_evidence/live-test-plan.json")
set +e
timeout --signal=TERM 8m adb shell am instrument -w -r \
  -e yoruIsolatedDevice true \
  -e class "$yoru_test_selector" \
  com.orihon.yoru.debug.test/androidx.test.runner.AndroidJUnitRunner \
  2>&1 | tee "$yoru_evidence/instrumentation.txt"
yoru_pipeline_status=("${PIPESTATUS[@]}")
yoru_adb_status=${yoru_pipeline_status[0]}
set -e
printf '{"adb_exit_code": %s, "tee_exit_code": %s}\n' "${yoru_pipeline_status[0]}" "${yoru_pipeline_status[1]}" \
  > "$yoru_evidence/instrumentation-process-status.json"
if [ "${yoru_pipeline_status[1]}" -ne 0 ]; then
  printf 'Unable to preserve the complete instrumentation output: tee exited with status %s.\n' "${yoru_pipeline_status[1]}" >&2
  exit "${yoru_pipeline_status[1]}"
fi
yoru_phase=protocol-verification
python3 tools/ci/parse_instrumentation.py --stream "$yoru_evidence/instrumentation.txt" \
  --plan "$yoru_evidence/live-test-plan.json" --adb-exit-code "$yoru_adb_status" \
  --json "$yoru_evidence/instrumentation-result.json" --junit "$yoru_evidence/device-junit.xml"
yoru_phase=complete
