"""Host evidence-validation fixtures; none of these are Android execution results."""
import copy
from datetime import datetime, timezone
import json
from pathlib import Path
import shutil
import sqlite3
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from zoneinfo import ZoneInfo

from run_recovery_probe import (NAMESPACE, SERVICE, WORK_DATABASE, WORKER, Probe, bind_jobs,
                                deadline_zone, decode_history, duration_ms, next_midnight_ms,
                                read_work_database, registered_jobs, same_database_capture, sha, transition)


BOOT_A = '11111111-1111-1111-1111-111111111111'
BOOT_B = '22222222-2222-2222-2222-222222222222'


def history(day='2026-12-03', ids=(101,), wallpaper=7):
    return {'seed': 'fixture-seed', 'auto': True, 'target': 'HOME', 'last_target': 'HOME',
            'manual_date': None, 'manual_scene': None, 'manual_target': None,
            'live_owned': [], 'live_scenes': {}, 'live_request': None, 'pause_reason': None,
            'last_applied': ids[-1], 'wallpaper_ids': {'home': wallpaper},
            'transaction_id': f'{wallpaper:08x}-1111-4111-8111-111111111111',
            'years': {day[:4]: {'used': list(ids), 'date': day, 'scene': ids[-1]}},
            'cycle': {'generation': '0', 'used': list(ids), 'scene': ids[-1]}}


def encoded(value):
    text = json.dumps(value, separators=(',', ':'))
    return json.dumps({'schema_version': 3, 'payload': text, 'sha256': sha(text.encode())}).encode()


def job_record(job):
    return {'job_id': job, 'work_id': f'{job:08x}-1111-4111-8111-111111111111', 'generation': 0,
            'matches_next_midnight': True}


def snapshot(value=None, *, day='2026-12-03', boot=BOOT_A, job=12, zone='Pacific/Honolulu'):
    value = value or history(day)
    epoch = int(datetime.fromisoformat(day).replace(hour=12, tzinfo=ZoneInfo(zone)).timestamp())
    return {'history': value, 'history_sha256': sha(encoded(value)), 'local_date': day,
            'boot_id': boot, 'jobs': [job_record(job)] if job is not None else [],
            'time_zone': zone, 'epoch_seconds': epoch, 'next_midnight_epoch_ms': next_midnight_ms(epoch, zone),
            'pending_transaction': False, 'directory': 'fixture-prelaunch'}


def advanced():
    return snapshot(history('2026-12-04', (101, 102), 8), day='2026-12-04', job=14, zone='Pacific/Kiritimati')


class RecoveryShellHelpTest(unittest.TestCase):
    # Host fixture of the relevant lines in the actual API36 help response.
    HELP = b'Alarm manager service (alarm) commands:\n  help\n    Print this help text.\n  set-timezone TZ\n'

    def observe(self, directory, payload, exit_code):
        probe = Probe.__new__(Probe)

        def shell(args, *, stdout, stderr, timeout):
            self.assertEqual(args, ['adb', 'shell', 'cmd', 'alarm', 'help'])
            stdout.write(payload)
            return subprocess.CompletedProcess(args, exit_code)

        with patch('run_recovery_probe.subprocess.run', side_effect=shell):
            probe.check_timezone_shell(Path(directory))

    def test_valid_help_accepts_observed_255_and_preserves_actual_exit_evidence(self):
        for code in (0, 255):
            with self.subTest(exit_code=code), tempfile.TemporaryDirectory() as directory:
                self.observe(directory, self.HELP, code)
                record = json.loads((Path(directory) / 'alarm-help.txt.command.json').read_text())
                self.assertEqual(record['exit_code'], code)
                self.assertEqual(record['sha256'], sha(self.HELP))

    def test_permission_unknown_command_and_other_exit_status_are_rejected(self):
        cases = [(b'SecurityException: requires SET_TIME_ZONE\n', 255),
                 (b'Unknown command: set-timezone\n', 255),
                 (b'Alarm manager service (alarm) commands:\n  help\n', 0),
                 (self.HELP, 1)]
        for payload, code in cases:
            with self.subTest(payload=payload, exit_code=code), tempfile.TemporaryDirectory() as directory:
                with self.assertRaises(ValueError):
                    self.observe(directory, payload, code)


