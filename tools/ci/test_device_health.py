"""System-health fixtures and isolated real-driver checks, never Android results."""
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest
import zlib

from device_artifacts import FILES, create
from device_health import assess, log_events, png_complete

ROOT = Path(__file__).resolve().parents[2]
BOOT = '12345678-1234-1234-1234-123456789abc'
GOOD = '12-03 16:28:00.000   627   652 I ActivityManager: Fixture device ready\n'
ANR = '12-03 16:28:05.000   627   652 E ActivityManager: ANR in fixture.application\n'
CRASH = '12-03 16:28:05.000  2308  2308 E AndroidRuntime: FATAL EXCEPTION: main\n'
MONITOR = {'started': True, 'alive_before_stop': True, 'stop_requested': True,
           'forced_stop': False, 'exit_code': 143}


def snapshot():
    return {'logcat.txt': GOOD,
            'windows.txt': 'WINDOW MANAGER WINDOWS (dumpsys window windows)\n  mCurrentFocus=Window{123 u0 fixture.launcher/Main}\n',
            'processes.txt': 'ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)\n'
                             ' *PERS* UID 1000 ProcessRecord{123 627:system/1000}\n'
                             '  crashing=false notResponding=false\n',
            'boot-completed.txt': '1\n', 'boot-id.txt': BOOT + '\n'}


def png():
    def chunk(kind, payload):
        return struct.pack('>I', len(payload)) + kind + payload + struct.pack('>I', zlib.crc32(kind + payload) & 0xffffffff)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 1, 1, 8, 2, 0, 0, 0)) + \
        chunk(b'IDAT', zlib.compress(b'\0\0\0\0')) + chunk(b'IEND', b'')


