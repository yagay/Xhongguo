# Hook contract migration (CN 7.3.5.32 / 7.4.2.32)

APK files are not committed. Static evidence:
- 73532 SHA-256 39862b53ee7512a6bbfa8d047cd84a0a28dce49879682f921c9c2ab907d40425 (21 DEX).
- 74232 SHA-256 340cff9073bf7bd6530bc79f0c9ba00ba89dd3e8482c0f0bcc27cfa71b891b84 (25 DEX).

Shared SDK signatures: TTVideoEngine.getIVideoModel():IVideoModel, getCurrentResolution():Resolution, configResolution(Resolution):void, IVideoModel.getSupportResolutions():Resolution[], duration/current playback time/async time:int, getVideoID():String, seekTo(int,SeekCompletionListener):void. Capability and execution now share PlaybackSdkContract. Reflection cache is per actual Class identity, bounded.

MorePanelScreenKt$a: identical 13 argument roles; model j45.l vs ha5.l, graphics.f1 vs graphics.g1, item enum getter type MoreItemKey. Both list models a-e plus metadata have same constructor roles; verify copied field identity before native dispatch. External settings entry injection retains the known 74232 contract.

Video double-tap: yz4.h vs l55.h, k15.m0 vs y65.o0, fullscreen.f$d vs i$d, il4.e vs yp4.e. Structural DEX query searches concrete onDoubleTap(MotionEvent):boolean and checks native gesture layout, listener hierarchy, typed field, constructor. Background scan only if immediate versioned routes are missing, cached by SHA-256 of APK path + DEX CRC/size inventory (not full-file hash). Cache revalidated with reflection. No JNI/DexKit dependency, no global touch hook. Fourth FrameLayout route remains a verified compatibility profile.

Native sidebar: MineSidebarController has one no-arg List-returning method e(), model n has same six instance fields, enum MyTabCellType.getValue():int. Shortcut presentation is still reference-specific.
FeedDrawAdManager offer/getAd signatures unchanged; reference obfuscated request/cache gate stays versioned.
Ad eligibility methods stable, scene parameter sl4.h vs iq4.i: validate a shared argument type in at least two dedicated named ad classes. No reward or entitlement mutation.
Danmaku action enum providers are read by actual typed field; popup route lt2.a.P/B remains reference-specific. Live feed transformation, Compose shortcuts, custom video menu entry, native shared exit, host render mode and opaque lifecycle callbacks remain versioned until semantic call-graph evidence and device validation support promotion.

ReferenceHostContract shares the audited wrapper I/D/z/holder contract for continuity and both mini presentations. The version gates and ownership/Surface transfer rules remain unchanged. The migration does not claim a fully universal internal business lifecycle.

No user settings, playback UI, or branch test/main changes. Run CI and device regression on each APK. Signature presence is not functional confirmation.
