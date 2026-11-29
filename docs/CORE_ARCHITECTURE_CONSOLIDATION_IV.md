# Consolidation IV — duplicate runtime paths
Base ffe913338f6f9698136a41ad15ed2f13d6ec7e0f. Not final acceptance.
- Remove 12 unreferenced private legacy helpers. Preserve preference keys and native adapters.
- Share single background importance probe and its existing lifecycle epoch; native media recovery still requires exact Activity and playback evidence. Reuse arbitration stack for backend pause checks.
- Share visibility constraints between legacy and independent player rules; keep layout and text restoration with their feature owners.
- Scan-local bounded subtree traversal cache, share collected window roots. Full-window and feature-specific fallbacks remain.
- Cache legacy exact named reflection with the original public lookup semantics, type ancestry and canonical quality ranking; retain typed contracts.
- Consolidate Mine discovery onto one IO worker; do not disable UI fallback merely because a native hook registered.
- Preserve current settings and behaviors. Additional full traversal integration, metadata subscriber clock, native presentation state consolidation and settings definition migration need device validation and further implementation. CI alone is not acceptance.
