import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1] / 'app/src/main/kotlin/com/yagay/xhongguo/hooks'


class BottomCouponPaths(unittest.TestCase):
    def test_kmp_checks_typed_model_but_preserves_clear(self):
        source = (ROOT / 'cleanup/ads/BottomCommercePromoCleaner.kt').read_text()
        self.assertIn('match.modelTaskKey', source)
        self.assertIn('if(kmp) !text.isNullOrEmpty()', source)
        matcher = (ROOT / 'discovery/DexSignatureIndex.kt').read_text()
        self.assertIn('modelTaskKey=taskField', matcher)

    def test_queue_is_bound_before_ticket_allocation_with_exact_task(self):
        source = (ROOT / 'cleanup/ads/BottomCommercePromoCleaner.kt').read_text()
        self.assertIn('contract.POPUP_TASK_METADATA', source)
        self.assertIn('contract.blocksAdmission(true,true,task)', source)
        installer = (ROOT / 'cleanup/ads/NativeAdFeatureInstaller.kt').read_text()
        self.assertIn('BottomCommercePromoCleaner.installPopupQueue', installer)

    def test_popup_contract_requires_queue_marker_and_typed_extra(self):
        source = (ROOT / 'discovery/DexSignatureIndex.kt').read_text()
        self.assertIn('contract.POPUP_ENQUEUE_MARKER', source)
        self.assertIn('BottomCommercePromoContract.PopupQueue', source)
        self.assertNotIn('Laa4/a;', source)
        self.assertNotIn('Lra4/a;', source)


if __name__ == '__main__':
    unittest.main()
