"""Protocol and artifact-identity fixtures only; these are not Android test results."""
import copy
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

from device_artifacts import FILES, MANIFEST, create, load_plan, selector, verify
from parse_instrumentation import junit, parse

PLAN = {'schema_version': 1,
        'instrumentation': 'com.orihon.yoru.debug.test/androidx.test.runner.AndroidJUnitRunner',
        'expected_tests': [{'class': 'fixture.Example', 'method': f'fixture{i}'} for i in range(1, 5)]}
COMMIT = '1234567890abcdef1234567890abcdef12345678'


def event(index, code, *, method=None, total=4, stack='', class_name='fixture.Example'):
    values = {'class': class_name, 'current': str(index), 'id': 'AndroidJUnitRunner',
              'numtests': str(total), 'test': method or f'fixture{index}', 'stream': '.'}
    if stack:
        values['stack'] = stack
    return ''.join(f'INSTRUMENTATION_STATUS: {key}={value}\n' for key, value in values.items()) + \
        f'INSTRUMENTATION_STATUS_CODE: {code}\n'


def transcript(codes=(0, 0, 0, 0), *, total=4, summary_count=4):
    return ''.join(event(i, 1, total=total) + event(i, code, total=total)
                   for i, code in enumerate(codes, start=1)) + \
        f'INSTRUMENTATION_RESULT: stream=\nTime: 1.234\n\nOK ({summary_count} tests)\n\nINSTRUMENTATION_CODE: -1\n'


def seven_case_fixture(last_code=0):
    plan = copy.deepcopy(PLAN)
    # Repeated method names across classes ensure identity remains class + method.
    plan['expected_tests'] = [
        {'class': cls, 'method': f'fixture{i}'}
        for cls, count in [('fixture.Screens', 4), ('fixture.Memory', 3)]
        for i in range(1, count + 1)
    ]
    events = []
    for index, row in enumerate(plan['expected_tests'], start=1):
        code = last_code if index == 7 else 0
        events.append(event(index, 1, method=row['method'], total=7, class_name=row['class']))
        events.append(event(index, code, method=row['method'], total=7, class_name=row['class'],
                            stack='java.lang.AssertionError: fixture failure' if code else ''))
    summary = 'OK (7 tests)' if last_code == 0 else 'FAILURES!!!\nTests run: 7,  Failures: 1'
    return plan, ''.join(events) + \
        f'INSTRUMENTATION_RESULT: stream=\nTime: 1.234\n\n{summary}\n\nINSTRUMENTATION_CODE: -1\n'


