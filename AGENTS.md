# Xhongguo repository instructions

All future changes must follow [Feature and Hook contract rules](docs/FEATURE_HOOK_CONTRACT_RULES.md).

- Preserve feature IDs, existing preferences, UI and verified compatibility paths.
- Every new or modified feature must register stable route/contract IDs, semantic APK anchors, match/registration/trigger/effect/failure/restoration evidence, and regression tests. Do not mark registration or invocation as verified effect.
- Prefer common APIs and dynamic validated contracts. Refuse ambiguous matches, retain original host behavior and isolate failures. Never auto-install guessed hooks or mutate code based on logs alone.
- Export diagnostic evidence by target APK version and process; no secrets or raw user content. Run CI and document remaining device validation.