class HealthObservationTest(unittest.TestCase):
    def test_healthy_preflight_and_same_boot_run_are_accepted(self):
        before = assess(snapshot(), phase='before-install')
        self.assertTrue(before['passed'], before['errors'])
        after = assess(snapshot(), phase='after-run', stream=GOOD, baseline=before, monitor=MONITOR)
        self.assertTrue(after['passed'], after['errors'])

    def test_actual_401_boot_launcher_anr_rejects_preinstall_environment(self):
        data = snapshot()
        data['logcat.txt'] = (ROOT / 'tools/ci/fixtures/quickstep-4017193.log').read_text()
        result = assess(data, phase='before-install')
        self.assertFalse(result['passed'])
        self.assertEqual([e['kind'] for e in result['events']], ['anr', 'anr'])
        self.assertTrue(all('com.android.launcher3' in e['text'] for e in result['events']))

    def test_stream_retains_recovered_crash_missing_from_final_ring_buffer(self):
        result = assess(snapshot(), phase='after-run', stream=GOOD + CRASH,
                        baseline=assess(snapshot(), phase='before-install'), monitor=MONITOR)
        self.assertFalse(result['passed'])
        self.assertEqual(result['events'][0]['source'], 'continuous-run-logcat')

    def test_native_and_event_buffer_crashes_are_recognized(self):
        samples = [
            '12-03 16:28:05.000  1000  1000 F libc    : Fatal signal 11 (SIGSEGV) in tid 1000\n',
            '12-03 16:28:05.000  1000  1000 F DEBUG   : signal 6 (SIGABRT), code -1 (SI_QUEUE)\n',
            '12-03 16:28:05.000   627   652 I am_crash: [0,2308,fixture.app,0,Exception,reason,file,1]\n',
            '12-03 16:28:05.000   627   652 I am_anr  : [0,2308,fixture.app,0,reason]\n',
        ]
        for raw in samples:
            with self.subTest(raw=raw):
                self.assertEqual(len(log_events(raw)[1]), 1)

    def test_test_prose_and_normal_process_exit_are_not_crashes(self):
        raw = GOOD + '\n'.join([
            '12-03 16:28:05.000  2308  2308 I TestRunner: FATAL EXCEPTION: fixture text',
            '12-03 16:28:05.000  2308  2308 E TestRunner: ANR in fixture example',
            '12-03 16:28:05.000   627   652 I ActivityManager: Process fixture.app has died: cch EMPTY',
            '12-03 16:28:05.000  2308  2308 I AndroidRuntime: Discussing FATAL EXCEPTION: main',
            '12-03 16:28:05.000   627   652 W ActivityManager: Permission Denial: fixture app attempted a protected action',
        ])
        self.assertEqual(log_events(raw)[1], [])
        data = snapshot(); data['logcat.txt'] = raw
        self.assertTrue(assess(data, phase='before-install')['passed'])

    def test_boot_incomplete_missing_focus_error_window_and_process_fail_closed(self):
        alterations = [
            ('boot-completed.txt', '0'), ('boot-id.txt', ''),
            ('windows.txt', snapshot()['windows.txt'].replace('Window{123 u0 fixture.launcher/Main}', 'null')),
            ('windows.txt', snapshot()['windows.txt'] + 'Window{456 u0 Application Not Responding: fixture.app}\n'),
            ('processes.txt', snapshot()['processes.txt'] + 'mCrashing=true\n'),
            ('processes.txt', snapshot()['processes.txt'] + 'notResponding=true\n'),
            ('logcat.txt', 'unparseable output'), ('windows.txt', 'Permission Denial'),
        ]
        for key, value in alterations:
            with self.subTest(key=key, value=value):
                data = snapshot(); data[key] = value
                self.assertFalse(assess(data, phase='before-install')['passed'])

    def test_reboot_and_incomplete_monitor_are_rejected(self):
        before = assess(snapshot(), phase='before-install')
        for field, value in [('started', False), ('alive_before_stop', False),
                             ('stop_requested', False), ('forced_stop', True),
                             ('exit_code', 1), ('exit_code', False)]:
            monitor = dict(MONITOR, **{field: value})
            self.assertFalse(assess(snapshot(), phase='after-run', stream=GOOD,
                                    baseline=before, monitor=monitor)['passed'])
        after = snapshot(); after['boot-id.txt'] = 'aaaaaaaa-1234-1234-1234-123456789abc'
        self.assertFalse(assess(after, phase='after-run', stream=GOOD,
                                baseline=before, monitor=MONITOR)['passed'])

    def test_service_unavailable_and_malformed_dump_cannot_pass_either_phase(self):
        before = assess(snapshot(), phase='before-install')
        for field in ('windows.txt', 'processes.txt'):
            for value in ("Can't find service: fixture\n", 'unexpected text\n'):
                for phase in ('before-install', 'after-run'):
                    with self.subTest(field=field, value=value, phase=phase):
                        data = snapshot(); data[field] = value
                        result = assess(data, phase=phase, stream=GOOD, baseline=before, monitor=MONITOR)
                        self.assertFalse(result['passed'])

    def test_missing_run_log_or_baseline_is_not_healthy(self):
        self.assertFalse(assess(snapshot(), phase='after-run', monitor=MONITOR)['passed'])

    def test_malformed_baseline_and_monitor_fail_without_discarding_assessment(self):
        before = assess(snapshot(), phase='before-install')
        for malformed in ([], True, 'not an object', 1):
            with self.subTest(value=malformed):
                self.assertFalse(assess(snapshot(), phase='after-run', stream=GOOD,
                                        baseline=malformed, monitor=MONITOR)['passed'])
                self.assertFalse(assess(snapshot(), phase='after-run', stream=GOOD,
                                        baseline=before, monitor=malformed)['passed'])

    def test_corrupt_or_truncated_screenshot_is_rejected(self):
        data = png()
        self.assertTrue(png_complete(data))
        self.assertFalse(png_complete(data[:-8]))
        damaged = bytearray(data); damaged[30] ^= 1
        self.assertFalse(png_complete(damaged))


