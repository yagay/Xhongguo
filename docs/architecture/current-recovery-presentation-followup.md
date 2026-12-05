# Current-only recovery and presentation follow-up

Base: Xhongguo-rewrite-current-integration.zip. Target: current domestic APK 7.4.7.67. No build, CI, tests or device validation performed. No new APK bytecode inspection in this pass.

## Implemented source changes

- AudioFocusCoordinator now has a single AudioResumeAuthority and a single scheduled recovery run for focus gain, call end, and external-media silence. The authority keeps one physical playback/user-epoch identity with source-specific permission flags. A permanent focus loss cannot grant transient resume; authorized external recovery can reacquire focus only after fresh silence. Explicit user commands retire the authorization. Waiting, attempt budget, native command reservation and confirmation all share one recovery queue. Pause enforcement retains an independent timer because it is a safety action, not a competing resume policy.
- Remove the two superseded production authorization implementations; replace their test sources with cases for the live authority. Tests were not executed.
- VideoPresentationCoordinator now owns the audio fallback record, including the exact playback generation, business video, native owner and ownership type; page-owner display scope remains separate. Both backend mount entry points consult the coordinator for live session authorization. Physical display lease and independent native rollback obligations remain intact. No claim that adapter-local Cycle records have been eliminated.
- SeriesCache now independently ages title, total, and poster and ranks updates by source; FullSeriesMediaInfo passes explicit title/total rank. Sparse updates do not refresh other fields. Official poster cannot be overwritten by a lower-priority episode image while fresh.
- Full UI reconciliation now uses a single ordered pass including bottom navigation and viewport. Independent-control restoration consumes the exact saved claim instead of clearing the entire index before reentrant view callbacks.
- Startup ports skip previously completed registrations whose explicit readiness is still true. HookPortResult distinguishes an optional missing lookup from satisfied mandatory readiness, while any new registration exception still causes failure.

## Remaining boundaries

The page and Manager backends retain distinct local Cycle/return records; their physical rollback obligations cannot be discarded. Full feature-by-feature test3 equivalence and current APK per-control binding evidence have not been established. The existing 132 + 75 route inventories remain source navigation aids, not proof of equivalence. Some capability projections and optional native registrations are still separate. No claim of complete project rewrite or verified APK behavior is made.
