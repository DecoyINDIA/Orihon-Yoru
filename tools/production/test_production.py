"""Release-gate regressions: incomplete or changed bytes must never package as approved art."""
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from PIL import Image

from import_catalogue import parse
from prepare_app_assets import prepare_assets
from validate_production import ROOT, sha256, validate


class CatalogueTest(unittest.TestCase):
    def test_source_import_matches_committed_manifest(self):
        self.assertEqual(parse(ROOT / 'catalogue/source-catalogue.txt'),
                         json.loads((ROOT / 'catalogue/catalogue.json').read_text()))

    def test_missing_source_row_is_rejected(self):
        lines = (ROOT / 'catalogue/source-catalogue.txt').read_text().splitlines()
        with tempfile.TemporaryDirectory() as name:
            path = Path(name) / 'source.txt'
            path.write_text('\n'.join(line for line in lines if not line.startswith('013\t')))
            with self.assertRaisesRegex(ValueError, 'IDs'):
                parse(path)


class ArtGateTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        shutil.copytree(ROOT / 'catalogue', self.root / 'catalogue')
        (self.root / 'release').mkdir()
        shutil.copyfile(ROOT / 'release/PRIVACY_POLICY.md', self.root / 'release/PRIVACY_POLICY.md')
        (self.root / 'artwork').mkdir()
        shutil.copytree(ROOT / 'artwork/001', self.root / 'artwork/001')
        # These decisions exist only inside a temporary unit-test fixture. They
        # exercise approval policy; they do not approve the real development study.
        self.change('metadata.json', lambda d: d.update(status='approved'))
        self.change('review.json', lambda d: d.update(approved_for_collection_integration=True, verdict='approve',
            reviewers=[{'id': 'unit-test-fixture-only', 'independent_of_generation': True,
                        'actual_pixels_inspected': True}]))
        self.debug_output = self.root / 'app/build/generated/yoruAssets/debug'
        self.release_output = self.root / 'app/build/generated/yoruAssets/release'

    def tearDown(self):
        self.temporary.cleanup()

    def change(self, name, mutate):
        path = self.root / 'artwork/001' / name
        data = json.loads(path.read_text())
        mutate(data)
        path.write_text(json.dumps(data))

    def make_provisional(self):
        self.change('metadata.json', lambda d: d.update(status='provisional'))
        self.change('review.json', lambda d: d.update(approved_for_collection_integration=False, verdict='provisional'))

    def synthetic_complete_collection(self):
        """Tiny synthetic test pixels, never product artwork or an artistic review."""
        shutil.rmtree(self.root / 'artwork')
        for index in range(1, 367):
            sid = f'{index:03}'
            folder = self.root / 'artwork' / sid
            folder.mkdir(parents=True)
            image = Image.new('RGB', (9, 20), (index % 256, index // 256, 17))
            image.save(folder / 'master.png')
            image.save(folder / 'wallpaper.webp', lossless=True)
            image.save(folder / 'thumbnail.webp', lossless=True)
            meta = {'scene_id': sid, 'status': 'approved', 'test_fixture_only': True}
            assets = {}
            for kind, filename in [('master', 'master.png'), ('wallpaper', 'wallpaper.webp'), ('thumbnail', 'thumbnail.webp')]:
                path = folder / filename
                meta[kind] = {'file': filename, 'sha256': sha256(path), 'bytes': path.stat().st_size,
                              'width': 9, 'height': 20, 'mode': 'RGB'}
                assets[filename] = {'sha256': sha256(path)}
            review = {'scene_id': sid, 'approved_for_collection_integration': True, 'test_fixture_only': True,
                      'reviewers': [{'independent_of_generation': True, 'actual_pixels_inspected': True}], 'assets': assets}
            (folder / 'metadata.json').write_text(json.dumps(meta))
            (folder / 'review.json').write_text(json.dumps(review))

    def test_exact_approved_bytes_are_accepted_in_development(self):
        self.assertEqual(validate(self.root)['errors'], [])
        self.assertEqual(validate(self.root)['approved_scene_ids'], ['001'])

    def test_incomplete_collection_blocks_release(self):
        self.assertTrue(any('366 approved' in e for e in validate(self.root, True)['errors']))

    def test_corrupt_or_replaced_wallpaper_is_rejected(self):
        path = self.root / 'artwork/001/wallpaper.webp'
        path.write_bytes(path.read_bytes()[:-10] + b'not-valid!')
        self.assertTrue(any('hash mismatch' in e for e in validate(self.root)['errors']))

    def test_missing_thumbnail_is_rejected(self):
        (self.root / 'artwork/001/thumbnail.webp').unlink()
        self.assertTrue(any('missing thumbnail' in e for e in validate(self.root)['errors']))

    def test_unapproved_and_uninspected_images_are_rejected(self):
        self.change('review.json', lambda d: d.update(approved_for_collection_integration=False))
        self.assertTrue(validate(self.root)['errors'])
        self.change('review.json', lambda d: d.update(approved_for_collection_integration=True, reviewers=[]))
        self.assertTrue(validate(self.root)['errors'])

    def test_dimension_claims_must_match_decoded_pixels(self):
        self.change('metadata.json', lambda d: d['wallpaper'].update(width=1440, height=3200))
        self.assertTrue(any('decoded dimensions differ' in e for e in validate(self.root)['errors']))

    def test_review_of_other_bytes_is_rejected(self):
        self.change('review.json', lambda d: d['assets']['wallpaper.webp'].update(sha256='0'*64))
        self.assertTrue(any('differs from inspected' in e for e in validate(self.root)['errors']))

    def test_duplicate_image_cannot_fill_another_scene(self):
        shutil.copytree(self.root / 'artwork/001', self.root / 'artwork/002')
        path = self.root / 'artwork/002/metadata.json'
        data = json.loads(path.read_text()); data['scene_id'] = '002'; path.write_text(json.dumps(data))
        path = self.root / 'artwork/002/review.json'
        data = json.loads(path.read_text()); data['scene_id'] = '002'; path.write_text(json.dumps(data))
        self.assertTrue(any('identical image' in e for e in validate(self.root)['errors']))

    def test_provisional_bytes_are_verified_but_never_counted_as_approved(self):
        self.make_provisional()
        report = validate(self.root)
        self.assertEqual(report['errors'], [])
        self.assertEqual(report['approved_count'], 0)
        self.assertEqual(report['approved_scene_ids'], [])
        self.assertEqual(report['provisional_count'], 1)
        self.assertEqual(report['provisional_scene_ids'], ['001'])

    def test_provisional_record_cannot_retain_a_current_approval(self):
        self.change('metadata.json', lambda d: d.update(status='provisional'))
        self.assertTrue(any('withhold collection approval' in e for e in validate(self.root)['errors']))

    def test_reopened_study_does_not_require_or_imply_a_new_independent_approval(self):
        self.make_provisional()
        self.change('review.json', lambda d: d.update(reviewers=[
            {'independent_of_generation': False, 'actual_pixels_inspected': True}]))
        report = validate(self.root)
        self.assertEqual(report['errors'], [])
        self.assertEqual((report['approved_count'], report['provisional_count']), (0, 1))
        self.change('metadata.json', lambda d: d.update(status='approved'))
        self.change('review.json', lambda d: d.update(approved_for_collection_integration=True))
        self.assertTrue(any('missing independent pixel review' in e for e in validate(self.root)['errors']))

    def test_provisional_study_without_current_pixel_inspection_is_rejected(self):
        self.make_provisional()
        self.change('review.json', lambda d: d.update(reviewers=[]))
        self.assertTrue(any('missing provisional pixel inspection' in e for e in validate(self.root)['errors']))

    def test_provisional_study_still_requires_exact_inspected_bytes(self):
        self.make_provisional()
        self.change('review.json', lambda d: d['assets']['wallpaper.webp'].update(sha256='0'*64))
        self.assertTrue(any('differs from inspected' in e for e in validate(self.root)['errors']))
        with self.assertRaises(ValueError):
            prepare_assets(self.debug_output, self.root, include_provisional=True)
        self.assertFalse(self.debug_output.exists())

    def test_default_packaging_excludes_provisional_and_keeps_approved(self):
        shutil.copytree(ROOT / 'artwork/013', self.root / 'artwork/013')
        meta_path = self.root / 'artwork/013/metadata.json'
        meta = json.loads(meta_path.read_text()); meta['status'] = 'provisional'; meta_path.write_text(json.dumps(meta))
        review_path = self.root / 'artwork/013/review.json'
        review = json.loads(review_path.read_text()); review['approved_for_collection_integration'] = False
        review_path.write_text(json.dumps(review))
        result = prepare_assets(self.debug_output, self.root)
        self.assertEqual((result['approved_count'], result['provisional_count']), (1, 0))
        self.assertTrue((self.debug_output / 'wallpapers/001.webp').is_file())
        self.assertFalse((self.debug_output / 'wallpapers/013.webp').exists())
        entries = json.loads((self.debug_output / 'catalogue.json').read_text())['scenes']
        self.assertIsNone(entries[12]['wallpaper'])
        self.assertIsNone(entries[12]['thumbnail'])
        self.assertFalse(list(self.debug_output.rglob('master*')))

    def test_explicit_debug_opt_in_packages_a_provisional_study_honestly(self):
        self.make_provisional()
        result = prepare_assets(self.debug_output, self.root, include_provisional=True)
        self.assertEqual((result['approved_count'], result['provisional_count'], result['packaged_count']), (0, 1, 1))
        manifest = json.loads((self.debug_output / 'catalogue.json').read_text())
        self.assertEqual(manifest['content_mode'], 'development_studies')
        self.assertEqual(manifest['scenes'][0]['artwork_status'], 'provisional')
        self.assertEqual(sha256(self.debug_output / 'wallpapers/001.webp'),
                         json.loads((self.root / 'artwork/001/metadata.json').read_text())['wallpaper']['sha256'])

    def test_default_run_removes_previously_opted_in_study_files(self):
        self.make_provisional()
        prepare_assets(self.debug_output, self.root, include_provisional=True)
        self.assertTrue((self.debug_output / 'wallpapers/001.webp').is_file())
        prepare_assets(self.debug_output, self.root)
        self.assertFalse((self.debug_output / 'wallpapers/001.webp').exists())
        self.assertFalse(list((self.debug_output / 'thumbnails').iterdir()))

    def test_policy_packages_the_canonical_bytes_without_artwork(self):
        self.make_provisional()
        expected = (self.root / 'release/PRIVACY_POLICY.md').read_bytes()
        result = prepare_assets(self.debug_output, self.root)
        self.assertEqual(result['packaged_count'], 0)
        self.assertEqual((self.debug_output / 'privacy-policy.md').read_bytes(), expected)
        self.assertEqual(result['privacy_policy_sha256'], sha256(self.root / 'release/PRIVACY_POLICY.md'))
        self.assertEqual(result['privacy_policy_bytes'], len(expected))

    def test_missing_or_unreadable_policy_preserves_previous_output(self):
        self.debug_output.mkdir(parents=True)
        sentinel = self.debug_output / 'previous-output.txt'
        sentinel.write_text('previous verified output')
        policy = self.root / 'release/PRIVACY_POLICY.md'
        policy.unlink()
        with self.assertRaises(FileNotFoundError):
            prepare_assets(self.debug_output, self.root)
        for value in (b' \n\t', b'\xff\xfe'):
            policy.write_bytes(value)
            with self.assertRaises(ValueError):
                prepare_assets(self.debug_output, self.root)
        self.assertEqual(sentinel.read_text(), 'previous verified output')
        self.assertFalse((self.debug_output / 'privacy-policy.md').exists())

    def test_policy_revision_during_copy_cannot_publish_a_mixed_snapshot(self):
        self.debug_output.mkdir(parents=True)
        sentinel = self.debug_output / 'previous-output.txt'
        sentinel.write_text('previous verified output')
        policy = self.root / 'release/PRIVACY_POLICY.md'
        original_copy = shutil.copyfile

        def copy_then_revise_policy(source, destination):
            result = original_copy(source, destination)
            policy.write_text('Revised during packaging')
            return result

        with patch('prepare_app_assets.shutil.copyfile', side_effect=copy_then_revise_policy):
            with self.assertRaisesRegex(ValueError, 'Privacy policy changed while packaging'):
                prepare_assets(self.debug_output, self.root)
        self.assertEqual(sentinel.read_text(), 'previous verified output')
        self.assertFalse((self.debug_output / 'privacy-policy.md').exists())

    def test_packaging_rejects_artwork_metadata_revised_after_validation(self):
        validated = validate(self.root)
        path = self.root / 'artwork/001/wallpaper.webp'
        Image.new('RGB', (9, 20), (7, 17, 27)).save(path, lossless=True)
        self.change('metadata.json', lambda d: d['wallpaper'].update(
            sha256=sha256(path), bytes=path.stat().st_size, width=9, height=20))
        with patch('prepare_app_assets.validate', return_value=validated):
            with self.assertRaisesRegex(ValueError, 'metadata changed after validation'):
                prepare_assets(self.debug_output, self.root)
        self.assertFalse(self.debug_output.exists())

    def test_packaging_rejects_review_revoked_after_validation(self):
        validated = validate(self.root)
        self.change('review.json', lambda d: d.update(approved_for_collection_integration=False))
        with patch('prepare_app_assets.validate', return_value=validated):
            with self.assertRaisesRegex(ValueError, 'review changed after validation'):
                prepare_assets(self.debug_output, self.root)
        self.assertFalse(self.debug_output.exists())

    def test_review_change_during_copy_cannot_replace_a_previous_output(self):
        self.debug_output.mkdir(parents=True)
        sentinel = self.debug_output / 'previous-output.txt'
        sentinel.write_text('previous verified output')
        original_copy = shutil.copyfile

        def copy_then_revoke(source, destination):
            result = original_copy(source, destination)
            self.change('review.json', lambda d: d.update(approved_for_collection_integration=False))
            return result

        with patch('prepare_app_assets.shutil.copyfile', side_effect=copy_then_revoke):
            with self.assertRaisesRegex(ValueError, 'review.json changed while packaging'):
                prepare_assets(self.debug_output, self.root)
        self.assertEqual(sentinel.read_text(), 'previous verified output')
        self.assertFalse((self.debug_output / 'wallpapers').exists())

    def test_catalogue_revision_after_validation_cannot_change_packaged_identities(self):
        validated = validate(self.root)
        catalogue_file = self.root / 'catalogue/catalogue.json'
        catalogue = json.loads(catalogue_file.read_text())
        catalogue['scenes'] = catalogue['scenes'][:-1]
        catalogue_file.write_text(json.dumps(catalogue))
        with patch('prepare_app_assets.validate', return_value=validated):
            with self.assertRaisesRegex(ValueError, 'Catalogue changed after validation'):
                prepare_assets(self.debug_output, self.root)
        self.assertFalse(self.debug_output.exists())

    def test_catalogue_change_during_copy_cannot_publish_a_mixed_snapshot(self):
        original_copy = shutil.copyfile
        catalogue_file = self.root / 'catalogue/catalogue.json'

        def copy_then_revise_catalogue(source, destination):
            result = original_copy(source, destination)
            catalogue = json.loads(catalogue_file.read_text())
            catalogue['scenes'] = catalogue['scenes'][:-1]
            catalogue_file.write_text(json.dumps(catalogue))
            return result

        with patch('prepare_app_assets.shutil.copyfile', side_effect=copy_then_revise_catalogue):
            with self.assertRaisesRegex(ValueError, 'Catalogue changed while packaging'):
                prepare_assets(self.debug_output, self.root)
        self.assertFalse(self.debug_output.exists())

    def test_release_output_forbids_study_opt_in(self):
        self.make_provisional()
        with self.assertRaisesRegex(ValueError, 'only for the debug'):
            prepare_assets(self.release_output, self.root, include_provisional=True)
        self.assertFalse(self.release_output.exists())

    def test_release_output_enforces_full_approval_even_without_release_flag(self):
        self.make_provisional()
        with self.assertRaisesRegex(ValueError, 'Release excludes provisional'):
            prepare_assets(self.release_output, self.root)
        self.assertFalse(self.release_output.exists())

    def test_packaging_cannot_remove_an_unrelated_output_directory(self):
        unrelated = self.root / 'important'
        unrelated.mkdir()
        sentinel = unrelated / 'keep.txt'; sentinel.write_text('keep')
        with self.assertRaisesRegex(ValueError, 'variant assets directory'):
            prepare_assets(unrelated, self.root, include_provisional=True)
        self.assertEqual(sentinel.read_text(), 'keep')

    def test_review_identity_must_match_its_artwork(self):
        self.change('review.json', lambda d: d.update(scene_id='366'))
        self.assertTrue(any('review scene identity' in e for e in validate(self.root)['errors']))

    def test_review_booleans_cannot_be_truthy_strings(self):
        self.change('review.json', lambda d: d.update(reviewers=[
            {'independent_of_generation': 'false', 'actual_pixels_inspected': 'false'}]))
        self.assertTrue(any('missing independent' in e for e in validate(self.root)['errors']))

    def test_python_optimization_cannot_disable_integrity_checks(self):
        self.change('metadata.json', lambda d: d['wallpaper'].update(sha256='0'*64))
        result = subprocess.run([sys.executable, '-O', '-c',
            "from pathlib import Path; import sys; from validate_production import validate; "
            "sys.exit(0 if validate(Path(sys.argv[1]))['errors'] else 1)", str(self.root)],
            cwd=ROOT / 'tools/production', capture_output=True, text=True, timeout=20)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_complete_synthetic_approved_fixture_can_package_release(self):
        self.synthetic_complete_collection()
        result = prepare_assets(self.release_output, self.root, release=True)
        self.assertEqual((result['approved_count'], result['provisional_count']), (366, 0))
        self.assertEqual(result['content_mode'], 'release')
        self.assertEqual(len(list((self.release_output / 'wallpapers').iterdir())), 366)
        self.assertEqual((self.release_output / 'privacy-policy.md').read_bytes(),
                         (self.root / 'release/PRIVACY_POLICY.md').read_bytes())

    def test_366_total_images_do_not_pass_if_one_is_provisional(self):
        self.synthetic_complete_collection()
        self.make_provisional()
        report = validate(self.root, release=True)
        self.assertEqual((report['approved_count'], report['provisional_count']), (365, 1))
        self.assertTrue(any('found 365' in e for e in report['errors']))
        with self.assertRaisesRegex(ValueError, 'provisional'):
            prepare_assets(self.release_output, self.root, release=True)


if __name__ == '__main__':
    unittest.main()

