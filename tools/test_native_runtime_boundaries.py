"""Architecture regressions for the four native runtime boundaries."""
from pathlib import Path
import unittest

HOOKS = Path(__file__).resolve().parents[1] / 'app/src/main/kotlin/com/yagay/xhongguo/hooks'


class NativeRuntimeBoundaries(unittest.TestCase):
    def test_fill_uses_independent_geometry_contract_and_native_placement(self):
        fill = (HOOKS / 'presentation/render/VideoFillController.kt').read_text()
        discovery = (HOOKS / 'discovery/DexRoleCache.kt').read_text()
        self.assertIn('NativeRendererGeometry.resolve(loader)', fill)
        self.assertNotIn('NativeRendererModes.resolve(loader)', fill)
        self.assertIn('NativeRendererGeometry.ROUTE to Descriptor("renderer_geometry",emptySet(),Owner.NONE', discovery)
        self.assertNotIn('ctor.newInstance(size.width,size.height,0)', fill)

    def test_comments_confirm_same_native_video_and_window(self):
        dispatch = (HOOKS / 'cleanup/navigation/VideoDoubleTapDispatch.kt').read_text()
        self.assertIn('binding.confirmedVideoId', dispatch)
        self.assertIn('request.window', dispatch)
        self.assertIn('request.videoId', dispatch)

    def test_first_draw_candidates_are_native_not_a_label_allowlist(self):
        cleaner = (HOOKS / 'cleanup/controls/PlayerControlCleaner.kt').read_text()
        candidate = cleaner.split('fun firstDrawCandidate', 1)[1].split('private val regionTypes', 1)[0]
        self.assertNotIn('earlyLabels', candidate)
        self.assertNotIn('contentDescription', candidate)

    def test_dex_scan_reports_each_requested_role(self):
        discovery = (HOOKS / 'discovery/DexContractDiscovery.kt').read_text()
        self.assertIn('roleCostMs=', discovery)
        self.assertIn('inventory.roleNanos', discovery)


if __name__ == '__main__':
    unittest.main()