class RecoveryHistoryGuardTest(unittest.TestCase):
    def test_static_probe_requires_explicit_empty_schema3_live_state(self):
        value = history()
        self.assertEqual(decode_history(encoded(value)), value)
        for field in ('live_owned', 'live_scenes', 'live_request', 'pause_reason'):
            missing = copy.deepcopy(value)
            missing.pop(field)
            with self.subTest(missing=field), self.assertRaises(ValueError):
                decode_history(encoded(missing))
        cases = [('live_owned', ['home']), ('live_owned', None),
                 ('live_scenes', {'home': 101}), ('live_scenes', []),
                 ('live_request', {'id': '00000000-0000-0000-0000-000000000001',
                                   'date': '2026-12-03', 'scene': 101, 'surfaces': ['home']}),
                 ('pause_reason', 'wallpaper_changed'), ('pause_reason', 'unknown')]
        for field, invalid in cases:
            changed = copy.deepcopy(value)
            changed[field] = invalid
            with self.subTest(field=field, invalid=invalid), self.assertRaises(ValueError):
                decode_history(encoded(changed))

    def test_unchanged_history_waits_for_actual_background_draw(self):
        before = snapshot()
        waiting = snapshot(day='2026-12-04', value=before['history'])
        self.assertEqual(transition(before, waiting, 'timezone-forward'), 'waiting_for_background_daily_draw')

    def test_exactly_one_new_artwork_and_new_os_job_are_accepted(self):
        self.assertIsNone(transition(snapshot(), advanced(), 'timezone-forward'))
        waiting = advanced(); waiting['jobs'] = []
        self.assertEqual(transition(snapshot(), waiting, 'timezone-forward'), 'waiting_for_future_registered_os_job')
        waiting['jobs'] = snapshot()['jobs']
        self.assertEqual(transition(snapshot(), waiting, 'timezone-forward'), 'waiting_for_timezone_receiver_reschedule')

    def test_new_year_retains_previous_annual_ledger_and_continues_cycle(self):
        prior = history('2026-12-31')
        value = history('2027-01-01', (102,), 8)
        value['years']['2026'] = copy.deepcopy(prior['years']['2026'])
        value['cycle']['used'] = [101, 102]
        before = snapshot(prior, day='2026-12-31')
        forward = snapshot(value, day='2027-01-01', job=14, zone='Pacific/Kiritimati')
        self.assertIsNone(transition(before, forward, 'timezone-forward'))
        rebooted = copy.deepcopy(forward); rebooted['boot_id'] = BOOT_B
        self.assertIsNone(transition(forward, rebooted, 'after-reboot'))
        waiting = copy.deepcopy(rebooted); waiting.update(local_date='2026-12-31', jobs=[job_record(18)])
        self.assertEqual(transition(rebooted, waiting, 'timezone-rollback'), 'waiting_for_prior_year_ownership_restoration')
        restored = copy.deepcopy(value)
        restored.update(last_applied=101, wallpaper_ids={'home': 9}, transaction_id='00000009-1111-4111-8111-111111111111')
        after = snapshot(restored, day='2026-12-31', boot=BOOT_B, job=18)
        self.assertIsNone(transition(rebooted, after, 'timezone-rollback'))
        self.assertEqual(after['history']['years'], rebooted['history']['years'])
        self.assertEqual(after['history']['cycle'], rebooted['history']['cycle'])
        for field in ('years', 'cycle'):
            invalid = copy.deepcopy(after); invalid['history'][field] = {}
            with self.subTest(field=field), self.assertRaises(ValueError):
                transition(rebooted, invalid, 'timezone-rollback')

    def test_extra_draw_repeated_selection_seed_reset_or_annual_loss_is_rejected(self):
        def change_seed(value): value['seed'] = 'replaced'
        def extra_draw(value): value['cycle']['used'].append(103)
        def repeat(value): value['last_applied'] = 101
        def erase_year(value): value['years']['2026']['used'] = [102]
        def no_os_change(value): value['wallpaper_ids']['home'] = 7
        for alter in (change_seed, extra_draw, repeat, erase_year, no_os_change):
            with self.subTest(alter=alter.__name__):
                after = advanced(); alter(after['history'])
                with self.assertRaises(ValueError): transition(snapshot(), after, 'timezone-forward')

    def test_reboot_requires_changed_boot_and_exactly_preserved_history(self):
        before = advanced(); after = copy.deepcopy(before); after['boot_id'] = BOOT_B
        self.assertIsNone(transition(before, after, 'after-reboot'))
        with self.assertRaises(ValueError): transition(before, before, 'after-reboot')
        after['history_sha256'] = 'b' * 64
        with self.assertRaises(ValueError): transition(before, after, 'after-reboot')

    def test_rollback_requires_new_future_job_without_history_change(self):
        before = advanced(); after = copy.deepcopy(before)
        after.update(local_date='2026-12-03', jobs=[job_record(18)])
        self.assertIsNone(transition(before, after, 'timezone-rollback'))
        after['boot_id'] = BOOT_B
        with self.assertRaises(ValueError): transition(before, after, 'timezone-rollback')

    def test_checksum_wrong_schema_manual_pause_and_duplicate_ids_fail_closed(self):
        value = history(); data = encoded(value)
        self.assertEqual(decode_history(data), value)
        damaged = json.loads(data); damaged['sha256'] = '0' * 64
        with self.assertRaises(ValueError): decode_history(json.dumps(damaged).encode())
        damaged = json.loads(data); damaged['schema_version'] = 1
        with self.assertRaises(ValueError): decode_history(json.dumps(damaged).encode())
        value['manual_date'] = '2026-12-03'
        with self.assertRaises(ValueError): decode_history(encoded(value))
        value['manual_date'] = None; value['cycle']['used'] = [101, 101]
        with self.assertRaises(ValueError): decode_history(encoded(value))

    def test_same_civil_date_phase_requires_a_real_utc_deadline_change(self):
        before = snapshot()
        after = copy.deepcopy(before)
        after.update(jobs=[job_record(14)], time_zone='Pacific/Marquesas',
                     next_midnight_epoch_ms=next_midnight_ms(before['epoch_seconds'], 'Pacific/Marquesas'))
        self.assertIsNone(transition(before, after, 'timezone-deadline'))
        wrong = copy.deepcopy(after); wrong['next_midnight_epoch_ms'] = before['next_midnight_epoch_ms']
        with self.assertRaises(ValueError): transition(before, wrong, 'timezone-deadline')
        after['jobs'][0]['matches_next_midnight'] = False
        with self.assertRaises(ValueError): transition(before, after, 'timezone-deadline')

    def test_zone_selection_avoids_marquesas_midnight_and_keeps_the_civil_date(self):
        for instant, expected in [('2026-12-04T09:24:59+00:00', 'Pacific/Marquesas'),
                                  ('2026-12-04T09:25:00+00:00', 'Pacific/Pago_Pago'),
                                  ('2026-12-04T09:59:59+00:00', 'Pacific/Pago_Pago'),
                                  ('2026-12-04T10:00:00+00:00', 'Pacific/Marquesas')]:
            epoch = int(datetime.fromisoformat(instant).timestamp())
            local = datetime.fromtimestamp(epoch, timezone.utc).astimezone(ZoneInfo('Pacific/Honolulu')).date().isoformat()
            record = {'epoch_seconds': epoch, 'local_date': local,
                      'next_midnight_epoch_ms': next_midnight_ms(epoch, 'Pacific/Honolulu')}
            with self.subTest(instant=instant):
                chosen = deadline_zone(record)
                self.assertEqual(chosen, expected)
                self.assertEqual(datetime.fromtimestamp(epoch, timezone.utc).astimezone(ZoneInfo(chosen)).date().isoformat(), local)
                self.assertGreaterEqual(abs(next_midnight_ms(epoch, chosen) - record['next_midnight_epoch_ms']), 1_800_000)


