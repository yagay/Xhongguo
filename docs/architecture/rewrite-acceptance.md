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

## Offline source continuation — test3 baseline (no build or execution)

This source-only batch continues the supplied follow-up archive. It does not replace the baseline feature catalog, settings schema, package or signing configuration. No compilation, CI, regression execution or device validation was performed, at the user's request.

- Physical hook registration: extra renderer output, official playback diagnostics and the remaining Hooks registration paths now use NativeHookRegistrar with their existing IDs and callbacks. A registration in flight cannot be reported as completed by reentrant registration.
- Playback and display: aggregate display snapshots now carry the captured playback identity. Mini controls, audio-bar sampling, episode availability and confirmed media timeline projection reject superseded ownership. Native seek rechecks its ticket after resolving the native method. Native measurement cannot publish to a different parent following reparenting.
- Audio: nested interruption transport restores its previous thread-local state instead of clearing an outer invocation's protection.
- Player features: quality observation and queued frame evidence check the original playback identity and policy revision; the SDK speed write checks the captured owner and generation. Existing audited compatibility paths remain intact.
- UI: actual control, fullscreen-watch and progress recognition moved from LegacyUiController into NativeControlRecognition, consumed by the existing PlayerUiRuleEngine. Reversible visibility restoration follows the same main-thread rule as claim and hide.
- Settings: unknown domestic legacy profiles no longer fall into the 7.3.1.32 settings layout. A failure of diagnostic reporting does not abort other settings subscribers. A source regression case covers that behavior.

Remaining source gaps: native renderer mutation and manager-transfer contracts for unknown APKs, complete migration of historical player/UI/settings adapters, and consolidation of the remaining page/manager/extra-surface execution transactions. The supplied source does not contain the target APK bytecode required to derive additional safe semantic write contracts. Existing family-specific paths are deliberately retained rather than deleting baseline behavior or guessing native methods. This batch is not a full replacement of the 18 areas in the previous review. Full feature parity against the actual test3 tree, build, regression and device gates remain unverified. Acceptance status remains INCOMPLETE.

## Offline continuation — native ownership and command boundary

The next archive replaces the page/manager host retirement checks with an explicit known/unknown native read model. The manager retains a host when its reader is unavailable, when its still-bound decoder is unknown, or when native release cannot be observed. A queued off-main manager close captures the exact active session. The common playback command entry rechecks the current native video, physical owner and user epoch after focus and reflection work; the manager transport verifies the exact requested decoder. The settled UI rule path honors existing mask ownership, and DEX settings/entry/manager contract publication rejects incompatible rediscovery rather than changing registered physical bindings. Registration diagnostics cannot turn a successfully installed hook into a retry. A source regression for host ownership was added. Existing hook route IDs, preference keys and audited version compatibility remain in place.

No compilation, tests, CI, APK execution or device validation was run. The original APKs could not be retrieved from the available files. New semantic mutation contracts, full legacy UI/feature adapter replacement and full test3 feature parity have not been established. These edits do not complete the rewrite acceptance gates; status remains INCOMPLETE. Unknown or ambiguous native write contracts remain unavailable by design.


## APK-backed host transfer, renderer mode and speed follow-up
Both original APKs were reopened from the uploaded files, with SHA-256 equal to the two hashes above. Independent DEX instruction inspection (not module compilation or device testing):

| Role | 7.4.2.32 classes4.dex | 7.4.7.67 classes19.dex |
| --- | --- | --- |
| Wrapper shared bind | `l65.x.z` (214 code units) | `sc5.y.e` (223 code units) |
| Factory, target host field, holder field | `d0`, `G`, `g` | `a0`, `I`, `g` |
| Renderer holder interface | `q65.a` | `xc5.a` |
| Surface/texture views | `q65.p`, `q65.s` | `xc5.q`, `xc5.t` |
| Display helper interface, implementations | `q65.v`, `q65.u`, `q65.x` | `xc5.w`, `xc5.v`, `xc5.y` |
| Immutable display config | `m65.q` | `tc5.q` |
| TTPlayerView renderer and integer mode | `q65.h.m` | `xc5.i.m` |
| Native percent speed entry | `l65.x.setPlaySpeed(int)` | `sc5.y.setPlaySpeed(int)` |

