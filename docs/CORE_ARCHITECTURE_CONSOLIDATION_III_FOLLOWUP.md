# Consolidation III follow-up — not acceptance

- Shared settings surface submits durable settings writes and target IPC on a serial background executor. UI refresh/acknowledgement occurs on main after persistence. Existing keys, validation, UI and provider permissions are preserved. The old startup snapshot path remains unchanged pending a dedicated synchronization race audit.
- Framework visibility fast path honors owned visibility first; skips new legacy discovery for non-visible requests and irrelevant feature flags. Central legacy mask reused at inflation.
- Foreground system media phases use the shared optional queue; actual background publication and transport remain independent.
- Mini overlay removes obsolete control refresh/hide callbacks on hide/unmount. Audio strip changes text/progress only when changed.
- Playback coordinator skips stack acquisition for explicit transport commands (already allowed); actively cancels superseded lifecycle probes. User pause, audio/call and native cleanup policy remain intact.
- Native release observer resolves the existing typed wrapper from the host contract; no guessed new anchor. Artwork cache keys use allocation-light hex encoding.
- CI and device regression still required; these changes do not imply final acceptance.