class RegisteredJobGuardTest(unittest.TestCase):
    @staticmethod
    def job(*, future=True, namespace=NAMESPACE, service=SERVICE, remaining=None,
            work_id='aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', generation=0):
        remaining = remaining if remaining is not None else ('+12h0m0s0ms' if future else 'none')
        return f'  JOB {namespace}:u0a123/18: fixture\n    JobInfo:\n      Service: {service}\n' + \
            ('      Minimum latency: +12h0m0s0ms\n' if future else '') + \
            (f'      Extras: {{EXTRA_WORK_SPEC_ID={work_id}, EXTRA_WORK_SPEC_GENERATION={generation}}}\n' if work_id is not None else '      Extras: mParcelledData.dataSize=180\n') + \
            f'    Run time: earliest={remaining}, latest=none, original latest=none\n'

    def test_registered_namespaced_future_job_is_detected(self):
        found = registered_jobs('Registered 1 jobs:\n' + self.job() + '\nConnectivityController:\n')
        self.assertEqual(found, [{'job_id': 18, 'identity': NAMESPACE + ':u0a123/18',
                                  'work_id': 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', 'work_generation': 0,
                                  'remaining_earliest_ms': 43_200_000}])

    def test_historical_job_or_immediate_request_cannot_prove_future_schedule(self):
        self.assertEqual(registered_jobs('Registered 0 jobs:\n  None.\n\nRecently completed jobs:\n' + self.job()), [])
        self.assertEqual(registered_jobs('Registered 1 jobs:\n' + self.job(future=False)), [])
        self.assertEqual(registered_jobs('Registered 1 jobs:\n' + self.job(service='fixture.other/JobService')), [])

    def test_old_minimum_latency_cannot_turn_an_overdue_job_into_future_evidence(self):
        for remaining in ('-1h0m0s0ms', '0', '+0ms', 'none'):
            with self.subTest(remaining=remaining):
                self.assertEqual(registered_jobs('Registered 1 jobs:\n' + self.job(remaining=remaining)), [])
        self.assertEqual(duration_ms('+1d2h3m4s5ms'), 93_784_005)
        for remaining in ('unknown', '+1hgarbage', '+', '123ms'):
            with self.subTest(remaining=remaining), self.assertRaises(ValueError): duration_ms(remaining)

    def test_parcelled_extras_require_database_binding_and_visible_mismatch_is_rejected(self):
        jobs = registered_jobs('Registered 1 jobs:\n' + self.job(work_id=None))
        self.assertEqual(bind_jobs(jobs, None), [])
        row = {'job_id': 18, 'work_id': 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', 'generation': 0, 'state': 0}
        self.assertEqual(bind_jobs(jobs, [row])[0]['work_id'], row['work_id'])
        visible = registered_jobs('Registered 1 jobs:\n' + self.job())
        row['work_id'] = 'bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee'
        with self.assertRaises(ValueError): bind_jobs(visible, [row])
        with self.assertRaises(ValueError): registered_jobs('Registered 1 jobs:\n' + self.job(work_id='not-a-uuid'))

    def test_visible_os_generation_must_match_database_even_when_uuid_and_job_id_match(self):
        jobs = registered_jobs('Registered 1 jobs:\n' + self.job(generation=9))
        row = {'job_id': 18, 'work_id': 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', 'generation': 0, 'state': 0}
        with self.assertRaisesRegex(ValueError, 'generation disagrees'):
            bind_jobs(jobs, [row])
        row['generation'] = 9
        self.assertEqual(bind_jobs(jobs, [row])[0]['generation'], 9)
        for generation in ('unknown', -1):
            with self.subTest(generation=generation), self.assertRaises(ValueError):
                registered_jobs('Registered 1 jobs:\n' + self.job(generation=generation))

    def test_unknown_dump_permission_denial_or_wrong_namespace_fails_closed(self):
        for raw in ('Permission Denial', "Can't find service: jobscheduler", 'unrecognized output',
                    'Registered 1 jobs:\n' + self.job(namespace='unexpected')):
            with self.subTest(raw=raw), self.assertRaises(ValueError): registered_jobs(raw)


class WorkDatabaseEvidenceTest(unittest.TestCase):
    def test_checkpoint_or_swapped_wal_capture_never_falls_back_to_the_base_database(self):
        first = {'complete': True, 'files': {WORK_DATABASE: {'bytes': 4096, 'sha256': 'base'},
                                             WORK_DATABASE + '-wal': {'bytes': 2048, 'sha256': 'wal-a'}}}
        self.assertTrue(same_database_capture(first, copy.deepcopy(first)))
        for alteration in ('missing-wal', 'swapped-wal', 'checkpoint', 'failed-read'):
            second = copy.deepcopy(first)
            if alteration == 'missing-wal': del second['files'][WORK_DATABASE + '-wal']
            elif alteration == 'swapped-wal': second['files'][WORK_DATABASE + '-wal']['sha256'] = 'wal-b'
            elif alteration == 'checkpoint': second['files'][WORK_DATABASE]['sha256'] = 'base-after-checkpoint'
            else: second['complete'] = False
            with self.subTest(alteration=alteration): self.assertFalse(same_database_capture(first, second))

    def test_readonly_copied_wal_supplies_actual_mapping_and_generation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); source = root / WORK_DATABASE
            with sqlite3.connect(source) as writer:
                writer.execute('PRAGMA journal_mode=WAL')
                writer.execute('PRAGMA wal_autocheckpoint=0')
                writer.executescript('''CREATE TABLE WorkSpec (id TEXT PRIMARY KEY, generation INTEGER, state INTEGER, worker_class_name TEXT);
                    CREATE TABLE WorkName (name TEXT, work_spec_id TEXT);
                    CREATE TABLE SystemIdInfo (work_spec_id TEXT, generation INTEGER, system_id INTEGER);''')
                work = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee'
                writer.execute('INSERT INTO WorkSpec VALUES (?, 3, 0, ?)', (work, WORKER))
                writer.execute('INSERT INTO WorkName VALUES (?, ?)', ('yoru.daily.rotation', work))
                writer.execute('INSERT INTO SystemIdInfo VALUES (?, 3, 18)', (work,))
                writer.commit()
                copied = root / 'copied'; copied.mkdir()
                for name in (WORK_DATABASE, WORK_DATABASE + '-wal'): shutil.copyfile(root / name, copied / name)
                before = {name: sha((copied / name).read_bytes()) for name in (WORK_DATABASE, WORK_DATABASE + '-wal')}
                rows = read_work_database(copied / WORK_DATABASE)
                self.assertEqual(rows, [{'work_id': work, 'generation': 3, 'state': 0, 'job_id': 18}])
                self.assertEqual(before, {name: sha((copied / name).read_bytes()) for name in before})
                (copied / WORK_DATABASE).write_bytes(b'not a SQLite database')
                (copied / (WORK_DATABASE + '-wal')).write_bytes(b'not a WAL')
                with self.assertRaises(sqlite3.DatabaseError): read_work_database(copied / WORK_DATABASE)


class RecoveryOrchestrationGuardTest(unittest.TestCase):
    def probe(self, directory):
        probe = Probe.__new__(Probe)
        probe.output = Path(directory)
        probe.report = {'phases': []}
        return probe

    def test_verifier_cannot_replace_work_identity_while_reusing_the_integer_job_id(self):
        observed = advanced()
        proof = {'history_sha256': observed['history_sha256'], 'platform_job_id': observed['jobs'][0]['job_id'],
                 'work_id': 'bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee', 'work_generation': 0,
                 'next_schedule_time_ms': observed['next_midnight_epoch_ms']}
        with tempfile.TemporaryDirectory() as directory:
            probe = self.probe(directory)
            with patch.object(probe, 'instrument', return_value=proof) as invocation:
                with self.assertRaisesRegex(ValueError, 'job/WorkSpec identity'):
                    probe.verify_phase(observed, 'timezone-forward')
                extras = invocation.call_args.args[2]
                self.assertEqual(extras['preExistingJobs'], '14:' + observed['jobs'][0]['work_id'] + ':0')
                self.assertEqual(probe.report['phases'], [])

    def test_stabilization_restarts_when_work_identity_changes_with_same_integer_id(self):
        before = snapshot()
        candidate = copy.deepcopy(before)
        candidate.update(jobs=[job_record(14)], time_zone='Pacific/Marquesas',
                         next_midnight_epoch_ms=next_midnight_ms(before['epoch_seconds'], 'Pacific/Marquesas'))
        changed = copy.deepcopy(candidate)
        changed['jobs'][0]['work_id'] = 'bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee'
        observations = [candidate, changed, changed, changed]
        clock = [0.0]
        with tempfile.TemporaryDirectory() as directory:
            probe = self.probe(directory)
            with patch.object(probe, 'observe', side_effect=observations) as observe, \
                    patch.object(probe, 'adb', return_value=b'host-fixture-only'), \
                    patch('run_recovery_probe.png_complete', return_value=True), \
                    patch('run_recovery_probe.time.monotonic', side_effect=lambda: clock[0]), \
                    patch('run_recovery_probe.time.sleep', side_effect=lambda seconds: clock.__setitem__(0, clock[0] + seconds)):
                accepted = probe.wait_recovery(before, 'timezone-deadline', 'Pacific/Marquesas')
            self.assertEqual(observe.call_count, 4)
            self.assertEqual(accepted['jobs'][0]['work_id'], changed['jobs'][0]['work_id'])


if __name__ == '__main__':
    unittest.main()
