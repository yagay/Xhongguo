# Consolidation V — navigation, layout and pause cleanup
- Shared weak native navigation host and short-lived label candidates, validate label/geometry live; no simulated touch or changed navigation semantics.
- Legacy and independent visibility constraints can coexist; release preserves remaining constraints.
- Ordinary recycler layout mutations avoid redundant parameter assignments and layout requests. Renderer transactions remain separate.
- Coalesce 60ms pause observation and cancel owner/generation-scoped restore retries. Native state first, legacy holder/layer fallback only as needed.
- Exact native progress anchor shared; skip ancestor walks for irrelevant Views. Batched feature scan counters retain per-feature detail and counts. Overlapping text deletions merged.
- Device acceptance remains outstanding.
