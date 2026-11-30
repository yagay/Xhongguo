# Rewrite acceptance ledger

Baseline: test3 at 42bd8d408bcb48890da91f315b422e64d05a2b62. The rewrite branch is isolated. Keep existing package, settings keys, backup format, UI, signing and native behavior. Do not advertise a full rewrite or release on the basis of a green Debug CI.

## Current target and device evidence

The device acceptance target is the domestic 7.4.7.67 APK. The 7.4.2.32 APK supplies comparison evidence for shared and dynamic hooks.

On CPH2747, signed module commit `2db9819d0555d5525a18c534a82c25143d64ca2e` was installed after both [Debug](https://github.com/yagay/Xhongguo/actions/runs/46511055835) and [signed Release](https://github.com/yagay/Xhongguo/actions/runs/46511055699) CI passed.

- Home playback paused and resumed through explicit user input. The full series opened, an upward swipe started the next episode, and returning to the app restored the series page.
- The foreground Android media session dispatched next and previous to the native series pager. The resulting playback positions increased by 1,318 ms and 1,312 ms respectively on the requested episodes.
- Switching from the playing Home feed to the Theater tab displayed a 369 × 656 video mini window via native renderer transfer. Device capture showed video content and the original media session reported playing. The user's original mini playback bar preference was restored.
- With the launcher focused after Home, the playing Android media session advanced from 39,654 ms to 42,811 ms. A later permanent audio focus loss triggered the module's interruption path and paused playback.
- With the launcher focused, the module's own media session dispatched next to the native series pager and the requested episode advanced by 1,319 ms. A later permanent audio focus loss stopped playback. Background previous remains open.
- Full-series mini-window exit and restoration, lock screen, audio focus recovery, rotation, quality, and individual UI options remain open. The device log confirmed that the profile shortcut presentation did not bind. The local 74767 contract correction still needs a CI build and visual confirmation.

## Current source audit

The source inventory covers production Hook registration, DEX role discovery, feature settings, and compatibility adapters. The target fingerprint is the 74767 APK listed below. Old APK findings are comparison evidence.

| Feature area | Current binding approach | Open verification or migration work |
| --- | --- | --- |
| Module UI, preferences, backup, notification entry | Android APIs and the module settings registry | Restore and migration on the current signed build |
| Feed and series playback, transport, media session and audio focus | SDK hooks and reflected engine ownership, with DEX roles for episode and native adapter transitions | Exact native renderer families still constrain some mutation paths. Audio recovery, lock screen and rotation need device evidence. |
| In-app video mini window and playback bar | Shared display lease, dynamic render and page roles, and verified family-specific transfer contracts | Renderer option, extra output, manager exit, expand, close and restoration still include family-specific paths. |
| Player controls, menus, progress and navigation | Common View hooks, native timeline and gesture roles, typed menu capture, and DEX model roles | Some legacy adapters and current render masks still require structural replacement and per-control runtime verification. |
| Profile and sidebar | DEX shortcut presentation/dispatch, DEX sidebar model and bounded View fallback | Latest signed build must reproduce shortcut removal and restore each setting. |
| Feed live items and local ad presentation | DEX live transformer and callbacks, typed icon and end-card views, shared visibility ownership | Pause request, feed ad and old event registration still contain exact legacy paths. |
| Quality and default speed | SDK setter contracts, DEX quality roles and a legacy adapter | Current source choice and applied decoder quality need runtime validation. |

None of the local changes in this audit have been included in a new Debug or signed Release run yet.

## Native evidence

Audited APKs (not included in the repository):
- 7.4.2.32: SHA-256 340cff9073bf7bd6530bc79f0c9ba00ba89dd3e8482c0f0bcc27cfa71b891b84, 25 DEX files. Adapter/handler evidence in classes4.dex: reset X0, switch b, getter C3, player Ll65/f;.
- 7.4.7.67: SHA-256 af92873f9e37d984c69adfa4afcaa7a8205facf128c217cceeeab730522f453c, 27 DEX files. Adapter/handler evidence in classes19.dex: reset O0, switch c, getter E3, player Lsc5/f;.
- Independent static rule inspection found one reset/switch match in each APK. New aggregation supports split declarations through exact symbolic method/return-type agreement. A cross-DEX synthetic unit test covers matching, rejection and ambiguity. Neither APK has been executed by this test.

## Feature and migration acceptance

| Area | Replaced execution core in rewrite | Still required before final acceptance |
| --- | --- | --- |
| Playback identity | PlaybackStateCore owns confirmed request, generation, ownership and retirement | Native transition/foreground/manager real-device tests; remaining continuity implementation rewrite |
| Native events | PlaybackEventRouter owns ordered playback port dispatch and stale identity rejection | All lifecycle ports and native hook routes reviewed |
| Display | DisplayLeaseCore owns candidate reservation and active overlay | Page/series restore ownership transactions, extra surface, black-frame and rotation tests |
| Audio | PlaybackGate single blocker state | Focus/phone/external interruption native adapters and resume transactions fully validated and rewritten |
| System media | MediaPresentationCore owns presentation-stage revision | Native metadata source consolidation, actual notification art and previous/next tests |
| Quality | QualityPolicyCore atomic policy revision | Legacy quality adapter replacement and source/actual decoder validation |
| UI cleanup | VisibilityLedger owns claims and native desired visibility | LegacyUiController and native/view control detection rewritten and tested, including author card, menu, mine, progress, ads, refresh, navigation |
| Dynamic contracts | Swipe reset/switch evidence joined across DEX files | All remaining host, wrapper, manager, render and lifecycle semantic roles; unknown versions must fail closed |
| Scheduling | OptionalWorkLoop owns coalesced optional work; serialized critical timer cancellation | Native callback and device frame-budget tests |
| Settings | Existing settings schema/backup/UI retained | Single complete definition and new settings-to-feature binding layer, restore and migration tests |
| Other | Existing feature implementations retained as baseline | All existing UI options, speed, touch gestures, notification entry, timeline, episode labels, system bars, diagnostics and native menu behavior accounted for and exercised |

## Acceptance gates (all mandatory)

- [ ] Every baseline feature has a replacement implementation and a named regression test; no active legacy architecture or placeholder feature.
- [ ] Native contract matches and ambiguity tests for both audited APKs; no speculative mutations.
- [ ] Debug APK + regression CI on final rewrite commit.
- [ ] Signed Release APK + release regression CI on final rewrite commit.
- [ ] Device: rapid feed/series changes, pause/resume, background/lock screen, app return, audio interruption, previous/next, mini expand/close and restore, portrait/landscape, highest available quality, all controls and settings.
- [ ] Device logs demonstrate effects, not just registration/trigger counters.
- [ ] No changes to main/test3 until final acceptance.

Status: INCOMPLETE. Unit tests and static DEX evidence are not an end-to-end device test.

## Display transaction follow-up
The rewrite display lease now permits exactly one publication per reservation. UI failure after native commit cannot republish the same candidate or detach its renderer. A failed normal restore blocks deferred mini requests; stale mounts cannot change failed or cancelled state. Manager release captures the exact active lease. Added JVM tests for one-shot publication, late mount, and failed restore. Native rollback, rotation and real playback remain open device gates.

## Settings execution migration
The settings executor now owns ordered subscribers, isolates module-owned configuration exceptions, and retains unsuccessful subscribers for a later settings/lifecycle pass. Mine cleanup waits for its ad-category dependency. Unknown compatibility keys request full configuration instead of only full UI reconciliation. Persisted keys, defaults and backup remain unchanged. No device-level effects are inferred from successful configuration.

## Identity-based UI and renderer state migration
The visibility ledger, owner membership, player control reconciliation, observed native wrapper/engine/host records and renderer measurements now use a shared weak identity store with a reference queue and identity-hash lookup. Equal but distinct native objects cannot share claims or host snapshots; releasing one identity does not release another. Regression tests cover equal-but-distinct keys and independent visibility restoration. Runtime settings failure routes map back to persisted consumer keys. Feature-specific native detection and device UI regression gates remain open.

## Audio recovery transaction migration
Transient focus/call recovery retains its authorization until the exact delayed recovery commits; a new interruption can cancel the delayed work without losing the original ticket. External recovery now uses distinct wait and verification tickets and rejects duplicate or stale completions. The native focus and system broadcast adapters remain unchanged; device tests for overlapping calls, focus, user pause and external playback remain mandatory.

## Legacy quality execution migration
The compatibility bridge uses the common policy revision and identity-bound model transactions. Stale or failed model binding cannot publish its cached selection, native config interception proceeds exactly once, and modern SDK authority disables the legacy mutation path. The documented legacy fallback remains for audited profiles without modern SDK binding. Actual source/decoder and device verification remain required.

## Native media selection migration
Metadata source priority and episode selection now live in a pure shared core. Conflicting known series identifiers cannot contribute title, artwork or episode fields to the same card. Render-bound metadata uses the same strict live engine/model verification as shared metadata and navigation identity. Under confirmed playback authority, an unrelated foreground activity is not used as a source. JVM tests cover source priority, conflicting series and total/current episode selection. Native media artwork and device navigation remain unverified.

## Continuity surface retirement migration
The no-Surface native flag baseline is captured before mutation and retained after partial setter failure. Clearing a navigation hold retires its restoration record into a common retry core rather than dropping the baseline. New flag mutations wait until pending restoration succeeds or native ownership is no longer valid. Restoration rechecks engine identity, video and generation and does not touch a manager-owned or reused decoder. Retired records hold weak native references; bounded retry and later activity resume are used for native restoration failure. Tests cover partial mutation, failed rebind, and pending restore ordering. Device-specific page ownership and renderer lifecycle validation remain open.

## APK-evidenced outer page discovery
Re-inspected both uploaded APKs and verified their SHA-256 fingerprints against this ledger. The activity onBackPressed invokes a unique presenter onBackPress; the presenter reads the native ViewPager index, calls the adapter index-to-key method, compares page_series_detail / page_series, resolves the reverse key and selects the native pager. 7.4.2.32: classes4.dex, nt4.a1 / y75.d / s15.c, activity/pager/adapter fields a/h/i, key/reverse/fragment c/d/b. 7.4.7.67: classes18.dex, yy4.b1 / ge5.d / m75.c, the adapter declaration is in classes19.dex; same semantic role chain. Scan joins activity and presenter evidence across DEX and validates exact live field/method types before publishing a read-only page contract. Cache schema v17; ambiguous/incomplete matches cannot publish. Existing mutation family gates remain intact. Static APK evidence is not a device test.

## Unified UI rule and reconciliation migration
The setter, full-scan and dirty-root paths now delegate to PlayerUiRuleEngine for classification, visibility claims and traversal. A single UiRuleActivation mask is computed from the immutable settings revision and pause state. Full-window reconciliation uses ordered, independently isolated ports and the captured Activity identity; a reentrant Activity switch prevents the remaining stages from mutating a replacement page. Existing native recognition and restoration paths remain in their adapters; no unsupported controls are removed or claimed verified. Unit tests exercise pause masks, per-port failure isolation and stale owner termination.

## Reconciliation diagnostics and signed build gate
Each new UI reconciliation failure route now maps to its affected persisted feature IDs; a regression checks that every mapped ID exists in the feature catalog. The existing signed APK workflow also accepts rewrite-only workflow changes, so the isolated branch can execute release tests and artifact validation with the existing repository signing secrets. This is a build gate, not a public release or proof of on-device behavior. No signing material has been changed.

## Native audio focus ownership migration
Replaced the parallel request/listener/gain/observability fields and redundant grant map with one immutable focus client revision. Listener observations and queued gain/abandon work validate the exact grant, not equals/hashCode or stale clients. Builder/request lookup uses weak native identity. Terminal events of a retired engine no longer cancel another engine's pause-release timer. Tests cover equal-but-distinct requests, replacement, stale retirement and unobservable listeners. Android focus callbacks and interruption behavior still require device execution.

## Main-thread settings publication and reentrancy
Runtime configuration and post-mirror reconciliation now execute on the main looper; hook installation advances a separate installation revision instead of asynchronously nulling applied state. Reentrant snapshot requests request a new pass after the current one. The ordered subscriber core keeps a nested newer publication and applies remaining pending subscribers against that newest revision; same-feature reentry is not accidentally removed. Failed subscribers remain pending without a busy loop. Existing keys and storage are unchanged; startup/provider and on-device settings behavior remain an acceptance gate.

## Manager display ownership migration
The manager now tracks a single exact native wrapper/engine owner revision, a separately verified native restoration baseline, and a mounted host tied to its original owner. A decoder or wrapper replacement cannot reuse another owner's host snapshot. A visible host still held by native code blocks unsafe detachment and new transfers; the adapter waits for verified native host settlement. Episode, render and audio confirmation use the same reconciliation path. JVM tests cover owner replacement, still-live hosts and safe reattachment. Real manager handoff, native ownership loss, close and orientation behavior still require device validation.

Manager display reservation follow-up: a reentrant native callback cannot drop the in-flight candidate or capture it as a baseline. Partial or unconfirmed native host binding is retained for explicit restoration; a replacement window first restores the prior host. Added transaction reentry coverage and stable trace mapping. No device-level success is claimed.

## Native feed-to-series sharing semantic contract
Independent read-only instruction scan of both uploaded APKs (matching the recorded hashes) found exactly one joined feed/adapter transaction in each: 74232 classes4.dex J2 / q / Z2 / Y4 / C3 / f / l, 74767 classes19.dex I2 / n / a3 / Y4 / E3 / f / l. Evidence requires the original share_current_player branch, exact native launch API, business VID read, active-player field, pause body, cache model construction and matching restore repository. The runtime scanner now joins these symbolic roles across DEX files, validates the exact live field/method contract, and publishes it through the shared native adapter registry. An audited startup contract remains for the known versions; unknown versions can register only after complete semantic proof. Partial registration retains the same contract and readiness gate, and a conflicting registered contract is rejected. JVM tests cover cross-role mismatch and ambiguity; actual playback handoff remains a device gate.

## Owner-scoped UI work arbitration
Replaced the independent Android full/dirty timers with one pure UiCleanupCore that owns the active Activity identity, bounded weak dirty roots, deadlines and in-flight pass token. Reentrant page changes, cancel and old completions cannot publish retries into the next page. Off-main hints capture the original Activity and full/dirty effects receive that exact owner. Independent tests cover cancellation, owner replacement and dirty requests during a full pass. Also corrected dynamic entry registration comparison to compare exact physical methods and fields, not a newly allocated NativeHostRead instance, so partial registration can retry without duplicating an installed hook.

- Visibility restoration transaction: original claim and weak owner index survive a failed/unconfirmed native setter; reentrant claims invalidate stale restoration, and the UI port retries weakly tracked releases with a bounded budget. A new claim cancels an obsolete retirement; restore counts reflect actual committed releases. JVM coverage includes failed setter and reentrant same-owner claim. Runtime Android restoration still requires device evidence.

- Manager terminal retirement now shares a single close/forget transaction, holds live candidate and mounted host bookkeeping through native release, blocks new presentation/transport for a retiring session, and retries host settlement without issuing duplicate release. Native model identity is rechecked before restoration. Regression tests cover reentrant release and bounded retry. The official manager and display lifecycle require device verification.

## Unified persisted settings transaction
All provider writes, module batch writes, legacy import, schema-1 backup restore and target mirror now use a shared typed transaction planner. Invalid known remote values reject a mirror instead of coercing them through Bundle defaults; writes are checked atomically, mode conflict resolution is explicit, dynamic shortcut/drawer keys are preserved with limits, and backup restore removes only recognized settings. Provider transactions and snapshot reads share a lock. Existing persistence keys and backup schema are unchanged. Tests cover malformed values, mode conflicts, dynamic keys, restoration and mirror removal; real provider/runtime synchronization remains a device gate.

## Pause control transaction migration
Pause probes now capture their originating Activity and playback generation before a thread hop. Immediate, settled scan and bounded delayed reveal use one owner/generation/pause revision; a replacement playback on the same page invalidates the old ticket even when the pause state is unchanged. Stale delayed reveals are rejected, leaving/restoring settings cancels work and restores temporary claims, and native View snapshots use weak identity rather than equals-based storage. JVM tests cover replacement, cancellation and stale completion; actual UI effects still require device regression.

## Native Activity lifecycle execution migration
Native Activity callbacks now capture an identity revision before invoking the original method and reject stale post-native resume/pause/stop/leave effects. Lifecycle fanout is an ordered port table: process, background and presentation effects require the current revision; exact-owner cleanup remains delivered for retired pages. System media destruction cannot terminate a transferred or replacement engine solely because an older series Activity finished. Existing native invocation order and preserve-background branch remain. JVM tests cover reentrant replacement and scoped cleanup. Actual Android lifecycle/foreground and background behavior still require device evidence.

## APK-evidenced native manager exit contract
An independent instruction scan of both audited APKs matched one fragment transfer, one manager transport chain and one Activity extras getter each: 74232 classes4.dex ph/vh/Eh/Ah, n65.b a/d/f/j, C3/f, I1/W, S3; 74767 classes19.dex ti/zi/Ji/Di (delegates to Bi), uc5.e a/d/j/n, E3/f, setRadioMode/Z, classes18.dex e4. Native scanner joins the manager and fragment symbolic field/call evidence with Activity extras across DEX; matches are revalidated against live method and field types. Manager binding now consumes this contract, retaining known-family fallback and refusing mutations on unknown renderer families. Static evidence also identifies an older previous method z; reference previous remains disabled pending device validation, preserving the prior behavior. Tests cover mismatch and ambiguity; actual manager handoff and rendering remain unverified on device.

## Renderer baseline and partial transfer isolation
Native host observations and renderer snapshots now carry weak physical wrapper/decoder identity, VID and confirmed generation where available. Mount rejects an obsolete snapshot; a native bind rechecks the engine after invoking the original method; renderer writes recheck the actual holder. Return preserves exact physical ownership and does not replay stale geometry. A failed or partial bind invalidates earlier asynchronous verification before native mutation. The older audited manager contract retains its interface fallback when the structural host resolver is unavailable. JVM coverage verifies reused decoders, owner replacement and early observations. Real native Surface settlement remains a device gate.

## Extra output native arbitration
Native option 141 and individual extra-output indices now have independent, revisioned claims keyed by renderer identity. A native clear is not permission to mount until the original command succeeds; a failed or superseded clear cannot clear a newer claim or a different output. Native handoff continues to displace an experimental overlay before its original command. Tests exercise overlapping channels and failed/reordered completion. Actual render-thread retirement and frame behavior remain device gates.

## Native normal-render attach contract
Independent instruction analysis found exactly one shared factory/mode-setter and normal mode-write role in each audited APK: 74232 classes4.dex l65.x z/E/y/d0/a; 74767 classes19.dex sc5.y e/A/A/a0/a. DEX inventory now resolves that role, caches and revalidates its physical methods and field. Modern normal-attach/frame observation consumes this contract and supports a late registration retry; conflicting physical registrations are rejected. Known-family startup fallback and reference behavior remain intact. Extra-output arbitration also retains overlapping in-flight commands and rejects stale renderer-map cleanup. Device frame/geometry evidence and unknown renderer mutation support remain open.

## Consolidated seven-stage follow-up (single branch publication)
This batch was staged without updating the branch or starting intermediate CI. It corrects the abstract interface dispatch rejection in the native series exit binding, and terminal media ownership now compares the exact raw committed owner and projected decoder, including a finishing Activity. Tests exercise interface-vs-concrete invocation and transferred ownership. Native holder/fragment UI execution now uses NativePageControls and no longer falls back to the last off-page holder; visibility and restoration are owner-scoped. Generic setter/settled scan execution shares one control-effect decision; unused forwarding methods were removed. UI callbacks reject off-main mutation and the old clean-screen hook invokes the original method only once. Native background allowance reuses the reversible boolean lease, records only completed native setter observations, retains failed restores and cancels stale retirement retries. Presentation configuration is now routed through seven independent ordered subscribers with pending retry rather than an all-or-nothing adapter call. The native timeline contract requires successful draw and measure registration and can retry after discovery.

APK bytecode reinspection: 74232 classes4.dex l65.x.W writes S and q65.d.i via f; 74767 classes19.dex sc5.y.Z writes U and xc5.e.i via f. Both have one exact nine-code-unit null-guarded parameter propagation body (registers=3, ins=2), and both interface declarations are public abstract. A new surface-flag DEX role validates the instruction operands and field types, joins the exit role, and retains the audited mutation-family restriction. Cache v21. The delegate is not the holder interface; verification checks its real type. JVM tests cover changed register/branch rejection. Existing keys and package/signing are preserved.

Remaining gates: native renderer-family-independent writes, full old UI/host lifecycle replacement, all native compatibility paths and all named per-feature/device regressions. No claim of a fully rewritten or device-verified release is made. Final CI must validate the consolidated branch commit; the existing Debug and signed Release workflows run in one publication round. The stage list describes the work performed, not a completed acceptance gate.

### Consolidated stage review
| Stage | Source status | Outstanding acceptance |
| --- | --- | --- |
| 1 Runtime defects | Both identified defects corrected and regression cases added | Runtime reflection and Activity destruction on both APKs |
| 2 Legacy UI | Holder/fragment and generic rule paths migrated; old exact-version native registration remains | Complete UI native detection and control coverage |
| 3 Unified playback | Background flag and ordered configuration consumers use common state/lease execution | Remaining presentation and transport lifecycle paths and real device effects |
| 4 Dynamic contracts | Native surface flag role added; cache dependency and exact bytecode verified | Renderer and navigation role coverage on unknown families |
| 5 Deduplication | Shared rule effect and boolean lease; typed defaults and independent timeline readiness | Remaining compatibility adapters |
| 6 Removal | Deleted unused holder fallback, old direct control implementation and redundant forwarding paths | Remove additional legacy paths only after replacement evidence |
| 7 Verification | Named regression cases and one consolidated build round | Device suite and actual hook effects; final acceptance remains INCOMPLETE |


## Native UI registration and manager contract selection

Native player UI registration now uses a dedicated adapter and the same audited
registrar for exact methods and recognized callbacks. Toolbar interception reads
one settings snapshot and keeps the original invocation outside the module fault
guard. A queued holder callback is accepted only while the physical holder still
has the exact state revision and is visible. Rebinding a recycled holder revokes
its earlier callback, including when the same play/pause value is repeated.

The series manager keeps its audited fallback when a separately discovered
binding is valid for observation only. Manager writes require the audited manager
and host types as well as the expected bind and boolean dispatch roles. Unknown
renderer mutations and real-device acceptance remain open.

## Navigation and renderer restoration follow-up

The native navigation registrar now owns the existing bottom frame, feed viewport,
and right-agency registrations. Its route IDs, exact-version mappings and
compatibility callbacks are retained. The 7.4.2.32 and 7.4.7.67 outer-pager listeners
both declare `onPageSelected(int)` and `onPageScrollStateChanged(int)`. The modern
presenter inherits `getActivity()` from its native superclass. The modern selected
callback shares the reference-series presentation return path and checks that the
Activity still owns the presenter before returning the mini or audio presentation.

Deferred normal-render observations now require the playback generation captured
at the callback. A matching shared-host observation retains the native bind
arguments. Manager restore checks the exact visible lease across native callbacks
and removes only the display tied to the retired host. JVM regression cases cover
old-host cleanup, render generation changes and playback event isolation.
Legacy holder state now commits after its native callback returns. A nested state
change or recycled-holder bind invalidates older pause and speed work. Regression
cases cover reversed completion order and a state event nested inside a bind.
`NativePauseControls` now owns the existing episode selector, toolbar and right-side
pause reveal rules, including the existing resource and dialog-root paths. Repeated
reveals keep the first native visibility and transform baseline. A reveal during
restoration supersedes the earlier revision, so the earlier pass cannot overwrite
the newly revealed controls or drop their restoration record.
`NativeViewHooks` now owns registration for inflater, visibility, click,
child changes, landscape state and recycler bind. The existing visibility
ledger, rule engine and dirty/full scan callbacks remain the effect paths.
Off-main recycler completion goes through the coalesced dirty/full path.

The outer-pager listener now has a separate DEX role joined by exact presenter,
adapter field and adapter key/fragment methods. Both audited `onPageSelected`
bodies load their captured presenter, read the adapter, write the page key and
compare the two series page markers. Runtime binding verifies the AndroidX
listener interface and exact methods, including the synthetic presenter field.
Ambiguous or incomplete listener evidence leaves read-only page lookup intact,
and audited families retain their exact listener fallback. Unknown families can
record a verified page observation but still require a separate native mutation
contract. The discovery cache is v22.

The normal attach callbacks on both audited APKs again show an integer mode
write followed by the native holder factory and interface mode setter. A
discovered normal attach can now supply unknown-profile host observation when
the live mode, host, decoder and renderer ancestry agree. The observation is
weakly tied to the actual renderer and is revalidated before reuse. Deferred
render callbacks cannot cross playback revisions. Transfer and restoration
still use the audited mutation contracts.

Reference and modern native host binds now publish their original flags and mode
through one observer. Publication checks the live target and decoder and rejects
an earlier bind superseded by a nested bind on the same physical wrapper. The
modern surface-change first-frame callback also uses the observer dispatcher.
Deferred first-frame delivery checks the captured host and playback revision
before updating the handoff measurement. Both original hook route IDs remain.

The two audited render families now share holder, render-helper and immutable
mode configuration validation, and a single texture-frame observation path.
The reference getter fallback and custom mode field remain separate inputs.
Static APK inspection checked all relevant field and method signatures on
eight reference classes and seven modern classes, including the exact texture
listener field and the `(int, Integer, float)` configuration constructor.

Media episode selection now validates the source playback again after native
list resolution. The transaction can be completed or timed out only by the
original request. Deferred native playback callbacks retain that request and
the captured video and generation, while success requires the original series,
target index and episode ID plus real progress. The native pager, recycler and
manager entry points remain in place.
The native audio manager also gates buttons during its in-flight request, keeps
the exact queue destination and requires progress on the same renderer/decoder
revision. A timeout refreshes controls without a second native command. Nested
manager callbacks keep advance protection until the outermost call completes.

Process-background recovery now uses one shared attempt for immediate and
delayed resume. A repeated process observation does not refill the allowance.
Both recovery routes pass the original decoder, video, generation and user
epoch through the media command boundary. Foreground return and interruption
still retire the existing lease. JVM regression cases cover competing recovery
paths, retirement and the recovery time window.

Post-configuration UI and playback reconciliation now uses the same ordered
subscriber executor as runtime feature setup. Each reconciliation group holds
its last successful settings snapshot, so a failed window, speed or cleanup
group can retry its original delta without replaying successful groups. A nested
settings update can supersede work already running. Dynamic Mine drawer and
shortcut keys share the persisted type registry before they are discovered in
the UI. The catalog, settings screen definitions and hot-path read model remain
identical to the test3 baseline.

Navigation continuity can consume a newly discovered no-Surface setter when
the exact reversible DEX body matches the independently joined native exit role
and normal attach evidence for the same wrapper. The live wrapper and child
flags must have the same baseline before the temporary lease starts. Audited
fallbacks remain available. This authorization covers the scoped flag lease;
manager transfer and renderer reparenting still require their own contracts.

Presentation registration now retries after DEX discovery. Previously published
host and page contracts are retained, and incomplete observers can retry through
the same registration audit. A reference page contract is published only after
its outer-page validation succeeds. The late availability report includes both
families' transport routes and continues to distinguish registration and
observation from device-confirmed effects.

Legacy quality replay now requires the same committed controller, native
engine and latest model revision. A nested model bind defeats stale completion
even when the receiver is replaced during the original native call. The direct
engine and controller methods still select from the existing SDK model's
supported resolutions, and the modern policy continues to own the active
revision when the SDK binding is available.

Page mini return now separates transfer, normal-host repair, verified detach
and native ownership still pending. A changed page does not by itself release
the renderer. The owning wrapper and manager are checked before detaching;
unreadable or still-bound state retains the host and retries with a bounded
budget. Activity destruction cancels overlay control work and leaves native
restoration to the owning adapter. The existing extra-output close path remains.
Both presentation adapters now retire an occupied native host before reserving
a replacement. The shared display lease refuses a second candidate even for
the same owner and decoder. Page display relocation keeps the existing screen
position and size, then mounts only after exact old-host detachment. Incomplete
native rollback retains the only candidate instead of displacing another host.

The two APK fingerprints match the audited baseline. The strict reference symbol
audit found all 55 expected classes. The revised runtime paths still need Debug and
signed Release CI and device evidence for both audited APKs.

Pre-publication checks parsed all 399 Kotlin source and test files with no
syntax errors without compiling the application. The existing signed CI artifact
for `4208211` can be retrieved and verifies against the same signing certificate
as the installed module. The two APK files have different hashes. Neither the
old CI run nor the installed build validates the current worktree.

Cross-version window scans now skip roots whose Activity context or known
window token proves they belong to another page. The current decor and its
dialogs remain eligible, as do compatible process overlays without conflicting
ownership evidence. This applies to the common scan and pause-restore paths.
The indexed and direct view walks also stop on a page, settings, playback or
pause revision change. The obsolete pass does not continue into another page's
children, and the settled path can schedule a fresh pass for the current state.
