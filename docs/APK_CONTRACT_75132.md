# Cross-version APK contract audit (2026-12-26)

The uploaded official APKs were indexed across all DEX files; these are static findings, not device test results.

| Host version | DEX count | SeriesMallFragment response consumer |
| --- | ---: | --- |
| 7.3.5.32 | 21 | Qh |
| 7.4.2.32 | 25 | gi |
| 7.4.7.32 | 27 | jj |
| 7.4.9.32 | 28 | wj |
| 7.5.1.32 | 29 | Hj |

The latest APK also has tk with the same response signature. Only Hj reads all four response fields and invokes the typed native top-tab commit. The oldest APK uses six commit arguments and the later APKs use seven. Method names in this table are observations, not runtime rules. A new independent DEX role validates the typed response, all four fields and call shape; the registry validates the actual method and publishes it to the installer. Existing cache and final commit hooks remain.

The selection coroutine in 7.4.7.32 / 7.4.9.32 ends in startDownload$1, while 7.5.1.32 ends in startDownload$2. The capture names, typed constructor and ViewModel relationship identify the role without its ordinal. The panel entry remains independently available. The candidate graph is checked by generic row type and constructor/field shapes; ambiguity or absent generic metadata fails open. Only existing native candidates belonging by identity to a unique episode group may be substituted. No new source, entitlement, download quota or authorization is introduced. Submission evidence is not file-quality evidence.

Landscape visibility callbacks are inherited; hooks on the base class are restricted to the landscape receiver. Missing outer pager discovery is reported as pending. The legacy bottom information class may be absent when the typed V2 panel is available. Mine badge matching additionally validates its data model.

Device regression checks: first home draw and repeated refresh, tab selection preservation, both download entry paths and resulting file quality, portrait/landscape transitions and return to feed, V2 information panel, Mine badge. Further check the already registered feed-ad and bottom promotion paths for actual trigger/effect. No claim that every logged failure is repaired, or that any unoffered resolution is available.

## First-draw regression, test 1106

At 16:16:04.375 cache filtering retained IDs 39 and 16; at 16:16:05.129 the native adapter contained two pages. At 16:16:07.085 the adapter contained six pages again; the response Hook was registered at 16:16:07.443. DEX classes of the same host show that the response consumer Hj rebuilds the adapter and SlidingTabLayout before invoking Si, which constructs a page-state action. The latter is not the first-draw boundary.

Warm fingerprint-verified response contracts are now registered with other pre-UI contracts. On a new fingerprint the bounded existing DEX worker prioritizes both presentation roles before the full inventory; an early response that beats cold discovery remains possible. A scoped, typed native cache-writer interceptor substitutes the original response only when the exact filtered response object is passed to the verified cache writer during the response call. Unverified cache contracts fail open. No persistent cache mutation or global response editing is introduced by the interceptor.

The Mine shortcut list presentation constructor is p1$a (classes8.dex). Its composer p1.a is invoked by w3$d.invoke, which also constructs c4 with uc6.j. c4 creates b4; b4 reads shortcut items and calls MineFriendGuideAnchorKt. Discover the shared header capture by the typed constructor, both call edges, and unique presentation field, not by obfuscated names. The existing inner presentation remains available when the shared capture is ambiguous. Copy the shared presentation before both UI consumers; a fully filtered list clears its associated prompt while preserving other constructor metadata and the source object. The logs verify a prior 5-to-0 list removal, but the close icon's actual renderer is still not verified. Test all-hidden and partial settings, header guides, home cold/warm, refresh and restoration on device.