The shared bind prefix invokes the holder factory on the original receiver and target FrameLayout; the result is stored in the holder field. Both factories call the holder's FrameLayout attachment operation and write the incoming target into the host field. Dynamic attach publication now checks these operands and the matching live fields before a modern transfer. The reference fallback remains for the separately audited historical family. Both SurfaceView and TextureView setters forward their integer argument through the exact six-code-unit helper dispatch. Both TTPlayerView setters store the incoming integer in their mode field; runtime discovery now carries that third renderer role, instead of treating it as unavailable for modern profiles. The render/attach cache schema is v23.

Both native percent setters record `hongguo_play_rate`; the reference wrapper calls the SDK playback params setter while the modern wrapper stores the percentage and dispatches its native update. The universal speed path now binds the shared interface and concrete setter signatures, checks the live wrapper and playback identity before applying, and keeps the prior SDK fallback for contexts without an observed wrapper. No unknown class names or newly inferred manager write operations were installed.

Source-only changes: no compilation, CI, regression execution or device verification was performed. The new bytecode matchers and runtime behavior are not yet proven by executing the module. All other open acceptance conditions remain open; this does not establish full test3 parity or unknown-version compatibility.

## APK-backed manager cursor, renderer transactions and right-control ownership

Both supplied APKs were reopened (hashes still match the recorded fingerprints).
Independent instruction inspection found the following native transport roles:

| Role | 7.4.2.32 classes4.dex | 7.4.7.67 classes19.dex |
| --- | --- | --- |
| Manager | `n65.b` | `uc5.e` |
| Queue field | `j` | `n` |
| Current model field | `f` | `j` |
| Native cursor field | `e` | `i` |
| Previous method | `z` | `A0` |
| Next method | `playNext` | `playNext` |
| Fragment exit | `ph` | `ti` |
| Wrapper radio setter | `I1` | `setRadioMode` |
| Wrapper no-Surface setter | `W` | `Z` |

The fragment transfer writes two static integer fields in each version. The DEX matcher now joins only the field also read/incremented and written by native `playNext`, decremented and written by the discovered previous method, and reset by release. The manager binding reflects that exact static integer, and audio transport compares it to the unique current business VID in the native queue. The command boundary rechecks the queue, model, owner, cursor and receiver before sending the original command. Cache schema v24 rejects older records without the cursor role. The earlier reference APK's previous method is recorded as static evidence but remains disabled by the existing reference compatibility policy; this is not evidence of a successful device previous command.

Page and manager renderer execution now share a capability check that distinguishes an observable native host from an authorized transfer. The original shared bind parameters are published for module-initiated native transfers only after the target, decoder, playback revision and bind ticket agree. Normal attach and delayed render observations use separate revision stamps so an older callback cannot publish parameters for a replacement host. Restoring native geometry rechecks the live holder and renderer after native setters. The verified reference and modern native adapter behavior is retained; no arbitrary native writes are enabled.

The two APKs also contain `ShortSeriesRightView` in different forms: a native View with one direct `AvatarComposeComponent` field (`i`) in 74232, and a manager with one `FrameLayout` field (`c`) in 74767. Both declare `onAttachedToWindow` and `onDetachedFromWindow`. Both forms now register actual right-control roots through the same lifecycle and avatar binding code. The older entire right column cannot supply arbitrary sibling fields as avatar delegates. Pause reveal can recognize a single temporarily invisible attached right-control root by its laid-out bounds inside the current decor, without relaxing the existing multiple-root ambiguity guard.

Source-only migration. No build, tests, CI or APK execution was performed. Remaining gates: exhaustive comparison against the full current test3 tree, replacement of the remaining legacy UI/feature compatibility execution, complete display backend consolidation, and real-device feature effects. No blanket claim of unknown-version compatibility or full rewrite is made. Acceptance remains INCOMPLETE.

## Manager previous and cross-backend retirement follow-up

The uploaded APKs were read again. The 7.4.2.32 `n65.b.z()` method (classes4.dex, 126 code units) and 7.4.7.67 `uc5.e.A0()` (classes19.dex, 159 code units) both start with a static integer cursor read and subtract-one, check the lower bound, fetch the queue entry, and commit the same cursor, business model and player fields as native next. The old reference mapping now includes the observed previous method. Both versions use the existing native queue boundary, identity and progress transaction. Optional previous hook registration can retry without disabling core handoff. Native queue snapshots compare exact queue, model and wrapper identities before invoking a command.

