# Native video menu settings entry — CN 7.4.2.32

Rechecked the previously uploaded APK, classes5.dex and classes.dex, against diagnostic 20261128-210932.
The actual native content capture is MorePanelScreenKt$a, constructed in MorePanelScreenKt.a at dex offset 0x31a before CompositionLocalProvider, not the restart lambda. Runtime log confirms this capture route. Its model is argument 3, dismiss callback argument 7, event callback argument 12. The previous guessed static signature did not match.

Root cause: fa5.d.<init>(String,g1,MorePanelItemTone,int) is an optimized default constructor. The fourth argument is a Kotlin default mask, not a color or generic flag. At offset 0x00 it checks bit 0x02; when set, it supplies an empty secondary string, otherwise it supplies null. At 0x14 CheckNpeV2.p validates the title, secondary string and tone. Old mask 0 therefore violates the non-null contract. Use 0x02 with the provided icon and tone, then verify visual fields a/b/c, native item ID and action-event round trip. The image constructor androidx.compose.ui.graphics.i(Bitmap) is verified in classes.dex; native item ha5.d permits null dislike scene, and requires non-null source/list/string.

ui.n.a checks ha5.l.d for emptiness and renders it as the last section; ui.l invokes ia5.i.a for each d entry. External Action fa5.b$a is classified NORMAL, and ui.u.d constructs ha5.b$e(fa5.a$a(id)). Append one unique settings action after filtering, preserve official callbacks, dismiss then launch settings. Real legacy vertical popup fallback remains restricted on the audited version. No overlay or separate menu.

Diagnostics: bound (object creation and event round trip), appended, dispatched, rendered (official row renderer returned), clicked. Unwrap InvocationTargetException with stage and stack trace. Retry unsuccessful binding on actual menu invocation at a bounded interval. Device rendering and click still require validation.
