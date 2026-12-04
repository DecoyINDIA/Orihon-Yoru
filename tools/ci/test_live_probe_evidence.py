"""Synthetic integrity/selector fixtures only; none is a device or artwork result."""
import copy
import json
from pathlib import Path
import struct
import tempfile
import unittest
import zlib

from live_probe_evidence import PHASES, SURFACE_PHASES, digest, live_plan, verify


def fixture_png():
    def chunk(kind, payload):
        return struct.pack('>I', len(payload)) + kind + payload + struct.pack('>I', zlib.crc32(kind + payload) & 0xffffffff)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 1080, 1920, 8, 2, 0, 0, 0)) + \
        chunk(b'IDAT', zlib.compress((b'\0' + b'\0' * 3240) * 1920)) + chunk(b'IEND', b'')


def fixture(root):
    value = '{}'
    history = json.dumps({'schema_version': 3, 'payload': value, 'sha256': digest(value.encode())}).encode()
    files = {'history.json': history, 'hierarchy.json': b'{"fixture":true}',
             'wallpaper.txt': b'fixture only', 'service.txt': b'fixture only', 'screen.png': fixture_png()}
    result = {'schema_version': 1, 'api': 36, 'complete': True,
              'scene_a_daily': 1, 'scene_b_held_home': 2, 'scene_c_manual_lock': 3,
              'observations': [], 'surface_observations': []}
    for phase in PHASES:
        directory = root / phase
        directory.mkdir()
        for name, raw in files.items():
            (directory / name).write_bytes(raw)
        row = {'phase': phase, 'history_sha256': digest(history),
               'files': [{'name': name, 'bytes': len(raw), 'sha256': digest(raw)} for name, raw in files.items()]}
        (directory / 'observation.json').write_text(json.dumps(row))
        result['observations'].append(row)
    inventory = b'RequestedLayerState{fixture wallpaper#41}\n'
    latency = b'16666666\n100 200 150\n'
    for phase in SURFACE_PHASES:
        directory = root / f'surface-{phase}-1'
        directory.mkdir()
        (directory / 'layers.txt').write_bytes(inventory)
        (directory / 'latency.txt').write_bytes(latency)
        row = {'phase': phase, 'attempt': 1, 'accepted': True, 'requested_at_monotonic_ns': 100,
               'presented_ns': 200, 'ready_ns': 150, 'layer_id': 43, 'layer_name': 'Wallpaper BBQ wrapper#43',
               'inventory_sha256': digest(inventory), 'latency_sha256': digest(latency)}
        (directory / 'observation.json').write_text(json.dumps(row))
        result['surface_observations'].append(row)
    (root / 'result.json').write_text(json.dumps(result))
    return result


class LiveEvidenceGuardTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.result = fixture(self.root)

    def save(self):
        (self.root / 'result.json').write_text(json.dumps(self.result))

    def save_surface(self, row):
        (self.root / f"surface-{row['phase']}-{row['attempt']}" / 'observation.json').write_text(json.dumps(row))
        self.save()

    def test_complete_fixture_has_only_integrity_scope(self):
        report = verify(self.root)
        self.assertTrue(report['passed'])
        self.assertEqual(report['actual_observation_count'], 11)
        self.assertIn('integrity only', report['scope'])

    def test_incomplete_scenario_or_missing_phase_is_not_verified(self):
        self.result['complete'] = False
        self.save()
        with self.assertRaisesRegex(ValueError, 'did not complete'):
            verify(self.root)
        self.result['complete'] = True
        self.result['observations'].pop(5)
        self.save()
        with self.assertRaisesRegex(ValueError, 'observation is missing'):
            verify(self.root)

    def test_corrupt_replaced_or_missing_capture_is_rejected(self):
        image = self.root / PHASES[0] / 'screen.png'
        original = image.read_bytes()
        image.write_bytes(original[:-8])
        with self.assertRaisesRegex(ValueError, 'integrity mismatch'):
            verify(self.root)
        image.unlink()
        with self.assertRaisesRegex(ValueError, 'Missing or linked'):
            verify(self.root)

    def test_rehashed_invalid_png_and_invalid_history_are_rejected(self):
        row = self.result['observations'][0]
        directory = self.root / row['phase']
        for name, raw, message in (
                ('screen.png', b'fixture not a PNG', 'Invalid actual portrait'),
                ('history.json', b'{"schema_version":3,"payload":"{}","sha256":"wrong"}', 'Invalid actual schema3')):
            original = (directory / name).read_bytes()
            (directory / name).write_bytes(raw)
            record = next(item for item in row['files'] if item['name'] == name)
            prior_record = copy.deepcopy(record)
            record.update(bytes=len(raw), sha256=digest(raw))
            if name == 'history.json':
                row['history_sha256'] = digest(raw)
            (directory / 'observation.json').write_text(json.dumps(row))
            self.save()
            with self.assertRaisesRegex(ValueError, message):
                verify(self.root)
            (directory / name).write_bytes(original)
            record.update(prior_record)

    def test_stale_or_unsignaled_frame_cannot_prove_refresh(self):
        row = self.result['surface_observations'][0]
        for field, value in (('requested_at_monotonic_ns', 300), ('presented_ns', 2**63 - 1), ('ready_ns', 0)):
            original = row[field]
            row[field] = value
            self.save_surface(row)
            with self.assertRaises(ValueError):
                verify(self.root)
            row[field] = original

    def test_rehashed_raw_dump_must_contain_claimed_completed_frame(self):
        row = self.result['surface_observations'][0]
        raw = b'16666666\n100 199 149\n'
        (self.root / f"surface-{row['phase']}-1" / 'latency.txt').write_bytes(raw)
        row['latency_sha256'] = digest(raw)
        self.save_surface(row)
        with self.assertRaisesRegex(ValueError, 'absent from the actual OS frame dump'):
            verify(self.root)

    def test_dropped_attempt_and_observation_disagreement_are_rejected(self):
        row = self.result['surface_observations'][0]
        row['attempt'] = 2
        self.save()
        with self.assertRaisesRegex(ValueError, 'dropped or reordered'):
            verify(self.root)
        row['attempt'] = 1
        row['ready_ns'] = 151
        self.save()
        with self.assertRaisesRegex(ValueError, 'observation mismatch'):
            verify(self.root)

    def test_selector_requires_both_exact_live_identities(self):
        source = json.loads((Path(__file__).resolve().parent / 'device-test-plan.json').read_text())
        selected = live_plan(source)
        self.assertEqual(selected['expected_tests'], source['live_tests'])
        self.assertNotIn('recovery_tests', selected)
        self.assertNotIn('live_tests', selected)
        source['live_tests'].pop()
        with self.assertRaisesRegex(ValueError, 'exact device scenario'):
            live_plan(source)


if __name__ == '__main__':
    unittest.main()