Page and manager transfers share the extra-output retirement gate. A failed extra mount retires its exact render lease before attempting a native host transfer; stale overlay actions cannot affect a replacement page lease. Legacy right-agency observations now enter the shared right-controls registry and are refreshed after native callbacks. The exact old field remains only in the historical adapter.

No compilation, CI, test execution or device verification was performed at the user's request. The current source is not an accepted complete rewrite: other historical UI detection and native lifecycle adapters remain, and the extra-output and native-host backends intentionally retain distinct resource operations.

The 74767 `TextureRenderSurfaceHandoffSession.g(String, boolean)` cleanup invokes `setIntOption(141, 0)` and then posts a render-handler task. The common extra backend now follows the same retirement boundary. Failed disable or queue submission is not treated as successful retirement. It preserves the Surface, retries a bounded number of times while still module-owned, and can settle after a completed native clear/replacement or renderer destruction. Shared overlay button actions are scoped to the exact active session.

### SDK extra-surface operation correction

Both APKs contain identical semantic SDK branches in classes14.dex: `VideoSurface.setExtraRenderSurface` forwards to `VideoSurfaceTexture.setExtraSurface`; the latter enqueues message 25 with the operation in `arg1`. `VideoTextureRenderer.handleGLThreadMessage` dispatches 1 to `initExtraSurface(surface)`, 2 to `releaseExtraSurface(surface)`, and 3 to `releaseAllExtraSurface()`. In 74767 classes19.dex the official cleanup runnable `wc5.i2.run()` invokes operation 2 with its exact extra Surface when that Surface is not primary. This corrects the earlier interpretation of the operation as an output index. The scanner now joins the independent SDK proof across DEX files, and cache schema v25 rejects the old encoding. Native claims track physical Surface identities and operation ordering. Module cleanup disables the option where authorized, explicitly removes its own Surface using operation 2, and holds the resources through a render-handler barrier. It never clears all outputs or disables the official option after displacement. Failed or ambiguous native operations block reuse. Test source was updated but no tests were run.

### Native EGL retirement and display continuation
Both uploaded APKs were re-read in classes14.dex. `VideoSurface.mSurfaceTexture` points to `VideoSurfaceTexture`; `setExtraSurface` sends message 25 with `arg1` and the texture/surface Bundle. Its return does not prove dispatch. Both `initExtraSurface` and `releaseExtraSurface` access the same `mExtraSurfaceMap`, and `releaseAllExtraSurface` removes entries through its iterator. The DEX SDK proof now checks this additional shared field and operations, cache v26. The runtime captures the exact texture and handler, and observes map absence on the render thread (or after termination) before releasing the exact module Surface. Unknown or retained native state blocks transfer rather than forcing a detach. Native command revisions reject stale observations; a shared page retirement helper now handles relocation, failed mounting, fallback and close. The two native transfer adapters use the same post-bind verification gate, serialized repair, and a rollback that does not detach a potentially bound renderer. Test source updated; no build, CI or tests executed. Full legacy UI migration, manager-specific native ownership and unknown-family write contracts remain open; this is not final feature parity.

The quick-control classifier now returns one immutable rule effect for native bottom frame, mask, backdrop, generic controls and visibility. Both setter and tree scans use that classification instead of re-running navigation detection to choose a role and collapse policy. Recognized legacy navigation and full-series view evidence is scoped to the owning Activity, and the cached full-series classification respects keep-navigation. Existing exact and bounded structural recognizers are retained. Render queue retirement probes have a bounded completion timeout; an obsolete late observation is ignored. No execution tests or build were run.

The extra-output gate also compares physical texture identity for a different decoder before permitting native transfer while an old output retires. Missing evidence blocks, but a proven independent renderer is not held by the old lease. Native recycler bind now releases only cached navigation/full-series classification claims belonging to the recycled subtree before original data binding; the ordinary post-bind scan uses the current model. This does not replace every legacy detector.

### Shared physical texture and serialized native display transactions

The two original APKs were reopened, with the recorded SHA-256 fingerprints unchanged. Both classes14.dex SDK implementations contain the same `VideoSurface.setExtraRenderSurface(Surface,int)` eight-code-unit forward, `setIntOption(int,int)` 89-code-unit forward (ordinary options), and `getRenderSurface()` 11-code-unit forward through `mSurfaceTexture`. On the actual `VideoSurfaceTexture`, option 141 is selected by the sparse switch at code unit 118, and its target at 700 writes `mEnableExtraSurfaceRenderCallback` from the incoming integer. The source matcher now proves these additional operands and declarations before enabling the extra-output role. Cache schema v27 prevents reuse of prior incomplete proof.

