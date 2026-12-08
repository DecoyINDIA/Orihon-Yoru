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
from validate_production import ROOT, TARGET_ARTWORKS, sha256, validate, validate_catalogue


class CatalogueTest(unittest.TestCase):
    def test_source_import_matches_preserved_historical_manifest(self):
        self.assertEqual(parse(ROOT / 'catalogue/source-catalogue.txt'),
                         json.loads((ROOT / 'catalogue/legacy-366.json').read_text(encoding='utf-8')))

    def test_current_collection_is_open_and_has_the_new_release_target(self):
        catalogue = json.loads((ROOT / 'catalogue/catalogue.json').read_text(encoding='utf-8'))
        scenes, errors = validate_catalogue(catalogue)
        self.assertEqual(errors, [])
        self.assertEqual(catalogue['expected_artworks'], 730)
        self.assertTrue(all(not scene['leap_day_only'] for scene in scenes))

    def test_duplicate_identity_or_exclusive_date_is_rejected(self):
        catalogue = json.loads((ROOT / 'catalogue/catalogue.json').read_text(encoding='utf-8'))
        catalogue['scenes'].append(dict(catalogue['scenes'][0]))
        self.assertTrue(any('duplicate scene identity' in e for e in validate_catalogue(catalogue)[1]))
        catalogue['scenes'].pop()
        catalogue['scenes'][0]['leap_day_only'] = True
        self.assertTrue(any('date-exclusive' in e for e in validate_catalogue(catalogue)[1]))

    def test_category_ids_cannot_be_fractional_or_boolean(self):
        catalogue = json.loads((ROOT / 'catalogue/catalogue.json').read_text(encoding='utf-8'))
        for invalid in (1.5, True, '1.5', 0, '00'):
            catalogue['scenes'][0]['category_id'] = invalid
            self.assertTrue(any('category identity' in e for e in validate_catalogue(catalogue)[1]), invalid)
        for valid in (1, '01', '62'):
            catalogue['scenes'][0]['category_id'] = valid
            self.assertEqual(validate_catalogue(catalogue)[1], [])

    def test_missing_source_row_is_rejected(self):
        lines = (ROOT / 'catalogue/source-catalogue.txt').read_text(encoding='utf-8').splitlines()
        with tempfile.TemporaryDirectory() as name:
            path = Path(name) / 'source.txt'
            path.write_text('\n'.join(line for line in lines if not line.startswith('013\t')), encoding='utf-8')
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

    def append_scene(self, sid, title):
        path = self.root / 'catalogue/catalogue.json'
        data = json.loads(path.read_text())
        data['scenes'].append({'id': sid, 'title': title, 'category_id': '99', 'category': 'Fixture',
            'subject': 'Synthetic fixture', 'setting': 'Test only', 'leap_day_only': False})
        path.write_text(json.dumps(data))

    def synthetic_complete_collection(self):
        """Tiny synthetic test pixels, never product artwork or an artistic review."""
        shutil.rmtree(self.root / 'artwork')
        catalogue = {'schema_version': 2, 'expected_artworks': TARGET_ARTWORKS, 'scenes': []}
        for index in range(1, TARGET_ARTWORKS + 1):
            sid = f'{index:03}'
            title = f'Synthetic fixture {sid}'
            catalogue['scenes'].append({'id': sid, 'title': title, 'category_id': 1, 'category': 'Synthetic',
                'subject': 'Synthetic fixture', 'setting': 'Test only', 'leap_day_only': False})
            folder = self.root / 'artwork' / sid
            folder.mkdir(parents=True)
            image = Image.new('RGB', (9, 20), (index % 256, index // 256, 17))
            image.save(folder / 'master.png')
            image.save(folder / 'wallpaper.webp', lossless=True)
            image.save(folder / 'thumbnail.webp', lossless=True)
            meta = {'scene_id': sid, 'title': title, 'status': 'approved', 'test_fixture_only': True}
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
        (self.root / 'catalogue/catalogue.json').write_text(json.dumps(catalogue))

    def test_exact_approved_bytes_are_accepted_in_development(self):
        self.assertEqual(validate(self.root)['errors'], [])
        self.assertEqual(validate(self.root)['approved_scene_ids'], ['001'])

    def test_incomplete_collection_blocks_release(self):
        self.assertTrue(any('730 approved' in e for e in validate(self.root, True)['errors']))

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

    def test_file_format_and_mode_claims_must_match_decoded_file(self):
        self.change('metadata.json', lambda d: d['wallpaper'].update(format='PNG'))
        self.assertTrue(any('format differs' in e for e in validate(self.root)['errors']))
        self.change('metadata.json', lambda d: d['wallpaper'].update(format='WEBP', mode='RGBA'))
        self.assertTrue(any('colour mode differs' in e for e in validate(self.root)['errors']))

    def test_malformed_catalogue_identity_is_reported_without_a_diagnostic_crash(self):
        path = self.root / 'catalogue/catalogue.json'; data = json.loads(path.read_text())
        data['scenes'][0]['id'] = {'invalid': 'identity'}; path.write_text(json.dumps(data))
        self.assertTrue(any('identity must be zero-padded' in e for e in validate(self.root)['errors']))

    def test_review_of_other_bytes_is_rejected(self):
        self.change('review.json', lambda d: d['assets']['wallpaper.webp'].update(sha256='0'*64))
        self.assertTrue(any('differs from inspected' in e for e in validate(self.root)['errors']))

    def test_duplicate_image_cannot_fill_another_scene(self):
        self.append_scene('002', 'Synthetic duplicate fixture')
        shutil.copytree(self.root / 'artwork/001', self.root / 'artwork/002')
        path = self.root / 'artwork/002/metadata.json'
        data = json.loads(path.read_text()); data.update(scene_id='002', title='Synthetic duplicate fixture'); path.write_text(json.dumps(data))
        path = self.root / 'artwork/002/review.json'
        data = json.loads(path.read_text()); data['scene_id'] = '002'; path.write_text(json.dumps(data))
        self.assertTrue(any('identical image' in e for e in validate(self.root)['errors']))

    def test_same_pixels_in_different_container_cannot_fill_another_scene(self):
        self.append_scene('002', 'Synthetic reencoded duplicate')
        shutil.copytree(self.root / 'artwork/001', self.root / 'artwork/002')
        folder = self.root / 'artwork/002'
        wallpaper = folder / 'wallpaper.webp'
        with Image.open(wallpaper) as original:
            original.save(wallpaper, format='WEBP', lossless=True, xmp=b'<test>different container</test>')
        path = folder / 'metadata.json'; meta = json.loads(path.read_text())
        meta.update(scene_id='002', title='Synthetic reencoded duplicate')
        meta['wallpaper'].update(sha256=sha256(wallpaper), bytes=wallpaper.stat().st_size)
        path.write_text(json.dumps(meta))
        path = folder / 'review.json'; review = json.loads(path.read_text()); review['scene_id'] = '002'
        review['assets']['wallpaper.webp']['sha256'] = sha256(wallpaper)
        path.write_text(json.dumps(review))
        self.assertTrue(any('identical decoded pixels' in e for e in validate(self.root)['errors']))

    def test_changed_thumbnail_with_updated_hash_still_must_show_the_same_wallpaper(self):
        path = self.root / 'artwork/001/thumbnail.webp'
        Image.new('RGB', (360, 800), (170, 50, 20)).save(path, format='WEBP', lossless=True)
        self.change('metadata.json', lambda d: d['thumbnail'].update(sha256=sha256(path), bytes=path.stat().st_size))
        self.change('review.json', lambda d: d['assets']['thumbnail.webp'].update(sha256=sha256(path)))
        self.assertTrue(any('thumbnail does not correspond' in e for e in validate(self.root)['errors']))

    def test_native_dimension_claim_is_verified_against_retained_source(self):
        self.change('metadata.json', lambda d: d['generation'].update(native_source_dimensions=[1728, 3840]))
        self.assertTrue(any('native source dimensions' in e for e in validate(self.root)['errors']))

    def test_native_preservation_claim_requires_exact_source_or_crop_pixels(self):
        folder = self.root / 'artwork/001'
        with Image.open(folder / 'master.png') as master:
            source = Image.new('RGB', (master.width + 2, master.height + 2), (0, 0, 0))
            source.paste(master, (1, 1))
            source.save(folder / 'source-native.png')
            source.close()
            width, height = master.size
        path = folder / 'source-native.png'
        source_record = {'file': path.name, 'sha256': sha256(path), 'bytes': path.stat().st_size,
                         'width': width + 2, 'height': height + 2, 'mode': 'RGB', 'format': 'PNG'}
        self.change('metadata.json', lambda d: d.update(schema_version=2, native_source=source_record,
            generation={'native_source_dimensions': [width + 2, height + 2], 'master_resized_or_upscaled': False}))
        self.change('review.json', lambda d: d['assets'].update({path.name: {'sha256': sha256(path)}}))
        self.assertTrue(any('without an exact crop' in e for e in validate(self.root)['errors']))
        self.change('metadata.json', lambda d: d['generation'].update(master_crop_box=[1, 1, width + 1, height + 1]))
        self.assertEqual(validate(self.root)['errors'], [])
        self.change('metadata.json', lambda d: d['generation'].update(master_crop_box=[0, 0, width, height]))
        self.assertTrue(any('does not equal the declared native crop' in e for e in validate(self.root)['errors']))

    def test_dynamic_last_id_is_available_without_a_fixed_category_quota(self):
        self.append_scene('730', 'Synthetic final identity')
        old = self.root / 'artwork/001'; new = self.root / 'artwork/730'; old.rename(new)
        path = new / 'metadata.json'; meta = json.loads(path.read_text())
        meta.update(scene_id='730', title='Synthetic final identity'); path.write_text(json.dumps(meta))
        path = new / 'review.json'; review = json.loads(path.read_text()); review['scene_id'] = '730'
        path.write_text(json.dumps(review))
        report = validate(self.root)
        self.assertEqual(report['errors'], [])
        self.assertEqual(report['approved_scene_ids'], ['730'])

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
        entry = next(item for item in entries if item['id'] == 13)
        self.assertIsNone(entry['wallpaper'])
        self.assertIsNone(entry['thumbnail'])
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
        with self.assertRaisesRegex(ValueError, 'only for a debug study directory'):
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
        self.assertEqual((result['approved_count'], result['provisional_count']), (730, 0))
        self.assertEqual(result['content_mode'], 'release')
        self.assertEqual(len(list((self.release_output / 'wallpapers').iterdir())), 730)
        self.assertEqual((self.release_output / 'privacy-policy.md').read_bytes(),
                         (self.root / 'release/PRIVACY_POLICY.md').read_bytes())

    def test_730_total_images_do_not_pass_if_one_is_provisional(self):
        self.synthetic_complete_collection()
        self.make_provisional()
        report = validate(self.root, release=True)
        self.assertEqual((report['approved_count'], report['provisional_count']), (729, 1))
        self.assertTrue(any('found 729' in e for e in report['errors']))
        with self.assertRaisesRegex(ValueError, 'provisional'):
            prepare_assets(self.release_output, self.root, release=True)


if __name__ == '__main__':
    unittest.main()

