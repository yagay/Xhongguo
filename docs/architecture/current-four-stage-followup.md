# Current-client four-stage follow-up

Input: Xhongguo-rewrite-four-stage.zip. Current client 7.4.7.67 only. No build, CI, test execution or device validation.

1. Registration: unknown readiness remains retryable; empty popup and double-tap candidates are not registered. Explicit readiness predicates added to startup/discovery and presentation ports. HookBindingAudit records port results. Shared observers cannot claim success without their physical owner registration; reentrant physical observation installation is guarded. Several zero-hook capability labels now remain UNKNOWN. Distinct mutating interceptors are deliberately not collapsed.
2. Presentation/audio: both video adapters share the display slot admission check and audio bar reads the same occupancy gate. Source-specific native lease/restore cycles remain. A shared recovery-command reservation spans asynchronous playback confirmation in both recovery routes; cancellation/terminal events retire the reservation. Source-specific interruption authorization, silence and timing remain. Series summary cache and mutation moved into MediaMetadataRepository; terminal events clear it.
3. UI: independent player control full scan captures the actual Activity and pass revision rather than reacquiring a potentially replaced page.
4. Menu and coverage: empty-action alternate danmaku route is documented as master-disable only; no guessed per-action filter. Existing 132-row policy inventory retained. current-base-setting-references.csv adds exact key-reference locations for base, numeric and timeline preferences. This is a reference index, not complete feature parity proof.

Open: complete single presentation and interruption authorization state machines, all optional installation predicates and per-feature source-to-APK parity, including any alternative menu routes, have not been established. No APK bytecode was newly analyzed in this follow-up.
