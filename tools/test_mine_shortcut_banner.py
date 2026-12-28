"""Source boundary checks for the independently toggled Mine shortcut banner."""
import pathlib
import unittest

BASE = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/kotlin/com/yagay/xhongguo"


class MineShortcutBannerTest(unittest.TestCase):
    def test_dex_binds_native_banner_without_obfuscated_class_name(self):
        source = (BASE / "hooks/discovery/DexSignatureIndex.kt").read_text()
        self.assertIn('MineBannerItem(id=', source)
        self.assertIn('MineBannerItemContent', source)
        self.assertIn('bannerModel=shortcutBannerModel', source)
        self.assertNotIn('Lg96/b;', source)

    def test_runtime_only_filters_exact_banner_type_in_group(self):
        source = (BASE / "hooks/cleanup/navigation/MineShortcutCleaner.kt").read_text()
        self.assertIn('child?.javaClass == bannerModel', source)
        self.assertIn('"推广横幅" in selected', source)
        self.assertIn('else keep(child)', source)
        self.assertIn('else if (kept.isNotEmpty())', source)
        self.assertIn('mineShortcutBannerSuppressed', source)

    def test_obsolete_cache_is_rejected(self):
        source = (BASE / "hooks/discovery/DexContractDiscovery.kt").read_text()
        self.assertIn('MINE_REVISION=4', source)


if __name__ == '__main__':
    unittest.main()
