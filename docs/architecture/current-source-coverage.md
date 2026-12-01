# Current-client source consolidation (7.4.7.67)

Input: `Xhongguo-rewrite-media-transactions.zip`. Reference: test3 settings-policy definitions and original rewrite upload. Target APK: 7.4.7.67; no historical-version or international-client support requirement. No compile, CI, automated test or device run was performed.

## Source changes and remaining boundaries

| Work area | Changes in this batch | Remaining boundary |
|---|---|---|
| Dynamic Hook retry | Physical registration failure revision; isolated late publication ports; bounded resolved-result retries before repeating discovery; refresh right controls, Mine, menu, download and ad views | Absence of a matching contract, or exceptions swallowed before entering audit, are not registration failures; not an unlimited self-repair loop. Startup-only routes have not all been converted. |
| Contract publication | More-menu ordered field publication is immutable within its registered contract; download model uses shared registry | Other deterministic read caches remain local by design; not all native contracts are dynamically discoverable. |
| Mini display | Page/fallback/dismissal records carry confirmed generation and video identity; page records also carry owner and ownership; revoking automatic fallback clears it; video mount must own the current lease | Distinct native page/manager/extra-Surface operation adapters remain. A total merger of their upper state machines was not implemented. |
| Metadata | Shared and retained metadata check ownership; one publication boundary after source resolution; no reuse across business ID change; transition snapshots are empty | Native source-specific readers remain; complete semantic coverage of all source layouts not established. |
| System media | Removed unconfirmed publication fallback; requires committed identity before publishing | Notification, artwork and media-session coordination still coexist in bridge. |
| Audio recovery | Delayed focus/call recovery retains its ticket until playback is observed, bounded retry, no automatic retry after invalidation | External-audio recovery keeps its dedicated focus/silence policy; actual event ordering not exercised. |
| UI cleanup | Scan revision and Activity/decor/selection checks for partial/full control reconciliation; old claim release does not remove a reentered claim | Existing specialized control recognition and packing paths remain. |
| Mine and native menu | Late registration ports; retained successful drawer/shortcut state; immutable menu field order | Native menu capture still requires recognized Compose and model structure; individual runtime effects not confirmed. |
| Download | Exact AB overloads and current serializer/factory role discovery; replacement model rather than mutating shared object | Before DEX registration or in non-main process, only applicable registered entry points operate; server enforcement not addressed. |
| Ad views | Red-packet constructor/bind now register a reversible visibility claim; settings reconciliation releases it; no zero-size layout replacement | Coin and pendant use original service/event hooks; no promise that all ad variants are covered. |
| Unsupported settings | `vip_icon` hidden from visible settings (no independent effect in test3); key and backup schema retained | OLED protection remains marked experimental/unadapted; unsupported features not falsely reported as migrated. |
| Source parity inventory | `current-setting-routes.csv` lists policy options and candidate execution entries | Source references are not evidence of exact native targets or runtime coverage. Not an exhaustive method-by-method test3 equivalence proof. |

## Current APK evidence used for download config

`classes7.dex`: `m36.f$a` descriptor lists `one_day_max_episode_limit`, `one_day_max_series_limit`, `total_max_series_limit`; indexed integer serialization fields `a`, `b`, `c`; decode constructor `(IIII)` uses presence mask. `m36.f$b.a()` returns model, reads `video_download_limit_expansion_v711` and calls a KMP service string configuration method. Runtime binding resolves typed fields and exact constructor, constructs a separate value and checks the three roles before returning it. No hardcoded obfuscated model class name is used in the new hook.

`classes17.dex`: native `VideoRedPacketHolder` has a ViewGroup constructor and a concrete typed two-argument bind. Dedicated `itemView` visibility is managed through the existing shared claim registry.

## Settings policy file comparison with original uploaded rewrite

- `SettingsRegistry.kt`: unchanged
- `SettingsCatalog.kt`: unchanged
- `PlayerControlPolicy.kt`: unchanged
- `VideoMenuPolicy.kt`: unchanged
- `DanmakuMenuPolicy.kt`: unchanged
- `AdCleanupPolicy.kt`: unchanged
- `TimelinePreferences.kt`: unchanged

Inventory counts: home=49, series=41, menu=23, danmaku=8, ad=11. The inventory is deliberately a source-level index, not a test result.

## Follow-up: startup execution, display commands, platform output and OLED

Input: `Xhongguo-rewrite-current-consolidated.zip`. Source edits only, no compile, CI, automated tests or device run.

