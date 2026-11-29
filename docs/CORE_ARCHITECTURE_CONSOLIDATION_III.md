# Core architecture consolidation III — implementation checkpoint, not final acceptance

Base: 57772a7c9576c83fe1c7e15173158e0fd522a5e0. Preserve native playback, original preferences, verified contracts and existing UI.
- Optional UI, dirty-layout, Mine, timeline/label and metadata capture share a keyed main-thread queue with one wake-up, latest payload and earliest deadline. Native transport/audio/ownership remain synchronous. Route IDs remain the existing feature routes; no additional APK hooks.
- Legacy inflate combines rule masks; indexed traversal avoids temporary child lists; positive resource IDs cached by Resources and package. Original full-window fallback remains. Master-off inflate fast path.
- Cancel superseded native confirmation Runnable, preserving serial and verified callback semantics.
- Bounded typed-field discovery, cached video getter, grouped DEX marker lookup and per-selector VideoInfo reuse. No new unverified APK anchors and no cross-session quality decisions.
- Direct timeline formatting, byte-bounded artwork memory and refresh-aware Choreographer gap diagnostics; existing 24 ms count retained.
- Regression tests: queue ordering, coalescing/cancellation, rule-mask traversal and timeline formatting.

Not final: CI compile/unit tests and device regression are required; full Hooks decomposition, dirty-subtree ownership, presentation coordinator, audio arbitration context, settings IPC, source-level release contract discovery and media publisher decomposition remain follow-up work. No claim of measured speedup or verified effects. Do not mark ordinary CI as final acceptance.
