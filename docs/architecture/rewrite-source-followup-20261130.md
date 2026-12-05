# Source-only follow-up against test3

Input archive: rewrite `ac5c303b190b89ebb8059b085ab89b74b7c662d2`.
Reference: test3 `e4cb02fab511616f99891eb3b1ba3112ac56c4f8`; shared baseline `42bd8d408bcb48890da91f315b422e64d05a2b62`. GitHub comparison reported 43 rewrite-only commits and no net test3-only file changes against the common baseline. This archive is a source follow-up, not a branch publication.

Changes in this package:
- Move remaining View, Activity, speed-player, presentation ticket, resource and loader-scope state into WeakIdentityStore (identity ownership rather than native equality).
- Add reentrant get-or-create and revision-conditional removal primitives. Add source-level JVM test cases; not executed.
- Deduplicate exact physical registrations for a module, native member and route ID; record only successful registrations. Separate fault guards for the native feature installer ports.
- Extract the historical speed and settings profile maps into compatibility contracts. Resolve the full legacy speed method inventory before installation; report exact binding status. Keep existing profile families and original SDK path.
- Consolidate system media timeline reads in PlaybackTimelineProvider. Recheck owner and generation before accepting a projected sample; retain legacy fallback only without confirmed authority.
- Separate scoped pause-ad request registration from the legacy fallback route. Keep the original fallback until both dynamic hooks are installed.
- Preserve existing preferences, UI, package name, signing configuration, and historical compatibility mappings.

Remaining scope (not claimed rewritten): full dynamic mutation for unknown renderer/manager families, complete legacy UI/native host replacement, all audio/native metadata/transport lifecycle paths, per-feature hook recognition for future APKs. Existing audited mutation gates remain fail closed. The uploaded ZIP does not include the official APK binaries; no new obfuscated native bindings have been invented.

No compilation, CI, test execution, APK inspection or device verification was performed for this follow-up, by request. Existing acceptance ledger remains INCOMPLETE. Prior CI/device evidence does not apply to this archive.

## Subsequent source-only contract and restoration consolidation
- Replaced overwritable DEX contract publication with a bounded, exact ClassLoader identity store. Identical rediscovery keeps the first published reflection binding; conflicting candidates are rejected. Live scopes are not evicted while callbacks retain their bindings. All dynamic accept routes use the same store; deterministic compatibility caches keep their first binding. Existing role IDs and audited compatibility gates are retained. Capacity exhaustion is deliberately fail-closed, not a signal to replace a live binding.
- Publish the joined feed entry/adapter contract and series page/listener pair atomically, so a conflicting role does not partially replace the related binding. Mine presentation copies compare reflection members rather than allocated helper identity. The registry rejects publication conflicts and logs only the stable role IDs. Hook audit now refuses reentrant registration of the same pending route.
- Visibility restore retries use distinct identity tickets even when the attempt count is the same. An older completion cannot remove a newer retirement or another feature's pending restore. Pause reveal writes recheck current lease and independent visibility constraints between native setters. Added JVM regression source for contract publication and visibility restoration queues.
- These are source migrations, not end-to-end effect verification. Unknown native write contracts and remaining family-specific presentation and UI recognition are not claimed complete. No APK bytecode was available in this turn. No compilation, CI, test execution or device validation was performed. Acceptance remains INCOMPLETE.