# This executable exercises the actual shell driver in a temporary checkout.
# It never opens adb or a real device. All seven protocol identities come from
# the current plan, but every returned event/image is explicitly synthetic.
FAKE_ADB = r'''#!/usr/bin/env python3
import json, os, pathlib, signal, sys, time
c=json.loads(pathlib.Path(os.environ['YORU_HEALTH_FIXTURE']).read_text())
root=pathlib.Path(c['root']); args=sys.argv[1:]; mode=c['mode']
with (root/'calls.txt').open('a') as f:f.write(json.dumps(args)+'\n')
done=root/'instrumented'
if args and args[0]=='logcat':
    if '-d' not in args and mode=='monitor_ignores_term':signal.signal(signal.SIGTERM,signal.SIG_IGN)
    print(c['good'],end='',flush=True)
    if '-d' in args:
        if mode=='preexisting' or (mode=='post_anr' and done.exists()):print(c['anr'],end='')
        sys.exit(0)
    if mode=='monitor_failure':sys.exit(0)
    printed=False
    while True:
        if mode=='stream_only_crash' and done.exists() and not printed:
            print(c['crash'],end='',flush=True);printed=True
        time.sleep(.01)
if args==['shell','dumpsys','window']:
    if mode=='observation_failure':sys.exit(7)
    if mode=='unavailable_window' and done.exists():print("Can't find service: window");sys.exit(0)
    print(c['windows'])
elif args==['shell','dumpsys','activity','processes']:
    if mode=='unavailable_process':print("Can't find service: activity");sys.exit(0)
    print(c['processes'])
elif args==['shell','getprop','sys.boot_completed']:print('1')
elif args==['shell','cat','/proc/sys/kernel/random/boot_id']:print(c['boot'])
elif args==['exec-out','screencap','-p']:
    sys.stdout.buffer.write((root/'fixture.png').read_bytes())
elif args and args[0]=='install':
    (root/'installed').touch();print('Success')
elif args[:3]==['shell','am','instrument']:
    done.touch();time.sleep(.15);print((root/'protocol.txt').read_text(),end='')
elif args and args[0]=='pull':
    if not done.exists():sys.exit(1)
    dest=pathlib.Path(args[-1]);dest.mkdir(parents=True,exist_ok=True)
    (dest/'05-settings-system-light.png').write_bytes((root/'fixture.png').read_bytes())
else:print('fixture diagnostic response')
'''


