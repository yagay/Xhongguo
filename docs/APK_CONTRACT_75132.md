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
