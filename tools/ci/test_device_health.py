"""System-health fixtures and isolated real-driver checks, never Android results."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import time
import unittest
from unittest.mock import patch
import zlib

from device_artifacts import FILES, create
from device_health import (BOOT_PENDING, FOCUS_PENDING, assess, capture, log_events,
                           png_complete, wait_for_readiness)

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


class ReadinessWaitingTest(unittest.TestCase):
    def run_wait(self, alterations, *, budget=5.0, observation_seconds=.1):
        temporary = tempfile.TemporaryDirectory(); self.addCleanup(temporary.cleanup)
        output = Path(temporary.name)
        elapsed = [0.0]
        calls, pauses = [], []

        def observe(directory, *, phase, deadline, include_screen):
            self.assertEqual(phase, 'before-install')
            self.assertEqual(deadline, budget)
            index = min(len(calls), len(alterations) - 1)
            data = snapshot(); data.update(alterations[index])
            calls.append(data)
            elapsed[0] += min(observation_seconds, max(0.0, deadline - elapsed[0]))
            report = assess(data, phase=phase); report['commands'] = {}
            if include_screen:
                report['screenshot_complete_png'] = True
            return report

        def pause(seconds):
            pauses.append(seconds); elapsed[0] += seconds

        state, report, directory = wait_for_readiness(
            output, deadline=budget, clock=lambda: elapsed[0], pause=pause, observe=observe)
        self.assertEqual(state, json.loads((output / 'readiness.json').read_text()))
        return state, report, calls, pauses, elapsed[0], directory

    @staticmethod
    def no_focus():
        return {'windows.txt': snapshot()['windows.txt'].replace('Window{123 u0 fixture.launcher/Main}', 'null')}

    def test_valid_boot_then_focus_progress_is_observed_before_acceptance(self):
        pending = self.no_focus()
        state, report, calls, pauses, _, _ = self.run_wait([
            dict(pending, **{'boot-completed.txt': '0'}), pending, {}])
        self.assertTrue(state['passed']); self.assertTrue(report['passed'])
        self.assertEqual(state['final_reason'], 'ready'); self.assertEqual(len(calls), 4)
        self.assertEqual(len(pauses), 2); self.assertEqual(state['boot_id'], BOOT)
        self.assertEqual(state['attempts'][0]['errors'], [BOOT_PENDING, FOCUS_PENDING])
        self.assertEqual(state['attempts'][1]['errors'], [FOCUS_PENDING])
        self.assertEqual(state['attempts'][2]['decision'], 'confirm_strict_capture')
        self.assertEqual(state['attempts'][3]['kind'], 'strict_confirmation')
        self.assertTrue(report['screenshot_complete_png'])

    def test_focus_lost_between_ready_and_confirmation_stays_inside_original_budget(self):
        state, report, calls, pauses, elapsed, _ = self.run_wait([{}, self.no_focus(), {}, {}])
        self.assertTrue(state['passed']); self.assertTrue(report['passed'])
        self.assertEqual(len(calls), 4); self.assertEqual(pauses, [1.0])
        self.assertLess(elapsed, state['timeout_seconds'])
        self.assertEqual([row['kind'] for row in state['attempts']], [
            'preliminary', 'strict_confirmation', 'preliminary', 'strict_confirmation'])
        self.assertEqual(state['attempts'][1]['errors'], [FOCUS_PENDING])
        self.assertEqual(state['attempts'][1]['decision'], 'wait_for_boot_or_focus')

    def test_failed_confirmation_cannot_replenish_deadline_or_accept_preliminary_ready(self):
        state, report, calls, pauses, elapsed, _ = self.run_wait([{}, self.no_focus()], budget=2.5)
        self.assertFalse(state['passed']); self.assertFalse(report['passed'])
        self.assertEqual(state['final_reason'], 'deadline_exceeded'); self.assertEqual(elapsed, 2.5)
        self.assertEqual(state['attempts'][0]['decision'], 'confirm_strict_capture')
        self.assertEqual(state['attempts'][1]['kind'], 'strict_confirmation')
        self.assertTrue(all(0 < value <= 1 for value in pauses)); self.assertGreater(len(calls), 2)

    def test_confirmation_anr_is_terminal_before_a_later_healthy_capture(self):
        state, report, calls, pauses, _, _ = self.run_wait([{}, {'logcat.txt': GOOD + ANR}, {}])
        self.assertFalse(state['passed']); self.assertEqual(len(calls), 2); self.assertEqual(pauses, [])
        self.assertEqual(state['final_reason'], 'unhealthy_or_invalid_observation')
        self.assertEqual(state['attempts'][-1]['kind'], 'strict_confirmation')
        self.assertEqual([event['kind'] for event in report['events']], ['anr'])

    def test_persistent_startup_reaches_deadline_without_accepting_or_oversleeping(self):
        state, report, calls, pauses, elapsed, _ = self.run_wait([self.no_focus()], budget=2.5)
        self.assertFalse(state['passed']); self.assertFalse(report['passed'])
        self.assertEqual(state['final_reason'], 'deadline_exceeded')
        self.assertEqual(elapsed, 2.5); self.assertGreater(len(calls), 1)
        self.assertTrue(all(0 < value <= 1 for value in pauses))
        self.assertIn('Readiness deadline exhausted', report['errors'][-1])

    def test_anr_during_startup_is_terminal_even_if_a_later_snapshot_would_be_healthy(self):
        state, report, calls, pauses, _, _ = self.run_wait([
            self.no_focus(), dict(self.no_focus(), **{'logcat.txt': GOOD + ANR}), {}])
        self.assertFalse(state['passed']); self.assertEqual(len(calls), 2)
        self.assertEqual(len(pauses), 1)
        self.assertEqual(state['final_reason'], 'unhealthy_or_invalid_observation')
        self.assertEqual([event['kind'] for event in report['events']], ['anr'])

    def test_invalid_denied_error_window_or_crashing_observation_is_never_retried(self):
        invalid = [
            {'boot-completed.txt': ''}, {'boot-completed.txt': 'unexpected'},
            {'windows.txt': 'Permission Denial'},
            {'windows.txt': snapshot()['windows.txt'].replace('Window{123 u0 fixture.launcher/Main}', 'unknown')},
            {'processes.txt': "Can't find service: activity"},
            {'windows.txt': snapshot()['windows.txt'] + 'Window{456 u0 Application Error: fixture.app}\n'},
            {'processes.txt': snapshot()['processes.txt'] + 'notResponding=true\n'},
            {'logcat.txt': GOOD + CRASH},
        ]
        for changed in invalid:
            with self.subTest(changed=changed):
                state, report, calls, pauses, _, _ = self.run_wait([changed, {}])
                self.assertFalse(state['passed']); self.assertFalse(report['passed'])
                self.assertEqual(len(calls), 1); self.assertEqual(pauses, [])
                self.assertEqual(state['final_reason'], 'unhealthy_or_invalid_observation')

    def test_reboot_during_startup_cannot_become_a_new_healthy_baseline(self):
        state, report, calls, _, _, _ = self.run_wait([
            self.no_focus(), {'boot-id.txt': 'aaaaaaaa-1234-1234-1234-123456789abc'}])
        self.assertFalse(state['passed']); self.assertEqual(len(calls), 2)
        self.assertEqual(state['boot_id'], BOOT)
        self.assertIn('Device boot identity changed while waiting for readiness', report['errors'])

    def test_observation_finishing_at_deadline_does_not_pass(self):
        state, report, _, _, elapsed, _ = self.run_wait([{}], budget=.1, observation_seconds=.1)
        self.assertFalse(state['passed']); self.assertFalse(report['passed'])
        self.assertEqual(elapsed, .1); self.assertEqual(state['final_reason'], 'deadline_exceeded')

    def test_each_command_receives_only_remaining_budget_and_expired_command_never_starts(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            with patch('device_health.time.monotonic', return_value=10.0), \
                    patch('device_health.subprocess.run') as run:
                run.return_value.returncode = 0
                result = capture(['shell', 'fixture'], output/'bounded.txt', deadline=10.25)
                self.assertEqual(run.call_args.kwargs['timeout'], .25)
                self.assertEqual(result['timeout_seconds'], .25)
                run.reset_mock()
                result = capture(['shell', 'fixture'], output/'expired.txt', deadline=10.0)
                run.assert_not_called(); self.assertIsNone(result['exit_code'])
                self.assertEqual(result['timeout_seconds'], 0.0)


# This executable exercises the actual shell driver in a temporary checkout.
# It never opens adb or a real device. All seven protocol identities come from
# the current plan, but every returned event/image is explicitly synthetic.
FAKE_ADB = r'''#!/usr/bin/env python3
import json, os, pathlib, signal, sys, time
c=json.loads(pathlib.Path(os.environ['YORU_HEALTH_FIXTURE']).read_text())
root=pathlib.Path(c['root']); args=sys.argv[1:]; mode=c['mode']
with (root/'calls.txt').open('a') as f:f.write(json.dumps(args)+'\n')
done=root/'instrumented'
window_count=root/'window-observations'
observed_windows=int(window_count.read_text()) if window_count.exists() else 0
if args and args[0]=='logcat':
    if '-d' not in args and mode=='monitor_ignores_term':signal.signal(signal.SIGTERM,signal.SIG_IGN)
    print(c['good'],end='',flush=True)
    if '-d' in args:
        if mode=='preexisting' or (mode=='post_anr' and done.exists()) or \
                (mode=='confirmation_anr' and observed_windows>=1) or \
                (mode=='startup_then_anr' and observed_windows>=1):print(c['anr'],end='')
        sys.exit(0)
    if mode=='monitor_failure':sys.exit(0)
    printed=False
    while True:
        if mode=='stream_only_crash' and done.exists() and not printed:
            print(c['crash'],end='',flush=True);printed=True
        time.sleep(.01)
if args==['shell','dumpsys','window']:
    observed_windows+=1;window_count.write_text(str(observed_windows))
    if mode=='observation_failure':sys.exit(7)
    if mode=='unavailable_window' and done.exists():print("Can't find service: window");sys.exit(0)
    if (mode in ('startup_then_ready','startup_then_anr','startup_then_reboot') and observed_windows==1) or \
            (mode=='focus_lost_during_confirmation' and observed_windows==2):
        print(c['windows'].replace('Window{123 u0 fixture.launcher/Main}','null'))
    else:print(c['windows'])
elif args==['shell','dumpsys','activity','processes']:
    if mode=='unavailable_process':print("Can't find service: activity");sys.exit(0)
    print(c['processes'])
elif args==['shell','getprop','sys.boot_completed']:print('1')
elif args==['shell','cat','/proc/sys/kernel/random/boot_id']:
    if mode in ('startup_then_reboot','reboot_after_ready') and observed_windows>=2:
        print('aaaaaaaa-1234-1234-1234-123456789abc')
    else:print(c['boot'])
elif args==['exec-out','screencap','-p']:
    if mode=='confirmation_png_failure':sys.stdout.buffer.write(b'invalid PNG');sys.exit(0)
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
        calls = [json.loads(line) for line in (root/'calls.txt').read_text().splitlines()]
        run = next(call for call in calls if call[:3] == ['shell', 'am', 'instrument'])
        selected = run[run.index('class') + 1].split(',')
        plan = json.loads((root/'tools/ci/device-test-plan.json').read_text())
        self.assertEqual(set(selected), {row['class'] + '#' + row['method'] for row in plan['expected_tests']})
        self.assertFalse(set(selected) & {row['class'] + '#' + row['method'] for row in plan.get('recovery_tests', [])})

    def test_boot_anr_stops_before_install_and_preserves_system_evidence(self):
        root,result=self.run_driver('preexisting');self.assertNotEqual(result.returncode,0)
        self.assertFalse((root/'installed').exists());self.assertFalse((root/'instrumented').exists())
        evidence=root/'build/device-evidence'
        self.assertFalse((evidence/'instrumentation-result.json').exists())
        report=json.loads((evidence/'health-before-install/health.json').read_text())
        self.assertEqual(report['status'],'environment_rejected_before_install')
        self.assertTrue((evidence/'health-before-install/screen.png').is_file())
        self.assertTrue((evidence/'health-before-install/dropbox-system-app-anr.txt').is_file())

    def test_startup_can_reach_strict_health_before_the_actual_driver_installs(self):
        root, result = self.run_driver('startup_then_ready')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        evidence = root/'build/device-evidence'
        health = json.loads((evidence/'health-before-install/health.json').read_text())
        self.assertTrue(health['passed']); self.assertEqual(len(health['readiness']['attempts']), 3)
        self.assertEqual(health['readiness']['attempts'][0]['errors'], [FOCUS_PENDING])
        self.assertEqual(health['readiness']['attempts'][-1]['kind'], 'strict_confirmation')
        calls = [json.loads(line) for line in (root/'calls.txt').read_text().splitlines()]
        install_index = next(i for i, call in enumerate(calls) if call[0] == 'install')
        self.assertEqual(calls[:install_index].count(['shell','dumpsys','window']), 3)
        self.assertTrue(json.loads((evidence/'instrumentation-result.json').read_text())['passed'])

    def test_actual_driver_retains_failed_confirmation_before_later_strict_health(self):
        root, result = self.run_driver('focus_lost_during_confirmation')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        evidence = root/'build/device-evidence'; health_dir = evidence/'health-before-install'
        health = json.loads((health_dir/'health.json').read_text())
        attempts = health['readiness']['attempts']
        self.assertTrue(health['passed']); self.assertEqual(len(attempts), 4)
        self.assertEqual(attempts[1]['kind'], 'strict_confirmation')
        self.assertEqual(attempts[1]['errors'], [FOCUS_PENDING])
        self.assertEqual(attempts[-1]['decision'], 'ready')
        for row in attempts:
            observed = health_dir/row['report']
            self.assertEqual(hashlib.sha256(observed.read_bytes()).hexdigest(), row['report_sha256'])
        final_directory = (health_dir/attempts[-1]['report']).parent
        self.assertEqual((health_dir/'windows.txt').read_bytes(), (final_directory/'windows.txt').read_bytes())
        self.assertEqual((health_dir/'screen.png').read_bytes(), (final_directory/'screen.png').read_bytes())
        calls = [json.loads(line) for line in (root/'calls.txt').read_text().splitlines()]
        install_index = next(i for i, call in enumerate(calls) if call[0] == 'install')
        self.assertEqual(calls[:install_index].count(['shell','dumpsys','window']), 4)

    def test_confirmation_anr_or_corrupt_screenshot_stops_actual_driver_without_retry(self):
        for mode in ('confirmation_anr', 'confirmation_png_failure'):
            with self.subTest(mode=mode):
                root, result = self.run_driver(mode)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse((root/'installed').exists()); self.assertFalse((root/'instrumented').exists())
                health_dir = root/'build/device-evidence/health-before-install'
                health = json.loads((health_dir/'health.json').read_text())
                self.assertFalse(health['passed']); self.assertEqual(len(health['readiness']['attempts']), 2)
                self.assertEqual(health['readiness']['final_reason'], 'unhealthy_or_invalid_observation')
                self.assertEqual(health['readiness']['attempts'][-1]['kind'], 'strict_confirmation')
                calls = [json.loads(line) for line in (root/'calls.txt').read_text().splitlines()]
                self.assertEqual(calls.count(['shell','dumpsys','window']), 2)
                exit_diagnostics = next(i for i, call in enumerate(calls) if call[0] == 'pull')
                self.assertEqual(calls[:exit_diagnostics].count(['exec-out','screencap','-p']), 1)
                if mode == 'confirmation_png_failure':
                    self.assertFalse(health['screenshot_complete_png'])
                    self.assertEqual((health_dir/'screen.png').read_bytes(), b'invalid PNG')
                else:
                    self.assertEqual([event['kind'] for event in health['events']], ['anr'])

    def test_anr_or_reboot_during_readiness_stops_the_actual_driver_before_install(self):
        for mode in ('startup_then_anr', 'startup_then_reboot', 'reboot_after_ready'):
            with self.subTest(mode=mode):
                root, result = self.run_driver(mode)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse((root/'installed').exists()); self.assertFalse((root/'instrumented').exists())
                evidence = root/'build/device-evidence'
                health = json.loads((evidence/'health-before-install/health.json').read_text())
                self.assertFalse(health['passed'])
                self.assertFalse(health['readiness']['passed'])
                self.assertEqual(health['readiness']['final_reason'], 'unhealthy_or_invalid_observation')
                if mode == 'reboot_after_ready':
                    self.assertEqual(health['readiness']['attempts'][-1]['kind'], 'strict_confirmation')
                    self.assertIn('Device boot identity changed while waiting for readiness', health['errors'])

    def test_midrun_anr_or_recovered_stream_crash_fails_without_rewriting_junit_passes(self):
        for mode in ('post_anr','stream_only_crash'):
            with self.subTest(mode=mode):
                root,result=self.run_driver(mode);self.assertNotEqual(result.returncode,0)
                evidence=root/'build/device-evidence'
                protocol=json.loads((evidence/'instrumentation-result.json').read_text())
                expected = json.loads((root/'tools/ci/device-test-plan.json').read_text())['expected_tests']
                self.assertTrue(protocol['passed']);self.assertEqual(protocol['passed_count'],len(expected))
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
