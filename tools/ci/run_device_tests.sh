#!/usr/bin/env bash
# Execute the already-built APKs. No Gradle or Maven resolution occurs on the device job.
set -euo pipefail

yoru_evidence="$PWD/build/device-evidence"
yoru_artifacts="$PWD/build/device-inputs"
mkdir -p "$yoru_evidence"
collect_evidence() {
  yoru_test_status=$?
  set +e
  adb pull /sdcard/Android/data/com.orihon.yoru.debug/files/screenshots "$yoru_evidence/screenshots"
  adb logcat -d -v threadtime > "$yoru_evidence/logcat.txt"
  adb shell dumpsys meminfo com.orihon.yoru.debug > "$yoru_evidence/memory-after-tests.txt"
  adb shell dumpsys package com.orihon.yoru.debug > "$yoru_evidence/package.txt"
  if [ "$yoru_test_status" -eq 0 ] && [ ! -f "$yoru_evidence/screenshots/05-settings-system-light.png" ]; then
    printf '%s\n' 'Tests ended without the required captured screenshot artifact.' >&2
    yoru_test_status=1
  fi
  exit "$yoru_test_status"
}
trap collect_evidence EXIT

python3 tools/ci/device_artifacts.py verify --root "$yoru_artifacts" \
  --commit "$GITHUB_SHA" --plan tools/ci/device-test-plan.json > "$yoru_evidence/verified-inputs.json"
adb shell cmd uimode night no
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb install -r -t "$yoru_artifacts/apk/debug/app-debug.apk"
adb install -r -t "$yoru_artifacts/apk/androidTest/debug/app-debug-androidTest.apk"
adb shell pm list instrumentation > "$yoru_evidence/installed-instrumentation.txt"

# adb's process exit alone does not reflect JUnit failures. Preserve the raw status
# protocol, then validate every expected identity, count and terminal status.
set +e
timeout --signal=TERM 8m adb shell am instrument -w -r \
  -e yoruIsolatedDevice true \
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
python3 tools/ci/parse_instrumentation.py --stream "$yoru_evidence/instrumentation.txt" \
  --plan tools/ci/device-test-plan.json --adb-exit-code "$yoru_adb_status" \
  --json "$yoru_evidence/instrumentation-result.json" --junit "$yoru_evidence/device-junit.xml"
