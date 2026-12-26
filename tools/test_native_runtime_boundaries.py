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

    def test_direct_geometry_uses_renderer_video_size_and_rescans_old_results(self):
        discovery = (HOOKS / 'discovery/DexContractDiscovery.kt').read_text()
        scanner = (HOOKS / 'discovery/DexSignatureIndex.kt').read_text()
        fill = (HOOKS / 'presentation/render/VideoFillController.kt').read_text()
        self.assertIn('invalid.add(NativeRendererGeometry.ROUTE)', discovery)
        self.assertIn('geometry_rule_revision', discovery)
        self.assertIn('listOf(candidate.owner)', scanner)
        self.assertIn('binding.rendererVideo[p.view.javaClass]', fill)

    def test_invalid_menu_entry_cache_cannot_claim_the_immutable_registry(self):
        discovery = (HOOKS / 'discovery/DexContractDiscovery.kt').read_text()
        cache_bind = discovery.split('val menuEntryCached=', 1)[1].split('val liveCached=', 1)[0]
        gate = 'encoded("menu-entry").takeUnless { "menu-entry" in invalid }'
        self.assertIn(gate, cache_bind)
        self.assertLess(cache_bind.index(gate), cache_bind.index('NativeVideoMenuEntry.accept('))
        self.assertIn('if(prefs.getInt("rule_revision:"+role,0)!=revision)invalid.add(role)',
                      discovery.split('val menuEntryCached=', 1)[0])

    def test_comments_confirm_same_native_video_and_window(self):
        dispatch = (HOOKS / 'cleanup/navigation/VideoDoubleTapDispatch.kt').read_text()
        self.assertIn('binding.confirmedVideoId', dispatch)
        self.assertIn('request.window', dispatch)
        self.assertIn('request.videoId', dispatch)

    def test_landscape_comment_selection_does_not_use_host_enter_comment_vid(self):
        action = (HOOKS / 'cleanup/navigation/NativeLandscapeCommentAction.kt').read_text()
        # onHolderSelected resets this separate enter-comment field when the holder changes.
        self.assertNotIn('curHolderSelectEnterCommentVid', action)
        selection = (HOOKS / 'cleanup/navigation/NativeCommentSelection.kt').read_text()
        portrait = (HOOKS / 'cleanup/navigation/NativeCommentAction.kt').read_text()
        self.assertNotIn('curHolderSelectEnterCommentVid', selection)
        for evidence in ('chain.getArg(1)', 'c.right.get(helper)!==selected',
                         'c.right.get(helper)!==right', 'view.windowToken!==decor.windowToken'):
            self.assertIn(evidence, selection)
        for evidence in ('NativeCommentSelection.current(activity)', 'contract.right.get(helper)!==view',
                         'contract.vid.get(model)!=record.vid',
                         'contract.vid.get(binding.data.invoke(view))!=record.vid'):
            self.assertIn(evidence, action)
        self.assertIn('NativeCommentSelection.current(activity)', portrait)
        self.assertIn('NativeCommentSelection.stillCurrent(activity,selected)', portrait)
        self.assertNotIn('NativePlaybackSession', portrait)

    def test_comment_dialog_pairs_use_native_loader(self):
        dispatch = (HOOKS / 'cleanup/navigation/VideoDoubleTapDispatch.kt').read_text()
        self.assertIn('val nativePair=video.type', dispatch)
        self.assertNotIn('Class.forName("kotlin.Pair"', dispatch)
        self.assertIn('nativePair.getMethod("getSecond")', dispatch)
        self.assertNotIn('type==Pair::class.java', dispatch)

    def test_feed_ad_queue_offer_does_not_depend_on_full_dex_match(self):
        feed = (HOOKS / 'cleanup/ads/FeedAdCleaner.kt').read_text()
        startup = feed.split('    fun install(module:', 1)[1]
        self.assertIn('FeedAdOfferContract.select(', startup)
        self.assertIn('audit.count("adFeedOffer")==0', startup)
        self.assertIn('hook(module,audit,method,"adFeedOffer",enabled,source="TYPED")', startup)

    def test_bottom_layout_uses_attached_host_structure_not_a_version_list(self):
        bars = (HOOKS / 'cleanup/controls/SystemBarsController.kt').read_text()
        assurance = (HOOKS / 'host/navigation/NativeBottomLayoutEvidence.kt')
        self.assertNotIn('TargetNames.isSupported', bars)
        self.assertIn('NativeBottomLayoutEvidence.matches(current())', bars)
        for guard in ('ContractResolver.typedField', 'isAttachedToWindow', 'rootView===decor'):
            self.assertIn(guard, assurance.read_text())

    def test_feed_ad_evidence_distinguishes_discovery_and_each_hook_stage(self):
        feed = (HOOKS / 'cleanup/ads/FeedAdCleaner.kt').read_text()
        dex = (HOOKS / 'discovery/DexContractDiscovery.kt').read_text()
        self.assertIn('FeedAdCleaner.reportDiscovery(', dex)
        for stage in ('MATCHED', 'REGISTERED', 'REGISTRATION_FAILED', 'TRIGGERED', 'FeedAdEvidenceStage.decision'):
            self.assertIn(stage, feed)

    def test_first_draw_candidates_are_native_not_a_label_allowlist(self):
        cleaner = (HOOKS / 'cleanup/controls/PlayerControlCleaner.kt').read_text()
        candidate = cleaner.split('fun firstDrawCandidate', 1)[1].split('private val regionTypes', 1)[0]
        self.assertNotIn('earlyLabels', candidate)
        self.assertNotIn('contentDescription', candidate)

    def test_episode_label_fallback_is_native_first_and_identity_bound(self):
        source = (HOOKS / 'cleanup/controls/SeriesEpisodeLabel.kt').read_text()
        self.assertLess(source.index('if(nativeFirst(a.window.decorView,a,vid))'),
                        source.index('val (view,detail)=selector(a.window.decorView)'))
        for evidence in ('PlaybackDisplaySnapshot.metadata(identity,activity)',
                         'PlaybackDisplaySnapshot.valid(identity)', 'AlbumEpisodeIdentity.read(',
                         'candidates.distinctBy { it.first }.singleOrNull()', 'hasDetail(detail)',
                         'intArrayOf(2200)', 'if(retries<2)', 'releaseFallback(view:TextView)'):
            self.assertIn(evidence, source)
        self.assertNotIn('fun onPlaybackEvent(a:Activity?)=Unit', source)

    def test_essential_first_draw_is_independent_of_optional_playback_protection(self):
        first = (HOOKS / 'cleanup/traversal/FirstDrawCleanup.kt').read_text()
        self.assertNotIn('UiWorkBudget.busy()', first)
        self.assertNotIn('UiWorkBudget.fastInteractive()', first)
        self.assertNotIn('RuntimeWorkScheduler.', first)
        self.assertNotIn('MIN_PASS_INTERVAL_MS', first)
        self.assertIn('FirstDrawPolicy.retryRemaining(p.continuation,elapsed)', first)
        controller = (HOOKS / 'cleanup/traversal/LegacyUiController.kt').read_text()
        port = controller.split('private fun performFirstDraw(', 1)[1].split('private fun requestDirtyRoot(', 1)[0]
        self.assertIn('PlayerControlCleaner.scanRight(', port)
        self.assertIn('PlayerControlCleaner.scan(owner,true', port)
        self.assertIn('MineUiCleaner.firstDraw(', port)
        self.assertNotIn('rightRegion(region)==null)return', port)
        self.assertIn('::discoverFirstDrawRegions,::performFirstDraw', controller)

    def test_dex_scan_reports_each_requested_role(self):
        discovery = (HOOKS / 'discovery/DexContractDiscovery.kt').read_text()
        self.assertIn('roleCostMs=', discovery)
        self.assertIn('inventory.roleNanos', discovery)

    def test_native_menu_extension_evidence_is_independent_of_destination(self):
        cleaner = (HOOKS / 'cleanup/menus/VideoMenuCleaner.kt').read_text()
        entry = (HOOKS / 'cleanup/menus/NativeVideoMenuEntry.kt').read_text()
        self.assertIn('val hostItems = sources.flatten()', cleaner)
        self.assertIn('settings?.append(updated[3], hostItems,', cleaner)
        self.assertIn('reveal?.append(updated[3],hostItems,', cleaner)
        self.assertIn('resolvedEntry(hostItems)', entry)
        self.assertNotIn('resolvedEntry(items)', entry)
        self.assertIn('contract.verify(candidate)', entry)
        self.assertIn('nativeVideoMenuSettingsAppendFailed', entry)
        self.assertIn('nativeVideoMenuRevealAppendFailed', entry)
        self.assertNotIn('if(!registered)reveal=null', cleaner)


if __name__ == '__main__':
    unittest.main()