- `StartupHookPorts` registers independent startup groups, detects physical registration failures even when a caller catches them, retries the failed groups with bounded delays, and republishes feature/settings evidence. `HostActivityHooks` retains its lifecycle/task objects across registration retries; popup readiness uses successful registrations instead of unconditional counts. Missing semantic matches are still distinct from registration failure.
- The shared display overlay now requires explicit backend actions. Both page and manager adapters provide the same command interface; commands check the live overlay/decoder. Common launch/background retirement reaches both backends even if one cannot release; pending mount reservations block audio-bar display. Native per-owner mount/return transactions remain separate intentionally because each native resource has different restoration semantics. This is not a claim that all higher-level adapter state has been collapsed into one state object.
- `MediaPlatformPublisher` owns metadata publication revisions, state writes, notification writes/deduplication and ordered retirement. `SystemMediaBridge` continues to collect authoritative playback/metadata and route native commands. Existing `MediaArtworkBinding` owns artwork request lifetime.
- Current APK OLED evidence: `classes2.dex`, `qg3.a.toString()` contains `ApplyBrightnessAction:%s,%s`; constructor `(String,int)`, fields `a:String`, `b:int`. `og3.h.a(List):void` iterates actions including `qg3.a`, and calls `Window.getAttributes/setAttributes` in its dispatch body. `ng3.c.a(List)` also recognizes action types but is not hooked. `NativeOledActions` binds only version 7.4.7.67/code 74767 with exact reflection signature checks, removes only brightness actions before the original single invocation, preserves other actions, and reports readiness. No global brightness interception and no historical or guessed future mappings.

Remaining boundaries: registration retries do not synthesize missing native roles or guarantee every internally swallowed pre-registration exception is detected; actual player/notification/UI effects and whole test3 function parity are not established. No validation was run at the user's request.

## Playback navigation, mini return and control discovery

- In 7.4.7.67, `classes27.dex` updates the selected native Tab and enqueues a fragment hide before invoking the selection callback. The callback precedes the native button update and fragment show/commit. The dynamic contract joins these signals by type and call order. The live hook checks the selected enum and attached button on the current Activity. Touch and click continue to cover reselects and feed hints. An observed selection is separate from a verified mini render.
- In `classes4.dex`, the native seek bar getter and draw read the same float field written by measure. The draw, measure and touch contracts identify the device's actual playback control. The exact SDK binding remains the startup fallback.
- In `classes2.dex`, the action identified by the `ApplyBrightnessAction` descriptor enters a branch that reads window attributes, writes `screenBrightness` and submits the attributes. The dynamic route filters only that action class. The audited 7.4.7.67 startup binding remains available before discovery.
- Expanding the page mini window retains its request through native host return retries. The original request can navigate once, after host transfer or extra-Surface retirement, while the same playback generation is current. The equivalent close-to-audio action waits for release and respects later page changes.

Device checks remain open for programmatic Tab entry, same-tab reselect, quick expand/close during host transfer, extra-Surface retirement, progress-control rendering and restoration, and OLED actions mixed with other appearance updates.

## Shared album and series playback

- On 7.4.7.67, the series pager builds a filtered video projection from its adapter but switches by the adapter position of a business video ID. DEX discovery joins the projection source field, native ID lookup, video row interface and physical ViewPager2. Before publication, the app checks the live owner, adapter, page, video and playback generation. A media command and its eventual playback confirmation use the same original queue positions.
- Official series and albums share item extraction and navigation. They retain separate grouping identities from the native episode or album models. Non-video positions can be skipped, while an unreadable video or a different collection stops the search. The album title, episode and poster come from the confirmed current item, with native metadata fallback.
- Progress rendering, cleanup, pause reveal, window state and mini expansion share native player evidence. The detail page needs an owned player host or matching native fragment. Existing collection controls keep their separate settings and the existing text handling for composite labels.
- The regression fixtures cover album/series ID collisions, sparse adapter positions, unreadable rows and request boundaries. Device verification must still exercise both sources in foreground and background, including the first/last item, entry from the album detail page, and mini expand/close.

On the 919 device run, DEX discovery matched the episode queue, but system media published neither skip action. Reinspection of the 7.4.7.67 player showed that its native collection lookup prefers the wrapper album and consults the post's related album only as a fallback. Its video switch resolves an adapter index and sends it to ViewPager2. Runtime validation now uses that same pager and adapter contract without requiring the fragment's second cursor to repeat the selected position. The queue records the rejection stage and confirmed previous/next caps without logging content IDs. Live validation is still required.
