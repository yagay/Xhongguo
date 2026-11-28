# Video double tap disable
Source: uploaded CN 7.4.2.32 APK, SHA-256 340cff9073bf7bd6530bc79f0c9ba00ba89dd3e8482c0f0bcc27cfa71b891b84.
- classes4.dex l55.h.onDoubleTap(MotionEvent):boolean dispatches VideoGestureDetectLayout listeners.
- classes4.dex y65.o0.onDoubleTap(MotionEvent):boolean reads adapter.T0 and invokes a75.v.F4(MotionEvent) and E4().
- classes4.dex fullscreen.i$d.onDoubleTap(MotionEvent):boolean dispatches fullscreen action through es4.e.f.
- classes3.dex yp4.e.onDoubleTap(MotionEvent):boolean checks valid digg and calls b(Pair).
The callbacks are intercepted before native action dispatch; return true only with module and gesture switches enabled. No general activity touch or like API suppression. Legacy exact profile callbacks remain eligible after return-type check; newer unverified versions fail open. Existing double_tap_comment key retained (previous true now means disable video double tap). Comment agency tracking remains for unrelated UI logic. Hook counts and videoDoubleTapConsumed diagnostic counters are separate from actual device verification. No real-device testing performed.
