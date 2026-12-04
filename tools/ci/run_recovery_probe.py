#!/usr/bin/env python3
"""Real timezone/reboot recovery on one fresh, disposable API 36 emulator.

Uses the exact build-job APK pair. No synthetic protected broadcasts, force-stop,
history fixtures, app data reset, forced job execution, or log clearing. Each
intentional boot has its own unchanged strict health gate and continuous log.
"""
from __future__ import annotations

import argparse
from contextlib import closing
from datetime import date, datetime, time as civil_time, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import sys
import time
from uuid import UUID
from zoneinfo import ZoneInfo

from device_artifacts import load_plan, require, verify
from device_health import BOOT_ID, png_complete
from parse_instrumentation import junit, parse

PACKAGE = 'com.orihon.yoru.debug'
NAMESPACE = 'androidx.work.systemjobscheduler'
SERVICE = PACKAGE + '/androidx.work.impl.background.systemjob.SystemJobService'
HISTORY = 'files/yoru-history.json'
START_ZONE = 'Pacific/Honolulu'
FORWARD_ZONE = 'Pacific/Kiritimati'
PHASE_BUDGET = 120.0
WORK_DATABASE = 'androidx.work.workdb'
WORKER = 'com.orihon.yoru.platform.RotationWorker'


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def write_json(path: Path, value: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2) + '\n')


def next_midnight_ms(epoch_seconds: int, zone: str) -> int:
    local = datetime.fromtimestamp(epoch_seconds, timezone.utc).astimezone(ZoneInfo(zone))
    return int(datetime.combine(local.date() + timedelta(days=1), civil_time.min, ZoneInfo(zone)).timestamp() * 1000)


def deadline_zone(snapshot: dict) -> str:
    """Keep Honolulu's civil date while moving the next midnight by 30 or 60 minutes."""
    instant = datetime.fromtimestamp(snapshot['epoch_seconds'], timezone.utc)
    for zone in ('Pacific/Marquesas', 'Pacific/Pago_Pago'):
        if instant.astimezone(ZoneInfo(zone)).date().isoformat() == snapshot['local_date'] and \
                abs(next_midnight_ms(snapshot['epoch_seconds'], zone) - snapshot['next_midnight_epoch_ms']) >= 1_800_000 and \
                next_midnight_ms(snapshot['epoch_seconds'], zone) - snapshot['epoch_seconds'] * 1000 > 300_000:
            return zone
    raise ValueError('No supported same-date deadline-shift zone matched the observed OS clock')


def duration_ms(text: str) -> int | None:
    if text == 'none':
        return None
    if text == '0':
        return 0
    value = re.fullmatch(r'([+-])(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?(?:(\d+)ms)?', text)
    require(value is not None and any(part is not None for part in value.groups()[1:]), 'Unrecognized OS remaining runtime')
    units = (86_400_000, 3_600_000, 60_000, 1_000, 1)
    total = sum(int(part or 0) * unit for part, unit in zip(value.groups()[1:], units))
    return total if value[1] == '+' else -total


def canonical_uuid(value: str) -> bool:
    try:
        return isinstance(value, str) and str(UUID(value)) == value
    except (ValueError, AttributeError):
        return False


def same_database_capture(first: dict, second: dict) -> bool:
    """No missing-WAL fallback: both complete source-file captures must agree."""
    return first.get('complete') is True and second.get('complete') is True and \
        first.get('files') == second.get('files') and WORK_DATABASE in first.get('files', {})


def read_work_database(database: Path) -> list[dict]:
    """Query copied, twice-matching DB/WAL bytes only; never open the device DB."""
    with closing(sqlite3.connect(database.resolve().as_uri() + '?mode=ro', uri=True)) as connection:
        connection.execute('PRAGMA query_only=ON')
        require(connection.execute('PRAGMA integrity_check').fetchall() == [('ok',)], 'Copied WorkManager SQLite integrity failed')
        require(connection.execute('PRAGMA foreign_key_check').fetchall() == [], 'Copied WorkManager foreign keys failed')
        rows = connection.execute('''SELECT w.id, w.generation, w.state, w.worker_class_name,
                    s.system_id, s.generation
                FROM WorkSpec w JOIN WorkName n ON n.work_spec_id = w.id
                LEFT JOIN SystemIdInfo s ON s.work_spec_id = w.id AND s.generation = w.generation
                WHERE n.name = ? AND w.state IN (0, 1, 4)''', ('yoru.daily.rotation',)).fetchall()
    result = []
    for work_id, generation, state, worker, job_id, system_generation in rows:
        require(canonical_uuid(work_id) and type(generation) is int and generation >= 0,
                'Invalid WorkManager identity or generation')
        require(worker == WORKER, 'Unique daily work points at a different worker')
        require(job_id is None or (type(job_id) is int and job_id >= 0 and system_generation == generation),
                'Invalid WorkManager-to-OS job mapping')
        result.append({'work_id': work_id, 'generation': generation, 'state': state, 'job_id': job_id})
    return result


