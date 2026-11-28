# Experimental series in-app mini player (test1)
Base: test 16a1365. The original feed mini-player path is retained. The new CN 7.4.2.32 bridge is guarded by exact method/field signatures and the existing mutually exclusive in_app_mini_player setting. No system floating window, Android PiP, overlay permission or additional decoder.

APK classes4.dex evidence:
- ShortSeriesActivity.finish -> nt4.a1.c(Function0) -> S3() Bundle flag key_enable_share_player_when_exit -> selected ShortSeriesSingleFragment.ph().
- ph() @0x2d verifies the adapter wrapper; @0x55 caches/unbinds via adapter.a.a3/Z2; @0xf5 reads v65.b pool; @0xfd stores wrapper in n65.b.d; @0x122 binds an invisible FrameLayout via l65.f.z(FrameLayout,q65.a,ZZZ,Integer). I1 and W are then set for audio-only mode.
- l65.x.z @0x04 calls d0(FrameLayout), which assigns G and manages q65.a Surface; I() returns actual TTVideoEngine, D() returns its host.
- n65.b.playNext @0x6a creates/obtains next native wrapper and @0x8c attaches it to an invisible FrameLayout; use the same manager and replace its renderer host after the native transition.
- j65.v1.b @0x197 reads the native audio manager, checks series ID and caches the wrapper back into v65.b; lo45/d0.g shows the official continuation intent fields material_id and short_series_id. The expand route is experimental; actual reverse reuse is not yet device-confirmed.

Only scope the exit flag copy to the selected finish call and Eh override to a verified ph invocation; do not alter global settings or suppress native release. Confirm exact engine identity, manager ownership and model IDs before attaching. Reuse existing in-app mini controls, create a new visible FrameLayout per display Activity and call native changePlayerHost; preserve original feed mode. Manager retains original queue and next logic. Close uses manager's native release only while owned. New confirmed unrelated playback supersedes. Existing audio focus and media bridge remain installed; new manager next episode media publication and app-background behavior require runtime verification.

Device tests: series Back/top-left, home/theater/mine/search, move/resize/toggle, next episode, expand to current episode, close, manual pause/audio interruptions, lock/unlock, switch new video, disable feature, with and without system media. Verify actual first frame and no overlay windows, no black surface, no duplicate audio, no unintended foreground launch. Unsupported contracts leave normal exit unchanged.
