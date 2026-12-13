# Official settings evidence — 7.4.7.32 (74732)

APK: com.phoenix.read, SHA-256 741f72f373f7335deca98d26cbc5dc776929bfd7fc730b59008f75b3f9676b58.
The 1043 diagnostic registered the old RecyclerView settings ports but recorded no settings-item producer activity. The user requested no legacy compatibility.

## KMP production path

- classes18.dex: KmpRootSettingsActivity.onCreate uses settings_root and KmpRootSettings, with a native provider. KmpSettingsActivity also renders KmpSettingsPageKt.
- classes7.dex: KmpSettingsPageKt.q(v96.e,v96.a):List is loadOrderedItems: reads page ID via v96.a.c(), source rows via v96.a.a(), applies native visibility state, server ordering, and sorting.
- KmpSettingsPageKt.h calls q and stores the ordered list in Compose MutableState before grouping/presentation.
- classes8.dex: tf6.c is the shared native row base; field a is native business identity, getType is row type, e is title MutableState, f is secondary text, g is visibility MutableState. KmpSettingsPageKt.n uses a for switch identity and e for title; ordinary action renderers c/j also use e.
- classes18.dex: vg4.h implements the root provider; a() constructs new lists and row objects on each call. Do not re-invoke it to validate the ordered result; validate the returned model types instead.
- Only settings_root is included; other KMP pages (audio/reader) remain unchanged. Ordered results are filtered without modifying the page source, click callbacks, or values.
- The DEX discovery proves the presentation list producer and native row renderer, then reflection validates field and method types. No hardcoded obfuscated names in the hook. IDs persist across host updates while the native business ID remains stable. Unknown/duplicate IDs stay visible.
- Device verification still required; reopening the official settings screen refreshes Compose remembered presentation state.

The older fo6.d RecyclerView implementation is intentionally removed, not retained as a fallback.

## 1045 real-device diagnosis
The 20261213-121147 diagnostic found exactly the expected q/v96.e/v96.a/tf6.c candidate but reported DEFERRED. The actual APK declares q as public static final (DEX flags 0x19), whereas the instance-only verifiedDeclared validator rejects static methods. Use an explicit staticConcrete contract with exact argument and result types; do not loosen the instance or interface validators. Contract validation failures now record the error and match, and the KMP role revision invalidates stale negative results.
