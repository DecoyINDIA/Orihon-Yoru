"""Release-gate regressions: incomplete or changed bytes must never package as approved art."""
import json
from pathlib import Path
import shutil
import tempfile
import unittest

from import_catalogue import parse
from validate_production import ROOT, validate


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
        (self.root / 'artwork').mkdir()
        shutil.copytree(ROOT / 'artwork/001', self.root / 'artwork/001')

    def tearDown(self):
        self.temporary.cleanup()

    def change(self, name, mutate):
        path = self.root / 'artwork/001' / name
        data = json.loads(path.read_text())
        mutate(data)
        path.write_text(json.dumps(data))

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
        self.assertTrue(any('identical image' in e for e in validate(self.root)['errors']))


if __name__ == '__main__':
    unittest.main()