def bind_jobs(jobs: list[dict], database_rows: list[dict] | None) -> list[dict]:
    # A replacement can briefly expose an old and a new job. Wait for one
    # ENQUEUED unique request and one corresponding future OS job to settle.
    if database_rows is None or len(database_rows) != 1 or len(jobs) != 1:
        return []
    row, job = database_rows[0], jobs[0]
    if row['state'] != 0 or row['job_id'] != job['job_id']:
        return []
    require(job['work_id'] is None or job['work_id'] == row['work_id'],
            'Registered OS WorkSpec identity disagrees with the pre-launch database mapping')
    require(job.get('work_generation') is None or job['work_generation'] == row['generation'],
            'Registered OS WorkSpec generation disagrees with the pre-launch database mapping')
    return [dict(job, work_id=row['work_id'], generation=row['generation'],
                 identity_source='prelaunch_database_and_os_job' if job['work_id'] is None else 'os_extras_and_prelaunch_database')]


def job_signature(snapshot: dict) -> tuple:
    return tuple(sorted((row['job_id'], row['work_id'], row['generation']) for row in snapshot['jobs']))


def decode_history(data: bytes) -> dict:
    envelope = json.loads(data)
    require(envelope.get('schema_version') == 3, 'Expected the real schema-3 history')
    text = envelope['payload']
    require(isinstance(text, str) and sha(text.encode()) == envelope['sha256'], 'History checksum mismatch')
    value = json.loads(text)
    require(value.get('live_owned') == [] and value.get('live_scenes') == {} and
            'live_request' in value and value['live_request'] is None and
            'pause_reason' in value and value['pause_reason'] is None,
            'The static recovery probe must have explicit empty live state and no pause reason')
    require(value.get('auto') is True and value.get('target') == 'HOME', 'Automatic HOME rotation is not enabled')
    require(all(value.get(key) is None for key in ('manual_date', 'manual_scene', 'manual_target')),
            'A manual selection must not influence the recovery probe')
    require(type(value.get('wallpaper_ids', {}).get('home')) is int and value['wallpaper_ids']['home'] > 0,
            'No committed OS home wallpaper identity')
    require(value.get('last_target') == 'HOME', 'The committed wallpaper target changed')
    require(isinstance(value.get('years'), dict) and bool(value['years']), 'Missing annual history')
    for record in [*value['years'].values(), value['cycle']]:
        ids = record['used']
        require(isinstance(ids, list) and all(type(i) is int and 1 <= i <= 730 for i in ids) and
                len(ids) == len(set(ids)), 'Invalid or repeated artwork identity in durable history')
        require(record['scene'] in ids, 'Committed artwork is absent from its history')
    return value


def registered_jobs(raw: str) -> list[dict]:
    """Read only registered future jobs, never a completed-job history mention.

    AOSP's dump gives namespaced JOB identities and full Service records in the
    Registered section. Unknown/denied output fails closed; raw dumps are kept.
    """
    lines = raw.splitlines()
    header = next((i for i, line in enumerate(lines) if re.fullmatch(r'\s*Registered \d+ jobs:\s*', line)), None)
    require(header is not None, 'JobScheduler did not expose a recognized Registered jobs section')
    indent = len(lines[header]) - len(lines[header].lstrip())
    section = []
    for line in lines[header + 1:]:
        if line.strip() and len(line) - len(line.lstrip()) <= indent:
            break
        section.append(line)
    text = '\n'.join(section)
    starts = list(re.finditer(r'(?m)^\s*JOB (?P<identity>\S+): [^\n]*$', text))
    found = []
    for i, match in enumerate(starts):
        block = text[match.start():starts[i + 1].start() if i + 1 < len(starts) else len(text)]
        if not re.search(r'^\s*Service: ' + re.escape(SERVICE) + r'\s*$', block, re.MULTILINE):
            continue
        identity = re.fullmatch(re.escape(NAMESPACE) + r':[^/\s]+/(?P<id>\d+)', match['identity'])
        require(identity is not None, 'Registered Yoru job lacks the expected WorkManager namespace')
        # Original minimum latency is not evidence that a job is still future.
        # AOSP's Run time earliest is relative to this dump's elapsed realtime.
        runtime = re.search(r'^\s*Run time: earliest=([^,\n]+),', block, re.MULTILINE)
        require(runtime is not None, 'Registered Yoru job has no remaining runtime observation')
        remaining = duration_ms(runtime[1].strip())
        if remaining is None or remaining <= 0:
            continue
        work_id = re.search(r'EXTRA_WORK_SPEC_ID=([^,}\]\s]+)', block)
        require(work_id is None or canonical_uuid(work_id[1]), 'Registered OS WorkSpec identity is not a canonical UUID')
        generation = re.search(r'EXTRA_WORK_SPEC_GENERATION=([^,}\]\s]+)', block)
        require(generation is None or (re.fullmatch(r'\d+', generation[1]) is not None and
                                      0 <= int(generation[1]) <= 2_147_483_647),
                'Registered OS WorkSpec generation is invalid')
        found.append({'job_id': int(identity['id']), 'identity': match['identity'],
                      'work_id': work_id[1] if work_id else None,
                      'work_generation': int(generation[1]) if generation else None,
                      'remaining_earliest_ms': remaining})
    require(len({row['job_id'] for row in found}) == len(found), 'Duplicated registered OS job identity')
    return found


