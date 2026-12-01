# Current-client four-stage migration

Input: `Xhongguo-rewrite-current-finalization.zip`. Target: domestic 7.4.7.67 only; historical and international compatibility are out of scope. No compilation, CI, automated test execution or device validation was requested or performed.

## Stage 1 — native registration and publication
- `HookPortResult` separates required-route registered, waiting, failed and installer-returned-without-readiness states. `HookBindingAudit` tracks missing method discovery separately from registration failure. Explicit readiness conditions are attached to the current-client transport, menu, settings row, mini, timeline, speed, download, OLED, FeedDraw, pause-ad, and other named ports. Existing bounded retry schedules are reused; no guessed hook targets or perpetual rescans.
- Pure post-native right-control and red-packet observations use the shared physical observer dispatcher. Mutating interceptors remain distinct so the original Chain invocation and argument semantics are preserved. The port result is diagnostic registration evidence, not runtime effect evidence.
- Remaining: not every optional installer has an explicit readiness predicate. Different mutating interceptors on one method are not automatically collapsed; doing so without proving composition order would change native behavior.

## Stage 2 — presentation, metadata, audio
- Shared display reservation blocks another prepare while native bind is in flight; both mini backends use one explicit command gate checked against confirmed playback identity. Native resource-specific rollback state remains per adapter; a full merger of the two local Cycle states is not performed.
- Home metadata cache requires exact owner, decoder, VID, generation and ownership. Full-series cache scopes retention and navigation to confirmed identity; current model series ID wins over an outdated presenter detail ID. Series title/art can be retained across generation only when the same decoder/owner/ownership and concrete series ID are established. Existing per-source readers remain intentionally distinct.
- Both audio recovery sources share a reentrancy-safe transport command boundary and transient recovery yields when the external recovery owns a ticket. Source-specific delay/silence/verification state remains separate; full recovery-state merger is not claimed.

## Stage 3 — UI and menus
- Full UI reconciliation shares one captured settings/playback/pause/page revision across all ports and schedules a new pass on invalidation. Dirty/right and independent control scans reject playback generation changes. No removal of current-client control roles due to their Legacy file names.
- Mine drawer structural readiness and shortcut registration are separate. Long-press injected settings row is only adopted after successful registration. Missing dynamic menu roles remain waiting rather than being classified as successfully installed.

## Stage 4 — source parity inventory
- `current-setting-routes.csv` records each retained policy setting's settings dispatch, concrete source branch or shared model filter, target evidence, restoration route and boundary. It distinguishes merged author aliases, mall alias and dedicated same-product hotspots from generic view rules. Mine ad route corrected to `MineUiCleaner` rather than a nonexistent `MineAdCleaner`.
- Scope: 132 inventory rows from the preceding audit; broad baseline functions such as playback/quality/audio/settings also have independent source files, not counted as these rows. This is a static map, not proof of all test3 features or every 7.4.7.67 view/model binding. Missing or ambiguous APK roles fail closed.
- Policy comparison (original uploaded rewrite, not a fresh exhaustive checkout of test3):
- `SettingsRegistry.kt`: unchanged from original rewrite upload
- `SettingsCatalog.kt`: unchanged from original rewrite upload
- `PlayerControlPolicy.kt`: unchanged from original rewrite upload
- `VideoMenuPolicy.kt`: unchanged from original rewrite upload
- `DanmakuMenuPolicy.kt`: unchanged from original rewrite upload
- `AdCleanupPolicy.kt`: unchanged from original rewrite upload
- `TimelinePreferences.kt`: unchanged from original rewrite upload

## Boundaries
Four phases were addressed in one source batch. Complete source equivalence with every test3 function, a single upper-level display Cycle, all optional readiness predicates, and a single complete audio recovery state machine remain open. New regression source was added but not executed. No GitHub branch was modified.
