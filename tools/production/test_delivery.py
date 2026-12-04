"""Asset-delivery completeness and release-isolation regressions, never artistic approval."""
import json
from pathlib import Path
import shutil
import unittest

import test_production as fixtures
from delivery_layout import PACK_NAMES, pack_for_scene, verify_delivery
from prepare_app_assets import prepare_assets
from validate_production import sha256


class DeliveryTest(unittest.TestCase):
    def setUp(self):
        self.fixture = fixtures.ArtGateTest()
        self.fixture.setUp()
        self.addCleanup(self.fixture.tearDown)
        self.root = self.fixture.root
        self.base = self.root / 'app/build/generated/yoruAssets'

    def test_complete_release_has_each_artwork_once_and_standalone_keeps_identical_bytes(self):
        # These tiny synthetic pixels test730 identities and delivery boundaries.
        # They do not contribute to the product artwork count or visual evidence.
        self.fixture.synthetic_complete_collection()
        result = prepare_assets(self.base / 'release', self.root, release=True, delivery='install-time')
        packs = {name: Path(path) for name, path in result['packs'].items()}
        audit = verify_delivery(self.base / 'release', packs, release=True)
        self.assertEqual(audit['artworks'], 730)
        self.assertEqual([audit['modules'][name]['files'] for name in PACK_NAMES], [365, 365])
        self.assertEqual(audit['modules']['base']['files'], 732)
        prepare_assets(self.base / 'standalone-release', self.root, release=True)
        self.assertEqual(verify_delivery(self.base / 'standalone-release', release=True)['artworks'], 730)
        for sid in range(1, 731):
            relative = f'wallpapers/{sid:03d}.webp'
            self.assertEqual(sha256(self.base / 'standalone-release' / relative),
                             sha256(packs[pack_for_scene(sid)] / relative))
        self.assertEqual(audit['routing']['365'], 'yoru_first')
        self.assertEqual(audit['routing']['366'], 'yoru_second')
        self.assertEqual(audit['routing']['730'], 'yoru_second')

    def test_incomplete_collection_cannot_replace_either_release_layout(self):
        for name, delivery in [('release', 'install-time'), ('standalone-release', 'bundled')]:
            output = self.base / name
            output.mkdir(parents=True)
            marker = output / 'existing-verified-output'
            marker.write_text('preserve until a complete candidate passes')
            with self.assertRaisesRegex(ValueError, '730 approved'):
                prepare_assets(output, self.root, release=True, delivery=delivery)
            self.assertTrue(marker.exists())
        self.assertFalse((self.root / 'assetpacks').exists())

    def test_split_verifier_rejects_duplicate_missing_and_corrupt_runtime_assets(self):
        output = self.base / 'delivery-preview/base'
        result = prepare_assets(output, self.root, delivery='install-time')
        packs = {name: Path(path) for name, path in result['packs'].items()}
        original = packs['yoru_first'] / 'wallpapers/001.webp'
        duplicate = packs['yoru_second'] / 'wallpapers/001.webp'
        shutil.copyfile(original, duplicate)
        with self.assertRaisesRegex(ValueError, 'extra='):
            verify_delivery(output, packs)
        duplicate.unlink()
        original.rename(duplicate)
        with self.assertRaisesRegex(ValueError, 'missing'):
            verify_delivery(output, packs)
        duplicate.rename(original)
        thumbnail = output / 'thumbnails/001.webp'
        thumbnail.write_bytes(b'not the reviewed thumbnail')
        with self.assertRaisesRegex(ValueError, 'integrity mismatch'):
            verify_delivery(output, packs)

    def test_preview_paths_cannot_be_consumed_as_release(self):
        preview = self.base / 'delivery-preview/base'
        with self.assertRaisesRegex(ValueError, 'release assets directory'):
            prepare_assets(preview, self.root, release=True, delivery='install-time')
        with self.assertRaisesRegex(ValueError, 'debug study directory'):
            prepare_assets(self.base / 'standalone-release', self.root, include_provisional=True)
        with self.assertRaisesRegex(ValueError, 'isolated delivery-preview'):
            prepare_assets(self.base / 'debug', self.root, delivery='install-time')
        self.assertFalse(preview.exists())


if __name__ == '__main__':
    unittest.main()
