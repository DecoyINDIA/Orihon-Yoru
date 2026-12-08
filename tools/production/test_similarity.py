"""Synthetic review fixtures only. None of these pixels or statuses is product artwork."""
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from PIL import Image, ImageDraw

import review_similarity as similarity


def arrangement(mirrored=False):
    image = Image.new('RGB', (180, 400), (7, 11, 18))
    draw = ImageDraw.Draw(image)
    draw.polygon([(14, 310), (62, 205), (91, 310)], fill=(38, 85, 118))
    draw.rectangle((116, 142, 138, 300), fill=(140, 100, 75))
    draw.rectangle((113, 135, 141, 149), fill=(220, 205, 158))
    draw.polygon([(9, 345), (151, 315), (174, 350), (41, 383)], fill=(25, 44, 66))
    if mirrored:
        mirrored_image = image.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
        image.close()
        return mirrored_image
    return image


def webp(image, **options):
    buffer = io.BytesIO()
    image.save(buffer, format='WEBP', **options)
    return buffer.getvalue()


class SimilarityReviewTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        (self.root / 'catalogue').mkdir()
        (self.root / 'artwork').mkdir()
        self.catalogue = {'scenes': []}
        self.output = self.root / 'build/reports/fixture-similarity'

    def tearDown(self):
        self.temporary.cleanup()

    def add(self, sid, encoded, *, status='approved'):
        folder = self.root / 'artwork' / sid
        folder.mkdir()
        (folder / 'wallpaper.webp').write_bytes(encoded)
        with Image.open(io.BytesIO(encoded)) as image:
            asset = {'file': 'wallpaper.webp', 'sha256': hashlib.sha256(encoded).hexdigest(),
                     'bytes': len(encoded), 'width': image.width, 'height': image.height}
        metadata = {'scene_id': sid, 'status': status, 'wallpaper': asset, 'test_fixture_only': True}
        review = {'scene_id': sid, 'approved_for_collection_integration': status == 'approved',
                  'reviewers': [{'actual_pixels_inspected': True, 'independent_of_generation': True}],
                  'assets': {'wallpaper.webp': {'sha256': asset['sha256']}}, 'test_fixture_only': True}
        (folder / 'metadata.json').write_text(json.dumps(metadata))
        (folder / 'review.json').write_text(json.dumps(review))
        self.catalogue['scenes'].append({'id': sid, 'title': f'SYNTHETIC FIXTURE {sid}'})
        (self.root / 'catalogue/catalogue.json').write_text(json.dumps(self.catalogue))

    def change_json(self, sid, name, change):
        path = self.root / 'artwork' / sid / name
        value = json.loads(path.read_text())
        change(value)
        path.write_text(json.dumps(value))

    def seed_one(self, *, status='approved'):
        with arrangement() as image:
            self.add('001', webp(image, lossless=True), status=status)

    def source_hashes(self):
        return {str(path.relative_to(self.root)): hashlib.sha256(path.read_bytes()).hexdigest()
                for directory in ('artwork', 'catalogue') for path in (self.root / directory).rglob('*') if path.is_file()}

    def test_identical_bytes_are_reported_without_deciding_or_changing_artwork(self):
        with arrangement() as image:
            encoded = webp(image, lossless=True)
        self.add('001', encoded)
        self.add('002', encoded)
        before = self.source_hashes()
        report = similarity.write_review(self.output, self.root)
        self.assertEqual(report['exact_encoded_groups'][0]['scene_ids'], ['001', '002'])
        self.assertEqual(report['exact_decoded_pixel_groups'][0]['scene_ids'], ['001', '002'])
        self.assertEqual(report['candidate_pairs'][0]['lower_hamming'], 0)
        self.assertEqual(report['approval_or_rejection'], 'none')
        self.assertEqual(before, self.source_hashes())
        with Image.open(self.output / report['contact_sheets'][0]['file']) as sheet:
            self.assertEqual(sheet.size, (800, 555))

    def test_different_containers_with_identical_pixels_are_distinguished_from_byte_matches(self):
        with arrangement() as image:
            first = webp(image, lossless=True, xmp=b'<fixture>one</fixture>')
            second = webp(image, lossless=True, xmp=b'<fixture>two</fixture>')
        self.assertNotEqual(first, second)
        self.add('001', first)
        self.add('002', second)
        report = similarity.write_review(self.output, self.root, contact_pairs=0)
        self.assertEqual(report['exact_encoded_groups'], [])
        self.assertEqual(report['exact_decoded_pixel_groups'][0]['scene_ids'], ['001', '002'])

    def test_reencoded_resized_image_ranks_closer_than_a_distinct_arrangement_with_the_same_dark_field(self):
        with arrangement() as image:
            self.add('001', webp(image, lossless=True))
            with image.resize((270, 600), Image.Resampling.LANCZOS) as larger:
                self.add('002', webp(larger, quality=80))
        with arrangement(mirrored=True) as different:
            self.add('003', webp(different, lossless=True))
        report = similarity.write_review(self.output, self.root, neighbors=2, contact_pairs=0)
        source = report['scenes'][0]
        for ranking in source['nearest_neighbors'].values():
            self.assertEqual(ranking[0]['scene_id'], '002')
            self.assertLess(ranking[0]['full_hamming'] + ranking[0]['lower_hamming'],
                            ranking[1]['full_hamming'] + ranking[1]['lower_hamming'])
        self.assertEqual(report['exact_encoded_groups'], [])
        self.assertEqual(report['exact_decoded_pixel_groups'], [])

    def test_approved_only_is_default_and_provisional_inclusion_is_explicit(self):
        self.seed_one()
        with arrangement(mirrored=True) as image:
            self.add('002', webp(image, lossless=True), status='provisional')
        default = similarity.write_review(self.output, self.root, contact_pairs=0)
        self.assertEqual((default['approved_count'], default['provisional_count']), (1, 0))
        self.assertEqual(default['excluded_provisional_scene_ids'], ['002'])
        included = similarity.write_review(self.output, self.root, include_provisional=True, contact_pairs=0)
        self.assertEqual((included['approved_count'], included['provisional_count']), (1, 1))
        self.assertEqual(included['scenes'][1]['status'], 'provisional')

    def test_empty_approved_selection_has_no_invented_neighbor(self):
        self.seed_one(status='provisional')
        report = similarity.write_review(self.output, self.root)
        self.assertEqual((report['scene_count'], report['compared_pair_count']), (0, 0))
        self.assertEqual(report['candidate_pairs'], [])
        self.assertEqual(report['contact_sheets'], [])

    def test_changed_bytes_are_rejected_even_when_still_a_valid_image(self):
        self.seed_one()
        with arrangement(mirrored=True) as other:
            (self.root / 'artwork/001/wallpaper.webp').write_bytes(webp(other, lossless=True))
        with self.assertRaisesRegex(ValueError, 'hash differs'):
            similarity.write_review(self.output, self.root)
        self.assertFalse(self.output.exists())

    def test_declared_dimensions_must_match_decoded_pixels(self):
        self.seed_one()
        self.change_json('001', 'metadata.json', lambda row: row['wallpaper'].update(width=360, height=800))
        with self.assertRaisesRegex(ValueError, 'dimensions differ'):
            similarity.write_review(self.output, self.root)

    def test_review_of_another_revision_cannot_be_used(self):
        self.seed_one()
        self.change_json('001', 'review.json', lambda row: row['assets']['wallpaper.webp'].update(sha256='0' * 64))
        with self.assertRaisesRegex(ValueError, 'inspected bytes'):
            similarity.write_review(self.output, self.root)

    def test_approval_status_disagreement_is_not_silently_included(self):
        self.seed_one()
        self.change_json('001', 'review.json', lambda row: row.update(approved_for_collection_integration=False))
        with self.assertRaisesRegex(ValueError, 'status disagree'):
            similarity.write_review(self.output, self.root)

    def test_concurrent_revision_aborts_before_publishing_report(self):
        self.seed_one()
        original = similarity.contact_sheets

        def changed(*args):
            result = original(*args)
            self.change_json('001', 'metadata.json', lambda row: row.update(status='provisional'))
            return result

        with patch.object(similarity, 'contact_sheets', side_effect=changed):
            with self.assertRaisesRegex(ValueError, 'Input changed during review'):
                similarity.write_review(self.output, self.root)
        self.assertFalse(self.output.exists())

    def symlink_or_skip(self, link, target):
        try:
            link.symlink_to(target)
        except OSError as error:
            if getattr(error, 'winerror', None) == 1314:
                self.skipTest('Windows account lacks permission to create symlinks')
            raise

    def test_report_cannot_write_into_artwork(self):
        self.seed_one()
        before = self.source_hashes()
        with self.assertRaisesRegex(ValueError, 'subdirectory of build/reports'):
            similarity.write_review(self.root / 'artwork/001', self.root)
        self.assertEqual(before, self.source_hashes())

    def test_report_cannot_follow_an_output_symlink(self):
        self.seed_one()
        before = self.source_hashes()
        self.output.mkdir(parents=True)
        self.symlink_or_skip(self.output / 'similarity.json', self.root / 'artwork/001/metadata.json')
        with self.assertRaisesRegex(ValueError, 'outputs must not be symlinks'):
            similarity.write_review(self.output, self.root)
        self.assertEqual(before, self.source_hashes())

    def test_linked_asset_is_not_read_as_collection_content(self):
        self.seed_one()
        asset = self.root / 'artwork/001/wallpaper.webp'
        actual = asset.with_name('other.webp')
        asset.rename(actual)
        self.symlink_or_skip(asset, actual)
        with self.assertRaisesRegex(ValueError, 'must not be a symlink'):
            similarity.write_review(self.output, self.root)


if __name__ == '__main__':
    unittest.main()