Hook the physical `VideoSurfaceTexture.setOption(int,int)` and `setExtraSurface(Surface,int)` methods rather than the facade, so aliases and direct texture calls share ownership. Preparation checks the actual EGL map and option baseline on the render thread before submitting any command. A pre-existing native output, option ownership, or an intervening native command rejects the candidate. The module retires its exact captured texture and Surface, not a facade that might now forward to another texture. A reattached TextureView cannot overwrite the original output or release record. Native release confirmation continues to require the real EGL state.

Page and manager mounts now use the same serialized renderer transaction, with current-owner checks before and after native preparation, bind and commit. The native manager's no-Surface and radio-mode operations execute inside that transaction. Manager hide and rollback share the same restoration routine and require verified detach from both the original wrapper and the current manager wrapper. The manager's specific native queue/flag adapter is intentionally retained; the extra-output and host-transfer operations remain distinct because their native ownership semantics are different.

UI hot-path classification, setters, inflation and add callbacks now check the current Activity/context/root ownership. Unrecognized overlays defer to the settled inventory. The rule engine checks the captured owner/settings/playback revision before making claims; coalesced Mine scans capture their actual Activity. Native bottom-navigation and configuration callbacks no longer apply to a replacement Activity. Historical exact-version adapters remain available and must not be deleted without replacement evidence. No compilation, CI, regression execution or device verification was performed. This source-only batch is not a claim of complete test3 parity, fully dynamic unknown-version mutations, or final acceptance. Remaining work includes the legacy native UI/feature contracts and broader end-to-end behavior.

### Late native publication and shared reference presenter ownership
Both original APK files were reopened; their SHA-256 fingerprints match the recorded baseline. The older `nt4.a1` presenter extends `nt4.b` in 74232 classes4.dex and `yy4.b1` extends `yy4.b` in 74767 classes18.dex. Each superclass declares public final `getActivity():com.dragon.read.base.AbsActivity`, with exactly three code units: `iget-object` of its Activity field `b`, followed by `return-object`. Both reference and discovered outer-pager callbacks now use the same getter and reverse Activity/presenter ownership check; the reference callback no longer requires an obfuscated context field `s`.

The renderer contract builder now consumes complete DEX renderer roles on both audited families, retaining the reference accessor fallback and family-specific native bind semantics. A previously registered observer reads the latest matching physical contract rather than retaining incomplete renderer roles. Reference host observation is routed through the existing shared native observer dispatcher. Continuity flag leases carry their exact binding into retirement; late compatible flag upgrades require no live hold or pending restoration and retain child-flag round-trip protection. Manager nested exit scopes restore the enclosing scope and partial registrations retain the original physical contract. Native speed registration can be retried after DEX discovery without reinstalling the historical speed adapter.

The DEX feature publication callback now uses independent ordered ports and reports failed publication only after all ports have had a chance to run. Hook registration bookkeeping commits before optional diagnostics. Native settings list injection tracks each live module model per Activity, rather than only the last builder's output; clicks require the actual registered model and current Activity. A source regression for independent DEX publication was added but not executed.

No compilation, CI, regression execution or device verification was performed. The rewrite remains INCOMPLETE: legacy compatibility adapters, unknown APK write semantics, and exhaustive test3 parity are not established. Preserve native behavior rather than guessing additional contracts. This archive is a source-only continuation, not an accepted final release.


## Shared normal-host revision and navigation ownership follow-up
Re-read the two APK normal attach methods (74232 `l65.x.E`, 74767 `sc5.y.A`): both write the integer display mode, obtain the holder through the same native factory used by shared bind, and dispatch the holder display mode. Normal attach and shared bind now use one physical wrapper revision; the reference family can register the same verified normal attach observer, and deferred render/frame work checks that revision. Real normal attach replaces stale shared-bind flags; render observations cannot overwrite an existing matching bind observation. Navigation frame registration uses the shared registrar, captures the original Activity, and refuses cross-page cleanup. Historical viewport margin writes and delayed reclamation are Activity-scoped. No compile, test, CI or device execution was performed. Historical native profiles and distinct render backends remain; full test3 parity and unknown-version writes are not asserted.