def transition(before: dict, after: dict, phase: str) -> str | None:
    """Return only legitimate pending states; reject corrupt/extra draws immediately."""
    prior, value = before['history'], after['history']
    old_ids = job_signature(before)
    new_ids = job_signature(after)
    if phase == 'timezone-forward':
        require(after['boot_id'] == before['boot_id'], 'Unexpected reboot during timezone advance')
        require(date.fromisoformat(after['local_date']) == date.fromisoformat(before['local_date']) + timedelta(days=1),
                'Timezone probe did not advance exactly one civil date; inspect the observed clock')
        if after['history_sha256'] == before['history_sha256']:
            return 'waiting_for_background_daily_draw'
        require(value['seed'] == prior['seed'], 'Recovery replaced the installation seed')
        require(value['cycle']['generation'] == prior['cycle']['generation'], 'Unexpected cycle reset')
        old_cycle, new_cycle = set(prior['cycle']['used']), set(value['cycle']['used'])
        require(old_cycle < new_cycle and len(new_cycle) == len(old_cycle) + 1,
                'Timezone advance did not commit exactly one new cycle artwork')
        require(value['last_applied'] == value['cycle']['scene'] and value['last_applied'] in new_cycle - old_cycle,
                'Timezone advance repeated an artwork or committed inconsistent selection')
        current_year = str(date.fromisoformat(after['local_date']).year)
        annual = value['years'][current_year]
        require(annual['date'] == after['local_date'] and annual['scene'] == value['last_applied'],
                'The new draw was not committed to the observed local date')
        require(set(value['years']) == set(prior['years']) | {current_year}, 'Annual ledgers disappeared or appeared unexpectedly')
        for year, old in prior['years'].items():
            if year != current_year:
                require(value['years'][year] == old, 'A timezone change rewrote another year ledger')
        old_annual = set(prior['years'].get(current_year, {}).get('used', []))
        require(set(annual['used']) == old_annual | {value['last_applied']} and value['last_applied'] not in old_annual,
                'Timezone change repeated or erased annual history')
        require(value['wallpaper_ids']['home'] != prior['wallpaper_ids']['home'], 'New draw did not persist a new OS wallpaper ID')
    elif phase == 'timezone-deadline':
        require(after['boot_id'] == before['boot_id'], 'Unexpected reboot during deadline relocation')
        require(after['local_date'] == before['local_date'], 'Same-date timezone probe crossed a civil date')
        require(after['history_sha256'] == before['history_sha256'], 'Same-date timezone change consumed or altered a draw')
        require(abs(after['next_midnight_epoch_ms'] - before['next_midnight_epoch_ms']) >= 1_800_000,
                'The timezone phase did not move the expected UTC midnight by at least 30 minutes')
    elif phase == 'after-reboot':
        require(after['history_sha256'] == before['history_sha256'],
                f'{phase} changed durable history or consumed an extra draw')
        require(after['boot_id'] != before['boot_id'], 'The intentional reboot did not produce a new boot identity')
        require(after['local_date'] == before['local_date'], 'Civil date crossed during the reboot observation')
    elif phase == 'timezone-rollback':
        require(after['boot_id'] == before['boot_id'], 'Unexpected reboot during timezone rollback')
        current_date, previous_date = date.fromisoformat(after['local_date']), date.fromisoformat(before['local_date'])
        require(current_date == previous_date - timedelta(days=1), 'Timezone rollback did not restore the preceding civil date')
        if current_date.year == previous_date.year:
            require(after['history_sha256'] == before['history_sha256'], 'Same-year rollback changed history or consumed an extra draw')
        else:
            # Returning to an existing prior-year selection legitimately reapplies
            # that artwork. Its annual ledger and the continuous cycle stay intact.
            if after['history_sha256'] == before['history_sha256']:
                return 'waiting_for_prior_year_ownership_restoration'
            mutable = {'last_applied', 'wallpaper_ids', 'transaction_id'}
            require({k: v for k, v in value.items() if k not in mutable} ==
                    {k: v for k, v in prior.items() if k not in mutable}, 'Year rollback modified draw history or unrelated preferences')
            require(value['last_applied'] == prior['years'][str(current_date.year)]['scene'],
                    'Year rollback did not restore that year\'s already-selected artwork')
            require(value['wallpaper_ids']['home'] != prior['wallpaper_ids']['home'] and
                    canonical_uuid(value.get('transaction_id')) and value['transaction_id'] != prior.get('transaction_id'),
                    'Prior-year restoration did not commit fresh OS ownership metadata')
    else:
        raise ValueError('Unknown recovery phase')
    if not new_ids:
        return 'waiting_for_future_registered_os_job'
    if phase != 'after-reboot' and new_ids == old_ids:
        return 'waiting_for_timezone_receiver_reschedule'
    require(all(row['matches_next_midnight'] for row in after['jobs']),
            'The pre-launch OS remaining runtime does not target the observed timezone\'s next midnight')
    return None