class ActualDriverHealthTest(unittest.TestCase):
    def run_driver(self, mode):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name); scripts = root / 'tools/ci'; scripts.mkdir(parents=True)
        for name in ('run_device_tests.sh', 'device_health.py', 'device_artifacts.py',
                     'parse_instrumentation.py', 'device-test-plan.json'):
            shutil.copy2(ROOT / 'tools/ci' / name, scripts / name)
        plan = json.loads((scripts/'device-test-plan.json').read_text())
        artifacts = root / 'build/device-inputs'
        for relative in FILES:
            p = artifacts / relative; p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(b'synthetic artifact bytes: ' + relative.encode())
        commit = 'a' * 40; create(artifacts, commit, plan)
        events=[];total=len(plan['expected_tests'])
        for index, row in enumerate(plan['expected_tests'], 1):
            for code in (1, 0):
                fields={'class':row['class'],'current':index,'id':'AndroidJUnitRunner',
                        'numtests':total,'test':row['method'],'stream':'.'}
                events.extend(f'INSTRUMENTATION_STATUS: {key}={value}\n' for key,value in fields.items())
                events.append(f'INSTRUMENTATION_STATUS_CODE: {code}\n')
        events.append(f'INSTRUMENTATION_RESULT: stream=\nTime: 0.1\n\nOK ({total} tests)\n\nINSTRUMENTATION_CODE: -1\n')
        (root/'protocol.txt').write_text(''.join(events));(root/'fixture.png').write_bytes(png())
        bindir=root/'bin';bindir.mkdir();adb=bindir/'adb';adb.write_text(FAKE_ADB);adb.chmod(0o755)
        if mode=='tee_failure':
            tee=bindir/'tee';tee.write_text('#!/bin/sh\n/usr/bin/tee "$@"\nexit 97\n');tee.chmod(0o755)
        config=root/'fixture.json';config.write_text(json.dumps({'root':str(root),'mode':mode,
                    'good':GOOD,'anr':ANR,'crash':CRASH,'boot':BOOT,
                    'windows':snapshot()['windows.txt'],'processes':snapshot()['processes.txt']}))
        env=dict(os.environ, PATH=str(bindir)+os.pathsep+os.environ['PATH'],
                 GITHUB_SHA=commit, YORU_HEALTH_FIXTURE=str(config))
        result=subprocess.run(['bash','tools/ci/run_device_tests.sh'],cwd=root,env=env,
                              stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=30)
        return root,result

    def test_healthy_driver_control_retains_all_configured_protocol_passes(self):
        root,result=self.run_driver('healthy')
        self.assertEqual(result.returncode,0,result.stdout+result.stderr)
        evidence=root/'build/device-evidence'
        self.assertTrue(json.loads((evidence/'instrumentation-result.json').read_text())['passed'])
        self.assertTrue(json.loads((evidence/'health-after-run/health.json').read_text())['passed'])

    def test_boot_anr_stops_before_install_and_preserves_system_evidence(self):
        root,result=self.run_driver('preexisting');self.assertNotEqual(result.returncode,0)
        self.assertFalse((root/'installed').exists());self.assertFalse((root/'instrumented').exists())
        evidence=root/'build/device-evidence'
        self.assertFalse((evidence/'instrumentation-result.json').exists())
        report=json.loads((evidence/'health-before-install/health.json').read_text())
        self.assertEqual(report['status'],'environment_rejected_before_install')
        self.assertTrue((evidence/'health-before-install/screen.png').is_file())
        self.assertTrue((evidence/'health-before-install/dropbox-system-app-anr.txt').is_file())

    def test_midrun_anr_or_recovered_stream_crash_fails_without_rewriting_junit_passes(self):
        for mode in ('post_anr','stream_only_crash'):
            with self.subTest(mode=mode):
                root,result=self.run_driver(mode);self.assertNotEqual(result.returncode,0)
                evidence=root/'build/device-evidence'
                protocol=json.loads((evidence/'instrumentation-result.json').read_text())
                self.assertTrue(protocol['passed']);self.assertEqual(protocol['passed_count'],7)
                self.assertFalse(json.loads((evidence/'health-after-run/health.json').read_text())['passed'])
                self.assertNotEqual(json.loads((evidence/'device-outcome.json').read_text())['overall_exit_code'],0)

    def test_required_observation_failure_does_not_install(self):
        root,result=self.run_driver('observation_failure');self.assertNotEqual(result.returncode,0)
        self.assertFalse((root/'installed').exists())

    def test_zero_exit_service_unavailable_is_rejected_before_and_after_run(self):
        root,result=self.run_driver('unavailable_process');self.assertNotEqual(result.returncode,0)
        self.assertFalse((root/'installed').exists())
        root,result=self.run_driver('unavailable_window');self.assertNotEqual(result.returncode,0)
        evidence=root/'build/device-evidence'
        self.assertTrue(json.loads((evidence/'instrumentation-result.json').read_text())['passed'])
        self.assertFalse(json.loads((evidence/'health-after-run/health.json').read_text())['passed'])

    def test_early_log_capture_exit_cannot_pass_after_valid_protocol(self):
        root,result=self.run_driver('monitor_failure');self.assertNotEqual(result.returncode,0)
        evidence=root/'build/device-evidence'
        self.assertTrue(json.loads((evidence/'instrumentation-result.json').read_text())['passed'])
        self.assertFalse(json.loads((evidence/'logcat-monitor.json').read_text())['alive_before_stop'])

    def test_log_reader_ignoring_term_is_bounded_and_cannot_pass(self):
        root,result=self.run_driver('monitor_ignores_term');self.assertNotEqual(result.returncode,0)
        evidence=root/'build/device-evidence'
        monitor=json.loads((evidence/'logcat-monitor.json').read_text())
        self.assertTrue(monitor['forced_stop']);self.assertEqual(monitor['exit_code'],137)
        self.assertTrue(json.loads((evidence/'instrumentation-result.json').read_text())['passed'])
        self.assertFalse(json.loads((evidence/'health-after-run/health.json').read_text())['passed'])

    def test_tee_failure_and_both_process_statuses_are_preserved(self):
        root,result=self.run_driver('tee_failure');self.assertEqual(result.returncode,97)
        evidence=root/'build/device-evidence'
        self.assertEqual(json.loads((evidence/'instrumentation-process-status.json').read_text()),
                         {'adb_exit_code':0,'tee_exit_code':97})
        self.assertFalse((evidence/'instrumentation-result.json').exists())
        self.assertTrue((evidence/'health-after-run/health.json').is_file())


if __name__ == '__main__':
    unittest.main()
