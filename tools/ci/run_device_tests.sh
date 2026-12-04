#!/usr/bin/env bash
# Execute the already-built APKs. No Gradle or Maven resolution occurs on the device job.
set -euo pipefail

yoru_evidence="$PWD/build/device-evidence"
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
  timeout 20s adb pull /sdcard/Android/data/com.orihon.yoru.debug/files/screenshots "$yoru_evidence/screenshots"
  timeout 10s adb logcat -b all -d -v threadtime > "$yoru_evidence/logcat.txt"
  timeout 10s adb exec-out screencap -p > "$yoru_evidence/exit-screen.png"
  timeout 10s adb shell dumpsys meminfo com.orihon.yoru.debug > "$yoru_evidence/memory-after-tests.txt"
  timeout 10s adb shell dumpsys package com.orihon.yoru.debug > "$yoru_evidence/package.txt"
  if [ "$yoru_test_status" -eq 0 ] && [ ! -f "$yoru_evidence/screenshots/05-settings-system-light.png" ]; then
    printf '%s\n' 'Tests ended without the required captured screenshot artifact.' >&2
    yoru_test_status=1
  fi
  yoru_final_status=$yoru_test_status
  if [ "$yoru_health_status" -ne 0 ] && [ "$yoru_final_status" -eq 0 ]; then yoru_final_status=1; fi
  printf '{"phase_at_exit": "%s", "preflight_passed": %s, "driver_exit_code": %s, "postrun_health_exit_code": %s, "overall_exit_code": %s}\n' \
    "$yoru_phase" "$yoru_preflight_passed" "$yoru_test_status" "$yoru_health_status" "$yoru_final_status" \
    > "$yoru_evidence/device-outcome.json"
  if [ "$?" -ne 0 ]; then yoru_final_status=1; fi
  exit "$yoru_final_status"
}
trap collect_evidence EXIT

python3 tools/ci/device_artifacts.py verify --root "$yoru_artifacts" \
  --commit "$GITHUB_SHA" --plan tools/ci/device-test-plan.json > "$yoru_evidence/verified-inputs.json"
yoru_phase=preflight
python3 tools/ci/device_health.py --phase before-install --output "$yoru_evidence/health-before-install"
yoru_preflight_passed=true
# Preserve all buffers continuously; do not clear away a boot failure or lose a
# recovered mid-run incident to ring-buffer rotation. The trap verifies lifetime.
adb logcat -b all -v threadtime > "$yoru_evidence/run-logcat.txt" 2> "$yoru_evidence/run-logcat.stderr.txt" &
yoru_log_pid=$!
yoru_phase=device-setup
if [ -n "${YORU_EXPECTED_API:-}" ]; then
  adb shell getprop ro.build.version.sdk > "$yoru_evidence/device-api.txt"
  test "$(tr -d '\r\n' < "$yoru_evidence/device-api.txt")" = "$YORU_EXPECTED_API"
fi
adb shell cmd uimode night no
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb install -r -t "$yoru_artifacts/apk/debug/app-debug.apk"
adb install -r -t "$yoru_artifacts/apk/androidTest/debug/app-debug-androidTest.apk"
adb shell pm list instrumentation > "$yoru_evidence/installed-instrumentation.txt"

# adb's process exit alone does not reflect JUnit failures. Preserve the raw status
# protocol, then validate every expected identity, count and terminal status.
yoru_phase=instrumentation
yoru_test_selector=$(python3 tools/ci/device_artifacts.py selector --plan tools/ci/device-test-plan.json)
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
  --plan tools/ci/device-test-plan.json --adb-exit-code "$yoru_adb_status" \
  --json "$yoru_evidence/instrumentation-result.json" --junit "$yoru_evidence/device-junit.xml"
yoru_phase=complete