class InstrumentationProtocolTest(unittest.TestCase):
    def test_committed_plan_names_every_current_device_test(self):
        root = Path(__file__).resolve().parents[2]
        declared = set()
        for path in sorted((root / 'app/src/androidTest').rglob('*.kt')):
            source = path.read_text()
            annotations = re.findall(r'(?m)^\s*@Test\b', source)
            if not annotations:
                continue
            methods = re.findall(r'@Test\s+fun\s+(\w+)\(', source)
            self.assertEqual(len(annotations), len(methods),
                             f'Unsupported test declaration in {path.name}; update this identity guard')
            package = re.search(r'(?m)^package\s+([\w.]+)', source)
            classes = re.findall(r'(?m)^class\s+(\w+)', source)
            self.assertIsNotNone(package, f'Missing package in {path.name}')
            self.assertEqual(len(classes), 1,
                             f'Expected one top-level test class in {path.name}; update this identity guard')
            identities = {(f'{package.group(1)}.{classes[0]}', method) for method in methods}
            self.assertEqual(len(methods), len(identities), f'Duplicate test method in {path.name}')
            self.assertFalse(declared & identities, f'Duplicate test identity in {path.name}')
            declared.update(identities)
        plan = load_plan(root / 'tools/ci/device-test-plan.json')
        self.assertTrue(declared, 'No instrumentation tests were discovered')
        smoke = {(row['class'], row['method']) for row in plan['expected_tests']}
        recovery = {(row['class'], row['method']) for row in plan.get('recovery_tests', [])}
        live = {(row['class'], row['method']) for row in plan.get('live_tests', [])}
        self.assertFalse(smoke & recovery, 'Recovery phases must never run in the ordinary smoke invocation')
        self.assertFalse(smoke & live or recovery & live, 'The live probe requires its own fresh device')
        self.assertEqual(smoke | recovery | live, declared)

    def test_selector_excludes_separate_recovery_methods_and_rejects_unsafe_identities(self):
        plan = copy.deepcopy(PLAN)
        plan['recovery_tests'] = [{'class': 'fixture.Recovery', 'method': 'prepare'}]
        plan['live_tests'] = [{'class': 'fixture.Live', 'method': 'actualPicker'}]
        self.assertEqual(selector(plan), ','.join(f'fixture.Example#fixture{i}' for i in range(1, 5)))
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'plan.json'
            for bad in ('prepare,fixture.Other#method', 'prepare;ignored', 'two words'):
                plan['recovery_tests'][0]['method'] = bad
                path.write_text(json.dumps(plan))
                with self.assertRaises(ValueError):
                    load_plan(path)

    def test_live_plan_rejects_duplicate_and_unsafe_test_identity(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'plan.json'
            for row in (PLAN['expected_tests'][0], {'class': 'fixture.Live', 'method': 'a,b#other'},
                        {'class': 'fixture.Live;invalid', 'method': 'actualPicker'}):
                plan = copy.deepcopy(PLAN)
                plan['live_tests'] = [row]
                path.write_text(json.dumps(plan))
                with self.assertRaises(ValueError):
                    load_plan(path)

    def test_complete_exact_run_is_accepted_and_junit_contains_only_observed_tests(self):
        report = parse(transcript(), PLAN)
        self.assertTrue(report['passed'], report['errors'])
        self.assertEqual((report['started_count'], report['completed_count'], report['passed_count']), (4, 4, 4))
        xml = ET.fromstring(junit(report))
        self.assertEqual(xml.attrib['tests'], '4')
        self.assertEqual(len(xml.findall('testcase')), 4)
        self.assertFalse(xml.findall('.//error'))

    def test_seven_expected_tests_across_classes_are_accepted(self):
        plan, raw = seven_case_fixture()
        report = parse(raw, plan)
        self.assertTrue(report['passed'], report['errors'])
        self.assertEqual((report['started_count'], report['completed_count'], report['passed_count']), (7, 7, 7))
        xml = ET.fromstring(junit(report))
        self.assertEqual({(row['class'], row['method']) for row in plan['expected_tests']},
                         {(case.attrib['classname'], case.attrib['name']) for case in xml.findall('testcase')})

    def test_failure_in_second_class_is_not_a_suite_success(self):
        plan, raw = seven_case_fixture(last_code=-2)
        report = parse(raw, plan)
        self.assertFalse(report['passed'])
        self.assertEqual((report['completed_count'], report['passed_count'], report['failed_count']), (7, 6, 1))
        failures = [case for case in ET.fromstring(junit(report)).findall('testcase') if case.find('failure') is not None]
        self.assertEqual([(case.attrib['classname'], case.attrib['name']) for case in failures],
                         [('fixture.Memory', 'fixture3')])

    def test_real_failure_cannot_be_hidden_by_successful_adb_exit_or_optimistic_summary(self):
        report = parse(transcript(codes=(-2, 0, 0, 0)), PLAN, 0)
        self.assertFalse(report['passed'])
        self.assertEqual(report['failed_count'], 1)
        self.assertEqual(ET.fromstring(junit(report)).attrib['tests'], '4')

    def test_ignored_test_is_not_a_pass(self):
        report = parse(transcript(codes=(-3, 0, 0, 0)), PLAN)
        self.assertFalse(report['passed'])
        self.assertEqual(report['skipped_count'], 1)

    def test_missing_disposable_device_opt_in_assumption_is_not_a_pass(self):
        report = parse(transcript(codes=(-4, 0, 0, 0)), PLAN)
        self.assertFalse(report['passed'])
        self.assertEqual(report['skipped_count'], 1)

    def test_crash_before_tests_is_not_a_pass(self):
        report = parse('INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n', PLAN)
        self.assertFalse(report['passed'])
        self.assertEqual(report['completed_count'], 0)

    def test_crash_after_start_is_not_a_completed_test(self):
        report = parse(event(1, 1) + 'INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n', PLAN)
        self.assertFalse(report['passed'])
        self.assertEqual((report['started_count'], report['completed_count']), (1, 0))

    def test_incomplete_run_cannot_hide_behind_full_summary_count(self):
        report = parse(transcript(codes=(0, 0, 0)), PLAN)
        self.assertFalse(report['passed'])
        self.assertEqual(report['completed_count'], 3)

    def test_wrong_announced_count_fails_even_if_all_expected_names_appear(self):
        self.assertFalse(parse(transcript(total=5), PLAN)['passed'])

    def test_wrong_summary_count_is_rejected(self):
        self.assertFalse(parse(transcript(summary_count=3), PLAN)['passed'])

    def test_wrong_test_identity_is_rejected_even_with_correct_count(self):
        self.assertFalse(parse(transcript().replace('test=fixture4', 'test=other'), PLAN)['passed'])

    def test_duplicate_start_is_rejected(self):
        self.assertFalse(parse(event(1, 1) + transcript(), PLAN)['passed'])

    def test_duplicate_terminal_event_is_rejected(self):
        raw = transcript().replace('INSTRUMENTATION_RESULT:', event(1, 0) + 'INSTRUMENTATION_RESULT:')
        self.assertFalse(parse(raw, PLAN)['passed'])

    def test_missing_final_code_is_rejected(self):
        self.assertFalse(parse(transcript().replace('INSTRUMENTATION_CODE: -1\n', ''), PLAN)['passed'])

    def test_final_code_before_events_is_rejected(self):
        raw = 'INSTRUMENTATION_CODE: -1\n' + transcript().replace('INSTRUMENTATION_CODE: -1\n', '')
        self.assertFalse(parse(raw, PLAN)['passed'])

    def test_result_summary_before_events_is_rejected(self):
        events, result = transcript().split('INSTRUMENTATION_RESULT:', 1)
        raw = 'INSTRUMENTATION_RESULT:' + result.replace('INSTRUMENTATION_CODE: -1\n', '') + \
            events + 'INSTRUMENTATION_CODE: -1\n'
        self.assertFalse(parse(raw, PLAN)['passed'])

    def test_error_after_final_code_is_rejected(self):
        self.assertFalse(parse(transcript() + 'Error: Process crashed.\n', PLAN)['passed'])

    def test_result_after_final_code_is_rejected(self):
        self.assertFalse(parse(transcript() + 'INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n', PLAN)['passed'])

    def test_adb_timeout_is_rejected_even_after_pass_events(self):
        self.assertFalse(parse(transcript(), PLAN, 124)['passed'])

    def test_unterminated_event_is_rejected(self):
        self.assertFalse(parse(transcript() + 'INSTRUMENTATION_STATUS: class=fixture.Example\n', PLAN)['passed'])

    def test_multiline_stack_is_preserved_in_report_and_junit(self):
        raw = transcript().replace(event(1, 0), event(1, -2, stack='java.lang.AssertionError: actual failure\n  at fixture.Example.fixture1(Example.kt:1)'))
        report = parse(raw, PLAN)
        self.assertIn('at fixture.Example.fixture1', report['tests'][0]['stack'])
        self.assertIn('actual failure', ET.fromstring(junit(report)).find('.//failure').text)

    def test_wrong_reporter_is_rejected(self):
        self.assertFalse(parse(transcript().replace('id=AndroidJUnitRunner', 'id=Other', 1), PLAN)['passed'])

    def test_cli_returns_failure_and_still_preserves_machine_readable_reports(self):
        with tempfile.TemporaryDirectory() as name:
            root = Path(name)
            (root / 'plan.json').write_text(json.dumps(PLAN))
            (root / 'raw.txt').write_text(transcript(codes=(-4, 0, 0, 0)))
            result = subprocess.run([sys.executable, str(Path(__file__).with_name('parse_instrumentation.py')),
                '--stream', str(root / 'raw.txt'), '--plan', str(root / 'plan.json'),
                '--json', str(root / 'result.json'), '--junit', str(root / 'result.xml')], capture_output=True, text=True)
            self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
            self.assertFalse(json.loads((root / 'result.json').read_text())['passed'])
            self.assertEqual(ET.parse(root / 'result.xml').getroot().attrib['skipped'], '1')


class BuildArtifactIdentityTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        for index, relative in enumerate(FILES):
            path = self.root / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            # Dummy bytes exercise hashing only; these are not installable Android artifacts.
            path.write_bytes(b'fixture-not-an-apk' + bytes([index]))
        create(self.root, COMMIT, PLAN)

    def tearDown(self):
        self.temporary.cleanup()

    def test_exact_commit_bytes_and_plan_are_accepted(self):
        self.assertEqual(verify(self.root, COMMIT, PLAN)['commit'], COMMIT)

    def test_replaced_apk_is_rejected(self):
        (self.root / FILES[0]).write_bytes(b'changed')
        with self.assertRaises(ValueError):
            verify(self.root, COMMIT, PLAN)

    def test_artifacts_from_another_commit_are_rejected(self):
        with self.assertRaises(ValueError):
            verify(self.root, 'a' * 40, PLAN)

    def test_different_test_plan_is_rejected(self):
        plan = copy.deepcopy(PLAN)
        plan['expected_tests'].pop()
        with self.assertRaises(ValueError):
            verify(self.root, COMMIT, plan)

    def test_missing_artifact_is_rejected(self):
        (self.root / FILES[1]).unlink()
        with self.assertRaises(ValueError):
            verify(self.root, COMMIT, PLAN)

    def test_arbitrary_manifest_file_paths_are_not_used(self):
        manifest = json.loads((self.root / MANIFEST).read_text())
        manifest['files'][0]['path'] = '../outside.apk'
        (self.root / MANIFEST).write_text(json.dumps(manifest))
        with self.assertRaises(ValueError):
            verify(self.root, COMMIT, PLAN)

    def test_symlinked_artifact_is_rejected(self):
        path = self.root / FILES[0]
        path.unlink()
        path.symlink_to(self.root / FILES[1])
        with self.assertRaises(ValueError):
            verify(self.root, COMMIT, PLAN)


if __name__ == '__main__':
    unittest.main()