## Committed host parameters and read-only wrapper publication
Both APKs were reopened. The normal attach bodies (`l65.x.E`, 216 code units; `sc5.y.A`, 244 code units) can release and recreate the decoder before assigning a holder and dispatching its integer mode. The shared binds (`l65.x.z`, 214 code units; `sc5.y.e`, 223 code units) use the incoming FrameLayout and apply the supplied nullable mode through the holder interface. The two observers therefore capture a physical bind ticket before original execution and publish only the latest completed ticket. Read-only wrapper observation is independently registered in the same observer pipeline even when the display observer has already bound the physical method. Deferred renderer observations retain their captured host and revision. A frame callback alone no longer invents the three shared-bind boolean flags; normal attach or shared-bind evidence is required for modern transfers. A failed/newer bind invalidates earlier cached parameters. The shared bind applies an explicit mode itself on both audited versions; avoid an additional direct mode write after an actual transfer. Geometry writes recheck the renderer and bind revision between native/view effects. The right-controls registry now retires the old container of a manager and deduplicates delegate views by physical identity. A source regression for commit eligibility was added but not run.

No compilation, tests, CI or device execution was performed at the user's request. Full test3 feature-by-feature parity and all historical native adapters have not been established. Distinct native host transfer, manager and EGL operations remain necessary adapters rather than a guarantee of unknown-version behavior. Status remains INCOMPLETE.


## Current-target-only execution scope (user-approved)

Target: domestic 7.4.7.67. Historical dedicated compatibility is no longer a requirement. Older APKs remain comparison evidence in this ledger; future APKs may use independently discovered contracts, never a borrowed fixed mapping. The overseas client is removed from active scope. Settings keys and backup/import format remain unchanged.

Removed historical profile, reference host/family, legacy settings row, quality, speed and advertising dispatch paths. Page mini, native manager, Surface flags, feed entry and adapter bindings now consume discovered contracts only. Navigation and player UI registration use current stable methods; shared UI recognition, Android framework adapters and SDK fallbacks remain because they are used by the current APK. Media transport and timeline require confirmed ownership at all times, and late DEX publication retries native render-model registration. DEX cache v28 invalidates previous role-cache entries.

Scope is narrowed, not an assertion that every test3 feature is now fully implemented. No compile, CI, regression execution or device checks were performed in this source-only delivery, per user direction. Current APK feature effects and complete test3 functional parity remain unconfirmed.


## Current-target UI execution cleanup (no historical compatibility requirement)
Target: domestic 7.4.7.67. The original APK classes19.dex confirms ShortSeriesSingleFragment onCreateContent, onResume and onConfigurationChanged; classes27.dex confirms both ToolbarLayerFixed and CustomizeToolbarLayer onCreateView(Context, LayoutInflater): List, returning an android.util.Pair of the actual view and layout parameters. The custom layer stores a FrameLayout-derived root and typed native toolbar children; the fixed layer returns its own root. Existing typed view registration is retained, and registered attached views are now remembered even if the cleanup option is off. Pause recovery releases shared visibility claims and independent player-control claims before revealing the current native views. Series relayout requests use the current Activity decor and viewport reconciler instead of empty historical holder method names. Removed unreachable historical resource, holder, toolbar and mask execution adapters, and the unused legacy layout interception branch. The native speed interface remains a current contract, not a version fallback. No compile, CI, tests or runtime verification were requested or run. Current target functional parity and future-version compatibility are not established by this source change.


## Current-only gesture and system-bar ownership migration
The current branch no longer carries empty obfuscated-profile fields: target identity is separate from runtime contracts. Native control classification, settings-row discovery and transport registration no longer accept an unused legacy profile. The obsolete fixed `is7` layout mutation is removed. Android Activity dispatch (including overriding methods) uses one per-Activity touch stream for top-zone blocking; a claimed swipe sends exactly one ACTION_CANCEL to the native chain and consumes the remaining stream. Touch registration reports actual registrar results. System-bar leases now retain the original navigation visibility and status-bar behavior, restore navigation on windowed transition, and do not mutate caption/system-overlay insets under the status-bar option. Restoration records survive thrown failures. Gesture regression source and the identity-only profile source guard are updated; no compilation, test execution, CI or device checks performed per request. No claim of full test3 parity or future-version support.
Initial and late DEX capability publication now use one complete feature snapshot. The registry queues immutable revisions in publication order and retries a failed report without clearing newer queued state. Registration of top-zone gestures, refresh and default speed is explicitly partial evidence, not proof of effect.