class Probe:
    def __init__(self, root: Path, artifacts: Path, output: Path, commit: str):
        self.root, self.artifacts, self.output, self.commit = root, artifacts, output, commit
        self.output.mkdir(parents=True, exist_ok=False)
        self.plan = load_plan(root / 'tools/ci/device-test-plan.json')
        self.segment = None
        self.original_zone = None
        self.original_auto_zone = None
        self.report = {'schema_version': 1, 'commit': commit, 'passed': False, 'phases': [], 'errors': [],
                       'scope': 'Real API 36 timezone and reboot probe. No exact-time, Doze, OEM or physical-device guarantee.'}

    def command(self, args: list[str], path: Path, *, timeout: float = 10.0, deadline: float | None = None,
                allowed_exit_codes: tuple[int, ...] = (0,)) -> bytes:
        path.parent.mkdir(parents=True, exist_ok=True)
        budget = min(timeout, deadline - time.monotonic()) if deadline is not None else timeout
        require(budget > 0, 'Observation deadline exhausted before command')
        record = {'command': args, 'timeout_seconds': budget, 'started_epoch_seconds': time.time()}
        with path.open('wb') as out, path.with_name(path.name + '.stderr').open('wb') as err:
            try:
                result = subprocess.run(args, stdout=out, stderr=err, timeout=budget)
                record['exit_code'] = result.returncode
            except (OSError, subprocess.TimeoutExpired) as error:
                record.update(exit_code=None, error=str(error))
        data = path.read_bytes()
        record.update(bytes=len(data), sha256=sha(data), completed_epoch_seconds=time.time())
        write_json(path.with_name(path.name + '.command.json'), record)
        require(record['exit_code'] in allowed_exit_codes, f'Observation command failed; inspect {path}: {record}')
        return data

    def adb(self, args: list[str], path: Path, **options) -> bytes:
        return self.command(['adb', *args], path, **options)

    def check_timezone_shell(self, facts: Path) -> None:
        # AOSP's default help handler returns -1 even after printing valid help;
        # adb exposes that as 255. Only this read-only help query accepts it.
        help_text = self.adb(['shell', 'cmd', 'alarm', 'help'], facts / 'alarm-help.txt',
                             allowed_exit_codes=(0, 255)).decode()
        require(help_text.startswith('Alarm manager service (alarm) commands:\n') and
                re.search(r'^\s+set-timezone TZ\s*$', help_text, re.MULTILINE) is not None,
                'Hosted shell did not expose recognized AlarmManager timezone help; recovery is unverified')

    def start_segment(self, name: str, *, collect_during_boot: bool = False):
        require(self.segment is None, 'Prior boot segment is still open')
        directory = self.output / name
        directory.mkdir()
        self.segment = {'directory': directory, 'process': None, 'files': []}
        if collect_during_boot:
            self.start_log()
            self.wait_boot(directory)
        self.command([sys.executable, str(self.root / 'tools/ci/device_health.py'), '--phase', 'before-install',
                      '--output', str(directory / 'health-before')], directory / 'preflight.txt', timeout=90)
        if not collect_during_boot:
            self.start_log()
        return json.loads((directory / 'health-before/health.json').read_text())

    def start_log(self):
        part = self.segment
        out = (part['directory'] / 'continuous-logcat.txt').open('wb')
        err = (part['directory'] / 'continuous-logcat.stderr').open('wb')
        part['files'] = [out, err]
        part['process'] = subprocess.Popen(['adb', 'logcat', '-b', 'all', '-v', 'threadtime'], stdout=out, stderr=err)

    def stop_segment(self):
        part, self.segment = self.segment, None
        if part is None:
            return
        process = part['process']
        monitor = {'started': process is not None, 'alive_before_stop': process is not None and process.poll() is None,
                   'stop_requested': False, 'forced_stop': False, 'exit_code': None}
        if process is not None:
            if monitor['alive_before_stop']:
                process.terminate()
                monitor['stop_requested'] = True
            try:
                monitor['exit_code'] = process.wait(timeout=2)
            except subprocess.TimeoutExpired:
                monitor['forced_stop'] = True
                process.kill()  # Only this host's log reader, never an Android process.
                monitor['exit_code'] = process.wait(timeout=2)
        for stream in part['files']:
            stream.close()
        directory = part['directory']
        write_json(directory / 'monitor.json', monitor)
        if process is not None:
            self.command([sys.executable, str(self.root / 'tools/ci/device_health.py'), '--phase', 'after-run',
                          '--output', str(directory / 'health-after'), '--baseline', str(directory / 'health-before/health.json'),
                          '--stream', str(directory / 'continuous-logcat.txt'), '--monitor', str(directory / 'monitor.json')],
                         directory / 'postflight.txt', timeout=120)

    def wait_boot(self, directory: Path):
        deadline = time.monotonic() + 120
        attempts = []
        while True:
            value = self.adb(['shell', 'getprop', 'sys.boot_completed'],
                             directory / f'boot-wait-{len(attempts) + 1:03}.txt', deadline=deadline).decode().strip()
            attempts.append({'value': value, 'observed_epoch_seconds': time.time()})
            write_json(directory / 'boot-wait.json', {'attempts': attempts, 'passed': value == '1'})
            require(value in ('', '0', '1'), 'Unexpected boot-completed property')
            if value == '1':
                return
            require(time.monotonic() < deadline, 'The real reboot did not complete within 120 seconds')
            time.sleep(min(1, max(0, deadline - time.monotonic())))

    def change_zone(self, zone: str, name: str):
        require(re.fullmatch(r'[A-Za-z0-9_+./-]+', zone) is not None, 'Invalid observed timezone ID')
        directory = self.output / 'timezone-commands' / name
        self.adb(['shell', 'cmd', 'alarm', 'set-timezone', zone], directory / 'set-timezone.txt')
        actual = self.adb(['shell', 'getprop', 'persist.sys.timezone'], directory / 'actual-zone.txt').decode().strip()
        require(actual == zone, 'The real AlarmManager timezone command did not change the OS timezone')

    def instrument(self, method: str, phase: str, extras: dict | None = None) -> dict:
        rows = [row for row in self.plan.get('recovery_tests', []) if row['method'] == method]
        require(len(rows) == 1, 'The helper identity is absent from the exact build-bound plan')
        plan = {key: self.plan[key] for key in ('schema_version', 'instrumentation')}
        plan['expected_tests'] = rows
        directory = self.output / 'instrumentation' / phase
        directory.mkdir(parents=True)
        write_json(directory / 'phase-plan.json', plan)
        command = ['adb', 'shell', 'am', 'instrument', '-w', '-r', '-e', 'yoruIsolatedDevice', 'true',
                   '-e', 'class', rows[0]['class'] + '#' + method]
        for key, value in (extras or {}).items():
            command.extend(['-e', key, str(value)])
        command.append(plan['instrumentation'])
        raw_file = directory / 'raw.txt'
        status = 0
        try:
            self.command(command, raw_file, timeout=180)
        except ValueError:
            metadata = json.loads(raw_file.with_name('raw.txt.command.json').read_text())
            status = metadata.get('exit_code') if type(metadata.get('exit_code')) is int else 124
        raw = raw_file.read_bytes()
        result = parse(raw.decode(errors='replace'), plan, status)
        result['raw_stream_sha256'] = sha(raw)
        write_json(directory / 'result.json', result)
        (directory / 'junit.xml').write_bytes(junit(result))
        require(result['passed'], f'The real {phase} instrumentation phase failed; inspect {directory}')
        data = self.adb(['exec-out', 'run-as', PACKAGE, 'cat', f'files/yoru-recovery-probe/{phase}.json'],
                        directory / 'observation.json')
        observation = json.loads(data)
        require(observation['phase'] == phase, 'Helper evidence is from a different phase')
        return observation

    def copy_work_database(self, directory: Path, *, deadline: float) -> list[dict] | None:
        captures = []
        for label in ('first', 'second'):
            part = directory / label
            before = self.adb(['exec-out', 'run-as', PACKAGE, 'ls', '-1', 'no_backup'], part / 'listing-before.txt',
                              deadline=deadline).decode().splitlines()
            names = {name for name in before if name in (WORK_DATABASE, WORK_DATABASE + '-wal', WORK_DATABASE + '-journal')}
            require(WORK_DATABASE in names, 'The expected WorkManager database is unavailable before app relaunch')
            complete = WORK_DATABASE + '-journal' not in names
            files = {}
            for name in sorted(names - {WORK_DATABASE + '-journal'}):
                target = part / name
                data = self.adb(['exec-out', 'run-as', PACKAGE, 'cat', 'no_backup/' + name], target,
                                deadline=deadline, allowed_exit_codes=(0, 1))
                command = json.loads(target.with_name(target.name + '.command.json').read_text())
                complete &= command['exit_code'] == 0
                files[name] = {'bytes': len(data), 'sha256': sha(data)}
            after = self.adb(['exec-out', 'run-as', PACKAGE, 'ls', '-1', 'no_backup'], part / 'listing-after.txt',
                             deadline=deadline).decode().splitlines()
            remaining = {name for name in after if name in (WORK_DATABASE, WORK_DATABASE + '-wal', WORK_DATABASE + '-journal')}
            complete &= names == remaining
            capture = {'complete': complete, 'files': files, 'before': sorted(names), 'after': sorted(remaining)}
            write_json(part / 'capture.json', capture)
            captures.append(capture)
        stable = same_database_capture(*captures)
        record = {'twice_matching_source_captures': stable, 'captures': captures, 'rows': None,
                  'scope': 'Two matching read-only source-file observations, including an explicitly present/absent WAL; no target-side SQLite operation.'}
        write_json(directory / 'database-observation.json', record)
        if not stable:
            return None
        rows = read_work_database(directory / 'second' / WORK_DATABASE)
        record['rows'] = rows
        write_json(directory / 'database-observation.json', record)
        return rows

    def observe(self, directory: Path, *, deadline: float) -> dict:
        history_bytes = self.adb(['exec-out', 'run-as', PACKAGE, 'cat', HISTORY], directory / 'history.json', deadline=deadline)
        value = decode_history(history_bytes)
        earliest_before = int(self.adb(['shell', 'date', '+%s'], directory / 'jobs-epoch-before.txt', deadline=deadline).decode().strip())
        raw_jobs = self.adb(['shell', 'dumpsys', 'jobscheduler', PACKAGE], directory / 'jobscheduler.txt', deadline=deadline).decode()
        earliest_after = int(self.adb(['shell', 'date', '+%s'], directory / 'jobs-epoch-after.txt', deadline=deadline).decode().strip())
        require(0 <= earliest_after - earliest_before <= 15, 'OS UTC clock observation changed unexpectedly around JobScheduler capture')
        database_rows = self.copy_work_database(directory / 'work-database', deadline=deadline)
        self.adb(['shell', 'dumpsys', 'wallpaper'], directory / 'wallpaper.txt', deadline=deadline)
        package = self.adb(['shell', 'dumpsys', 'package', PACKAGE], directory / 'package.txt', deadline=deadline).decode()
        require(re.search(r'User 0:[^\n]*\bstopped=false\b', package) is not None,
                'The target package is stopped or its state could not be observed')
        files = self.adb(['exec-out', 'run-as', PACKAGE, 'ls', 'files'], directory / 'files.txt', deadline=deadline).decode().splitlines()
        boot = self.adb(['shell', 'cat', '/proc/sys/kernel/random/boot_id'], directory / 'boot-id.txt', deadline=deadline).decode().strip()
        require(BOOT_ID.fullmatch(boot) is not None, 'Invalid OS boot identity')
        zone = self.adb(['shell', 'getprop', 'persist.sys.timezone'], directory / 'zone.txt', deadline=deadline).decode().strip()
        today = self.adb(['shell', 'date', '+%Y-%m-%d'], directory / 'local-date.txt', deadline=deadline).decode().strip()
        date.fromisoformat(today)
        epoch = int(self.adb(['shell', 'date', '+%s'], directory / 'epoch-seconds.txt', deadline=deadline).decode().strip())
        require(datetime.fromtimestamp(earliest_after, timezone.utc).astimezone(ZoneInfo(zone)).date().isoformat() == today,
                'The civil date changed while capturing the pre-launch OS schedule')
        expected_midnight = next_midnight_ms(earliest_after, zone)
        jobs = bind_jobs(registered_jobs(raw_jobs), database_rows)
        for job in jobs:
            job['earliest_min_epoch_ms'] = earliest_before * 1000 + job['remaining_earliest_ms']
            job['earliest_max_epoch_ms'] = (earliest_after + 1) * 1000 + job['remaining_earliest_ms']
            job['matches_next_midnight'] = job['earliest_min_epoch_ms'] <= expected_midnight + 60_000 and \
                job['earliest_max_epoch_ms'] >= expected_midnight - 60_000
        result = {'directory': str(directory.relative_to(self.output)), 'captured_before_verifier_launch': True,
                  'history': value, 'history_sha256': sha(history_bytes), 'jobs': jobs,
                  'work_database_stable': database_rows is not None, 'next_midnight_epoch_ms': expected_midnight,
                  'boot_id': boot, 'time_zone': zone, 'local_date': today, 'epoch_seconds': epoch,
                  'pending_transaction': any(name.startswith('yoru-pending-apply.json') for name in files)}
        write_json(directory / 'snapshot.json', result)
        return result

    def wait_recovery(self, before: dict, phase: str, zone: str) -> dict:
        deadline = time.monotonic() + PHASE_BUDGET
        attempts, stable, stable_since = [], None, 0.0
        while True:
            directory = self.output / 'prelaunch' / phase / f'attempt-{len(attempts) + 1:03}'
            observed = self.observe(directory, deadline=deadline)
            require(observed['time_zone'] == zone, 'OS timezone changed unexpectedly during recovery')
            pending = transition(before, observed, phase)
            if observed['pending_transaction']:
                pending = 'waiting_for_atomic_apply_transaction_completion'
            signature = (observed['history_sha256'], job_signature(observed), observed['next_midnight_epoch_ms'])
            if pending is not None or signature != stable:
                stable, stable_since = signature if pending is None else None, time.monotonic()
            settled = pending is None and time.monotonic() - stable_since >= 2
            attempts.append({'snapshot': str(directory.relative_to(self.output) / 'snapshot.json'),
                             'pending': pending, 'stable_for_seconds': time.monotonic() - stable_since,
                             'accepted': settled})
            write_json(self.output / 'prelaunch' / phase / 'attempts.json', {'passed': settled, 'attempts': attempts})
            if settled:
                png = self.adb(['exec-out', 'screencap', '-p'], directory / 'screen.png', deadline=deadline)
                require(png_complete(png), 'Pre-launch system screenshot is corrupt or incomplete')
                return observed
            require(time.monotonic() < deadline, f'{phase} did not recover before relaunch within {PHASE_BUDGET} seconds')
            time.sleep(min(1, max(0, deadline - time.monotonic())))

    def verify_phase(self, observed: dict, phase: str, *, cleanup: bool = False):
        extras = {'recoveryPhase': phase, 'expectedHistorySha256': observed['history_sha256'],
                  'expectedTimeZone': observed['time_zone'],
                  'expectedNextMidnightMs': observed['next_midnight_epoch_ms'],
                  'preExistingJobs': ','.join(f"{row['job_id']}:{row['work_id']}:{row['generation']}" for row in observed['jobs'])}
        if cleanup:
            extras['disableAfterVerification'] = 'true'
        proof = self.instrument('verifyAutomaticRecovery', phase, extras)
        require(proof['history_sha256'] == observed['history_sha256'], 'Helper did not verify the pre-launch history bytes')
        require((proof['platform_job_id'], proof['work_id'], proof['work_generation']) in job_signature(observed),
                'Verifier changed or repaired the pre-launch job/WorkSpec identity')
        require(abs(proof['next_schedule_time_ms'] - observed['next_midnight_epoch_ms']) <= 60_000,
                'Verifier scheduling differs from the pre-launch timezone deadline')
        require(proof['actual_home_wallpaper_id'] == observed['history']['wallpaper_ids']['home'],
                'OS wallpaper ID differs from the pre-launch durable record')
        require(not cleanup or proof.get('rotation_disabled_after_verification') is True,
                'Final disposable-device rotation cleanup did not complete')
        self.report['phases'].append({'phase': phase, 'passed': True, 'prelaunch_snapshot': observed['directory'] + '/snapshot.json',
                                      'history_sha256': observed['history_sha256'], 'boot_id': observed['boot_id'],
                                      'time_zone': observed['time_zone'], 'local_date': observed['local_date'],
                                      'next_midnight_epoch_ms': observed['next_midnight_epoch_ms'], 'jobs': observed['jobs'],
                                      'helper_observation_sha256': sha((self.output / 'instrumentation' / phase / 'observation.json').read_bytes())})

    def run(self) -> int:
        try:
            binding = verify(self.artifacts, self.commit, self.plan)
            write_json(self.output / 'verified-inputs.json', binding)
            first_health = self.start_segment('boot-1')
            facts = self.output / 'device'
            api = self.adb(['shell', 'getprop', 'ro.build.version.sdk'], facts / 'api.txt').decode().strip()
            require(api == '36', 'The recovery job must run the declared API 36 image')
            self.adb(['shell', 'getprop', 'ro.build.fingerprint'], facts / 'fingerprint.txt')
            self.adb(['shell', 'getprop', 'ro.product.cpu.abilist'], facts / 'abis.txt')
            self.check_timezone_shell(facts)
            self.original_zone = self.adb(['shell', 'getprop', 'persist.sys.timezone'], facts / 'original-timezone.txt').decode().strip()
            self.original_auto_zone = self.adb(['shell', 'settings', 'get', 'global', 'auto_time_zone'], facts / 'original-auto-zone.txt').decode().strip()
            require(self.original_auto_zone in ('0', '1', 'null'), 'Unrecognized automatic-timezone setting')
            self.adb(['shell', 'settings', 'put', 'global', 'auto_time_zone', '0'], facts / 'disable-auto-zone.txt')
            self.change_zone(START_ZONE, 'initial')
            self.adb(['install', '-r', '-t', str(self.artifacts / 'apk/debug/app-debug.apk')], facts / 'install-app.txt', timeout=60)
            self.adb(['install', '-r', '-t', str(self.artifacts / 'apk/androidTest/debug/app-debug-androidTest.apk')], facts / 'install-tests.txt', timeout=60)
            prepared = self.instrument('prepareAutomaticRecovery', 'baseline')
            baseline = self.observe(self.output / 'prelaunch/baseline', deadline=time.monotonic() + 60)
            require(baseline['history_sha256'] == prepared['history_sha256'], 'Baseline changed after the preparation phase')
            require(baseline['boot_id'] == first_health['boot_id'], 'Unexpected reboot during preparation')
            require(baseline['time_zone'] == START_ZONE and bool(baseline['jobs']) and
                    all(job['matches_next_midnight'] for job in baseline['jobs']) and not baseline['pending_transaction'],
                    'Baseline did not retain its timezone, future OS job and completed transaction')
            require(len(baseline['history']['cycle']['used']) == 1 and
                    sum(len(row['used']) for row in baseline['history']['years'].values()) == 1, 'Baseline did not start with exactly one daily draw')
            self.report['baseline'] = {'snapshot': baseline['directory'] + '/snapshot.json', 'history_sha256': baseline['history_sha256']}

            shifted_zone = deadline_zone(baseline)
            self.change_zone(shifted_zone, 'same-date-deadline')
            shifted = self.wait_recovery(baseline, 'timezone-deadline', shifted_zone)
            self.verify_phase(shifted, 'timezone-deadline')
            self.change_zone(FORWARD_ZONE, 'forward')
            advanced = self.wait_recovery(shifted, 'timezone-forward', FORWARD_ZONE)
            self.verify_phase(advanced, 'timezone-forward')
            self.stop_segment()  # Complete the same-boot health contract before the intentional reboot.
            self.adb(['reboot'], self.output / 'intentional-reboot/command.txt')
            self.adb(['wait-for-device'], self.output / 'intentional-reboot/wait-for-device.txt', timeout=120)
            second_health = self.start_segment('boot-2', collect_during_boot=True)
            require(second_health['boot_id'] != first_health['boot_id'], 'The actual device reboot did not change boot identity')
            write_json(self.output / 'intentional-reboot/identity.json', {'before': first_health['boot_id'],
                        'after': second_health['boot_id'], 'intentional_reboot_observed': True})
            rebooted = self.wait_recovery(advanced, 'after-reboot', FORWARD_ZONE)
            self.verify_phase(rebooted, 'after-reboot')
            self.change_zone(START_ZONE, 'rollback')
            rolled_back = self.wait_recovery(rebooted, 'timezone-rollback', START_ZONE)
            self.verify_phase(rolled_back, 'timezone-rollback', cleanup=True)
            self.report['passed'] = True
        except (OSError, ValueError, KeyError, TypeError, sqlite3.Error, subprocess.SubprocessError) as error:
            self.report['errors'].append(str(error))
        finally:
            # Restore only settings actually changed. Never relaunch the app merely to
            # rescue a failed observation; the disposable emulator is destroyed by CI.
            try:
                if self.original_zone is not None:
                    self.change_zone(self.original_zone, 'restore-original')
                if self.original_auto_zone is not None:
                    args = ['shell', 'settings', 'delete', 'global', 'auto_time_zone'] if self.original_auto_zone == 'null' else \
                           ['shell', 'settings', 'put', 'global', 'auto_time_zone', self.original_auto_zone]
                    self.adb(args, self.output / 'device/restore-auto-zone.txt')
                self.report['timezone_settings_restored'] = self.original_zone is not None
            except (OSError, ValueError, subprocess.SubprocessError) as error:
                self.report['errors'].append('Timezone cleanup: ' + str(error))
            try:
                self.stop_segment()
            except (OSError, ValueError, subprocess.SubprocessError) as error:
                self.report['errors'].append('Final system health: ' + str(error))
            self.report['passed'] = self.report['passed'] and not self.report['errors']
            write_json(self.output / 'recovery-result.json', self.report)
        print(json.dumps(self.report, indent=2))
        return 0 if self.report['passed'] else 1


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path.cwd())
    parser.add_argument('--artifacts', type=Path, default=Path('build/device-inputs'))
    parser.add_argument('--output', type=Path, default=Path('build/recovery-evidence'))
    parser.add_argument('--commit', default=os.environ.get('GITHUB_SHA'))
    args = parser.parse_args()
    require(args.commit is not None, 'A complete source commit is required')
    return Probe(args.root.resolve(), args.artifacts.resolve(), args.output.resolve(), args.commit).run()


if __name__ == '__main__':
    sys.exit(main())
