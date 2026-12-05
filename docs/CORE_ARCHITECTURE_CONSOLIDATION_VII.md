# Consolidation VII — actual route reconciliation
Base 5282113d01d89af76e4ebac8432ba8abd546e031. Preserve existing route IDs, preferences, verified native APK signatures and feature fallbacks.
- Legacy quality consumes its already selected resolution after the native callback rather than querying the same model twice.
- Remove duplicate transition-context match; cancellation groups own delayed continuation, series handoff and media verification callbacks.
- Aggregate mini display reads reject engine, video, ownership and owner changes; timeline verifies identity after all SDK getters. No new inferred media data.
- Legacy label walk shares the validated scan-local child index while preserving raw label semantics. Visibility owner preserves its original constraint.
- Observer bookkeeping names the logical audit owner rather than confusing it with the physical hook ID.
- Existing route evidence remains in the current audit/diagnostic infrastructure. Added pure identity regression tests; real APK effect/restore, gesture cadence, media ownership, audio interruption and CI validation remain required.
- This is not a claim that the entire legacy UI, media or presentation architecture has been retired.