## Current APK VideoShop owner and terminal-event migration
The domestic 7.4.7.67 APK was reopened; its SHA-256 is `af92873f9e37d984c69adfa4afcaa7a8205facf128c217cceeeab730522f453c`. In `classes14.dex`, `VideoContext.getVideoEngine()` reads `layerHostMediaLayout`, then calls `VideoPatchLayout.getVideoEngine()`; that method reads `videoController` and invokes the controller interface (`bn8.j`). Both are 11-code-unit null-guarded bodies (two registers, one incoming register). The concrete `bn8.k.getVideoEngine()` is a five-code-unit two-field read of `bn8.k.l:bn8.m` then `bn8.m.b:TTVideoEngine`. `VideoController.getVideoEngine()` is a separate three-code-unit direct-field read. The new v29 DEX role matches the exact opcode/register shapes, joins actual field and call operands and interface/class declarations, rejects ambiguity and validates live types. No obfuscated class names are embedded in production matching. The read-only path rechecks all physical links and never invokes a lazy engine getter. This gives context/layer pause arbitration and background permission code access to their actual existing decoder.

VideoShop context and layer callbacks now share one signature-validated registration and confirmed playback-revision ticket. Controller transport callbacks use the same owner registry. Context probing uses only the existing resumed context, not the potentially creating `getVideoContext(Context)` fallback. System media, mini display and the audio bar now obtain PlayEntity metadata through the common repository and exact owner slots. A stale metadata caller cannot evict a newer valid owner. The engine event hub remains the only playback-state authority; duplicate VideoShop state publication and logging-only lifecycle interceptors were removed. The current SDK layer command/background-flag callbacks use exact signatures and guarded original invocation. Native terminal transport captures the committed record and relevant pending request before native dispatch, and cross-thread observations check the original record/request and video ID before applying. Replacement sessions cannot be retired by the old callback. Regression sources for instruction shapes, cache independence and callback identity were added but were not executed.

Source-only delivery, per user direction: no build, CI, regression execution or device verification. This changes actual ownership, transport and media metadata execution paths; it is not evidence that all test3 functionality is equivalent, nor that all future APKs support these roles. No historical compatibility was restored. Acceptance remains incomplete until full current-target feature coverage and effect evidence exist.

## Current-target media publication and model bind transaction follow-up

The input for this change is `Xhongguo-rewrite-videoshop-runtime.zip`, with the domestic 7.4.7.67 target and previous v29 VideoShop field-chain discovery retained. Source inspection found that confirmed owner tickets could overwrite a more recent owner merely by arriving later, and the series-model observer could treat two physically different DTOs with the same business VID as identical. VideoShop owner slots now use monotonic capture order, preserve an accepted-order watermark after invalidation, and reject pre-clear callbacks. A Layer derived from a Context inherits that Context's capture order instead of receiving fresh priority over direct native Layer evidence. Controller playback callbacks capture the committed/pending record before the original native call, not after possible nested transitions. Native series model binding and render observations share per-object model/renderer revision tickets; publication checks exact fields, business/SDK IDs and confirmed identity again after metadata extraction. Idempotent native binds retain the existing model record when its physical identity and IDs still agree. Terminal playback invalidates deferred render work. Timeline reuse now also checks Activity and ownership rather than treating a retained playback generation as proof of unchanged ownership. No historical mapping is restored.

Source changes only. No build, CI, tests or device verification were performed. These changes do not establish exhaustive test3 feature parity or future APK support; acceptance remains incomplete.


## Current-client consolidation
See [current-source-coverage.md](current-source-coverage.md) and [current-setting-routes.csv](current-setting-routes.csv). Historical compatibility is no longer required. This batch is source-only and does not change previous acceptance claims into verified results.

## Current-client final consolidation follow-up
See `current-source-coverage.md`, section Follow-up, for startup registration retries, common display commands, platform-only media publication and the exact 74767 OLED action contract. Historical-version parity is no longer in scope. No compile, CI, tests or device run; do not infer end-to-end completion.
